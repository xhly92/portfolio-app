"""持仓风险提醒（Warnings）：确定性规则，不参与健康分扣分。

与 `scoring.py` 的体检预警（R1–R4，带扣分）区分：
- 体检预警回答「组合结构是否健康」；
- 这里的 alert 回答「今天/近期这只持仓有没有需要留意的事」，`deducted` 恒为 0，不影响健康分。

规则（阈值集中在 `AlertConfig`）：
- POSITION_DAY_DROP  黄灯：单只持仓当日跌幅 ≥ day_drop_pct
- POSITION_LOSS_WARN 黄灯：累计浮亏 ≥ loss_warn_pct
- POSITION_LOSS_DEEP 红灯：累计浮亏 ≥ loss_red_pct
- PRICE_STALE        黄灯：行情过期（沿用持仓行的 stale 标记）
- EARNINGS_SOON      黄灯：未来 N 天内有财报日（仅当数据源可用时，事件由调用方传入）
- EX_DIVIDEND_SOON   信息：未来 N 天内除息（仅当数据源可用时）
"""
from __future__ import annotations

from dataclasses import dataclass, field
from datetime import date, timedelta
from decimal import Decimal

LEVEL_ORDER = {"red": 0, "yellow": 1, "info": 2}


@dataclass(frozen=True)
class AlertConfig:
    day_drop_pct: Decimal = Decimal("5")
    loss_warn_pct: Decimal = Decimal("15")
    loss_red_pct: Decimal = Decimal("25")
    earnings_within_days: int = 7
    ex_dividend_within_days: int = 7


DEFAULT_ALERT_CONFIG = AlertConfig()


@dataclass(slots=True)
class AlertItem:
    code: str
    level: str  # red / yellow / info
    title: str
    message: str
    symbols: list[str] = field(default_factory=list)
    source: str = "alert"

    def to_dict(self) -> dict:
        return {
            "code": self.code,
            "level": self.level,
            "title": self.title,
            "message": self.message,
            "symbols": self.symbols,
            "source": self.source,
        }


def _to_decimal(value) -> Decimal | None:
    if value is None:
        return None
    try:
        return Decimal(str(value))
    except Exception:
        return None


def _to_date(value) -> date | None:
    if value is None:
        return None
    if isinstance(value, date):
        return value
    try:
        return date.fromisoformat(str(value)[:10])
    except ValueError:
        return None


def evaluate_alerts(
    holdings: list[dict],
    *,
    events: dict[str, dict] | None = None,
    today: date | None = None,
    config: AlertConfig = DEFAULT_ALERT_CONFIG,
) -> list[AlertItem]:
    """holdings：compute_summary 产出的持仓行（使用 name/symbol_key/symbol/today_pnl_pct/pnl_pct/stale）。

    events：{symbol_key: {"earnings_date": date|str, "ex_dividend_date": date|str}}（可缺省）。
    """
    events = events or {}
    today = today or date.today()
    alerts: list[AlertItem] = []

    for h in holdings:
        symbol_key = h.get("symbol_key") or ""
        symbol = h.get("symbol") or symbol_key.split(":", 1)[-1]
        name = h.get("name") or symbol

        today_pct = _to_decimal(h.get("today_pnl_pct"))
        if today_pct is not None and today_pct <= -config.day_drop_pct:
            alerts.append(
                AlertItem(
                    code="POSITION_DAY_DROP",
                    level="yellow",
                    title="单日跌幅较大",
                    message=f"{name}（{symbol}）今日下跌 {abs(today_pct):.1f}%",
                    symbols=[symbol_key],
                )
            )

        pnl_pct = _to_decimal(h.get("pnl_pct"))
        if pnl_pct is not None:
            if pnl_pct <= -config.loss_red_pct:
                alerts.append(
                    AlertItem(
                        code="POSITION_LOSS_DEEP",
                        level="red",
                        title="持仓浮亏较深",
                        message=f"{name}（{symbol}）累计浮亏 {abs(pnl_pct):.1f}%，请复核持有逻辑",
                        symbols=[symbol_key],
                    )
                )
            elif pnl_pct <= -config.loss_warn_pct:
                alerts.append(
                    AlertItem(
                        code="POSITION_LOSS_WARN",
                        level="yellow",
                        title="持仓浮亏扩大",
                        message=f"{name}（{symbol}）累计浮亏 {abs(pnl_pct):.1f}%",
                        symbols=[symbol_key],
                    )
                )

        if bool(h.get("stale")):
            alerts.append(
                AlertItem(
                    code="PRICE_STALE",
                    level="yellow",
                    title="行情已过期",
                    message=f"{name}（{symbol}）的最新价不是近期行情，盈亏仅供参考",
                    symbols=[symbol_key],
                )
            )

        ev = events.get(symbol_key) or {}
        earnings_date = _to_date(ev.get("earnings_date"))
        if earnings_date is not None and today <= earnings_date <= today + timedelta(days=config.earnings_within_days):
            alerts.append(
                AlertItem(
                    code="EARNINGS_SOON",
                    level="yellow",
                    title="财报临近",
                    message=f"{name}（{symbol}）将于 {earnings_date.isoformat()} 发布财报",
                    symbols=[symbol_key],
                )
            )
        ex_date = _to_date(ev.get("ex_dividend_date"))
        if ex_date is not None and today <= ex_date <= today + timedelta(days=config.ex_dividend_within_days):
            amount = ev.get("ex_dividend_amount")
            detail = f"，每股派息 {amount}" if amount not in (None, "") else ""
            alerts.append(
                AlertItem(
                    code="EX_DIVIDEND_SOON",
                    level="info",
                    title="即将除息",
                    message=f"{name}（{symbol}）将于 {ex_date.isoformat()} 除息{detail}",
                    symbols=[symbol_key],
                )
            )

    alerts.sort(key=lambda a: (LEVEL_ORDER.get(a.level, 9), a.symbols[0] if a.symbols else "", a.code))
    return alerts