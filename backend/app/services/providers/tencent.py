"""腾讯行情适配器：同一接口批量覆盖 A 股与美股（实测）。

接口: https://qt.gtimg.cn/q=sh600519,sz000001,usNVDA,usQQQ
- A 股字段(88 个): [1]名称 [2]代码 [3]现价 [4]昨收 [30]时间 yyyymmddHHMMSS(北京时间)
- 美股字段(73 个): [1]中文名 [2]代码(OQ 后缀) [3]现价 [4]昨收 [30]时间 yyyy-mm-dd HH:MM:SS(纽约时间) [35]币种

说明: 不要把 usNVDA.OQ 这种带后缀的代码传给接口，传 usNVDA 即可。
"""
from __future__ import annotations

import re
from datetime import datetime
from decimal import Decimal, InvalidOperation

import httpx

from ...timeutil import TZ_NY, TZ_SH
from .base import Quote

TENCENT_QUOTE_URL = "https://qt.gtimg.cn/q="
MAX_SYMBOLS_PER_REQUEST = 50
_CN_NAME_PREFIX = re.compile(r"^(XD|XR|DR)")
_VALID_TENCENT_CODE = re.compile(r"^(sh\d{6}|sz\d{6}|us[A-Za-z0-9.\-]+)$")


def to_tencent_code(symbol_key: str) -> str | None:
    """symbol_key -> 腾讯接口代码。无法映射返回 None。"""
    market, _, symbol = symbol_key.partition(":")
    if market == "US":
        if not symbol:
            return None
        return "us" + symbol.upper()
    if market == "CN":
        if len(symbol) != 6 or not symbol.isdigit():
            return None
        if symbol[0] in "659":
            return "sh" + symbol
        if symbol[0] in "0123":
            return "sz" + symbol
        return None  # 北交所(4/8/92 开头)暂不支持
    return None


def _to_decimal(raw: str) -> Decimal | None:
    try:
        value = Decimal(raw.strip())
    except (InvalidOperation, AttributeError):
        return None
    return value


def _parse_ts(market: str, raw: str) -> datetime | None:
    raw = (raw or "").strip()
    if not raw:
        return None
    try:
        if market == "CN":
            return datetime.strptime(raw, "%Y%m%d%H%M%S").replace(tzinfo=TZ_SH)
        return datetime.strptime(raw, "%Y-%m-%d %H:%M:%S").replace(tzinfo=TZ_NY)
    except ValueError:
        return None


def parse_tencent_response(text: str, code_to_symbol: dict[str, str]) -> dict[str, Quote]:
    """解析腾讯行情响应文本。纯函数，便于单测。"""
    result: dict[str, Quote] = {}
    for chunk in text.split(";"):
        chunk = chunk.strip()
        if not chunk or "=" not in chunk:
            continue
        var_name, _, raw_value = chunk.partition("=")
        code = var_name.strip().removeprefix("v_")
        symbol_key = code_to_symbol.get(code.lower()) or code_to_symbol.get(code)
        if symbol_key is None:
            continue
        value = raw_value.strip().strip('"')
        if not value:
            continue
        fields = value.split("~")
        if len(fields) < 33:
            continue
        price = _to_decimal(fields[3])
        prev_close = _to_decimal(fields[4])
        if price is None or prev_close is None or price <= 0:
            continue
        market = symbol_key.split(":", 1)[0]
        name = fields[1].strip()
        if market == "CN":
            name = _CN_NAME_PREFIX.sub("", name)
            currency = "CNY"
        else:
            currency = (fields[35].strip().upper() if len(fields) > 35 and fields[35].strip() else "USD")
        result[symbol_key] = Quote(
            symbol_key=symbol_key,
            price=price,
            prev_close=prev_close,
            name=name or None,
            currency=currency,
            quote_ts=_parse_ts(market, fields[30]),
            source="tencent",
        )
    return result


class TencentProvider:
    name = "tencent"

    def __init__(self, client: httpx.AsyncClient) -> None:
        self._client = client

    async def fetch_quotes(self, symbol_keys: list[str]) -> dict[str, Quote]:
        request_codes: list[str] = []
        code_to_symbol: dict[str, str] = {}
        for key in symbol_keys:
            code = to_tencent_code(key)  # US 代码必须保留原始大小写（usNVDA），腾讯接口对大小写敏感
            if code and _VALID_TENCENT_CODE.match(code) and code.lower() not in code_to_symbol:
                request_codes.append(code)
                code_to_symbol[code.lower()] = key
        if not request_codes:
            return {}

        quotes: dict[str, Quote] = {}
        for i in range(0, len(request_codes), MAX_SYMBOLS_PER_REQUEST):
            batch = request_codes[i : i + MAX_SYMBOLS_PER_REQUEST]
            try:
                resp = await self._client.get(TENCENT_QUOTE_URL + ",".join(batch), timeout=8.0)
                resp.raise_for_status()
            except httpx.HTTPError:
                continue
            # 腾讯接口为 GBK 编码
            text = resp.content.decode("gbk", errors="replace")
            quotes.update(parse_tencent_response(text, code_to_symbol))
        return quotes