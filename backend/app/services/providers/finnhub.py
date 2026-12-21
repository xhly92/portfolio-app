"""Finnhub 美股行情兜底源（可选，需要 FINNHUB_API_KEY；免费版 60 次/分钟，仅单只查询）。

只在腾讯源缺失某只美股时逐个补查，不作为主源。
"""
from __future__ import annotations

from datetime import datetime, timezone
from decimal import Decimal, InvalidOperation

import httpx

from .base import Quote

FINNHUB_QUOTE_URL = "https://finnhub.io/api/v1/quote"


class FinnhubProvider:
    name = "finnhub"

    def __init__(self, client: httpx.AsyncClient, api_key: str | None) -> None:
        self._client = client
        self._api_key = api_key

    @property
    def enabled(self) -> bool:
        return bool(self._api_key)

    async def fetch_quotes(self, symbol_keys: list[str]) -> dict[str, Quote]:
        if not self._api_key:
            return {}
        quotes: dict[str, Quote] = {}
        for key in symbol_keys:
            market, _, symbol = key.partition(":")
            if market != "US" or not symbol:
                continue
            try:
                resp = await self._client.get(
                    FINNHUB_QUOTE_URL,
                    params={"symbol": symbol.upper(), "token": self._api_key},
                    timeout=8.0,
                )
                resp.raise_for_status()
                data = resp.json()
                price = Decimal(str(data.get("c")))
                prev_close = Decimal(str(data.get("pc") or 0))
            except (httpx.HTTPError, ValueError, InvalidOperation, TypeError):
                continue
            if price <= 0:
                continue
            ts = data.get("t")
            quote_ts = datetime.fromtimestamp(int(ts), tz=timezone.utc) if ts else None
            quotes[key] = Quote(
                symbol_key=key,
                price=price,
                prev_close=prev_close,
                currency="USD",
                quote_ts=quote_ts,
                source="finnhub",
            )
        return quotes