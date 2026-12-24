"""Google News RSS —— 实时财经新闻（免 key、纯 XML，GCP 机房 IP 实测 200）。

`https://news.google.com/rss/search?q="{symbol}" stock when:7d&hl=en-US&gl=US&ceid=US:en`
- 返回 `<item>`：`title`（形如「Headline - Reuters」）、`link`（Google 跳转链）、`pubDate`、`source`、`guid`。
- 只做解析 + 过滤，去重 / 截断 / 中文化统一由 `ContentService` 处理。
"""
from __future__ import annotations

import hashlib
import html
import re
import time
import xml.etree.ElementTree as ET
from datetime import datetime, timedelta, timezone
from email.utils import parsedate_to_datetime

import httpx

from .base import REASON_UPSTREAM_ERROR, ContentError, NewsItem

RSS_URL = "https://news.google.com/rss/search"
HEADERS = {
    "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36",
    "Accept": "application/rss+xml,application/xml;q=0.9,*/*;q=0.8",
}
# 「Headline - Reuters」里的媒体名后缀
_TITLE_SOURCE_RE = re.compile(r"\s+-\s+([^-]{2,40})$")
# Google News 聚合里的自动生成页噪声：期权合约页、Yahoo「Stock Price, News, Quote & History」
_NOISE_TITLE_RE = re.compile(
    r"(?i)(stock price,?\s*news,?\s*quote|options?\s+chain|\b\d{3}\.\d{3}\s+(?:call|put)\b|"
    r"premarket movers:? here are the stocks)"
)


def _clean(text: str | None) -> str:
    raw = html.unescape(text or "")
    raw = re.sub(r"<[^>]+>", "", raw)
    return re.sub(r"\s+", " ", raw).strip()


def parse_google_news_rss(xml_text: str, *, symbol: str = "", now: datetime | None = None, max_age_days: int = 14) -> list[NewsItem]:
    """解析 Google News RSS（纯函数，便于单测）。"""
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError as exc:
        raise ContentError(REASON_UPSTREAM_ERROR, "google news: bad xml") from exc
    now = now or datetime.now(timezone.utc)
    cutoff = now - timedelta(days=max_age_days)
    out: list[NewsItem] = []
    for item in root.iter("item"):
        title = _clean(item.findtext("title"))
        if not title or _NOISE_TITLE_RE.search(title):
            continue
        link = (item.findtext("link") or "").strip()
        guid = (item.findtext("guid") or "").strip()
        source = _clean(item.findtext("source")) or None
        if source is None:
            m = _TITLE_SOURCE_RE.search(title)
            if m:
                source = m.group(1).strip()
                title = title[: m.start()].strip() or title
        elif title.endswith(f" - {source}"):
            # Google News 的标题普遍带「 - 媒体名」后缀，和 <source> 重复，去掉
            trimmed = title[: -len(f" - {source}")].strip()
            title = trimmed or title
        published = None
        raw_date = item.findtext("pubDate")
        if raw_date:
            try:
                published = parsedate_to_datetime(raw_date)
                if published.tzinfo is None:
                    published = published.replace(tzinfo=timezone.utc)
                published = published.astimezone(timezone.utc)
            except (TypeError, ValueError):
                published = None
        if published is not None and published < cutoff:
            continue
        key = guid or link or title
        out.append(
            NewsItem(
                id="gnews:" + hashlib.md5(key.encode("utf-8")).hexdigest()[:12],
                title=title,
                summary=None,
                source=source or "Google News",
                url=link or None,
                published_at=published,
                kind="news",
            )
        )
    return out


class GoogleNewsProvider:
    """Google News RSS 个股新闻（免 key）；`content_max_news_per_symbol` 由 ContentService 统一截断。"""

    name = "googlenews"
    SEARCH_URL = RSS_URL
    REQUEST_TIMEOUT = 12.0
    CACHE_TTL = 600.0

    def __init__(self, http: httpx.AsyncClient, *, cache_ttl: float = CACHE_TTL) -> None:
        self.http = http
        self.cache_ttl = cache_ttl
        self._cache: dict[str, tuple[float, list[NewsItem]]] = {}

    def _query(self, symbol: str) -> str:
        sym = (symbol or "").strip().upper()
        # 用引号锁定代码/公司名，配 when:7d 拿最近一周的实时新闻
        return f'"{sym}" stock when:7d' if sym else "stock"

    async def fetch_news(self, symbol: str) -> list[NewsItem]:
        sym = (symbol or "").strip().upper()
        if not sym:
            return []
        hit = self._cache.get(sym)
        if hit is not None and hit[0] > time.monotonic():
            return list(hit[1])
        params = {"q": self._query(sym), "hl": "en-US", "gl": "US", "ceid": "US:en"}
        try:
            r = await self.http.get(self.SEARCH_URL, params=params, headers=HEADERS, timeout=self.REQUEST_TIMEOUT)
        except httpx.HTTPError as exc:
            raise ContentError(REASON_UPSTREAM_ERROR, f"google news({sym}): {exc}") from exc
        if r.status_code >= 400:
            raise ContentError(REASON_UPSTREAM_ERROR, f"google news({sym}): http {r.status_code}")
        items = parse_google_news_rss(r.text, symbol=sym)
        items.sort(key=lambda i: i.published_at or datetime.min.replace(tzinfo=timezone.utc), reverse=True)
        self._cache[sym] = (time.monotonic() + self.cache_ttl, items)
        return list(items)