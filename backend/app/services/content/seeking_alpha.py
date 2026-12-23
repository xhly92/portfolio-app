"""Seeking Alpha：免费快讯 RSS + 付费墙过滤规则。

背景：Seeking Alpha 的深度分析文章（URL 形如 `https://seekingalpha.com/article/...`）相当一部分
需要 Pro 订阅才能读；其 RSS 不提供付费标记，文章页/API 对服务器访问又经常返回 403，无法逐篇可靠判定。
因此策略是「只展示确定免费的」：
- 只接入 `market_currents.xml`（Breaking News，`/news/...`，全部免费）；
- 全站统一过滤：凡是 seekingalpha.com 且路径不是 `/news/` 的链接（`/article/...` 等）一律剔除，
  无论它来自 Finnhub、Yahoo RSS 还是别的源。

RSS 条目带 `<category domain="https://seekingalpha.com/symbol/XXX">` 标签，可按标的过滤。
"""
from __future__ import annotations

import asyncio
import time
import xml.etree.ElementTree as ET
from datetime import datetime, timezone
from email.utils import parsedate_to_datetime
from urllib.parse import urlparse

import httpx

from .base import REASON_UPSTREAM_ERROR, ContentError, NewsItem

FEED_URL = "https://seekingalpha.com/market_currents.xml"
HEADERS = {
    "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36",
    "Accept": "application/rss+xml, application/xml, text/xml, */*",
}
FEED_TTL_SECONDS = 180  # 原始 RSS 进程内缓存：多个标的同时刷新时只拉一次


def _norm_symbol(symbol: str | None) -> str:
    return (symbol or "").strip().upper().replace(".", "-")


def is_paywalled_url(url: str | None) -> bool:
    """Seeking Alpha 非 `/news/` 路径的链接视作可能有付费墙（含 /article/ 分析文章）。"""
    if not url:
        return False
    try:
        parsed = urlparse(url.strip())
    except ValueError:
        return False
    host = (parsed.hostname or "").lower()
    if host != "seekingalpha.com" and not host.endswith(".seekingalpha.com"):
        return False
    return not parsed.path.lower().startswith("/news/")


def _parse_pubdate(value: str | None) -> datetime | None:
    if not value:
        return None
    try:
        dt = parsedate_to_datetime(value.strip())
    except (TypeError, ValueError):
        return None
    if dt is None:
        return None
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=timezone.utc)
    return dt.astimezone(timezone.utc)


def parse_market_currents(xml_text: str) -> list[tuple[NewsItem, set[str]]]:
    """解析 Breaking News RSS → [(NewsItem, {symbol...})]，按原始时间顺序返回。"""
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError as exc:
        raise ContentError(REASON_UPSTREAM_ERROR, "seekingalpha feed: bad xml") from exc
    out: list[tuple[NewsItem, set[str]]] = []
    for node in root.iter("item"):
        title = " ".join((node.findtext("title") or "").split())
        link = (node.findtext("link") or "").strip().split("?")[0]
        guid = (node.findtext("guid") or "").strip()
        if not title or not link or is_paywalled_url(link):
            continue
        symbols: set[str] = set()
        for cat in node.findall("category"):
            domain = (cat.get("domain") or "").strip()
            if "/symbol/" in domain:
                sym = _norm_symbol(domain.rsplit("/symbol/", 1)[1])
            else:
                sym = _norm_symbol(cat.text)
            if sym:
                symbols.add(sym)
        item = NewsItem(
            id=f"sa:{guid or link}",
            title=title,
            summary=None,
            source="Seeking Alpha",
            url=link,
            published_at=_parse_pubdate(node.findtext("pubDate")),
            kind="news",
        )
        out.append((item, symbols))
    return out


def filter_for_symbol(rows: list[tuple[NewsItem, set[str]]], symbol: str) -> list[NewsItem]:
    want = _norm_symbol(symbol)
    return [item for item, symbols in rows if want in symbols]


class SeekingAlphaNewsProvider:
    """Seeking Alpha 免费快讯（Breaking News RSS），按持仓标的过滤。"""

    name = "seekingalpha_rss"

    def __init__(self, http: httpx.AsyncClient, *, ttl_seconds: int = FEED_TTL_SECONDS) -> None:
        self.http = http
        self.ttl_seconds = ttl_seconds
        self._rows: list[tuple[NewsItem, set[str]]] | None = None
        self._fetched_at = 0.0
        self._lock = asyncio.Lock()

    async def _load(self) -> list[tuple[NewsItem, set[str]]]:
        now = time.monotonic()
        if self._rows is not None and now - self._fetched_at < self.ttl_seconds:
            return self._rows
        async with self._lock:
            now = time.monotonic()
            if self._rows is not None and now - self._fetched_at < self.ttl_seconds:
                return self._rows
            try:
                r = await self.http.get(FEED_URL, headers=HEADERS, timeout=15.0)
            except httpx.HTTPError as exc:
                raise ContentError(REASON_UPSTREAM_ERROR, f"seekingalpha feed: {exc}") from exc
            if r.status_code >= 400:
                raise ContentError(REASON_UPSTREAM_ERROR, f"seekingalpha feed: http {r.status_code}")
            rows = parse_market_currents(r.text)
            self._rows = rows
            self._fetched_at = time.monotonic()
            return rows

    async def fetch_news(self, symbol: str) -> list[NewsItem]:
        rows = await self._load()
        return filter_for_symbol(rows, symbol)