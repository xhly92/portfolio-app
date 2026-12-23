"""东方财富（非官方 JSON 接口）—— A 股公告 / 个股新闻 / 研报评级 / 分红送配。

实测（2026-12-22）：
- 公告 `np-anotice-stock.eastmoney.com/api/security/ann`                 ✅ 200（法定公告）
- 个股新闻 `search-api-web.eastmoney.com/search/jsonp`（cmsArticleWebOld）✅ 200（需 Referer，按时间倒序）
- 研报 `reportapi.eastmoney.com/report/list`                             ✅ 200（缺参数会 400，参数见下）
- 分红 `datacenter-web.eastmoney.com/api/data/v1/get`（RPT_SHAREBONUS_DET）✅ 200

非官方接口字段可能变化：所有字段读取都做防御，缺字段即视为无数据，绝不抛异常给路由层。
"""
from __future__ import annotations

import asyncio
import html
import json
import re
from datetime import date, datetime, timedelta, timezone
from decimal import Decimal, InvalidOperation

import httpx

from .base import (
    REASON_UPSTREAM_ERROR,
    ContentError,
    DividendData,
    DividendItem,
    NewsItem,
    RatingAction,
    RatingData,
    RatingPeriod,
    infer_frequency,
    sum_ttm,
)

ANNOUNCEMENT_URL = "https://np-anotice-stock.eastmoney.com/api/security/ann"
NEWS_SEARCH_URL = "https://search-api-web.eastmoney.com/search/jsonp"
REPORT_URL = "https://reportapi.eastmoney.com/report/list"
DATACENTER_URL = "https://datacenter-web.eastmoney.com/api/data/v1/get"
HEADERS = {
    "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36",
    "Referer": "https://data.eastmoney.com/",
}
NEWS_HEADERS = {**HEADERS, "Referer": "https://so.eastmoney.com/"}
SHANGHAI = timezone(timedelta(hours=8))
_TAG_RE = re.compile(r"<[^>]+>")


def _clean_text(value) -> str:
    """去掉东财搜索返回里的 <em> 高亮标签和多余空白。"""
    if not value:
        return ""
    plain = html.unescape(_TAG_RE.sub("", str(value)))
    return " ".join(plain.replace("\u3000", " ").replace("\xa0", " ").split())

# 东财评级名称 → 五档桶
RATING_BUCKETS = {
    "买入": "strong_buy",
    "强烈推荐": "strong_buy",
    "强烈买入": "strong_buy",
    "增持": "buy",
    "推荐": "buy",
    "优于大市": "buy",
    "跑赢行业": "buy",
    "谨慎推荐": "buy",
    "持有": "hold",
    "中性": "hold",
    "同步大市": "hold",
    "减持": "sell",
    "回避": "sell",
    "卖出": "strong_sell",
}


def _decimal(value) -> Decimal | None:
    if value in (None, ""):
        return None
    try:
        return Decimal(str(value))
    except (InvalidOperation, ValueError, TypeError):
        return None


def _parse_dt(value) -> date | None:
    if not value:
        return None
    try:
        return date.fromisoformat(str(value)[:10])
    except ValueError:
        return None


def _parse_sh_date(value) -> datetime | None:
    """解析东财的北京时间字符串（YYYY-MM-DD[ HH:MM:SS[.fff]]）→ UTC datetime。"""
    if not value:
        return None
    text = str(value)[:19]
    try:
        dt = datetime.strptime(text, "%Y-%m-%d %H:%M:%S") if len(text) > 10 else datetime.strptime(text[:10], "%Y-%m-%d")
    except ValueError:
        return None
    return dt.replace(tzinfo=SHANGHAI).astimezone(timezone.utc)


def parse_news_search_response(text: str) -> list[NewsItem]:
    """解析东财个股新闻搜索的 JSONP 响应（纯函数，便于单测）。"""
    body = (text or "").strip()
    start, end = body.find("("), body.rfind(")")
    raw = body[start + 1 : end] if start >= 0 and end > start else body
    try:
        payload = json.loads(raw)
    except ValueError as exc:
        raise ContentError(REASON_UPSTREAM_ERROR, "eastmoney news search: bad json") from exc
    rows = ((payload.get("result") or {}).get("cmsArticleWebOld")) if isinstance(payload, dict) else None
    out: list[NewsItem] = []
    for row in rows if isinstance(rows, list) else []:
        if not isinstance(row, dict):
            continue
        title = _clean_text(row.get("title"))
        url = str(row.get("url") or "").strip()
        if not title or not url:
            continue
        content = _clean_text(row.get("content"))
        summary = (content[:120].rstrip() + "…") if len(content) > 120 else (content or None)
        media = str(row.get("mediaName") or "").strip() or "东方财富"
        out.append(
            NewsItem(
                id=f"eastmoney:news:{row.get('code') or url}",
                title=title,
                summary=summary,
                source=media,
                url=url,
                published_at=_parse_sh_date(row.get("date")),
                kind="news",
            )
        )
    return out


class EastmoneyContentProvider:
    name = "eastmoney"

    def __init__(self, http: httpx.AsyncClient, *, with_news_search: bool = True) -> None:
        self.http = http
        self.with_news_search = with_news_search

    async def _get_json(self, url: str, params: dict, *, timeout: float = 12.0, headers: dict | None = None):
        try:
            r = await self.http.get(url, params=params, headers=headers or HEADERS, timeout=timeout)
        except httpx.HTTPError as exc:
            raise ContentError(REASON_UPSTREAM_ERROR, f"eastmoney: {exc}") from exc
        if r.status_code >= 400:
            raise ContentError(REASON_UPSTREAM_ERROR, f"eastmoney {url}: http {r.status_code}")
        try:
            return r.json()
        except ValueError as exc:
            raise ContentError(REASON_UPSTREAM_ERROR, "eastmoney: bad json") from exc

    # ------------------------------------------------------------------ 公告 + 个股新闻
    async def fetch_news(self, symbol: str) -> list[NewsItem]:
        """合并「交易所公告」与「东财个股新闻搜索」；其中一个失败仍返回另一个。"""
        tasks = [self._fetch_announcements(symbol)]
        if self.with_news_search:
            tasks.append(self._fetch_news_search(symbol))
        results = await asyncio.gather(*tasks, return_exceptions=True)
        items: list[NewsItem] = []
        ok = False
        first_exc: Exception | None = None
        for res in results:
            if isinstance(res, Exception):
                first_exc = first_exc or res
                continue
            ok = True
            items.extend(res)
        if not ok:
            if isinstance(first_exc, ContentError):
                raise first_exc
            raise ContentError(REASON_UPSTREAM_ERROR, f"eastmoney news: {first_exc}")
        return items

    async def _fetch_announcements(self, symbol: str) -> list[NewsItem]:
        code = symbol.upper()
        payload = await self._get_json(
            ANNOUNCEMENT_URL,
            {"sr": -1, "page_size": 15, "page_index": 1, "ann_type": "A", "client_source": "web", "stock_list": code},
        )
        rows = ((payload or {}).get("data") or {}).get("list") if isinstance(payload, dict) else None
        out: list[NewsItem] = []
        for row in rows if isinstance(rows, list) else []:
            if not isinstance(row, dict):
                continue
            art_code = row.get("art_code")
            title = str(row.get("title") or "").strip()
            if not art_code or not title:
                continue
            columns = [c.get("column_name") for c in (row.get("columns") or []) if isinstance(c, dict) and c.get("column_name")]
            out.append(
                NewsItem(
                    id=f"eastmoney:{art_code}",
                    title=title,
                    summary=" · ".join(columns) if columns else None,
                    source="东方财富公告",
                    url=f"https://data.eastmoney.com/notices/detail/{code}/{art_code}.html",
                    published_at=_parse_sh_date(row.get("notice_date") or row.get("display_time")),
                    kind="news",
                )
            )
        return out

    async def _fetch_news_search(self, symbol: str) -> list[NewsItem]:
        code = symbol.upper()
        param = {
            "uid": "",
            "keyword": code,
            "type": ["cmsArticleWebOld"],
            "client": "web",
            "clientType": "web",
            "clientVersion": "curr",
            "param": {
                "cmsArticleWebOld": {
                    "searchScope": "default",
                    "sort": "time",
                    "pageIndex": 1,
                    "pageSize": 10,
                    "preTime": "",
                    "postTime": "",
                }
            },
        }
        try:
            r = await self.http.get(
                NEWS_SEARCH_URL,
                params={"cb": "cb", "param": json.dumps(param, ensure_ascii=False, separators=(",", ":"))},
                headers=NEWS_HEADERS,
                timeout=12.0,
            )
        except httpx.HTTPError as exc:
            raise ContentError(REASON_UPSTREAM_ERROR, f"eastmoney news search: {exc}") from exc
        if r.status_code >= 400:
            raise ContentError(REASON_UPSTREAM_ERROR, f"eastmoney news search: http {r.status_code}")
        return parse_news_search_response(r.text)

    # ------------------------------------------------------------------ 研报评级
    async def fetch_rating(self, symbol: str) -> RatingData:
        code = symbol.upper()
        today = datetime.now(timezone.utc).date()
        payload = await self._get_json(
            REPORT_URL,
            {
                "industryCode": "*",
                "pageSize": 60,
                "industry": "*",
                "rating": "",
                "ratingChange": "",
                "beginTime": (today - timedelta(days=180)).isoformat(),
                "endTime": today.isoformat(),
                "pageNo": 1,
                "fields": "",
                "qType": 0,
                "orgCode": "",
                "code": code,
                "rcode": "",
                "p": 1,
                "pageNum": 1,
                "pageNumber": 1,
            },
        )
        rows = payload.get("data") if isinstance(payload, dict) else None
        if not isinstance(rows, list):
            raise ContentError(REASON_UPSTREAM_ERROR, "eastmoney report: bad payload")

        buckets: dict[str, RatingPeriod] = {}
        actions: list[RatingAction] = []
        for row in rows:
            if not isinstance(row, dict):
                continue
            pub = _parse_dt(row.get("publishDate"))
            rating_name = str(row.get("emRatingName") or row.get("sRatingName") or "").strip()
            bucket = RATING_BUCKETS.get(rating_name)
            if pub is not None and bucket:
                period = pub.strftime("%Y-%m")
                rp = buckets.setdefault(period, RatingPeriod(period=period))
                setattr(rp, bucket, getattr(rp, bucket) + 1)
            last_name = str(row.get("lastEmRatingName") or "").strip()
            if pub is not None and last_name and rating_name and last_name != rating_name:
                info_code = row.get("infoCode")
                actions.append(
                    RatingAction(
                        date=pub,
                        firm=row.get("orgSName") or row.get("orgName"),
                        from_grade=last_name,
                        to_grade=rating_name,
                        action="change",
                        title=f"{row.get('orgSName') or ''}：{row.get('title') or ''}".strip("："),
                        url=f"https://data.eastmoney.com/report/zw_stock.jshtml?infocode={info_code}" if info_code else None,
                    )
                )
        periods = sorted(buckets.values(), key=lambda p: p.period, reverse=True)[:4]
        return RatingData(periods=periods, actions=actions[:8])

    # ------------------------------------------------------------------ 分红送配
    async def fetch_dividends(self, symbol: str) -> DividendData:
        code = symbol.upper()
        payload = await self._get_json(
            DATACENTER_URL,
            {
                "reportName": "RPT_SHAREBONUS_DET",
                "columns": "ALL",
                "filter": f'(SECURITY_CODE="{code}")',
                "pageNumber": 1,
                "pageSize": 20,
                "sortColumns": "REPORT_DATE",
                "sortTypes": "-1",
            },
        )
        rows = ((payload or {}).get("result") or {}).get("data") if isinstance(payload, dict) else None
        items: list[DividendItem] = []
        seen: set[date] = set()
        for row in rows if isinstance(rows, list) else []:
            if not isinstance(row, dict):
                continue
            ex_date = _parse_dt(row.get("EX_DIVIDEND_DATE"))
            per_ten = _decimal(row.get("PRETAX_BONUS_RMB"))  # 每 10 股税前派息（元）
            if ex_date is None or per_ten is None or ex_date in seen:
                continue
            seen.add(ex_date)
            amount = (per_ten / Decimal("10")).quantize(Decimal("0.0001"))
            items.append(DividendItem(ex_date=ex_date, pay_date=None, amount=amount))
        items.sort(key=lambda i: i.ex_date or date.min, reverse=True)
        today = datetime.now(timezone.utc).date()
        return DividendData(
            currency="CNY",
            frequency=infer_frequency([i.ex_date for i in items if i.ex_date], today),
            ttm_amount=sum_ttm(items, today),
            items=items[:8],
        )

    async def fetch_earnings_date(self, symbol: str) -> date | None:
        return None  # 业绩预约披露暂不接入（可选二期）