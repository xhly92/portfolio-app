"""社区讨论多源聚合：Reddit（Arctic Shift 归档接口）、Hacker News（Algolia）、东方财富股吧。

背景与取舍（2026-12-22，优先覆盖美股）：
- 服务器（GCP）直连 `reddit.com` / `old.reddit.com` / Redlib 镜像均返回 403/429；PullPush 归档接口
  实测超时严重（VOO 查询 15s 无响应），因此 Reddit 改用 **Arctic Shift** 公开归档 API：拉取各子版
  最新 100 帖（列表查询免 key、约 0.6s），再在本地按标题/正文里的股票代码过滤（VOO、SPMO 等）。
  子版列表按 TTL 进程内缓存，多个持仓复用同一批列表，避免重复请求。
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
    """东方财富股吧（A 股 + 美股都有个股吧，页面结构相同）；抓前 2 页普通用户帖保证数量。"""

    name = "guba"
    LIST_URL = "https://guba.eastmoney.com/list,{code}{suffix}.html"
    PAGES = 2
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


# --------------------------------------------------------------------------- Reddit


def _parse_utc(ts: object) -> datetime | None:
    if ts is None:
        return None
    try:
        return datetime.fromtimestamp(float(ts), tz=timezone.utc)
    except (TypeError, ValueError, OSError):
        return None


def _reddit_permalink(permalink: str | None, subreddit: str | None, post_id: object) -> str | None:
    if permalink:
        p = permalink if permalink.startswith("/") else "/" + permalink
        return "https://www.reddit.com" + p
    if post_id:
        sub = subreddit or "all"
        return f"https://www.reddit.com/r/{sub}/comments/{post_id}"
    return None


def _reddit_symbol_pattern(symbol: str) -> re.Pattern[str]:
    return re.compile(r"(?<![A-Za-z0-9])" + re.escape(symbol) + r"(?![A-Za-z0-9])", re.IGNORECASE)


def parse_arctic_posts(payload: object, *, symbol: str = "", now: datetime | None = None) -> list[NewsItem]:
    """解析 Reddit 归档列表（Arctic Shift / PullPush 的帖子字段同构，纯函数）。

    Arctic Shift 列表接口只按子版取最新帖，因此这里在本地按股票代码过滤：标题或正文里
    按词边界出现代码（如 VOO、SPMO、NVDA）才保留，避免把无关帖子带进社区流。
    """
    if not isinstance(payload, dict):
        return []
    now = now or datetime.now(timezone.utc)
    cutoff = now - timedelta(days=MAX_POST_AGE_DAYS)
    sym = (symbol or "").strip().upper()
    pat = _reddit_symbol_pattern(sym) if sym else None
    out: list[NewsItem] = []
    for x in payload.get("data") or []:
        if not isinstance(x, dict):
            continue
        if x.get("over_18") or x.get("stickied") or x.get("removed_by_category"):
            continue
        title = _clean_text(x.get("title"))
        if not title or title.lower() in {"[removed]", "[deleted]"}:
            continue
        body = _clean_text(x.get("selftext"))
        if body.lower() in {"[removed]", "[deleted]"}:
            body = ""
        if pat is not None and not (pat.search(title) or pat.search(body)):
            continue
        created = _parse_utc(x.get("created_utc"))
        if created is not None and created < cutoff:
            continue
        subreddit = str(x.get("subreddit") or "").strip()
        url = _reddit_permalink(x.get("permalink"), subreddit, x.get("id"))
        if not url:
            continue
        excerpt = body
        if len(excerpt) > 100:
            excerpt = excerpt[:100].rstrip() + "…"
        try:
            score = int(x.get("score") or 0)
            comments = int(x.get("num_comments") or 0)
        except (TypeError, ValueError):
            score, comments = 0, 0
        engage = f"👍 {score} · 💬 {comments}"
        summary = f"{excerpt} · {engage}" if excerpt else engage
        out.append(
            NewsItem(
                id=f"reddit:{x.get('id') or url}",
                title=title,
                summary=summary,
                source=f"Reddit · r/{subreddit}" if subreddit else "Reddit",
                url=url,
                published_at=created,
                kind="community",
            )
        )
    return out


def parse_pullpush_posts(payload: object, *, symbol: str = "", now: datetime | None = None) -> list[NewsItem]:
    """兼容旧调用：PullPush 返回结构与 Arctic Shift 相同（不强制按标题/正文过滤代码）。"""
    return parse_arctic_posts(payload, symbol=symbol, now=now)


class RedditCommunityProvider:
    """Reddit 讨论帖：直连 reddit.com/Redlib 均 403/429，改用 Arctic Shift 归档 API 拉子版最新帖后本地过滤。"""

    name = "reddit"
    API_URL = "https://arctic-shift.photon-reddit.com/api/posts/search"
    SUBREDDITS = (
        "stocks",
        "investing",
        "ETFs",
        "Bogleheads",
        "dividends",
        "ValueInvesting",
        "StockMarket",
    )
    PAGE_LIMIT = 100
    REQUEST_TIMEOUT = 10.0
    LISTING_TTL = 600.0

    def __init__(
        self,
        http: httpx.AsyncClient,
        *,
        subreddits: tuple[str, ...] | None = None,
        listing_ttl: float = LISTING_TTL,
    ) -> None:
        self.http = http
        self.subreddits = subreddits or self.SUBREDDITS
        self.listing_ttl = listing_ttl
        # subreddit -> (过期 monotonic 时间, 帖子原始列表)；同一批持仓共用，避免重复拉列表
        self._listing_cache: dict[str, tuple[float, list[dict]]] = {}

    async def _get_listing(self, subreddit: str) -> list[dict]:
        now = time.monotonic()
        cached = self._listing_cache.get(subreddit)
        if cached is not None and cached[0] > now:
            return cached[1]
        try:
            r = await asyncio.wait_for(
                self.http.get(
                    self.API_URL,
                    # Arctic Shift 列表查询实测只有 subreddit+limit+sort=desc 稳定（加其他过滤易 500）
                    params={"subreddit": subreddit, "limit": self.PAGE_LIMIT, "sort": "desc"},
                    headers={**BROWSER_HEADERS, "Accept": "application/json"},
                    timeout=self.REQUEST_TIMEOUT,
                ),
                timeout=self.REQUEST_TIMEOUT + 2.0,
            )
        except (httpx.HTTPError, asyncio.TimeoutError) as exc:
            raise ContentError(REASON_UPSTREAM_ERROR, f"reddit({subreddit}): {exc}") from exc
        if r.status_code >= 400:
            raise ContentError(REASON_UPSTREAM_ERROR, f"reddit({subreddit}): http {r.status_code}")
        try:
            payload = r.json()
        except ValueError as exc:
            raise ContentError(REASON_UPSTREAM_ERROR, f"reddit({subreddit}): bad json") from exc
        data = payload.get("data") if isinstance(payload, dict) else None
        if not isinstance(data, list):
            raise ContentError(REASON_UPSTREAM_ERROR, f"reddit({subreddit}): bad payload")
        self._listing_cache[subreddit] = (time.monotonic() + self.listing_ttl, data)
        return data

    async def _fetch_sub(self, symbol: str, subreddit: str) -> list[NewsItem]:
        data = await self._get_listing(subreddit)
        return parse_arctic_posts({"data": data}, symbol=symbol)

    async def fetch_posts(self, symbol: str, market: str) -> list[NewsItem]:
        # Reddit 主要覆盖美股；A 股代码在 r/stocks 等板块几乎没有有效讨论
        if market != "US":
            return []
        sym = (symbol or "").strip().upper()
        if not sym:
            return []
        results = await asyncio.gather(
            *(self._fetch_sub(sym, sub) for sub in self.subreddits),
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