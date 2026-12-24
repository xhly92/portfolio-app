"""社区讨论多源聚合：雪球（美股讨论）、StockTwits（散户讨论 + 情绪）、Hacker News（Algolia）、东方财富股吧。

背景与取舍（2026-12-24，优先覆盖美股）：
- Reddit 弃用：官方 `reddit.com` / Redlib 镜像对服务器 403/429，PullPush 归档已废，Arctic Shift 归档滞后约
  6 天且 500 频繁，社区「时效」不成立。
- 散户讨论主源换成**雪球**：`/query/v1/symbol/search/status` 免 key，只用首页换一个匿名 cookie，
  中文、按时间倒序、大陆 IP 可直连（NVDA 单只 20 条覆盖约 45 分钟），实测最稳。
- StockTwits 作为美股第二源：`/api/2/streams/symbol/{sym}.json` 免 key，消息自带 Bullish/Bearish 标签，
  再聚合成一条「散户情绪」；但 stocktwits.com 走 Cloudflare（大陆 IP 403、非浏览器 TLS 指纹 404），
  所以它是「有就更丰富、没有也不影响」的机会源。
- 资讯仍走 Finnhub + Yahoo + Seeking Alpha（见 content_service）；Finnhub 的 `news-sentiment` /
  `social-sentiment` 实测 403（付费档），因此情绪用 StockTwits 标签自算，不依赖 Finnhub 情绪接口。
- Hacker News 用官方 Algolia 搜索 API（免 key）：美股代码映射到公司名（NVDA → Nvidia）再检索近 180 天热帖。
- 东方财富股吧列表页 HTML 里内嵌 `article_list={...}` JSON（A 股 `/list,600519.html`、
  美股 `/list,usnvda.html` 都是同构），抓第 1、2 页并只保留 `post_type == 0` 的普通用户发帖。
- 所有源内部只负责抓取 + 解析，返回 `NewsItem(kind="community")`；
  合并、去重、截断、中文化、缓存统一由 `ContentService.community_block` 处理。

限制：社区帖子是用户个人观点，可能含不实信息；App 端文案已注明「不构成投资建议」。
"""
from __future__ import annotations

import asyncio
import html
import json
import re
import time
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from datetime import datetime, timedelta, timezone

import httpx

from ...timeutil import TZ_SH
from .base import REASON_UPSTREAM_ERROR, ContentError, NewsItem

BROWSER_HEADERS = {
    "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36",
    "Accept-Language": "zh-CN,zh;q=0.9,en;q=0.8",
}

# 社区帖最长保留时间（天）；按时间倒序取最新
MAX_POST_AGE_DAYS = 180


def _clean_text(value: object) -> str:
    text = html.unescape(str(value or ""))
    text = re.sub(r"<[^>]+>", " ", text)
    return " ".join(text.split())


# --------------------------------------------------------------------------- 东方财富股吧


def _parse_sh_time(value: str | None) -> datetime | None:
    """股吧时间 '2026-12-22 11:54:30' 是北京时间。"""
    if not value:
        return None
    for fmt in ("%Y-%m-%d %H:%M:%S", "%Y-%m-%d %H:%M"):
        try:
            dt = datetime.strptime(value.strip(), fmt).replace(tzinfo=TZ_SH)
            return dt.astimezone(timezone.utc)
        except ValueError:
            continue
    return None


def parse_guba_posts(html_text: str, *, symbol: str, market: str = "US") -> list[NewsItem]:
    """解析股吧个股列表页（纯函数）：从 HTML 内嵌的 `article_list={...}` 取普通用户发帖。"""
    marker = html_text.find("article_list=")
    if marker < 0:
        return []
    brace = html_text.find("{", marker)
    if brace < 0:
        return []
    try:
        obj, _ = json.JSONDecoder().raw_decode(html_text[brace:])
    except ValueError:
        # 页面改版/被风控时返回的是普通 HTML，按「无帖子」处理，不把整块标成不可用
        return []
    if not isinstance(obj, dict):
        return []
    bar_code = str(obj.get("bar_code") or ("us" + symbol.lower() if market == "US" else symbol)).strip()
    out: list[NewsItem] = []
    for row in obj.get("re") or []:
        if not isinstance(row, dict):
            continue
        # 只要普通用户发帖：type 0；type 1 是资讯号搬运、type 20 是财富号自媒体文章
        if row.get("post_type") != 0:
            continue
        if row.get("post_state") not in (0, None):
            continue
        post_id = row.get("post_id")
        title = _clean_text(row.get("post_title"))
        if not post_id or len(title) < 2:
            continue
        published = _parse_sh_time(row.get("post_publish_time"))
        if published is not None and (datetime.now(timezone.utc) - published).days > MAX_POST_AGE_DAYS:
            continue
        read_n = int(row.get("post_click_count") or 0)
        reply_n = int(row.get("post_comment_count") or 0)
        author = _clean_text(row.get("user_nickname"))
        bits = [f"阅读 {read_n}", f"评论 {reply_n}"]
        if author:
            bits.append(author)
        out.append(
            NewsItem(
                id=f"guba:{post_id}",
                title=title,
                summary=" · ".join(bits),
                source="东方财富股吧",
                url=f"https://guba.eastmoney.com/news,{bar_code},{post_id}.html",
                published_at=published,
                kind="community",
            )
        )
    return out


class GubaCommunityProvider:
    """东方财富股吧（A 股 + 美股都有个股吧，页面结构相同）；抓前 3 页普通用户帖保证数量。"""

    name = "guba"
    LIST_URL = "https://guba.eastmoney.com/list,{code}{suffix}.html"
    PAGES = 3  # 第 3 页起多为更早的普通帖；服务器（GCP 香港）也能正常返回
    REQUEST_TIMEOUT = 12.0

    def __init__(self, http: httpx.AsyncClient) -> None:
        self.http = http

    @classmethod
    def _list_url(cls, code: str, page: int) -> str:
        suffix = "" if page <= 1 else f"_{page}"
        return cls.LIST_URL.format(code=code, suffix=suffix)

    async def _fetch_page(self, code: str, page: int, symbol: str, market: str) -> list[NewsItem]:
        try:
            r = await self.http.get(
                self._list_url(code, page),
                headers={**BROWSER_HEADERS, "Referer": "https://guba.eastmoney.com/"},
                timeout=self.REQUEST_TIMEOUT,
            )
        except httpx.HTTPError as exc:
            raise ContentError(REASON_UPSTREAM_ERROR, f"guba({page}): {exc}") from exc
        if r.status_code >= 400:
            raise ContentError(REASON_UPSTREAM_ERROR, f"guba({page}): http {r.status_code}")
        return parse_guba_posts(r.text, symbol=symbol, market=market)

    async def fetch_posts(self, symbol: str, market: str) -> list[NewsItem]:
        sym = (symbol or "").strip()
        if not sym:
            return []
        code = ("us" + sym.lower().replace(".", "")) if market == "US" else sym.lower()
        results = await asyncio.gather(
            *(self._fetch_page(code, page, sym, market) for page in range(1, self.PAGES + 1)),
            return_exceptions=True,
        )
        out: list[NewsItem] = []
        seen: set[str] = set()
        first_err: Exception | None = None
        ok_any = False
        for res in results:
            if isinstance(res, Exception):
                first_err = first_err or res
                continue
            ok_any = True
            for it in res:
                if it.id in seen:
                    continue
                seen.add(it.id)
                out.append(it)
        if not ok_any and first_err is not None:
            raise first_err if isinstance(first_err, ContentError) else ContentError(REASON_UPSTREAM_ERROR, str(first_err))
        return out


# --------------------------------------------------------------------------- StockTwits

# 散户讨论：StockTwits 公开 symbol 流（免 key，`/api/2/streams/symbol/{sym}.json`）。
# 为什么不用 Reddit（2026-12-24 收口）：
# - reddit.com / old.reddit.com 对服务器 403/429，Redlib 镜像同样；
# - PullPush 归档接口已废弃，查询 15s 无响应；
# - Arctic Shift 归档整体滞后（实测最新帖比当前时间晚约 6 天）且频繁 500，社区「时效」不可用。
# StockTwits 的消息是实时的，自带 Bullish / Bearish 情绪标签与点赞数，正好覆盖「散户讨论 + 情绪」。
# 注意：stocktwits.com 走 Cloudflare，部分出口 IP（本机与云主机实测）会返回 403 HTML 挑战页；
# 这里按上游故障处理并交给东方财富股吧 / Hacker News 兜底，不影响其他源。

STOCKTWITS_API_URL = "https://stocktwits.com/api/2/streams/symbol/{symbol}.json"
STOCKTWITS_SYMBOL_PAGE = "https://stocktwits.com/symbol/{symbol}"
STOCKTWITS_MESSAGE_URL = "https://stocktwits.com/{user}/message/{id}"
STOCKTWITS_SENTIMENT_LABELS = {"Bullish": "看多", "Bearish": "看空"}
# 带情绪标签的消息至少这么多条才输出一条「散户情绪」汇总，避免样本太少误导
STOCKTWITS_MIN_TAGGED = 10


def _parse_utc(value: object) -> datetime | None:
    """epoch 秒 → UTC datetime（Hacker News Algolia 的 created_at_i 是秒级时间戳）。"""
    try:
        return datetime.fromtimestamp(float(value), tz=timezone.utc)
    except (TypeError, ValueError, OSError):
        return None


def _st_time(value: object) -> datetime | None:
    if not value:
        return None
    try:
        return datetime.fromisoformat(str(value).replace("Z", "+00:00")).astimezone(timezone.utc)
    except ValueError:
        return None


def _st_message(m: object) -> tuple[str, str, int, str | None, str, datetime | None, object] | None:
    """从一条 StockTwits 消息里取出 (id, body, likes, sentiment, username, created, raw_id)。"""
    if not isinstance(m, dict):
        return None
    body = _clean_text(m.get("body"))
    if len(body) < 5:
        return None
    likes = 0
    likes_obj = m.get("likes")
    if isinstance(likes_obj, dict):
        try:
            likes = int(likes_obj.get("total") or 0)
        except (TypeError, ValueError):
            likes = 0
    entities = m.get("entities") if isinstance(m.get("entities"), dict) else {}
    sentiment_obj = entities.get("sentiment") if isinstance(entities.get("sentiment"), dict) else {}
    sentiment = sentiment_obj.get("basic")
    user = ""
    if isinstance(m.get("user"), dict):
        user = str(m["user"].get("username") or "")
    return (str(m.get("id") or ""), body, likes, sentiment if isinstance(sentiment, str) else None, user, _st_time(m.get("created_at")), m.get("id"))


def parse_stocktwits_messages(payload: object, *, symbol: str = "", now: datetime | None = None) -> list[NewsItem]:
    """解析 StockTwits symbol 流（纯函数）：正文当标题，情绪标签 + 点赞数 + 作者进摘要。"""
    if not isinstance(payload, dict):
        return []
    now = now or datetime.now(timezone.utc)
    cutoff = now - timedelta(days=MAX_POST_AGE_DAYS)
    sym = (symbol or "").strip().upper()
    page_url = STOCKTWITS_SYMBOL_PAGE.format(symbol=sym or "_")
    out: list[NewsItem] = []
    for raw in payload.get("messages") or []:
        parsed = _st_message(raw)
        if parsed is None:
            continue
        mid, body, likes, sentiment, user, created, raw_id = parsed
        if created is not None and created < cutoff:
            continue
        title = body if len(body) <= 120 else body[:120].rstrip() + "…"
        bits: list[str] = []
        label = STOCKTWITS_SENTIMENT_LABELS.get(sentiment) if sentiment else None
        if label:
            bits.append(label)
        if likes:
            bits.append(f"👍 {likes}")
        if user:
            bits.append(f"@{user}")
        url = STOCKTWITS_MESSAGE_URL.format(user=user, id=raw_id) if user and raw_id else page_url
        out.append(
            NewsItem(
                id=f"stocktwits:{mid or url}",
                title=title,
                summary=" · ".join(bits) or None,
                source="StockTwits",
                url=url,
                published_at=created,
                kind="community",
            )
        )
    return out


def summarize_stocktwits_sentiment(payload: object, *, symbol: str = "") -> NewsItem | None:
    """把一批消息的 Bullish / Bearish 标签汇总成一条「散户情绪」条目（纯函数，样本不足返回 None）。"""
    if not isinstance(payload, dict):
        return None
    bull = bear = 0
    latest: datetime | None = None
    for raw in payload.get("messages") or []:
        parsed = _st_message(raw)
        if parsed is None:
            continue
        _, _, _, sentiment, _, created, _ = parsed
        if sentiment == "Bullish":
            bull += 1
        elif sentiment == "Bearish":
            bear += 1
        if latest is None and created is not None:
            latest = created
    tagged = bull + bear
    if tagged < STOCKTWITS_MIN_TAGGED:
        return None
    sym = (symbol or "").strip().upper()
    pct = round(bull * 100 / tagged)
    ratio = bull / max(bear, 1)
    return NewsItem(
        id=f"stocktwits:sentiment:{sym}",
        title=f"散户情绪：看多 {bull} · 看空 {bear}（{pct}% 看多）",
        summary=f"StockTwits 近 {tagged} 条带情绪标签的消息 · 多空比 {ratio:.1f} : 1",
        source="StockTwits 情绪",
        url=STOCKTWITS_SYMBOL_PAGE.format(symbol=sym or "_"),
        published_at=latest,
        kind="community",
    )


class StockTwitsCommunityProvider:
    """StockTwits 个股讨论（免 key 公开流）：翻 1~2 页消息 + 一条情绪汇总。"""

    name = "stocktwits"
    API_URL = STOCKTWITS_API_URL
    PAGE_SIZE = 30
    PAGES = 2
    REQUEST_TIMEOUT = 10.0
    CACHE_TTL = 900.0

    def __init__(
        self,
        http: httpx.AsyncClient,
        *,
        pages: int = PAGES,
        cache_ttl: float = CACHE_TTL,
    ) -> None:
        self.http = http
        self.pages = max(1, int(pages))
        self.cache_ttl = cache_ttl
        self._cache: dict[str, tuple[float, dict]] = {}
        self._inflight: dict[str, asyncio.Task] = {}

    async def _page(self, symbol: str, max_id: object = None) -> dict:
        params: dict[str, object] = {"limit": self.PAGE_SIZE}
        if max_id:
            params["max"] = max_id
        try:
            r = await asyncio.wait_for(
                self.http.get(
                    self.API_URL.format(symbol=symbol),
                    params=params,
                    headers={**BROWSER_HEADERS, "Accept": "application/json"},
                    timeout=self.REQUEST_TIMEOUT,
                ),
                timeout=self.REQUEST_TIMEOUT + 2.0,
            )
        except (httpx.HTTPError, asyncio.TimeoutError) as exc:
            raise ContentError(REASON_UPSTREAM_ERROR, f"stocktwits({symbol}): {exc}") from exc
        status = int(getattr(r, "status_code", 0) or 0)
        if status >= 400:
            # 403 一般是 Cloudflare 挑战页（HTML），当上游不可用处理
            raise ContentError(REASON_UPSTREAM_ERROR, f"stocktwits({symbol}): http {status}")
        try:
            payload = r.json()
        except ValueError as exc:
            raise ContentError(REASON_UPSTREAM_ERROR, f"stocktwits({symbol}): bad json") from exc
        if not isinstance(payload, dict) or not isinstance(payload.get("messages"), list):
            raise ContentError(REASON_UPSTREAM_ERROR, f"stocktwits({symbol}): bad payload")
        return payload

    async def _load(self, symbol: str) -> dict:
        merged: list[dict] = []
        seen: set[str] = set()
        cursor = None
        for page in range(self.pages):
            try:
                payload = await self._page(symbol, cursor)
            except ContentError:
                if page == 0:
                    raise
                break  # 后续页失败就保留已拿到的第一页
            for m in payload.get("messages") or []:
                if not isinstance(m, dict):
                    continue
                key = str(m.get("id") or "")
                if key in seen:
                    continue
                seen.add(key)
                merged.append(m)
            cur = payload.get("cursor") if isinstance(payload.get("cursor"), dict) else {}
            cursor = cur.get("max")
            if not cursor or not cur.get("more", True):
                break
        data = {"messages": merged}
        self._cache[symbol] = (time.monotonic() + self.cache_ttl, data)
        return data

    async def _stream(self, symbol: str) -> dict:
        hit = self._cache.get(symbol)
        if hit is not None and hit[0] > time.monotonic():
            return hit[1]
        task = self._inflight.get(symbol)
        if task is None:
            task = asyncio.create_task(self._load(symbol))
            self._inflight[symbol] = task
            task.add_done_callback(lambda _t, k=symbol: self._inflight.pop(k, None))
        return await asyncio.shield(task)

    async def fetch_posts(self, symbol: str, market: str) -> list[NewsItem]:
        # StockTwits 覆盖美股为主；A 股代码在美股代码空间里可能撞上别的标的，直接不查
        if market != "US":
            return []
        sym = (symbol or "").strip().upper()
        if not sym:
            return []
        payload = await self._stream(sym)
        items = parse_stocktwits_messages(payload, symbol=sym)
        summary = summarize_stocktwits_sentiment(payload, symbol=sym)
        return ([summary] if summary is not None else []) + items


# --------------------------------------------------------------------------- Bluesky（英文散户讨论）

# Bluesky / AT Protocol：`app.bsky.feed.searchPosts` 免登录、对机房 IP 友好（GCP 香港实测 200）。
# 注意必须走 `api.bsky.app`；`public.api.bsky.app` 对机房 IP 直接 403。
# 搜索是全文匹配（q=NVDA 会带回一堆财报新闻帖），所以本地再按「$代码 / 词边界」过滤。

BLUESKY_SEARCH_URL = "https://api.bsky.app/xrpc/app.bsky.feed.searchPosts"
BLUESKY_POST_URL = "https://bsky.app/profile/{handle}/post/{rkey}"


def symbol_patterns(symbol: str) -> list[re.Pattern[str]]:
    """股票代码匹配规则：`$NVDA` / 裸代码都认；1~3 个字母的短代码（AI、ON、VOO）只认大写或 `$`。

    3 字母代码放宽到「必须大写」是因为 Bluesky 等全站语料里 `VOO`（葡语「航班」）这类
    同形词极多，忽略大小写会灌进大量噪声。
    """
    sym = (symbol or "").strip().upper()
    if not sym:
        return []
    esc = re.escape(sym)
    if len(sym) <= 3:
        return [re.compile(rf"(?:\$|(?<![A-Za-z0-9])){esc}(?![A-Za-z0-9])")]
    return [re.compile(rf"(?<![A-Za-z0-9])\$?{esc}(?![A-Za-z0-9])", re.IGNORECASE)]


def _bsky_time(value: object) -> datetime | None:
    if not value:
        return None
    try:
        return datetime.fromisoformat(str(value).replace("Z", "+00:00")).astimezone(timezone.utc)
    except ValueError:
        return None


def parse_bluesky_posts(payload: object, *, symbol: str = "", now: datetime | None = None) -> list[NewsItem]:
    """解析 Bluesky searchPosts 结果（纯函数）：帖文当标题，赞/评论/作者进摘要，按代码再过滤一遍。"""
    if not isinstance(payload, dict):
        return []
    now = now or datetime.now(timezone.utc)
    cutoff = now - timedelta(days=MAX_POST_AGE_DAYS)
    patterns = symbol_patterns(symbol)
    out: list[NewsItem] = []
    for post in payload.get("posts") or []:
        if not isinstance(post, dict):
            continue
        record = post.get("record") if isinstance(post.get("record"), dict) else {}
        body = _clean_text(record.get("text"))
        if len(body) < 8:
            continue
        if patterns and not any(pat.search(body) for pat in patterns):
            continue
        created = _bsky_time(record.get("createdAt"))
        if created is not None and created < cutoff:
            continue
        author = post.get("author") if isinstance(post.get("author"), dict) else {}
        handle = str(author.get("handle") or "")
        uri = str(post.get("uri") or "")
        rkey = uri.rsplit("/", 1)[-1] if uri else ""
        url = BLUESKY_POST_URL.format(handle=handle, rkey=rkey) if handle and rkey else None
        try:
            likes = int(post.get("likeCount") or 0)
            replies = int(post.get("replyCount") or 0)
        except (TypeError, ValueError):
            likes, replies = 0, 0
        title = body if len(body) <= 120 else body[:120].rstrip() + "…"
        bits = [f"💬 {replies}", f"👍 {likes}"]
        if handle:
            bits.append(f"@{handle}")
        out.append(
            NewsItem(
                id=f"bluesky:{rkey or uri or title[:16]}",
                title=title,
                summary=" · ".join(bits),
                source="Bluesky",
                url=url,
                published_at=created,
                kind="community",
            )
        )
    return out


class BlueskyCommunityProvider:
    """Bluesky 全文搜索（免登录）：每只标的取最新 50 条，本地按代码过滤，900s 缓存。"""

    name = "bluesky"
    SEARCH_URL = BLUESKY_SEARCH_URL
    LIMIT = 50
    REQUEST_TIMEOUT = 10.0
    CACHE_TTL = 900.0

    def __init__(self, http: httpx.AsyncClient, *, limit: int = LIMIT, cache_ttl: float = CACHE_TTL) -> None:
        self.http = http
        self.limit = max(1, min(100, int(limit)))
        self.cache_ttl = cache_ttl
        self._cache: dict[str, tuple[float, list[NewsItem]]] = {}
        self._inflight: dict[str, asyncio.Task] = {}

    async def _fetch(self, symbol: str) -> list[NewsItem]:
        params = {"q": symbol, "limit": self.limit, "sort": "latest"}
        try:
            r = await asyncio.wait_for(
                self.http.get(
                    self.SEARCH_URL,
                    params=params,
                    headers={**BROWSER_HEADERS, "Accept": "application/json"},
                    timeout=self.REQUEST_TIMEOUT,
                ),
                timeout=self.REQUEST_TIMEOUT + 2.0,
            )
        except (httpx.HTTPError, asyncio.TimeoutError) as exc:
            raise ContentError(REASON_UPSTREAM_ERROR, f"bluesky({symbol}): {exc}") from exc
        status = int(getattr(r, "status_code", 0) or 0)
        if status >= 400:
            raise ContentError(REASON_UPSTREAM_ERROR, f"bluesky({symbol}): http {status}")
        try:
            payload = r.json()
        except ValueError as exc:
            raise ContentError(REASON_UPSTREAM_ERROR, f"bluesky({symbol}): bad json") from exc
        if not isinstance(payload, dict) or not isinstance(payload.get("posts"), list):
            raise ContentError(REASON_UPSTREAM_ERROR, f"bluesky({symbol}): bad payload")
        items = parse_bluesky_posts(payload, symbol=symbol)
        items.sort(key=lambda i: i.published_at or datetime.min.replace(tzinfo=timezone.utc), reverse=True)
        self._cache[symbol] = (time.monotonic() + self.cache_ttl, items)
        return items

    async def _posts(self, symbol: str) -> list[NewsItem]:
        hit = self._cache.get(symbol)
        if hit is not None and hit[0] > time.monotonic():
            return hit[1]
        task = self._inflight.get(symbol)
        if task is None:
            task = asyncio.create_task(self._fetch(symbol))
            self._inflight[symbol] = task
            task.add_done_callback(lambda _t, k=symbol: self._inflight.pop(k, None))
        return await asyncio.shield(task)

    async def fetch_posts(self, symbol: str, market: str) -> list[NewsItem]:
        # 只做美股：A 股讨论由东方财富股吧覆盖，Bluesky 上搜 600519 也没有意义
        if market != "US":
            return []
        sym = (symbol or "").strip().upper()
        if not sym:
            return []
        return list(await self._posts(sym))


# --------------------------------------------------------------------------- 雪球（美股讨论）

# 雪球「个股讨论」时间流（免 key）：`/query/v1/symbol/search/status?symbol=NVDA&count&sort=time&page`
# 只需先从 `https://xueqiu.com/` 拿一个匿名 cookie（xq_a_token），之后直接翻页即可。
# 选它的原因（2026-12-24 实测）：中国大陆 IP 可直连、返回中文、按时间倒序、NVDA 单只 20 条覆盖约 45 分钟，
# 美股代码直接用 ticker（NVDA / VOO / SPMO 均可），正好补上 StockTwits 被 Cloudflare 拦截时的散户讨论缺口。

XUEQIU_HOME_URL = "https://xueqiu.com/"
XUEQIU_TIMELINE_URL = "https://xueqiu.com/query/v1/symbol/search/status"
XUEQIU_SYMBOL_PAGE = "https://xueqiu.com/S/{symbol}"
XUEQIU_POST_URL = "https://xueqiu.com{target}"


def _xq_time(value: object) -> datetime | None:
    """雪球 created_at 是毫秒时间戳。"""
    try:
        return datetime.fromtimestamp(float(value) / 1000.0, tz=timezone.utc)
    except (TypeError, ValueError, OSError):
        return None


def parse_xueqiu_posts(payload: object, *, symbol: str = "", now: datetime | None = None) -> list[NewsItem]:
    """解析雪球个股讨论列表（纯函数）：正文当标题，赞/评论/作者进摘要。"""
    if not isinstance(payload, dict):
        return []
    now = now or datetime.now(timezone.utc)
    cutoff = now - timedelta(days=MAX_POST_AGE_DAYS)
    sym = (symbol or "").strip().upper()
    page_url = XUEQIU_SYMBOL_PAGE.format(symbol=sym or "_")
    out: list[NewsItem] = []
    for raw in payload.get("list") or []:
        if not isinstance(raw, dict):
            continue
        if raw.get("blocked") or raw.get("is_refused"):
            continue
        body = _clean_text(raw.get("text") or raw.get("description"))
        if len(body) < 5:
            continue
        created = _xq_time(raw.get("created_at"))
        if created is not None and created < cutoff:
            continue
        user = raw.get("user") if isinstance(raw.get("user"), dict) else {}
        screen_name = str(user.get("screen_name") or "")
        try:
            likes = int(raw.get("like_count") or 0)
            replies = int(raw.get("reply_count") or 0)
        except (TypeError, ValueError):
            likes, replies = 0, 0
        title = body if len(body) <= 120 else body[:120].rstrip() + "…"
        bits = [f"💬 {replies}", f"👍 {likes}"]
        if screen_name:
            bits.append(f"@{screen_name}")
        target = str(raw.get("target") or "")
        pid = str(raw.get("id") or "")
        url = XUEQIU_POST_URL.format(target=target) if target.startswith("/") else page_url
        out.append(
            NewsItem(
                id=f"xueqiu:{pid or target or title[:16]}",
                title=title,
                summary=" · ".join(bits),
                source="雪球",
                url=url,
                published_at=created,
                kind="community",
            )
        )
    return out


class XueqiuCommunityProvider:
    """雪球美股讨论（免 key，需匿名 cookie）：按时间倒序翻 1~2 页。"""

    name = "xueqiu"
    HOME_URL = XUEQIU_HOME_URL
    API_URL = XUEQIU_TIMELINE_URL
    PAGE_SIZE = 20
    PAGES = 1  # 匿名 token 只放第一页（page=2 实测返回空 list），够撑起「社区」首屏
    REQUEST_TIMEOUT = 10.0
    CACHE_TTL = 900.0
    COOKIE_TTL = 6 * 3600.0
    # 拿不到匿名 token（被 WAF 拦 / IP 黑名单）后的冷却期：期内直接判上游故障，不再逐标的打首页
    COOKIE_FAIL_COOLDOWN = 600.0

    def __init__(self, http: httpx.AsyncClient, *, pages: int = PAGES, cache_ttl: float = CACHE_TTL) -> None:
        self.http = http
        self.pages = max(1, int(pages))
        self.cache_ttl = cache_ttl
        self._jar: dict[str, str] = {}
        self._cookie_expiry = 0.0
        self._fail_until = 0.0
        self._lock = asyncio.Lock()
        self._cache: dict[str, tuple[float, list[NewsItem]]] = {}
        self._inflight: dict[str, asyncio.Task] = {}

    async def _cookies(self) -> dict[str, str]:
        if self._jar and time.monotonic() < self._cookie_expiry:
            return self._jar
        if time.monotonic() < self._fail_until:
            raise ContentError(REASON_UPSTREAM_ERROR, "xueqiu: token unavailable (cooling down)")
        async with self._lock:
            if self._jar and time.monotonic() < self._cookie_expiry:
                return self._jar
            try:
                return await self._fetch_token()
            except ContentError:
                self._fail_until = time.monotonic() + self.COOKIE_FAIL_COOLDOWN
                raise

    async def _fetch_token(self) -> dict[str, str]:
        try:
            r = await asyncio.wait_for(
                self.http.get(self.HOME_URL, headers=BROWSER_HEADERS, timeout=self.REQUEST_TIMEOUT),
                timeout=self.REQUEST_TIMEOUT + 2.0,
            )
        except (httpx.HTTPError, asyncio.TimeoutError) as exc:
            raise ContentError(REASON_UPSTREAM_ERROR, f"xueqiu(home): {exc}") from exc
        if int(getattr(r, "status_code", 0) or 0) >= 400:
            raise ContentError(REASON_UPSTREAM_ERROR, f"xueqiu(home): http {r.status_code}")
        jar: dict[str, str] = {}
        try:
            jar = {str(k): str(v) for k, v in dict(getattr(r, "cookies", None) or {}).items()}
        except (TypeError, ValueError):
            jar = {}
        if not (jar.get("xq_a_token") or jar.get("xqat")):
            raise ContentError(REASON_UPSTREAM_ERROR, "xueqiu: no anonymous token")
        self._jar = jar
        self._cookie_expiry = time.monotonic() + self.COOKIE_TTL
        return jar

    def _drop_cookies(self) -> None:
        self._jar = {}
        self._cookie_expiry = 0.0

    async def _page(self, symbol: str, page: int) -> dict:
        cookies = await self._cookies()
        params = {"symbol": symbol, "count": self.PAGE_SIZE, "source": "all", "sort": "time", "page": page}
        headers = {**BROWSER_HEADERS, "Accept": "application/json", "Referer": XUEQIU_SYMBOL_PAGE.format(symbol=symbol)}
        try:
            r = await asyncio.wait_for(
                self.http.get(self.API_URL, params=params, headers=headers, cookies=cookies, timeout=self.REQUEST_TIMEOUT),
                timeout=self.REQUEST_TIMEOUT + 2.0,
            )
        except (httpx.HTTPError, asyncio.TimeoutError) as exc:
            raise ContentError(REASON_UPSTREAM_ERROR, f"xueqiu({symbol}): {exc}") from exc
        status = int(getattr(r, "status_code", 0) or 0)
        if status in (401, 403):
            self._drop_cookies()  # cookie 失效：下次重新取 token
            raise ContentError(REASON_UPSTREAM_ERROR, f"xueqiu({symbol}): http {status}")
        if status >= 400:
            raise ContentError(REASON_UPSTREAM_ERROR, f"xueqiu({symbol}): http {status}")
        try:
            payload = r.json()
        except ValueError as exc:
            raise ContentError(REASON_UPSTREAM_ERROR, f"xueqiu({symbol}): bad json") from exc
        if not isinstance(payload, dict) or not isinstance(payload.get("list"), list):
            raise ContentError(REASON_UPSTREAM_ERROR, f"xueqiu({symbol}): bad payload")
        return payload

    async def _load(self, symbol: str) -> list[NewsItem]:
        merged: list[NewsItem] = []
        seen: set[str] = set()
        for page in range(1, self.pages + 1):
            try:
                payload = await self._page(symbol, page)
            except ContentError:
                if page == 1:
                    raise
                break  # 第 2 页失败保留第 1 页
            for item in parse_xueqiu_posts(payload, symbol=symbol):
                if item.id in seen:
                    continue
                seen.add(item.id)
                merged.append(item)
        merged.sort(key=lambda i: i.published_at or datetime.min.replace(tzinfo=timezone.utc), reverse=True)
        self._cache[symbol] = (time.monotonic() + self.cache_ttl, merged)
        return merged

    async def _posts(self, symbol: str) -> list[NewsItem]:
        hit = self._cache.get(symbol)
        if hit is not None and hit[0] > time.monotonic():
            return hit[1]
        task = self._inflight.get(symbol)
        if task is None:
            task = asyncio.create_task(self._load(symbol))
            self._inflight[symbol] = task
            task.add_done_callback(lambda _t, k=symbol: self._inflight.pop(k, None))
        return await asyncio.shield(task)

    async def fetch_posts(self, symbol: str, market: str) -> list[NewsItem]:
        # 只做美股：A 股讨论走东方财富股吧，避免把 600519 当雪球代码查
        if market != "US":
            return []
        sym = (symbol or "").strip().upper()
        if not sym:
            return []
        return list(await self._posts(sym))


# --------------------------------------------------------------------------- Hacker News

# 常见美股代码 → 公司/产品名（HN 帖子标题通常写公司名而不是代码）
HN_ALIASES = {
    "NVDA": "Nvidia",
    "AAPL": "Apple",
    "MSFT": "Microsoft",
    "TSLA": "Tesla",
    "GOOGL": "Google",
    "GOOG": "Google",
    "AMZN": "Amazon",
    "META": "Meta",
    "AMD": "AMD",
    "INTC": "Intel",
    "AVGO": "Broadcom",
    "TSM": "TSMC",
    "NFLX": "Netflix",
    "PLTR": "Palantir",
    "COIN": "Coinbase",
    "MSTR": "MicroStrategy",
    "BABA": "Alibaba",
    "ORCL": "Oracle",
    "CRM": "Salesforce",
    "UBER": "Uber",
    "SHOP": "Shopify",
    "PYPL": "PayPal",
    "DIS": "Disney",
    "KO": "Coca-Cola",
    "BRK.B": "Berkshire Hathaway",
    "QQQ": "Nasdaq",
    "SPY": "S&P 500",
    "VOO": "S&P 500",
    "VTI": "S&P 500",
}

MIN_HN_POINTS = 5


def _hn_title_matches(title: str, symbol: str) -> bool:
    """只保留标题里真的出现公司别名或股票代码的帖子，避免 Algolia 模糊匹配带进无关热帖。"""
    sym = (symbol or "").strip().upper()
    if not sym:
        return True
    low = title.lower()
    for kw in (HN_ALIASES.get(sym), sym):
        if not kw:
            continue
        if re.search(r"(?<![a-z0-9])" + re.escape(kw.lower()) + r"(?![a-z0-9])", low):
            return True
    return False


def parse_hn_hits(payload: object, *, symbol: str = "") -> list[NewsItem]:
    """解析 Hacker News Algolia 搜索结果（纯函数）。"""
    if not isinstance(payload, dict):
        return []
    out: list[NewsItem] = []
    for h in payload.get("hits") or []:
        if not isinstance(h, dict):
            continue
        title = _clean_text(h.get("title"))
        if not title or not _hn_title_matches(title, symbol):
            continue
        try:
            points = int(h.get("points") or 0)
            comments = int(h.get("num_comments") or 0)
        except (TypeError, ValueError):
            points, comments = 0, 0
        if points < MIN_HN_POINTS:
            continue
        created = _parse_utc(h.get("created_at_i"))
        object_id = h.get("objectID") or h.get("story_id")
        url = (h.get("url") or "").strip() or (f"https://news.ycombinator.com/item?id={object_id}" if object_id else "")
        if not url:
            continue
        out.append(
            NewsItem(
                id=f"hn:{object_id or url}",
                title=title,
                summary=f"▲ {points} · 💬 {comments}",
                source="Hacker News",
                url=url,
                published_at=created,
                kind="community",
            )
        )
    return out


class HackerNewsCommunityProvider:
    """Hacker News 热门讨论（Algolia 官方搜索 API，免 key）；只做美股，A 股代码搜不到有效内容。"""

    name = "hackernews"
    API_URL = "https://hn.algolia.com/api/v1/search"
    REQUEST_TIMEOUT = 10.0
    HITS_PER_PAGE = 50

    def __init__(self, http: httpx.AsyncClient) -> None:
        self.http = http

    async def fetch_posts(self, symbol: str, market: str) -> list[NewsItem]:
        if market != "US":
            return []
        sym = (symbol or "").strip().upper()
        if not sym:
            return []
        query = HN_ALIASES.get(sym)
        if not query:
            return []
        cutoff = int(time.time()) - MAX_POST_AGE_DAYS * 86400
        params = {
            "query": query,
            "tags": "story",
            "hitsPerPage": self.HITS_PER_PAGE,
            "numericFilters": f"created_at_i>{cutoff}",
        }
        try:
            r = await self.http.get(
                self.API_URL,
                params=params,
                headers={**BROWSER_HEADERS, "Accept": "application/json"},
                timeout=self.REQUEST_TIMEOUT,
            )
        except httpx.HTTPError as exc:
            raise ContentError(REASON_UPSTREAM_ERROR, f"hackernews: {exc}") from exc
        if r.status_code >= 400:
            raise ContentError(REASON_UPSTREAM_ERROR, f"hackernews: http {r.status_code}")
        try:
            payload = r.json()
        except ValueError as exc:
            raise ContentError(REASON_UPSTREAM_ERROR, "hackernews: bad json") from exc
        return parse_hn_hits(payload, symbol=sym)