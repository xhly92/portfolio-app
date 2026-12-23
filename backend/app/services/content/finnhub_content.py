"""Finnhub 美股资讯 / 评级趋势 / 分红 / 财报日。

实测（2026-12-21，免费档 + 项目 key）：
- /company-news          ✅ 可用（响应偶尔较慢，单请求超时放宽到 20s）
- /stock/recommendation  ✅ 可用（月度强买/买入/持有/卖出/强卖家数）
- /stock/dividend        ⛔ 403 Forbidden（付费档）→ ContentService 自动降级到 Yahoo 分红
- /stock/upgrade-downgrade ⛔ 403 Forbidden（付费档）→ 评级变动留空，只出趋势
- /calendar/earnings     ✅ 可用（财报日，用于 EARNINGS_SOON 提醒）
"""
from __future__ import annotations

from datetime import date, datetime, timedelta, timezone
from decimal import Decimal, InvalidOperation

import httpx

from .base import (
    REASON_NOT_CONFIGURED,
    REASON_NOT_ENTITLED,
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

BASE_URL = "https://finnhub.io/api/v1"
ACTION_LABELS = {"up": "up", "down": "down", "init": "init", "reiter": "reiterate", "main": "maintain"}


def _decimal(value) -> Decimal | None:
    try:
        return Decimal(str(value)) if value is not None else None
    except (InvalidOperation, ValueError, TypeError):
        return None


def _date_from_unix(ts) -> date | None:
    try:
        return datetime.fromtimestamp(int(ts), tz=timezone.utc).date()
    except (TypeError, ValueError, OSError):
        return None


def _date_from_str(value) -> date | None:
    if not value:
        return None
    try:
        return date.fromisoformat(str(value)[:10])
    except ValueError:
        return None


class FinnhubContentProvider:
    name = "finnhub"

    def __init__(self, http: httpx.AsyncClient, api_key: str | None) -> None:
        self.http = http
        self.api_key = (api_key or "").strip()

    @property
    def configured(self) -> bool:
        return bool(self.api_key)

    async def _get(self, path: str, params: dict, *, timeout: float = 10.0):
        if not self.api_key:
            raise ContentError(REASON_NOT_CONFIGURED, "FINNHUB_API_KEY 未配置")
        try:
            r = await self.http.get(f"{BASE_URL}{path}", params={**params, "token": self.api_key}, timeout=timeout)
        except httpx.HTTPError as exc:
            raise ContentError(REASON_UPSTREAM_ERROR, f"finnhub {path}: {exc}") from exc
        if r.status_code in (401, 403):
            raise ContentError(REASON_NOT_ENTITLED, f"finnhub {path}: http {r.status_code}")
        if r.status_code == 429:
            raise ContentError(REASON_UPSTREAM_ERROR, f"finnhub {path}: rate limited")
        if r.status_code >= 400:
            raise ContentError(REASON_UPSTREAM_ERROR, f"finnhub {path}: http {r.status_code}")
        try:
            return r.json()
        except ValueError as exc:
            raise ContentError(REASON_UPSTREAM_ERROR, f"finnhub {path}: bad json") from exc

    async def fetch_news(self, symbol: str) -> list[NewsItem]:
        today = datetime.now(timezone.utc).date()
        payload = await self._get(
            "/company-news",
            {"symbol": symbol, "from": (today - timedelta(days=7)).isoformat(), "to": today.isoformat()},
            timeout=20.0,
        )
        if not isinstance(payload, list):
            return []
        out: list[NewsItem] = []
        for row in payload:
            if not isinstance(row, dict):
                continue
            related = str(row.get("related") or "").upper()
            if related and symbol.upper() not in [s.strip() for s in related.split(",")]:
                continue
            title = (row.get("headline") or "").strip()
            if not title:
                continue
            ts = row.get("datetime")
            published = datetime.fromtimestamp(int(ts), tz=timezone.utc) if ts else None
            summary = (row.get("summary") or "").strip() or None
            if summary and len(summary) > 120:
                summary = summary[:120].rstrip() + "…"
            out.append(
                NewsItem(
                    id=f"finnhub:{row.get('id') or f'{symbol}:{ts}'}",
                    title=title,
                    summary=summary,
                    source=(row.get("source") or "Finnhub").strip(),
                    url=row.get("url"),
                    published_at=published,
                    kind="news",
                )
            )
        return out

    async def fetch_rating(self, symbol: str) -> RatingData:
        payload = await self._get("/stock/recommendation", {"symbol": symbol})
        periods: list[RatingPeriod] = []
        if isinstance(payload, list):
            rows = [r for r in payload if isinstance(r, dict) and r.get("period")]
            rows.sort(key=lambda r: str(r.get("period")), reverse=True)
            for row in rows[:4]:
                periods.append(
                    RatingPeriod(
                        period=str(row["period"])[:7],
                        strong_buy=int(row.get("strongBuy") or 0),
                        buy=int(row.get("buy") or 0),
                        hold=int(row.get("hold") or 0),
                        sell=int(row.get("sell") or 0),
                        strong_sell=int(row.get("strongSell") or 0),
                    )
                )
        actions: list[RatingAction] = []
        try:
            raw_actions = await self._get("/stock/upgrade-downgrade", {"symbol": symbol})
        except ContentError:
            raw_actions = []  # 免费档 403：只出趋势，不出变动明细
        if isinstance(raw_actions, list):
            for row in raw_actions[:10]:
                if not isinstance(row, dict):
                    continue
                actions.append(
                    RatingAction(
                        date=_date_from_unix(row.get("gradeTime")),
                        firm=row.get("company"),
                        from_grade=row.get("fromGrade") or None,
                        to_grade=row.get("toGrade") or None,
                        action=ACTION_LABELS.get(str(row.get("action") or "").lower(), "change"),
                    )
                )
        if not periods and not actions:
            raise ContentError(REASON_UPSTREAM_ERROR, "finnhub recommendation: empty")
        return RatingData(periods=periods, actions=actions)

    async def fetch_dividends(self, symbol: str) -> DividendData:
        today = datetime.now(timezone.utc).date()
        payload = await self._get(
            "/stock/dividend",
            {"symbol": symbol, "from": (today - timedelta(days=730)).isoformat(), "to": today.isoformat()},
        )
        items: list[DividendItem] = []
        currency: str | None = None
        for row in payload if isinstance(payload, list) else []:
            if not isinstance(row, dict):
                continue
            amount = _decimal(row.get("amount"))
            ex_date = _date_from_str(row.get("date"))
            if amount is None or ex_date is None:
                continue
            currency = currency or row.get("currency")
            items.append(DividendItem(ex_date=ex_date, pay_date=_date_from_str(row.get("payDate")), amount=amount))
        if not items:
            raise ContentError(REASON_UPSTREAM_ERROR, "finnhub dividend: empty")
        items.sort(key=lambda i: i.ex_date or date.min, reverse=True)
        return DividendData(
            currency=currency or "USD",
            frequency=infer_frequency([i.ex_date for i in items if i.ex_date], today),
            ttm_amount=sum_ttm(items, today),
            items=items[:8],
        )

    async def fetch_earnings_date(self, symbol: str) -> date | None:
        today = datetime.now(timezone.utc).date()
        payload = await self._get(
            "/calendar/earnings",
            {"symbol": symbol, "from": today.isoformat(), "to": (today + timedelta(days=45)).isoformat()},
        )
        rows = payload.get("earningsCalendar") if isinstance(payload, dict) else None
        dates = []
        for row in rows if isinstance(rows, list) else []:
            d = _date_from_str(row.get("date")) if isinstance(row, dict) else None
            if d is not None and d >= today:
                dates.append(d)
        return min(dates) if dates else None