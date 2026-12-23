"""持仓今日涨跌与贡献字段单测。"""
from __future__ import annotations

from datetime import datetime, timezone
from decimal import Decimal

from app.services.portfolio_service import HoldingView, compute_summary

D = Decimal
FX = D("6.7038")
NOW = datetime(2026, 12, 19, 2, 0, tzinfo=timezone.utc)
TS = datetime(2026, 12, 18, 21, 0, 2, tzinfo=timezone.utc)


def _v(symbol_key, *, qty, avg_cost, price, prev_close, ccy, name):
    return HoldingView(
        holding_id=None,
        portfolio_id=None,
        symbol_key=symbol_key,
        market=symbol_key.split(":")[0],
        asset_type="STOCK",
        name=name,
        currency=ccy,
        sector="科技",
        quantity=D(str(qty)),
        avg_cost=D(str(avg_cost)),
        last_price=D(str(price)),
        prev_close=D(str(prev_close)),
        price_ts=TS,
        price_source="test",
    )


def _views():
    return [
        _v("US:NVDA", qty=100, avg_cost=100, price="141.22", prev_close="137.77", ccy="USD", name="英伟达"),
        _v("CN:600519", qty=100, avg_cost=1450, price="1516.44", prev_close="1486.40", ccy="CNY", name="贵州茅台"),
    ]


def _find(s, key):
    return next(h for h in s["holdings"] if h["symbol_key"] == key)


def test_holding_today_fields_and_contribution_cny():
    s = compute_summary(_views(), display_currency="CNY", fx_usd_cny=FX, market_status={"CN": False, "US": False}, now=NOW)

    nvda = _find(s, "US:NVDA")
    # 每股涨跌额 = 141.22 - 137.77 = 3.45
    assert nvda["today_change"] == D("3.4500")
    assert nvda["today_pnl"] == D("345.00")
    assert nvda["today_pnl_pct"] == D("2.50")
    # 折算今日盈亏 = 345 * 6.7038 = 2312.811
    assert nvda["today_pnl_display"] == D("2312.81")

    mt = _find(s, "CN:600519")
    assert mt["today_change"] == D("30.0400")
    assert mt["today_pnl"] == D("3004.00")
    assert mt["today_pnl_display"] == D("3004.00")

    # 昨日总市值（展示币种 CNY）= 100*137.77*FX + 100*1486.40
    prev = D("100") * D("137.77") * FX + D("100") * D("1486.40")
    assert s["prev_value_display"] == prev.quantize(D("0.01"))

    # 贡献（百分点）= today_pnl_display / prev_value_display * 100
    assert nvda["today_contribution_pct"] == (nvda["today_pnl_display"] / s["prev_value_display"] * 100).quantize(D("0.01"))
    assert mt["today_contribution_pct"] == (D("3004.00") / s["prev_value_display"] * 100).quantize(D("0.01"))
    # 两只持仓贡献之和 ≈ 组合今日收益率（展示币种折算口径，允许四舍五入误差 0.02 个点）
    total_pct = (nvda["today_pnl_display"] + mt["today_pnl_display"]) / s["prev_value_display"] * 100
    diff = abs((nvda["today_contribution_pct"] + mt["today_contribution_pct"]) - total_pct)
    assert diff <= D("0.02")


def test_holding_today_fields_in_usd_display():
    s = compute_summary(_views(), display_currency="USD", fx_usd_cny=FX, market_status={}, now=NOW)
    mt = _find(s, "CN:600519")
    # 3004 CNY / 6.7038 = 448.10 USD
    assert mt["today_pnl_display"] == D("448.10")
    assert mt["today_pnl"] == D("3004.00")  # 原币种不变
    # 昨日总市值（USD）
    prev_usd = D("100") * D("137.77") + D("100") * D("1486.40") / FX
    assert s["prev_value_display"] == prev_usd.quantize(D("0.01"))
    assert mt["today_contribution_pct"] == (D("448.10") / s["prev_value_display"] * 100).quantize(D("0.01"))


def test_today_fields_zero_when_no_prev_close():
    views = [_v("US:NVDA", qty=100, avg_cost=100, price="141.22", prev_close="0", ccy="USD", name="英伟达")]
    s = compute_summary(views, display_currency="USD", fx_usd_cny=FX, market_status={}, now=NOW)
    h = s["holdings"][0]
    assert h["today_change"] == D("0.0000")
    assert h["today_pnl"] == D("0.00")
    assert h["today_pnl_pct"] == D("0.00")
    assert h["today_pnl_display"] == D("0.00")
    assert h["today_contribution_pct"] == D("0.00")
    assert s["prev_value_display"] == D("0.00")