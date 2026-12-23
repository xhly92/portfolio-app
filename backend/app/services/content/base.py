"""资讯 / 评级 / 分红 / 财报日 的数据结构与错误约定。

所有外部数据源实现统一返回这些 dataclass；失败时抛 `ContentError(reason)`，
由 `ContentService` 转成 API 里的 `{"available": false, "reason": ...}`，绝不向路由层抛异常。
"""
from __future__ import annotations

from dataclasses import dataclass, field
from datetime import date, datetime
from decimal import Decimal

REASON_NOT_CONFIGURED = "not_configured"  # 没配 key / 源未启用
REASON_NOT_ENTITLED = "not_entitled"  # 免费档无权限（403）
REASON_UPSTREAM_ERROR = "upstream_error"  # 超时 / 5xx / 解析失败 / 限流
REASON_NOT_SUPPORTED = "not_supported"  # 该市场没有这个数据


class ContentError(Exception):
    def __init__(self, reason: str, detail: str | None = None) -> None:
        super().__init__(detail or reason)
        self.reason = reason
        self.detail = detail


@dataclass(slots=True)
class NewsItem:
    id: str
    title: str
    summary: str | None = None
    source: str | None = None
    url: str | None = None
    published_at: datetime | None = None
    kind: str = "news"

    def to_dict(self) -> dict:
        return {
            "id": self.id,
            "kind": self.kind,
            "title": self.title,
            "summary": self.summary,
            "source": self.source,
            "url": self.url,
            "published_at": self.published_at.isoformat() if self.published_at else None,
        }


@dataclass(slots=True)
class RatingPeriod:
    period: str  # YYYY-MM
    strong_buy: int = 0
    buy: int = 0
    hold: int = 0
    sell: int = 0
    strong_sell: int = 0

    def to_dict(self) -> dict:
        return {
            "period": self.period,
            "strong_buy": self.strong_buy,
            "buy": self.buy,
            "hold": self.hold,
            "sell": self.sell,
            "strong_sell": self.strong_sell,
        }


@dataclass(slots=True)
class RatingAction:
    date: date | None = None
    firm: str | None = None
    from_grade: str | None = None
    to_grade: str | None = None
    action: str = "change"  # up | down | init | reiterate | maintain | change
    title: str | None = None
    url: str | None = None

    def to_dict(self) -> dict:
        return {
            "date": self.date.isoformat() if self.date else None,
            "firm": self.firm,
            "from_grade": self.from_grade,
            "to_grade": self.to_grade,
            "action": self.action,
            "title": self.title,
            "url": self.url,
        }


@dataclass(slots=True)
class RatingData:
    periods: list[RatingPeriod] = field(default_factory=list)
    actions: list[RatingAction] = field(default_factory=list)


@dataclass(slots=True)
class DividendItem:
    ex_date: date | None = None
    pay_date: date | None = None
    amount: Decimal = Decimal("0")

    def to_dict(self) -> dict:
        return {
            "ex_date": self.ex_date.isoformat() if self.ex_date else None,
            "pay_date": self.pay_date.isoformat() if self.pay_date else None,
            "amount": str(self.amount),
        }


@dataclass(slots=True)
class DividendData:
    currency: str | None = None
    frequency: str | None = None  # monthly | quarterly | semiannual | annual | irregular
    ttm_amount: Decimal | None = None
    items: list[DividendItem] = field(default_factory=list)


def infer_frequency(ex_dates: list[date], today: date) -> str | None:
    """按近 365 天的派息次数粗判频率（外部源没有统一的频率字段时用）。"""
    recent = [d for d in ex_dates if d and 0 <= (today - d).days <= 365]
    n = len(recent)
    if n >= 11:
        return "monthly"
    if 3 <= n <= 5:
        return "quarterly"
    if n == 2:
        return "semiannual"
    if n == 1:
        return "annual"
    if n == 0:
        return None
    return "irregular"


def sum_ttm(items: list[DividendItem], today: date) -> Decimal:
    total = Decimal("0")
    for it in items:
        if it.ex_date is not None and 0 <= (today - it.ex_date).days <= 365:
            total += it.amount
    return total