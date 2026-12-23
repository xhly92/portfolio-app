"""Yahoo Finance（非官方）—— 美股新闻 RSS + 分红兜底。

- 新闻：`feeds.finance.yahoo.com/rss/2.0/headline?s=<symbol>`（免 key，聚合多家媒体，按链接域名识别来源）
- 分红：`v8/finance/chart?events=div` 取近两年除息日与每股派息；Finnhub 免费档 403 时的兜底源。
  （Seeking Alpha 的付费文章过滤在 `ContentService` 统一处理，这里只做解析。）
"""
from __future__ import annotations

import html
import re
import xml.etree.ElementTree as ET
from datetime import date, datetime, timezone
from decimal import Decimal, InvalidOperation
from email.utils import parsedate_to_datetime
from urllib.parse import urlparse

import httpx

from .base import (
    REASON_UPSTREAM_ERROR,
    ContentError,
    DividendData,
    DividendItem,
    NewsItem,
    infer_frequency,
    sum_ttm,
)

CHART_URL = "https://query1.finance.yahoo.com/v8/finance/chart/{symbol}"
RSS_URL = "https://feeds.finance.yahoo.com/rss/2.0/headline"
HEADERS = {"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36"}

# Yahoo RSS 聚合的媒体：按链接域名给出更友好的来源名（未收录的用域名主体）
HOST_SOURCE = {
    "stocktwits.com": "StockTwits",
    "fool.com": "Motley Fool",
    "seekingalpha.com": "Seeking Alpha",
    "benzinga.com": "Benzinga",
    "marketwatch.com": "MarketWatch",
    "barrons.com": "Barron's",
    "zacks.com": "Zacks",
    "insidermonkey.com": "Insider Monkey",
    "investors.com": "Investor's Business Daily",
    "investopedia.com": "Investopedia",
    "cnbc.com": "CNBC",
    "reuters.com": "Reuters",
    "bloomberg.com": "Bloomberg",
    "nytimes.com": "New York Times",
    "wsj.com": "The Wall Street Journal",
    "ft.com": "Financial Times",
    "businessinsider.com": "Business Insider",
    "fortune.com": "Fortune",
    "forbes.com": "Forbes",
    "yahoo.com": "Yahoo Finance",
}


def _strip_html(text: str | None) -> str:
    if not text:
        return ""
    plain = re.sub(r"<[^>]+>", " ", text)
    plain = html.unescape(plain)
    return " ".join(plain.split())


def _source_for_url(url: str | None) -> str:
    if not url:
        return "Yahoo Finance"
    try:
        host = (urlparse(url).hostname or "").lower()
    except ValueError:
        return "Yahoo Finance"
    for domain, name in HOST_SOURCE.items():
        if host == domain or host.endswith("." + domain):
            return name
    bare = host[4:] if host.startswith("www.") else host
    return bare or "Yahoo Finance"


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


def parse_yahoo_rss(xml_text: str) -> list[NewsItem]:
    """解析 Yahoo Finance 个股新闻 RSS（纯函数，便于单测）。"""
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError as exc:
        raise ContentError(REASON_UPSTREAM_ERROR, "yahoo rss: bad xml") from exc
    out: list[NewsItem] = []
    for node in root.iter("item"):
        title = _strip_html(node.findtext("title"))
        link = (node.findtext("link") or "").strip()
        if not title or not link:
            continue
        guid = (node.findtext("guid") or "").strip()
        summary = _strip_html(node.findtext("description"))
        if len(summary) > 120:
            summary = summary[:120].rstrip() + "…"
        out.append(
            NewsItem(
                id=f"yahoo:{guid or link}",
                title=title,
                summary=summary or None,
                source=_source_for_url(link),
                url=link,
                published_at=_parse_pubdate(node.findtext("pubDate")),
                kind="news",
            )
        )
    return out


class YahooContentProvider:
    name = "yahoo"

    def __init__(self, http: httpx.AsyncClient) -> None:
        self.http = http

    async def fetch_news(self, symbol: str) -> list[NewsItem]:
        ysym = symbol.replace(".", "-")
        try:
            r = await self.http.get(
                RSS_URL,
                params={"s": ysym, "region": "US", "lang": "en-US"},
                headers=HEADERS,
                timeout=20.0,
            )
        except httpx.HTTPError as exc:
            raise ContentError(REASON_UPSTREAM_ERROR, f"yahoo rss: {exc}") from exc
        if r.status_code >= 400:
            raise ContentError(REASON_UPSTREAM_ERROR, f"yahoo rss: http {r.status_code}")
        return parse_yahoo_rss(r.text)

    async def fetch_dividends(self, symbol: str) -> DividendData:
        ysym = symbol.replace(".", "-")
        try:
            r = await self.http.get(
                CHART_URL.format(symbol=ysym),
                params={"interval": "1d", "range": "2y", "events": "div"},
                headers=HEADERS,
                timeout=20.0,
            )
        except httpx.HTTPError as exc:
            raise ContentError(REASON_UPSTREAM_ERROR, f"yahoo chart: {exc}") from exc
        if r.status_code >= 400:
            raise ContentError(REASON_UPSTREAM_ERROR, f"yahoo chart: http {r.status_code}")
        try:
            payload = r.json()
            result = payload["chart"]["result"][0]
        except (ValueError, KeyError, IndexError, TypeError) as exc:
            raise ContentError(REASON_UPSTREAM_ERROR, "yahoo chart: bad payload") from exc

        meta = result.get("meta") or {}
        currency = meta.get("currency") or "USD"
        events = (result.get("events") or {}).get("dividends") or {}
        items: list[DividendItem] = []
        for row in events.values():
            if not isinstance(row, dict):
                continue
            ts = row.get("date")
            try:
                amount = Decimal(str(row.get("amount")))
            except (InvalidOperation, TypeError, ValueError):
                continue
            if ts is None or amount is None:
                continue
            ex_date = datetime.fromtimestamp(int(ts), tz=timezone.utc).date()
            items.append(DividendItem(ex_date=ex_date, amount=amount.quantize(Decimal("0.0001"))))
        items.sort(key=lambda i: i.ex_date or date.min, reverse=True)
        today = datetime.now(timezone.utc).date()
        return DividendData(
            currency=currency,
            frequency=infer_frequency([i.ex_date for i in items if i.ex_date], today),
            ttm_amount=sum_ttm(items, today),
            items=items[:8],
        )