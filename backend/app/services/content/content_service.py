"""资讯/评级/分红/财报日 的聚合服务：按市场路由 + TTL 缓存 + 负缓存 + 降级 + 动态流组装。

- 所有外部调用失败都转成 `{"available": false, "reason": ...}`，不抛到路由层；
- 缓存存的是可直接当 API 响应用的 JSON dict（含 available 字段），读缓存零解析成本；
- 首页 30s 轮询不会触发这里的任何请求（只有 insights / feed 接口会调用）。
"""
from __future__ import annotations

import asyncio
import json
import re
from dataclasses import replace
from datetime import date, datetime, timedelta, timezone
from decimal import Decimal, InvalidOperation
from urllib.parse import urlparse

from ...cache import Cache
from ...config import Settings
from .base import (
    REASON_NOT_CONFIGURED,
    REASON_UPSTREAM_ERROR,
    ContentError,
    DividendData,
    NewsItem,
    RatingAction,
    RatingData,
    sum_ttm,
)
from .eastmoney_content import EastmoneyContentProvider
from .finnhub_content import FinnhubContentProvider
from .seeking_alpha import is_paywalled_url
from .sentiment import sentiment_for
from .translator import Translator
from .yahoo_content import YahooContentProvider

LEVEL_ORDER = {"red": 0, "yellow": 1, "info": 2}
# 聚合源里的自动生成页噪声：Yahoo 的期权合约页（"SPMO Jan 2029 60.000 put (SPMO290119P00060000) stock price..."）等
_NOISE_TITLE_RE = re.compile(
    r"(?i)(stock price,?\s*news,?\s*quote|options?\s+chain|\b\d{3}\.\d{3}\s+(?:call|put)\b|"
    r"\b\d{2,4}\.\d{3}\s+(?:call|put)\b)"
)
ACTION_TEXT = {"up": "上调", "down": "下调", "init": "首次覆盖", "reiterate": "重申", "maintain": "维持", "change": "调整"}


def _unavailable(reason: str) -> dict:
    return {"available": False, "reason": reason}


def _published_at(value: object) -> datetime | None:
    """把 published_at 解析成 UTC datetime（容忍 `Z` / 带偏移 / 纯日期三种写法）。"""
    if isinstance(value, datetime):
        return value if value.tzinfo else value.replace(tzinfo=timezone.utc)
    raw = str(value or "").strip()
    if not raw:
        return None
    try:
        dt = datetime.fromisoformat(raw.replace("Z", "+00:00"))
    except ValueError:
        return None
    return dt if dt.tzinfo else dt.replace(tzinfo=timezone.utc)


def _time_key(item: NewsItem | dict) -> datetime:
    """排序键：按真实时间倒序，缺时间的排到最后（而不是按字符串比 ISO 文本）。"""
    value = item.get("published_at") if isinstance(item, dict) else item.published_at
    return _published_at(value) or datetime.min.replace(tzinfo=timezone.utc)


def _drop_stale(items: list[NewsItem], max_age_days: int, now: datetime) -> list[NewsItem]:
    """统一时效过滤：超过 max_age_days 的一律丢掉（无时间戳的保留，由调用方排序置底）。"""
    if max_age_days <= 0:
        return items
    cutoff = now - timedelta(days=max_age_days)
    kept: list[NewsItem] = []
    for it in items:
        published = _published_at(it.published_at)
        if published is not None and published < cutoff:
            continue
        kept.append(it)
    return kept


def _dumps(obj) -> str:
    return json.dumps(obj, ensure_ascii=False, default=str)


def _url_key(url: str | None) -> str:
    """去重用的 URL 归一化：忽略协议、www.、查询串与末尾斜杠。"""
    if not url:
        return ""
    try:
        p = urlparse(url.strip())
    except ValueError:
        return url.strip().lower()
    host = (p.hostname or "").lower()
    if host.startswith("www."):
        host = host[4:]
    return f"{host}{p.path.rstrip('/').lower()}"


def filter_news_items(items: list[NewsItem]) -> list[NewsItem]:
    """剔除可能有付费墙的文章（Seeking Alpha 非 /news/ 链接）+ 按 URL / 标题去重。"""
    out: list[NewsItem] = []
    seen_url: set[str] = set()
    seen_title: set[str] = set()
    for it in items:
        if is_paywalled_url(it.url):
            continue
        if it.kind != "community" and _NOISE_TITLE_RE.search(it.title or ""):
            # 期权合约页 / Yahoo 自动生成页，不是新闻
            continue
        ukey = _url_key(it.url)
        if ukey:
            if ukey in seen_url:
                continue
            seen_url.add(ukey)
        tkey = " ".join((it.title or "").lower().split())
        if tkey:
            if tkey in seen_title:
                continue
            seen_title.add(tkey)
        out.append(it)
    return out


class ContentService:
    def __init__(
        self,
        settings: Settings,
        cache: Cache,
        *,
        us_provider: FinnhubContentProvider | None = None,
        us_dividend_provider: YahooContentProvider | None = None,
        cn_provider: EastmoneyContentProvider | None = None,
        us_news_providers: list | None = None,
        cn_news_providers: list | None = None,
        us_community_providers: list | None = None,
        cn_community_providers: list | None = None,
        translator: Translator | None = None,
    ) -> None:
        self.settings = settings
        self.cache = cache
        self.us_provider = us_provider
        self.us_dividend_provider = us_dividend_provider
        self.cn_provider = cn_provider
        # 新闻支持多源聚合：不显式传入时退回单源（兼容旧调用与测试）
        if us_news_providers is not None:
            self.us_news_providers = [p for p in us_news_providers if p is not None]
        else:
            self.us_news_providers = [us_provider] if us_provider is not None else []
        if cn_news_providers is not None:
            self.cn_news_providers = [p for p in cn_news_providers if p is not None]
        else:
            self.cn_news_providers = [cn_provider] if cn_provider is not None else []
        self.us_community_providers = [p for p in (us_community_providers or []) if p is not None]
        self.cn_community_providers = [p for p in (cn_community_providers or []) if p is not None]
        self.translator = translator
        self._sem = asyncio.Semaphore(4)

    # ------------------------------------------------------------ 中文化（外部英文内容 → 中文）
    async def _localize_news(self, items: list[NewsItem]) -> list[NewsItem]:
        """新闻标题/摘要翻译成中文，常见来源名走固定词表；翻译失败保留原文。"""
        tr = self.translator
        if tr is None or not items:
            return items
        fields: list[str | None] = []
        for i in items:
            fields.append(i.title)
            fields.append(i.summary if i.summary else None)
        zh = await tr.translate_texts(fields)
        out: list[NewsItem] = []
        for idx, i in enumerate(items):
            title = zh[idx * 2] or i.title
            summary = zh[idx * 2 + 1] or i.summary
            source = tr.localize_source(i.source)
            if title == i.title and summary == i.summary and source == i.source:
                out.append(i)
            else:
                out.append(replace(i, title=title, summary=summary, source=source))
        return out

    async def _localize_actions(self, actions: list[RatingAction]) -> list[RatingAction]:
        """评级变动里的机构名、评级档位（Overweight→增持 等）、标题翻译成中文。"""
        tr = self.translator
        if tr is None or not actions:
            return actions
        fields: list[str | None] = []
        for a in actions:
            fields.extend([a.firm, a.title, a.from_grade, a.to_grade])
        zh = await tr.translate_texts(fields)
        out: list[RatingAction] = []
        for k, a in enumerate(actions):
            firm, title, from_g, to_g = zh[k * 4 : k * 4 + 4]
            out.append(
                replace(
                    a,
                    firm=firm or a.firm,
                    title=title or a.title,
                    from_grade=from_g or a.from_grade,
                    to_grade=to_g or a.to_grade,
                )
            )
        return out

    # ------------------------------------------------------------ 基础设施
    def _provider(self, market: str):
        if market == "CN":
            return self.cn_provider
        if market == "US":
            return self.us_provider
        return None

    def _dividend_provider(self, market: str):
        if market == "CN":
            return self.cn_provider
        if market == "US":
            return self.us_dividend_provider
        return None

    async def _cached(self, key: str, ttl: int, loader) -> dict:
        cached = await self.cache.get_json(key)
        if cached is not None:
            return cached
        try:
            body = await loader()
        except ContentError as exc:
            # 未配置 key 的负缓存时间短一些也一样，统一用 negative TTL
            body = _unavailable(exc.reason)
        except Exception:
            body = _unavailable(REASON_UPSTREAM_ERROR)
        ttl_used = ttl if body.get("available") else self.settings.content_negative_ttl_seconds
        await self.cache.set_json(key, body, ttl_used)
        return body

    # ------------------------------------------------------------ 各数据块
    def _news_providers(self, market: str) -> list:
        if market == "US":
            return self.us_news_providers
        if market == "CN":
            return self.cn_news_providers
        return []

    async def news_block(self, symbol_key: str, market: str, symbol: str) -> dict:
        if not self.settings.content_enabled:
            return _unavailable(REASON_NOT_CONFIGURED)
        providers = self._news_providers(market)
        if not providers:
            return _unavailable(REASON_NOT_CONFIGURED)

        async def load() -> dict:
            results = await asyncio.gather(
                *(p.fetch_news(symbol) for p in providers), return_exceptions=True
            )
            merged: list[NewsItem] = []
            used: list[str] = []
            first_err: Exception | None = None
            for provider, res in zip(providers, results):
                if isinstance(res, ContentError):
                    first_err = first_err or res
                    continue
                if isinstance(res, Exception):
                    first_err = first_err or ContentError(REASON_UPSTREAM_ERROR, f"{provider.name}: {res}")
                    continue
                used.append(provider.name)
                merged.extend(res)
            if not used:
                if isinstance(first_err, ContentError):
                    raise first_err
                raise ContentError(REASON_UPSTREAM_ERROR, "news: all providers failed")

            # 先按时间倒序，再过滤付费墙 / 时效 / 去重 / 截断，最后中文化
            merged.sort(key=_time_key, reverse=True)
            items = _drop_stale(merged, self.settings.content_news_max_age_days, datetime.now(timezone.utc))
            items = filter_news_items(items)
            items = items[: self.settings.content_max_news_per_symbol]
            # 情绪在翻译前算（词表是英文），按 id 挂到序列化结果上
            moods = {i.id: sentiment_for(i.title, i.summary) for i in items}
            items = await self._localize_news(items)
            return {
                "available": True,
                "source": "+".join(used),
                "items": [{**i.to_dict(), "symbol_key": symbol_key, "sentiment": moods.get(i.id)} for i in items],
            }

        return await self._cached(f"nw:news:{symbol_key}", self.settings.content_news_ttl_seconds, load)

    def _community_providers(self, market: str) -> list:
        if market == "US":
            return self.us_community_providers
        if market == "CN":
            return self.cn_community_providers
        return []

    async def community_block(self, symbol_key: str, market: str, symbol: str) -> dict:
        """个股相关社区讨论（Reddit / Hacker News / 东方财富股吧），返回结构与 news_block 一致、kind=community。"""
        if not self.settings.content_enabled or not self.settings.content_community_enabled:
            return _unavailable(REASON_NOT_CONFIGURED)
        providers = self._community_providers(market)
        if not providers:
            return _unavailable(REASON_NOT_CONFIGURED)

        async def load() -> dict:
            results = await asyncio.gather(
                *(p.fetch_posts(symbol, market) for p in providers), return_exceptions=True
            )
            merged: list[NewsItem] = []
            used: list[str] = []
            first_err: Exception | None = None
            for provider, res in zip(providers, results):
                if isinstance(res, ContentError):
                    first_err = first_err or res
                    continue
                if isinstance(res, Exception):
                    first_err = first_err or ContentError(REASON_UPSTREAM_ERROR, f"{provider.name}: {res}")
                    continue
                used.append(provider.name)
                merged.extend(res)
            if not used:
                if isinstance(first_err, ContentError):
                    raise first_err
                raise ContentError(REASON_UPSTREAM_ERROR, "community: all providers failed")

            merged.sort(key=_time_key, reverse=True)
            items = _drop_stale(merged, self.settings.content_community_max_age_days, datetime.now(timezone.utc))
            items = filter_news_items(items)
            items = items[: self.settings.content_max_community_posts_per_symbol]
            items = await self._localize_news(items)
            return {
                "available": True,
                "source": "+".join(used),
                "items": [{**i.to_dict(), "symbol_key": symbol_key} for i in items],
            }

        return await self._cached(f"nw:community:{symbol_key}", self.settings.content_community_ttl_seconds, load)

    async def rating_block(self, symbol_key: str, market: str, symbol: str) -> dict:
        if not self.settings.content_enabled:
            return _unavailable(REASON_NOT_CONFIGURED)
        provider = self._provider(market)
        if provider is None:
            return _unavailable(REASON_NOT_CONFIGURED)

        async def load() -> dict:
            data: RatingData = await provider.fetch_rating(symbol)
            actions = await self._localize_actions(data.actions)
            return {
                "available": True,
                "source": provider.name,
                "periods": [p.to_dict() for p in data.periods],
                "actions": [a.to_dict() for a in actions],
            }

        return await self._cached(f"nw:rating:{symbol_key}", self.settings.content_rating_ttl_seconds, load)

    async def dividend_block(self, symbol_key: str, market: str, symbol: str, last_price: Decimal | None) -> dict:
        if not self.settings.content_enabled:
            return _unavailable(REASON_NOT_CONFIGURED)
        provider = self._dividend_provider(market)
        if provider is None:
            return _unavailable(REASON_NOT_CONFIGURED)

        async def load() -> dict:
            data: DividendData = await provider.fetch_dividends(symbol)
            return {
                "available": True,
                "source": provider.name,
                "currency": data.currency,
                "frequency": data.frequency,
                "ttm_amount": str(data.ttm_amount) if data.ttm_amount is not None else None,
                "items": [i.to_dict() for i in data.items],
            }

        body = await self._cached(f"nw:dividend:{symbol_key}", self.settings.content_dividend_ttl_seconds, load)
        out = dict(body)
        # 股息率 = 近 12 个月派息 / 最新价（展示时才注入，不缓存，避免价格变化后陈旧）
        if out.get("available") and last_price is not None and last_price > 0 and out.get("ttm_amount") is not None:
            try:
                ttm = Decimal(str(out["ttm_amount"]))
                out["yield_pct"] = str((ttm / Decimal(str(last_price)) * 100).quantize(Decimal("0.01")))
            except (InvalidOperation, ValueError, TypeError):
                out["yield_pct"] = None
        else:
            out.setdefault("yield_pct", None)
        return out

    async def earnings_date(self, symbol_key: str, market: str, symbol: str) -> date | None:
        """财报日（用于 EARNINGS_SOON 提醒）。拿不到就返回 None，绝不报错。"""
        if not self.settings.content_enabled:
            return None
        provider = self._provider(market)
        if provider is None:
            return None

        async def load() -> dict:
            d = await provider.fetch_earnings_date(symbol)
            return {"available": True, "date": d.isoformat() if d else None}

        body = await self._cached(f"nw:earnings:{symbol_key}", self.settings.content_earnings_ttl_seconds, load)
        raw = body.get("date") if body.get("available") else None
        if not raw:
            return None
        try:
            return date.fromisoformat(str(raw)[:10])
        except ValueError:
            return None

    # ------------------------------------------------------------ 个股 insights
    async def get_insights(
        self,
        *,
        symbol_key: str,
        market: str,
        symbol: str,
        currency: str,
        last_price: Decimal | None,
        warnings: list[dict],
    ) -> dict:
        news, rating, dividends = await asyncio.gather(
            self.news_block(symbol_key, market, symbol),
            self.rating_block(symbol_key, market, symbol),
            self.dividend_block(symbol_key, market, symbol, last_price),
        )
        return {
            "symbol_key": symbol_key,
            "market": market,
            "as_of": datetime.now(timezone.utc),
            "news": news,
            "rating": rating,
            "dividends": dividends,
            "warnings": warnings,
        }

    # ------------------------------------------------------------ 组合动态流
    async def build_feed(
        self,
        raw: dict,
        *,
        scope: str,
        limit: int = 20,
        offset: int = 0,
    ) -> dict:
        """raw：compute_summary 结果（build_summary / build_overview 的返回）。

        合并：体检 warnings + 本地 alerts + 各持仓新闻 + 社区讨论 + 评级变动 + 分红；排序：warning 按级别置顶，其余按时间倒序（社区帖合计上限见 content_max_community_feed_items）。
        """
        holdings = sorted(raw.get("holdings") or [], key=lambda h: Decimal(str(h.get("market_value_display") or "0")), reverse=True)
        top = holdings[: self.settings.content_max_symbols_per_feed]

        items: list[dict] = []

        # 1) 体检扣分项 warnings（source=health）
        for w in ((raw.get("health") or {}).get("warnings") or []):
            symbols = w.get("symbols") or []
            items.append(
                {
                    "id": f"health:{w.get('code')}:{','.join(symbols)}",
                    "kind": "warning",
                    "title": w.get("title") or "",
                    "summary": w.get("message"),
                    "source": "体检",
                    "level": w.get("level"),
                    "symbol_key": symbols[0] if len(symbols) == 1 else None,
                    "published_at": None,
                }
            )

        if self.settings.content_enabled and top:
            # 2) 本地 alerts（source=alert）；财报日事件（仅美股，可用才取）
            events: dict[str, dict] = {}
            if self.us_provider is not None:
                sem = asyncio.Semaphore(4)

                async def _earn(h: dict) -> tuple[str, date | None]:
                    async with sem:
                        try:
                            return h["symbol_key"], await self.earnings_date(h["symbol_key"], h["market"], h["symbol"])
                        except Exception:
                            return h["symbol_key"], None

                pairs = await asyncio.gather(*[_earn(h) for h in top if h.get("market") == "US"])
                for sk, d in pairs:
                    if d is not None:
                        events[sk] = {"earnings_date": d}
            from ..alerts import DEFAULT_ALERT_CONFIG, evaluate_alerts

            for a in evaluate_alerts(top, events=events, today=datetime.now(timezone.utc).date(), config=DEFAULT_ALERT_CONFIG):
                items.append(
                    {
                        "id": f"alert:{a.code}:{','.join(a.symbols)}",
                        "kind": "warning",
                        "title": a.title,
                        "summary": a.message,
                        "source": "提醒",
                        "level": a.level,
                        "symbol_key": a.symbols[0] if len(a.symbols) == 1 else None,
                        "published_at": None,
                    }
                )

            # 3) 新闻 + 社区讨论 + 评级变动 + 分红（并发上限 4；单个持仓内四块并发抓取）
            sem = asyncio.Semaphore(4)
            # 社区帖配额：单只持仓最多 60 条，且全部持仓合计不超过 content_max_community_feed_items（默认 120）
            community_feed_cap = max(0, int(self.settings.content_max_community_feed_items or 0))
            community_per_symbol = (
                max(1, min(60, community_feed_cap // max(1, len(top)))) if community_feed_cap else 0
            )

            async def _content(h: dict) -> list[dict]:
                async with sem:
                    return await self._symbol_content_items(h, community_per_symbol=community_per_symbol)

            chunks = await asyncio.gather(*[_content(h) for h in top])
            community_pool: list[dict] = []
            for chunk in chunks:
                for it in chunk:
                    # 社区帖单独汇总后再按总上限截断，避免股吧高频帖把新闻/评级挤出动态流首屏
                    if it["kind"] == "community":
                        community_pool.append(it)
                    else:
                        items.append(it)
            if community_feed_cap > 0 and community_pool:
                community_pool.sort(key=_time_key, reverse=True)
                items.extend(community_pool[:community_feed_cap])

        # 排序：warning 按级别置顶；其余按 published_at 倒序
        def _sort_key(it: dict):
            if it["kind"] == "warning":
                return (0, LEVEL_ORDER.get(it.get("level") or "", 9), "")
            return (1, 0, "")

        warnings = [it for it in items if it["kind"] == "warning"]
        warnings.sort(key=lambda it: (LEVEL_ORDER.get(it.get("level") or "", 9), it.get("title") or ""))
        dated = [it for it in items if it["kind"] != "warning"]
        dated.sort(key=_time_key, reverse=True)
        merged = warnings + dated

        page = merged[offset : offset + limit]
        return {
            "scope": scope,
            "as_of": datetime.now(timezone.utc),
            "items": page,
            "has_more": len(merged) > offset + limit,
        }

    # ------------------------------------------------------------ 无状态动态流（本地化后按 symbol_key 聚合）
    async def _symbol_content_items(self, h: dict, *, community_per_symbol: int) -> list[dict]:
        """单个标的的 新闻 + 社区 + 评级 + 分红 流条目（不依赖任何个人持仓数据）。"""
        sk, market, symbol = h["symbol_key"], h["market"], h["symbol"]
        out: list[dict] = []
        news, community, rating, dividends = await asyncio.gather(
            self.news_block(sk, market, symbol),
            self.community_block(sk, market, symbol),
            self.rating_block(sk, market, symbol),
            self.dividend_block(sk, market, symbol, None),
        )
        if news.get("available"):
            for it in news.get("items") or []:
                out.append(
                    {
                        # 同一篇新闻可能同时关联多只持仓，feed 内 id 必须带 symbol_key 才唯一（否则客户端列表 key 冲突）
                        "id": f"news:{sk}:{it.get('id') or it.get('title')}",
                        "kind": "news",
                        "title": it.get("title") or "",
                        "summary": it.get("summary"),
                        "source": it.get("source"),
                        "url": it.get("url"),
                        "published_at": it.get("published_at"),
                        "symbol_key": sk,
                        "sentiment": it.get("sentiment"),
                    }
                )
        if community_per_symbol > 0 and community.get("available"):
            for it in (community.get("items") or [])[:community_per_symbol]:
                out.append(
                    {
                        "id": f"community:{sk}:{it.get('id') or it.get('title')}",
                        "kind": "community",
                        "title": it.get("title") or "",
                        "summary": it.get("summary"),
                        "source": it.get("source"),
                        "url": it.get("url"),
                        "published_at": it.get("published_at"),
                        "symbol_key": sk,
                    }
                )
        if rating.get("available"):
            actions = (rating.get("actions") or [])[:5]
            for act in actions:
                out.append(self._rating_action_feed_item(sk, symbol, act))
            if not actions and rating.get("periods"):
                out.append(self._rating_trend_feed_item(sk, symbol, rating["periods"][0]))
        # 分红：最近两期除息记录（美股来自 Yahoo 兜底源，A 股来自东方财富）
        if dividends.get("available"):
            ccy = dividends.get("currency") or ("CNY" if market == "CN" else "USD")
            src = dividends.get("source") or "分红"
            for div in (dividends.get("items") or [])[:2]:
                ex_date = div.get("ex_date")
                if not ex_date:
                    continue
                amount = div.get("amount") or "0"
                out.append(
                    {
                        "id": f"dividend:{sk}:{ex_date}",
                        "kind": "dividend",
                        "title": f"{symbol} 除息 {ex_date} · 每股派息 {ccy} {amount}",
                        "summary": f"最近一期除息日 {ex_date}，每股派息 {amount} {ccy}；分红数据来自第三方，仅供参考。",
                        "source": src,
                        "url": None,
                        "published_at": f"{ex_date}T00:00:00+00:00",
                        "symbol_key": sk,
                    }
                )
        return out

    async def build_symbol_feed(
        self,
        symbols: list[dict],
        *,
        limit: int = 20,
        offset: int = 0,
    ) -> dict:
        """按 client 传来的 symbol_key 列表聚合动态流（服务端零个人数据）。

        - 不做 health / alerts 条目（这两类由手机本地引擎生成）；
        - 社区帖仍受 `content_max_community_feed_items` 总上限约束；
        - 其余条目按 published_at 倒序。
        """
        items: list[dict] = []
        if self.settings.content_enabled and symbols:
            community_cap = max(0, int(self.settings.content_max_community_feed_items or 0))
            per_symbol = max(1, min(60, community_cap // max(1, len(symbols)))) if community_cap else 0
            sem = asyncio.Semaphore(4)

            async def _one(h: dict) -> list[dict]:
                async with sem:
                    return await self._symbol_content_items(h, community_per_symbol=per_symbol)

            chunks = await asyncio.gather(*[_one(h) for h in symbols])
            community_pool: list[dict] = []
            for chunk in chunks:
                for it in chunk:
                    if it["kind"] == "community":
                        community_pool.append(it)
                    else:
                        items.append(it)
            if community_cap > 0 and community_pool:
                community_pool.sort(key=_time_key, reverse=True)
                items.extend(community_pool[:community_cap])

        items.sort(key=_time_key, reverse=True)
        page = items[offset : offset + limit]
        return {
            "scope": "symbols",
            "as_of": datetime.now(timezone.utc),
            "items": page,
            "has_more": len(items) > offset + limit,
        }

    def _rating_trend_feed_item(self, symbol_key: str, symbol: str, period: dict) -> dict:
        """免费档拿不到评级变动明细时，用最近一个月度评级分布补一条「评级」流条目。"""
        strong_buy = int(period.get("strong_buy") or 0)
        buy = int(period.get("buy") or 0)
        hold = int(period.get("hold") or 0)
        sell = int(period.get("sell") or 0)
        strong_sell = int(period.get("strong_sell") or 0)
        buy_n = strong_buy + buy
        sell_n = sell + strong_sell
        total = buy_n + hold + sell_n
        p = str(period.get("period") or "")
        title = f"{symbol} 机构评级（{p}）：买入 {buy_n} · 持有 {hold} · 卖出 {sell_n}"
        published = f"{p}-01T00:00:00+00:00" if len(p) >= 7 else None
        return {
            "id": f"rating-trend:{symbol_key}:{p}",
            "kind": "rating",
            "title": title,
            "summary": f"共 {total} 家机构覆盖（强买 {strong_buy} / 买入 {buy} / 持有 {hold} / 卖出 {sell} / 强卖 {strong_sell}），数据来自 Finnhub，月度更新。",
            "source": symbol,
            "url": None,
            "published_at": published,
            "symbol_key": symbol_key,
        }

    def _rating_action_feed_item(self, symbol_key: str, symbol: str, act: dict) -> dict:
        action = str(act.get("action") or "change")
        verb = ACTION_TEXT.get(action, "调整")
        firm = act.get("firm") or "机构"
        from_g, to_g = act.get("from_grade"), act.get("to_grade")
        if from_g and to_g:
            title = f"{firm} {verb} {symbol} 评级：{from_g} → {to_g}"
        elif to_g:
            title = f"{firm} {verb} {symbol} 评级：{to_g}"
        else:
            title = act.get("title") or f"{firm} {verb} {symbol} 评级"
        published = None
        if act.get("date"):
            try:
                published = datetime.fromisoformat(str(act["date"])[:10]).replace(tzinfo=timezone.utc).isoformat()
            except ValueError:
                published = None
        return {
            "id": f"rating:{symbol_key}:{act.get('date')}:{firm}:{from_g}:{to_g}",
            "kind": "rating",
            "title": title,
            "summary": act.get("title"),
            "source": symbol,
            "url": act.get("url"),
            "published_at": published,
            "symbol_key": symbol_key,
        }