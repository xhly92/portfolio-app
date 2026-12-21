"""行情数据源的统一数据模型与抽象。"""
from __future__ import annotations

from dataclasses import asdict, dataclass
from datetime import datetime
from decimal import Decimal
from typing import Any, Protocol


@dataclass(slots=True)
class Quote:
    symbol_key: str
    price: Decimal
    prev_close: Decimal
    name: str | None = None
    currency: str | None = None
    quote_ts: datetime | None = None
    source: str = "unknown"

    def to_dict(self) -> dict[str, Any]:
        d = asdict(self)
        d["price"] = str(self.price)
        d["prev_close"] = str(self.prev_close)
        d["quote_ts"] = self.quote_ts.isoformat() if self.quote_ts else None
        return d

    @classmethod
    def from_dict(cls, d: dict[str, Any]) -> "Quote":
        return cls(
            symbol_key=d["symbol_key"],
            price=Decimal(d["price"]),
            prev_close=Decimal(d["prev_close"]),
            name=d.get("name"),
            currency=d.get("currency"),
            quote_ts=datetime.fromisoformat(d["quote_ts"]) if d.get("quote_ts") else None,
            source=d.get("source", "cache"),
        )


class QuoteProvider(Protocol):
    """行情源策略接口：一次可批量查询多个 symbol_key，返回成功解析到的结果。"""

    name: str

    async def fetch_quotes(self, symbol_keys: list[str]) -> dict[str, Quote]: ...