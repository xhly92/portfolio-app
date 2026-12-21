"""聚合计算纯函数单测（Decimal 精确运算 + 今日盈亏按市场分开的口径）。"""
from __future__ import annotations

from datetime import datetime, timedelta, timezone
from decimal import Decimal

import pytest

from app.services.portfolio_service import (
    HoldingView,
    compute_summary,
    convert_currency,
    merge_views_by_symbol,
    q2,
)

D = Decimal
FX = D("6.7038")
NOW = datetime(2026, 12, 19, 2, 0, tzinfo=timezone.utc)
TS = datetime(2026, 12, 18, 21, 0, 2, tzinfo=timezone.utc)


def v(symbol_key, *, qty, avg_cost, price, prev_close, ccy, sector, asset_type="STOCK", name=None, ts=TS, hid=None, pid=None):
    return HoldingView(
        holding_id=hid,
        portfolio_id=pid,
        symbol_key=symbol_key,
        market=symbol_key.split(":")[0],
        asset_type=asset_type,
        name=name or symbol_key,
        currency=ccy,
        sector=sector,
        quantity=D(str(qty)),
        avg_cost=D(str(avg_cost)),
        last_price=D(str(price)),
        prev_close=D(str(prev_close)),
        price_ts=ts,
        price_source="test",
    )


def demo_views() -> list[HoldingView]:
    return [
        v("US:NVDA", qty=150, avg_cost=90, price="141.22", prev_close="137.77", ccy="USD", sector="科技", name="英伟达"),
        v("CN:600519", qty=100, avg_cost=1450, price="1516.44", prev_close="1486.40", ccy="CNY", sector="消费", name="贵州茅台"),
        v("US:QQQ", qty=38, avg_cost=500, price="677.90", prev_close="667.39", ccy="USD", sector="宽基指数", asset_type="ETF", name="纳指100ETF"),
        v("US:TLT", qty=60, avg_cost=95, price="80.34", prev_close="80.25", ccy="USD", sector="债券", asset_type="ETF", name="美债ETF"),
    ]


def test_convert_currency():
    assert convert_currency(D("100"), "USD", "USD", FX) == D("100")
    assert convert_currency(D("100"), "USD", "CNY", FX) == D("100") * FX
    assert convert_currency(D("670.38"), "CNY", "USD", FX) == D("670.38") / FX
    with pytest.raises(ValueError):
        convert_currency(D("1"), "EUR", "USD", FX)


def test_demo_portfolio_summary_in_usd():
    s = compute_summary(demo_views(), display_currency="USD", fx_usd_cny=FX, market_status={"CN": False, "US": False}, now=NOW)

    nvda = D("150") * D("141.22")
    moutai_native = D("100") * D("1516.44")
    moutai_usd = moutai_native / FX
    qqq = D("38") * D("677.90")
    tlt = D("60") * D("80.34")
    total = nvda + moutai_usd + qqq + tlt
    cost = D("150") * D("90") + D("100") * D("1450") / FX + D("38") * D("500") + D("60") * D("95")

    assert s["display_currency"] == "USD"
    assert s["total_value"] == q2(total)
    assert s["total_cost"] == q2(cost)
    assert s["total_pnl"] == q2(total - cost)
    assert s["total_pnl_pct"] == q2((total - cost) / cost * 100)

    by_symbol = {h["symbol_key"]: h for h in s["holdings"]}
    assert by_symbol["US:NVDA"]["market_value"] == q2(nvda)
    assert by_symbol["US:NVDA"]["weight"] == q2(nvda / total * 100)
    assert by_symbol["US:NVDA"]["pnl_pct"] == q2((D("141.22") - D("90")) / D("90") * 100)  # +56.91%
    assert by_symbol["CN:600519"]["market_value"] == q2(moutai_native)  # 原生币种 CNY
    assert by_symbol["CN:600519"]["market_value_display"] == q2(moutai_usd)
    assert by_symbol["CN:600519"]["currency"] == "CNY"
    # 排序：按展示币种市值降序
    assert [h["symbol_key"] for h in s["holdings"]] == ["US:QQQ", "CN:600519", "US:NVDA", "US:TLT"]
    # 权重合计应约等于 100
    assert abs(sum(h["weight"] for h in s["holdings"]) - D("100")) <= D("0.05")


def test_today_pnl_is_reported_per_market_separately():
    s = compute_summary(demo_views(), display_currency="USD", fx_usd_cny=FX, market_status={}, now=NOW)
    today = {row["market"]: row for row in s["today_pnl"]}
    assert [row["market"] for row in s["today_pnl"]] == ["CN", "US"]

    cn_amount = D("100") * (D("1516.44") - D("1486.40"))
    assert today["CN"]["currency"] == "CNY"
    assert today["CN"]["amount"] == q2(cn_amount)  # 3004.00 CNY
    assert today["CN"]["pct"] == q2(cn_amount / (D("100") * D("1486.40")) * 100)  # +2.02%
    assert today["CN"]["amount_display"] == q2(cn_amount / FX)  # 仅折算展示，不与美股相加

    us_amount = (
        D("150") * (D("141.22") - D("137.77"))
        + D("38") * (D("677.90") - D("667.39"))
        + D("60") * (D("80.34") - D("80.25"))
    )
    us_prev = D("150") * D("137.77") + D("38") * D("667.39") + D("60") * D("80.25")
    assert today["US"]["currency"] == "USD"
    assert today["US"]["amount"] == q2(us_amount)  # 922.28 USD
    assert today["US"]["pct"] == q2(us_amount / us_prev * 100)
    assert today["US"]["amount_display"] == q2(us_amount)


def test_cny_display_is_inverse_conversion():
    usd = compute_summary(demo_views(), display_currency="USD", fx_usd_cny=FX, market_status={}, now=NOW)
    cny = compute_summary(demo_views(), display_currency="CNY", fx_usd_cny=FX, market_status={}, now=NOW)
    # 允许分位四舍五入带来的 ±0.05 误差（两种展示币种各自按原币种精确求和后再折算）
    assert abs(cny["total_value"] - usd["total_value"] * FX) <= D("0.05")
    # 权重与展示币种无关（允许 0.01 的舍入差）
    w_usd = {h["symbol_key"]: h["weight"] for h in usd["holdings"]}
    w_cny = {h["symbol_key"]: h["weight"] for h in cny["holdings"]}
    for k in w_usd:
        assert abs(w_usd[k] - w_cny[k]) <= D("0.01")
    # 今日盈亏两个市场各自原生币种，不随展示币种变化（仅 amount_display 折算到展示币种）
    core = lambda rows: [(r["market"], r["currency"], r["amount"], r["pct"]) for r in rows]
    assert core(usd["today_pnl"]) == core(cny["today_pnl"])


def test_health_warnings_for_demo_portfolio():
    s = compute_summary(demo_views(), display_currency="USD", fx_usd_cny=FX, market_status={}, now=NOW)
    health = s["health"]
    codes = [w["code"] for w in health["warnings"]]
    # NVDA 28.5% / 600519 30.4% 均超 25% → 两条红灯；债券仅 6.5% → 一条黄灯
    assert codes.count("SINGLE_STOCK_CONCENTRATION") == 2
    assert "DEFENSIVE_ASSETS_LOW" in codes
    assert "MARKET_CONCENTRATION" not in codes
    assert "SECTOR_CONCENTRATION" not in codes
    assert health["score"] == 70 and health["grade"] == "B"
    assert health["warnings"][0]["level"] == "red"  # 红灯排在前面


def test_allocation_breakdowns():
    s = compute_summary(demo_views(), display_currency="USD", fx_usd_cny=FX, market_status={"US": True, "CN": False}, now=NOW)
    alloc = s["allocation"]
    assert {i["key"] for i in alloc["by_asset_type"]} == {"STOCK", "ETF"}
    markets = {i["key"]: i for i in alloc["by_market"]}
    assert markets["US"]["label"] == "美股" and markets["US"]["is_open"] is True
    assert markets["CN"]["is_open"] is False
    assert {i["key"] for i in alloc["by_currency"]} == {"CNY", "USD"}
    sectors = {i["key"] for i in alloc["by_sector"]}
    assert sectors == {"科技", "消费", "宽基指数", "债券"}
    for key in ("by_asset_type", "by_market", "by_currency", "by_sector"):
        assert abs(sum(i["weight"] for i in alloc[key]) - D("100")) <= D("0.05")


def test_empty_portfolio_summary():
    s = compute_summary([], display_currency="USD", fx_usd_cny=FX, market_status={}, now=NOW)
    assert s["total_value"] == D("0.00")
    assert s["total_pnl_pct"] == D("0.00")
    assert s["today_pnl"] == []
    assert s["health"]["score"] is None
    assert s["holdings"] == []


def test_stale_flag():
    old_ts = NOW - timedelta(days=5)
    views = [v("US:NVDA", qty=1, avg_cost=1, price="141.22", prev_close="137.77", ccy="USD", sector="科技", ts=old_ts)]
    s = compute_summary(views, display_currency="USD", fx_usd_cny=FX, market_status={}, now=NOW)
    assert s["holdings"][0]["stale"] is True
    views2 = [v("US:NVDA", qty=1, avg_cost=1, price="141.22", prev_close="137.77", ccy="USD", sector="科技", ts=TS)]
    s2 = compute_summary(views2, display_currency="USD", fx_usd_cny=FX, market_status={}, now=NOW)
    assert s2["holdings"][0]["stale"] is False


def test_merge_views_by_symbol_weighted_average_cost():
    a = v("US:NVDA", qty=100, avg_cost=100, price="141.22", prev_close="137.77", ccy="USD", sector="科技", hid="h1", pid="p1")
    b = v("US:NVDA", qty=50, avg_cost=70, price="141.22", prev_close="137.77", ccy="USD", sector="科技", hid="h2", pid="p2")
    c = v("US:TLT", qty=10, avg_cost=95, price="80.34", prev_close="80.25", ccy="USD", sector="债券", asset_type="ETF", hid="h3", pid="p1")
    merged = {m.symbol_key: m for m in merge_views_by_symbol([a, b, c])}
    assert merged["US:NVDA"].quantity == D("150")
    assert merged["US:NVDA"].avg_cost == D("90")
    assert merged["US:NVDA"].portfolio_id is None
    assert merged["US:TLT"].quantity == D("10")


def test_zero_cost_does_not_divide_by_zero():
    views = [v("US:NVDA", qty=10, avg_cost=0, price="141.22", prev_close="137.77", ccy="USD", sector="科技")]
    s = compute_summary(views, display_currency="USD", fx_usd_cny=FX, market_status={}, now=NOW)
    assert s["total_pnl_pct"] == D("0.00")
    assert s["holdings"][0]["pnl_pct"] == D("0.00")