"""收益走势（日/周/月/年）：解析函数 + 曲线纯函数 + 新接口端到端（假数据源，不触网）。"""
from __future__ import annotations

from datetime import date, datetime, timedelta, timezone
from decimal import Decimal

import pytest

from app.services.performance_service import build_daily_curve, build_intraday_curve
from app.services.portfolio_service import HoldingView
from app.services.providers.eastmoney import (
    DailyBar,
    IntradaySeries,
    parse_kline_response,
    parse_suggest_response,
    parse_trends_response,
    to_eastmoney_secid,
)
from app.services.providers.fx_frankfurter import parse_range_response
from app.timeutil import TZ_SH

D = Decimal
AUTH = {"Authorization": "Bearer test-token"}


def _view(symbol_key: str, qty: str, price: str, prev_close: str, currency: str, avg_cost: str = "1") -> HoldingView:
    market, _, _ = symbol_key.partition(":")
    return HoldingView(
        holding_id=None,
        portfolio_id=None,
        symbol_key=symbol_key,
        market=market,
        asset_type="STOCK",
        name=symbol_key,
        currency=currency,
        sector=None,
        quantity=D(qty),
        avg_cost=D(avg_cost),
        last_price=D(price),
        prev_close=D(prev_close),
        price_ts=None,
    )


# --------------------------------------------------------------------------- 解析函数


def test_to_eastmoney_secid():
    assert to_eastmoney_secid("CN:600519") == "1.600519"
    assert to_eastmoney_secid("CN:510300") == "1.510300"
    assert to_eastmoney_secid("CN:000001") == "0.000001"
    assert to_eastmoney_secid("CN:300750") == "0.300750"
    assert to_eastmoney_secid("CN:830799") is None  # 北交所不支持
    assert to_eastmoney_secid("US:NVDA") is None  # 美股走搜索解析


def test_parse_kline_response():
    payload = {
        "data": {
            "klines": [
                "2026-12-10,1500.00,1516.44,1520.00,1490.00,12345",
                "2026-12-09,1480.00,1500.93,1510.00,1470.00,23456",
                "bad-row",
                "2026-12-08,0,0.000,0,0,0",
            ]
        }
    }
    bars = parse_kline_response(payload)
    assert [b.date for b in bars] == [date(2026, 12, 9), date(2026, 12, 10)]
    assert bars[0].close == D("1500.93")
    assert bars[1].close == D("1516.44")
    assert parse_kline_response({"data": None}) == []
    assert parse_kline_response({}) == []


def test_parse_trends_response():
    payload = {
        "data": {
            "preClose": 1490.0,
            "trends": [
                "2026-12-22 09:30,1500.00",
                "2026-12-22 09:31,1502.44",
                "garbage",
            ],
        }
    }
    s = parse_trends_response(payload)
    assert s is not None
    assert s.prev_close == D("1490.0")
    assert len(s.points) == 2
    assert s.points[0][0] == datetime(2026, 12, 22, 9, 30, tzinfo=TZ_SH)
    assert s.points[1][1] == D("1502.44")

    # 缺失 preClose 时用第一个点兜底
    s2 = parse_trends_response({"data": {"trends": ["2026-12-22 09:30,10.50"]}})
    assert s2 is not None and s2.prev_close == D("10.50")
    assert parse_trends_response({"data": {"trends": []}}) is None
    assert parse_trends_response({}) is None


def test_parse_suggest_response():
    payload = {
        "QuotationCodeTable": {
            "Data": [
                {"Code": "ANV", "QuoteID": "105.ANV", "MarketType": "7"},
                {"Code": "NVDA", "QuoteID": "105.NVDA", "MarketType": "7"},
                {"Code": "600519", "QuoteID": "1.600519", "MarketType": "1"},
            ]
        }
    }
    assert parse_suggest_response(payload, "nvda") == "105.NVDA"
    assert parse_suggest_response(payload, "VOOG") is None
    assert parse_suggest_response({}, "NVDA") is None


def test_parse_range_response():
    payload = {
        "base": "USD",
        "rates": {
            "2026-12-18": {"CNY": 6.7038},
            "2026-12-21": {"CNY": 6.7042},
            "bad": {"CNY": 7},
            "2026-12-22": {"CNY": 0},
        },
    }
    out = parse_range_response(payload)
    assert out == {date(2026, 12, 18): D("6.7038"), date(2026, 12, 21): D("6.7042")}


# --------------------------------------------------------------------------- 日线曲线（周/月/年）


def test_build_daily_curve_basic():
    # 成本：100*1500 = 150000 CNY；10*180*7 = 12600 CNY；合计 162600 CNY
    views = [
        _view("CN:600519", "100", "1540", "1500", "CNY", avg_cost="1500"),
        _view("US:NVDA", "10", "210", "200", "USD", avg_cost="180"),
    ]
    bars = {
        "CN:600519": [DailyBar(date(2026, 12, 2), D("1400")), DailyBar(date(2026, 12, 8), D("1470")), DailyBar(date(2026, 12, 10), D("1540"))],
        "US:NVDA": [DailyBar(date(2026, 12, 2), D("180")), DailyBar(date(2026, 12, 8), D("190")), DailyBar(date(2026, 12, 9), D("200")), DailyBar(date(2026, 12, 10), D("210"))],
    }
    fx = {date(2026, 12, 1): D("7.0"), date(2026, 12, 10): D("7.0")}

    out = build_daily_curve(
        views, bars, fx, D("7.0"),
        currency="CNY", range_key="week", today=date(2026, 12, 10),
    )

    # 基准 = 持仓成本 162600（不是窗口起点市值）；点 = 近 7 天窗口内的交易日
    assert out["base_value"] == D("162600.00")
    assert out["start_date"] == "2026-12-08"
    assert out["end_date"] == "2026-12-10"
    assert [p["label"] for p in out["points"]] == ["2026-12-08", "2026-12-09", "2026-12-10"]
    # 12-08: 100*1470 + 10*190*7 = 160300 → -1.41%
    assert out["points"][0]["value"] == D("160300.00")
    assert out["points"][0]["return_pct"] == D("-1.41")
    # 12-09: 100*1470 + 10*200*7 = 161000 → -0.98%
    assert out["points"][1]["value"] == D("161000.00")
    assert out["points"][1]["return_pct"] == D("-0.98")
    # 12-10: 100*1540 + 10*210*7 = 168700 → +3.75%
    assert out["points"][2]["value"] == D("168700.00")
    assert out["points"][2]["return_pct"] == D("3.75")
    assert out["range_return"] == D("6100.00")
    assert out["range_return_pct"] == D("3.75")


def test_build_daily_curve_fx_effect_and_missing_bars():
    # 美股持仓、CNY 计价、成本按最新汇率 7.2 折算：成本 = 10*100*7.2 = 7200
    views = [_view("US:NVDA", "10", "100", "100", "USD", avg_cost="100")]
    bars = {"US:NVDA": [DailyBar(date(2026, 12, 1), D("100")), DailyBar(date(2026, 12, 2), D("100"))]}
    fx = {date(2026, 12, 1): D("7.0"), date(2026, 12, 2): D("7.2")}
    out = build_daily_curve(views, bars, fx, D("7.2"), currency="CNY", range_key="week", today=date(2026, 12, 3))
    assert out["base_value"] == D("7200.00")
    assert out["points"][0]["value"] == D("7000.00")  # 12-01 按历史汇率 7.0
    assert out["points"][0]["return_pct"] == D("-2.78")  # 7000/7200 - 1
    assert out["points"][-1]["value"] == D("7200.00")
    assert out["range_return_pct"] == D("0.00")

    # 标的没有任何历史日线 → 用最新价兜底成平线（取今天一个点），收益率按成本仍为 0
    views2 = [_view("US:TLT", "10", "80", "80", "USD", avg_cost="80")]
    out2 = build_daily_curve(views2, {}, {}, D("7.0"), currency="USD", range_key="month", today=date(2026, 12, 3))
    assert [p["label"] for p in out2["points"]] == ["2026-12-03"]
    assert out2["range_return_pct"] == D("0.00")
    assert all(p["return_pct"] == D("0.00") for p in out2["points"])

    # 空持仓
    out3 = build_daily_curve([], {}, {}, D("7.0"), currency="CNY", range_key="week", today=date(2026, 12, 3))
    assert out3["points"] == []
    assert out3["range_return_pct"] == D("0.00")


def test_build_daily_curve_cost_basis_and_realized_pnl():
    # 成本 1*100 = 100；已实现盈亏 5 计入分子（与首页「累计总收益」同口径）
    views = [_view("CN:600519", "1", "1210", "1100", "CNY", avg_cost="100")]
    bars = {
        "CN:600519": [
            DailyBar(date(2026, 12, 9), D("1100")),
            DailyBar(date(2026, 12, 10), D("1210")),
        ]
    }
    out = build_daily_curve(
        views, bars, {}, D("7.0"),
        currency="CNY", range_key="week", today=date(2026, 12, 10), realized_pnl=D("50"),
    )
    assert out["base_value"] == D("100.00")
    assert out["points"][0]["return_pct"] == D("1050.00")  # (1100+50)/100 - 1
    assert out["points"][1]["return_pct"] == D("1160.00")  # (1210+50)/100 - 1
    assert out["range_return"] == D("1160.00")  # 1210 + 50 - 100
    assert out["range_return_pct"] == D("1160.00")


def test_build_daily_curve_month_and_year_windows():
    bars = {
        "CN:600519": [
            DailyBar(date(2025, 12, 1), D("100")),
            DailyBar(date(2025, 12, 22), D("110")),
            DailyBar(date(2026, 11, 20), D("118")),
            DailyBar(date(2026, 11, 25), D("120")),
            DailyBar(date(2026, 12, 20), D("130")),
        ]
    }
    views = [_view("CN:600519", "1", "130", "130", "CNY", avg_cost="100")]
    month = build_daily_curve(views, bars, {}, D("7.0"), currency="CNY", range_key="month", today=date(2026, 12, 22))
    # 近 30 天 = 11-22 之后，只含窗口内交易日；收益率相对成本 100
    assert [p["label"] for p in month["points"]] == ["2026-11-25", "2026-12-20"]
    assert month["start_date"] == "2026-11-25"
    assert month["end_date"] == "2026-12-20"
    assert month["range_return_pct"] == D("30.00")  # 130/100 - 1

    year = build_daily_curve(views, bars, {}, D("7.0"), currency="CNY", range_key="year", today=date(2026, 12, 22))
    assert [p["label"] for p in year["points"]] == ["2025-12-22", "2026-11-20", "2026-11-25", "2026-12-20"]
    assert year["points"][0]["return_pct"] == D("10.00")  # 110/100 - 1
    assert year["start_date"] == "2025-12-22"
    assert year["range_return_pct"] == D("30.00")


# --------------------------------------------------------------------------- 分时曲线（日）


def test_build_intraday_curve_basic():
    # 成本 = 昨收：100*1490 + 10*190*7 = 162300
    views = [
        _view("CN:600519", "100", "1510", "1490", "CNY", avg_cost="1490"),
        _view("US:NVDA", "10", "200", "190", "USD", avg_cost="190"),
    ]
    cn_start = datetime(2026, 12, 22, 9, 30, tzinfo=TZ_SH)
    us_start = datetime(2026, 12, 21, 22, 30, tzinfo=TZ_SH)
    intraday = {
        "CN:600519": IntradaySeries(
            prev_close=D("1490"),
            points=[(cn_start, D("1500")), (cn_start.replace(hour=10, minute=0), D("1510"))],
        ),
        "US:NVDA": IntradaySeries(
            prev_close=D("190"),
            points=[(us_start, D("190")), (datetime(2026, 12, 22, 5, 0, tzinfo=TZ_SH), D("200"))],
        ),
    }
    now = datetime(2026, 12, 22, 10, 0, tzinfo=TZ_SH)
    out = build_intraday_curve(views, intraday, D("7.0"), currency="CNY", now=now)

    assert out["base_value"] == D("162300.00")
    assert out["range"] == "day"
    assert out["points"][0]["label"] == "22:30"
    assert out["points"][0]["return_pct"] == D("0.00")
    assert out["points"][-1]["label"] == "10:00"
    # 末日：100*1510 + 10*200*7 = 165000 → +1.66%
    assert out["points"][-1]["value"] == D("165000.00")
    assert out["points"][-1]["return_pct"] == D("1.66")
    assert out["range_return"] == D("2700.00")
    assert out["range_return_pct"] == D("1.66")
    # 点数受 MAX_INTRADAY_POINTS 控制（690 分钟 / 240 ≈ 3 分钟一步）
    assert len(out["points"]) <= 245


def test_build_intraday_curve_cost_basis_and_realized():
    # 成本 100*10 = 1000 CNY（低于昨收 1200），已实现盈亏 100 计入分子
    views = [_view("CN:600519", "10", "1250", "1200", "CNY", avg_cost="100")]
    start = datetime(2026, 12, 22, 9, 30, tzinfo=TZ_SH)
    intraday = {
        "CN:600519": IntradaySeries(
            prev_close=D("1200"),
            points=[(start, D("1200")), (start + timedelta(minutes=30), D("1250"))],
        )
    }
    now = datetime(2026, 12, 22, 10, 0, tzinfo=TZ_SH)
    out = build_intraday_curve(
        views, intraday, D("7.0"), currency="CNY", now=now, realized_pnl=D("100")
    )
    assert out["base_value"] == D("1000.00")
    # 开盘：(12000 + 100) / 1000 - 1 = +1110%
    assert out["points"][0]["return_pct"] == D("1110.00")
    # 10:00：(12500 + 100) / 1000 - 1 = +1160%
    assert out["points"][-1]["return_pct"] == D("1160.00")
    assert out["range_return"] == D("11600.00")


def test_build_intraday_curve_empty_and_fallback():
    assert build_intraday_curve([], {}, D("7.0"), currency="CNY", now=datetime.now(TZ_SH))["points"] == []

    # 没有任何分时数据 → 空曲线
    views = [_view("US:NVDA", "10", "200", "190", "USD")]
    out = build_intraday_curve(views, {}, D("7.0"), currency="USD", now=datetime(2026, 12, 22, 10, 0, tzinfo=TZ_SH))
    assert out["points"] == []
    assert out["range_return_pct"] == D("0.00")


# --------------------------------------------------------------------------- API 端到端


async def test_performance_curve_api(client):
    r = await client.post("/api/v1/portfolios", json={"name": "走势组合", "base_currency": "USD"}, headers=AUTH)
    assert r.status_code == 201
    pid = r.json()["id"]
    # 成本低于市价，四档收益率均为正
    for sym, qty, cost in [("US:NVDA", "10", "120"), ("CN:600519", "100", "1400")]:
        r = await client.post(
            f"/api/v1/portfolios/{pid}/holdings",
            json={"symbol_key": sym, "quantity": qty, "avg_cost": cost},
            headers=AUTH,
        )
        assert r.status_code == 200, r.text

    for rng in ("day", "week", "month", "year"):
        r = await client.get(
            "/api/v1/portfolios/performance/curve",
            params={"portfolio_id": pid, "range": rng, "currency": "USD"},
            headers=AUTH,
        )
        assert r.status_code == 200, r.text
        body = r.json()
        assert body["range"] == rng
        assert body["currency"] == "USD"
        assert body["estimated"] is True
        assert body["points"], rng
        assert set(body["points"][0]) == {"label", "value", "return_pct"}
        # 收益率以持仓成本价为基准：末点收益率 = 汇总收益率
        assert Decimal(body["range_return_pct"]) == Decimal(body["points"][-1]["return_pct"])
        # 期末市值 > 成本 → 累计收益为正
        assert Decimal(body["range_return_pct"]) > 0
        assert Decimal(body["base_value"]) > 0

    # 不传 portfolio_id = 全部资产；不传 currency 用 CNY
    r = await client.get("/api/v1/portfolios/performance/curve", params={"range": "week"}, headers=AUTH)
    assert r.status_code == 200
    body = r.json()
    assert body["portfolio_id"] is None
    assert body["currency"] == "CNY"
    assert body["points"]

    # 不存在的组合 → 404；非法 range → 422；未鉴权 → 401
    r = await client.get(
        "/api/v1/portfolios/performance/curve",
        params={"portfolio_id": "00000000-0000-0000-0000-000000000099", "range": "week"},
        headers=AUTH,
    )
    assert r.status_code == 404
    r = await client.get("/api/v1/portfolios/performance/curve", params={"range": "foo"}, headers=AUTH)
    assert r.status_code == 422
    r = await client.get("/api/v1/portfolios/performance/curve", params={"range": "week"})
    assert r.status_code == 401


async def test_performance_curve_api_default_currency_uses_portfolio_base(client):
    r = await client.post("/api/v1/portfolios", json={"name": "人民币组合", "base_currency": "CNY"}, headers=AUTH)
    pid = r.json()["id"]
    r = await client.post(
        f"/api/v1/portfolios/{pid}/holdings",
        json={"symbol_key": "CN:600519", "quantity": "100", "avg_cost": "1450"},
        headers=AUTH,
    )
    assert r.status_code == 200
    r = await client.get(
        "/api/v1/portfolios/performance/curve", params={"portfolio_id": pid, "range": "month"}, headers=AUTH
    )
    assert r.status_code == 200
    assert r.json()["currency"] == "CNY"
    assert r.json()["range"] == "month"