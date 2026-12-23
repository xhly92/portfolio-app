"""持仓风险提醒（alerts）纯函数单测。"""
from __future__ import annotations

from datetime import date
from decimal import Decimal

from app.services.alerts import AlertConfig, evaluate_alerts


def _h(symbol_key="US:NVDA", *, today_pnl_pct="0", pnl_pct="0", stale=False, name="英伟达"):
    return {
        "symbol_key": symbol_key,
        "symbol": symbol_key.split(":", 1)[1],
        "name": name,
        "today_pnl_pct": Decimal(today_pnl_pct),
        "pnl_pct": Decimal(pnl_pct),
        "stale": stale,
    }


TODAY = date(2026, 12, 21)


def test_no_alerts_for_normal_holding():
    assert evaluate_alerts([_h(today_pnl_pct="2.5", pnl_pct="40")], today=TODAY) == []


def test_day_drop_alert_threshold():
    assert evaluate_alerts([_h(today_pnl_pct="-4.99")], today=TODAY) == []
    alerts = evaluate_alerts([_h(today_pnl_pct="-5")], today=TODAY)
    assert [a.code for a in alerts] == ["POSITION_DAY_DROP"]
    assert alerts[0].level == "yellow"
    assert "5.0%" in alerts[0].message


def test_loss_warn_and_deep_levels():
    warn = evaluate_alerts([_h(pnl_pct="-15")], today=TODAY)
    assert [(a.code, a.level) for a in warn] == [("POSITION_LOSS_WARN", "yellow")]

    deep = evaluate_alerts([_h(pnl_pct="-25")], today=TODAY)
    assert [(a.code, a.level) for a in deep] == [("POSITION_LOSS_DEEP", "red")]


def test_stale_price_alert():
    alerts = evaluate_alerts([_h(stale=True)], today=TODAY)
    assert [a.code for a in alerts] == ["PRICE_STALE"]


def test_earnings_and_ex_dividend_events():
    events = {
        "US:NVDA": {"earnings_date": date(2026, 12, 25), "ex_dividend_date": date(2026, 12, 23), "ex_dividend_amount": "0.01"}
    }
    alerts = evaluate_alerts([_h()], events=events, today=TODAY)
    assert [a.code for a in alerts] == ["EARNINGS_SOON", "EX_DIVIDEND_SOON"]  # yellow 在前，info 在后
    assert alerts[0].level == "yellow" and "2026-12-25" in alerts[0].message
    assert alerts[1].level == "info" and "0.01" in alerts[1].message


def test_events_out_of_window_ignored():
    events = {"US:NVDA": {"earnings_date": date(2027, 1, 5), "ex_dividend_date": date(2026, 12, 20)}}
    assert evaluate_alerts([_h()], events=events, today=TODAY) == []


def test_sort_red_first_and_config_override():
    holdings = [
        _h("US:AAA", pnl_pct="-20", name="A"),
        _h("US:BBB", pnl_pct="-30", name="B"),
        _h("US:CCC", today_pnl_pct="-6", name="C"),
    ]
    alerts = evaluate_alerts(holdings, today=TODAY)
    assert alerts[0].code == "POSITION_LOSS_DEEP" and alerts[0].symbols == ["US:BBB"]  # 红灯置顶
    assert [a.code for a in alerts[1:]] == ["POSITION_LOSS_WARN", "POSITION_DAY_DROP"]

    # 自定义阈值：单日跌幅阈值放宽到 2% → CCC 也触发
    cfg = AlertConfig(day_drop_pct=Decimal("2"))
    codes = [a.code for a in evaluate_alerts([_h(today_pnl_pct="-3")], today=TODAY, config=cfg)]
    assert codes == ["POSITION_DAY_DROP"]