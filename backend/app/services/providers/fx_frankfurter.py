"""USD/CNY 汇率源：Frankfurter（免费、无需 Key、基于欧洲央行每日参考汇率）。

注意: 新域名是 api.frankfurter.dev（旧域名 api.frankfurter.app 会 301 跳转）。
汇率每个工作日约 16:00 CET 更新一次，周末无更新，属于"每日级"精度，不适用于盘中高频交易。
"""
from __future__ import annotations

from datetime import date
from decimal import Decimal, InvalidOperation

import httpx

FRANKFURTER_LATEST_URL = "https://api.frankfurter.dev/v1/latest"


class FrankfurterFxProvider:
    name = "frankfurter"

    def __init__(self, client: httpx.AsyncClient) -> None:
        self._client = client

    async def fetch_usd_cny(self) -> tuple[Decimal, date] | None:
        try:
            resp = await self._client.get(
                FRANKFURTER_LATEST_URL,
                params={"base": "USD", "symbols": "CNY"},
                timeout=8.0,
                follow_redirects=True,
            )
            resp.raise_for_status()
            data = resp.json()
            rate = Decimal(str(data["rates"]["CNY"]))
            rate_date = date.fromisoformat(data["date"])
        except (httpx.HTTPError, KeyError, ValueError, InvalidOperation):
            return None
        if rate <= 0:
            return None
        return rate, rate_date