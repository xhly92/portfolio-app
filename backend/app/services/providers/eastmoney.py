"""东方财富历史行情适配器（只用于「收益走势」回溯：日 K 线 + 最近交易日分时）。

- 日 K 线: push2his.eastmoney.com/api/qt/stock/kline/get  （klt=101 日线，fqt=1 前复权）
- 当日分时: push2.eastmoney.com/api/qt/stock/trends2/get    （ndays=1，时间字段为北京时间）
- secid: A 股按代码前缀直接映射（沪市 6/5/9 → 1.，深市 0/1/2/3 → 0.）；美股通过搜索建议接口
  精确匹配代码得到（如 105.NVDA / 107.VOOG）。返回的 secid 在进程内缓存。

说明: 腾讯行情仍是实时报价主源；本适配器只提供历史序列，不参与 QuoteProvider 降级链。
解析函数全部是纯函数，便于单测。
"""
from __future__ import annotations

import asyncio
from dataclasses import dataclass
from datetime import date, datetime
from decimal import Decimal, InvalidOperation

import httpx

from ...timeutil import TZ_SH

EM_KLINE_HOSTS = ("push2his.eastmoney.com", "push2.eastmoney.com")
EM_TRENDS_HOSTS = ("push2.eastmoney.com", "push2his.eastmoney.com")
EM_SUGGEST_URL = "https://searchapi.eastmoney.com/api/suggest/get"
EM_SUGGEST_TOKEN = "D43BF722C8E33BDC906FB84D85E326E8"


@dataclass(slots=True)
class DailyBar:
    date: date
    close: Decimal


@dataclass(slots=True)
class IntradaySeries:
    prev_close: Decimal
    points: list[tuple[datetime, Decimal]]  # (北京时间 aware datetime, 成交价)


def to_eastmoney_secid(symbol_key: str) -> str | None:
    """A 股 symbol_key → 东财 secid；美股需要另行解析，这里返回 None。"""
    market, _, symbol = symbol_key.partition(":")
    symbol = symbol.upper()
    if market == "CN":
        if len(symbol) != 6 or not symbol.isdigit():
            return None
        if symbol[0] in "659":
            return f"1.{symbol}"
        if symbol[0] in "0123":
            return f"0.{symbol}"
        return None  # 北交所暂不支持
    return None


def parse_kline_response(payload: dict) -> list[DailyBar]:
    """解析日 K 线响应：klines 每行 "日期,开盘,收盘,最高,最低,成交量,..."。"""
    data = payload.get("data") or {}
    rows = data.get("klines") or []
    bars: list[DailyBar] = []
    for row in rows:
        parts = str(row).split(",")
        if len(parts) < 3:
            continue
        try:
            d = date.fromisoformat(parts[0])
            close = Decimal(parts[2])
        except (ValueError, InvalidOperation):
            continue
        if close > 0:
            bars.append(DailyBar(date=d, close=close))
    bars.sort(key=lambda b: b.date)
    return bars


def parse_trends_response(payload: dict) -> IntradaySeries | None:
    """解析分时响应：trends 每行 "YYYY-MM-DD HH:MM,价格,..."（北京时间），preClose 为昨收。"""
    data = payload.get("data") or {}
    rows = data.get("trends") or []
    points: list[tuple[datetime, Decimal]] = []
    for row in rows:
        parts = str(row).split(",")
        if len(parts) < 2:
            continue
        try:
            ts = datetime.strptime(parts[0], "%Y-%m-%d %H:%M").replace(tzinfo=TZ_SH)
            px = Decimal(parts[1])
        except (ValueError, InvalidOperation):
            continue
        if px > 0:
            points.append((ts, px))
    if not points:
        return None
    prev_raw = data.get("preClose")
    try:
        prev_close = Decimal(str(prev_raw)) if prev_raw not in (None, "", "-") else points[0][1]
    except InvalidOperation:
        prev_close = points[0][1]
    if prev_close <= 0:
        prev_close = points[0][1]
    return IntradaySeries(prev_close=prev_close, points=points)


def parse_suggest_response(payload: dict, symbol: str) -> str | None:
    """从东财搜索建议里找出与代码完全一致的美股 QuoteID（如 "105.NVDA"）。"""
    data = (payload.get("QuotationCodeTable") or {}).get("Data") or []
    target = symbol.upper()
    for item in data:
        if str(item.get("Code", "")).upper() == target and str(item.get("MarketType", "")) == "7":
            qid = item.get("QuoteID")
            if qid:
                return str(qid)
    return None


class EastmoneyHistoryProvider:
    name = "eastmoney"

    def __init__(self, client: httpx.AsyncClient) -> None:
        self._client = client
        self._secid_cache: dict[str, str | None] = {}

    async def _resolve_secid(self, symbol_key: str) -> str | None:
        direct = to_eastmoney_secid(symbol_key)
        if direct:
            return direct
        if symbol_key in self._secid_cache:
            return self._secid_cache[symbol_key]
        market, _, symbol = symbol_key.partition(":")
        secid: str | None = None
        if market == "US" and symbol:
            try:
                resp = await self._client.get(
                    EM_SUGGEST_URL,
                    params={"input": symbol, "type": "14", "token": EM_SUGGEST_TOKEN, "count": "10"},
                    timeout=8.0,
                )
                resp.raise_for_status()
                secid = parse_suggest_response(resp.json(), symbol)
            except (httpx.HTTPError, ValueError):
                secid = None
        self._secid_cache[symbol_key] = secid
        return secid

    async def _get_json(self, path: str, hosts: tuple[str, ...], params: dict) -> dict | None:
        """依次尝试备用域名；东财偶发 502（限流）时换域名重试一次。"""
        for idx, host in enumerate(hosts):
            try:
                resp = await self._client.get(f"https://{host}{path}", params=params, timeout=8.0)
                resp.raise_for_status()
                return resp.json()
            except (httpx.HTTPError, ValueError):
                if idx + 1 < len(hosts):
                    await asyncio.sleep(0.3)
                    continue
                return None
        return None

    async def fetch_daily_bars(self, symbol_key: str, limit: int = 320) -> list[DailyBar] | None:
        secid = await self._resolve_secid(symbol_key)
        if not secid:
            return None
        payload = await self._get_json(
            "/api/qt/stock/kline/get",
            EM_KLINE_HOSTS,
            {
                "secid": secid,
                "fields1": "f1,f2,f3",
                "fields2": "f51,f52,f53",
                "klt": "101",
                "fqt": "1",
                "end": "20500101",
                "lmt": str(limit),
            },
        )
        if payload is None:
            return None
        bars = parse_kline_response(payload)
        return bars or None

    async def fetch_intraday(self, symbol_key: str) -> IntradaySeries | None:
        secid = await self._resolve_secid(symbol_key)
        if not secid:
            return None
        payload = await self._get_json(
            "/api/qt/stock/trends2/get",
            EM_TRENDS_HOSTS,
            {
                "secid": secid,
                "fields1": "f1,f2,f3",
                "fields2": "f51,f53",
                "ndays": "1",
                "iscr": "0",
            },
        )
        if payload is None:
            return None
        return parse_trends_response(payload)