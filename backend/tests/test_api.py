"""API 端到端测试：SQLite 临时库 + 假行情源/假汇率源/假搜索源，不触网。"""
from __future__ import annotations

from decimal import Decimal

import pytest

from app.services.portfolio_service import q2

D = Decimal
FX = D("6.7038")
AUTH = {"Authorization": "Bearer test-token"}


@pytest.mark.parametrize(
    "method,path",
    [
        ("GET", "/api/v1/portfolios"),
        ("GET", "/api/v1/portfolios/overview"),
        ("GET", "/api/v1/assets/search?q=nvda"),
        ("GET", "/api/v1/market/status"),
        ("POST", "/api/v1/market/refresh"),
    ],
)
async def test_requires_valid_token(client, method, path):
    r = await client.request(method, path)
    assert r.status_code == 401
    r = await client.request(method, path, headers={"Authorization": "Bearer wrong"})
    assert r.status_code == 401


async def test_full_user_flow(client, fake_provider):
    # ---------- 组合 CRUD
    r = await client.post("/api/v1/portfolios", json={"name": "美股长持", "base_currency": "USD"}, headers=AUTH)
    assert r.status_code == 201
    p1 = r.json()["id"]
    r = await client.post("/api/v1/portfolios", json={"name": "A股红利", "base_currency": "CNY"}, headers=AUTH)
    assert r.status_code == 201
    p2 = r.json()["id"]

    r = await client.patch(f"/api/v1/portfolios/{p2}", json={"name": "A股核心"}, headers=AUTH)
    assert r.status_code == 200 and r.json()["name"] == "A股核心"

    # 空组合汇总不报错
    r = await client.get(f"/api/v1/portfolios/{p1}/summary", headers=AUTH)
    assert r.status_code == 200
    empty = r.json()
    assert Decimal(empty["total_value"]) == 0
    assert empty["health"]["score"] is None
    assert empty["display_currency"] == "USD"  # 默认用组合基准币种

    # ---------- 搜索（带报价）
    r = await client.get("/api/v1/assets/search", params={"q": "nvda"}, headers=AUTH)
    assert r.status_code == 200
    items = r.json()["items"]
    assert items[0]["symbol_key"] == "US:NVDA"
    assert items[0]["last_price"] == "141.22"
    assert items[0]["pct_chg"] == "2.50"

    r = await client.get("/api/v1/assets/search", params={"q": "茅台"}, headers=AUTH)
    assert r.json()["items"][0]["name"] == "贵州茅台"

    # ---------- 添加持仓（同标的二次添加 → 加权平均成本合并）
    r = await client.post(f"/api/v1/portfolios/{p1}/holdings", json={"symbol_key": "US:NVDA", "quantity": "100", "avg_cost": "100"}, headers=AUTH)
    assert r.status_code == 200
    assert r.json()["merged"] is False
    r = await client.post(f"/api/v1/portfolios/{p1}/holdings", json={"symbol_key": "us:nvda", "quantity": "50", "avg_cost": "70"}, headers=AUTH)
    body = r.json()
    assert body["merged"] is True
    assert Decimal(body["holding"]["quantity"]) == D("150")
    assert Decimal(body["holding"]["avg_cost"]) == D("90")  # (100*100 + 50*70) / 150
    nvda_holding_id = body["holding"]["id"]

    for sym, qty, cost in [("US:QQQ", "38", "500"), ("US:TLT", "60", "95")]:
        r = await client.post(f"/api/v1/portfolios/{p1}/holdings", json={"symbol_key": sym, "quantity": qty, "avg_cost": cost}, headers=AUTH)
        assert r.status_code == 200, r.text
    r = await client.post(f"/api/v1/portfolios/{p1}/holdings", json={"symbol_key": "CN:600519", "quantity": "100", "avg_cost": "1450"}, headers=AUTH)
    assert r.status_code == 200

    # 无法识别的标的 → 404
    r = await client.post(f"/api/v1/portfolios/{p1}/holdings", json={"symbol_key": "US:ZZZZ", "quantity": "1", "avg_cost": "1"}, headers=AUTH)
    assert r.status_code == 404
    # 非法数量/代码 → 422
    r = await client.post(f"/api/v1/portfolios/{p1}/holdings", json={"symbol_key": "US:NVDA", "quantity": "-1", "avg_cost": "1"}, headers=AUTH)
    assert r.status_code == 422
    r = await client.post(f"/api/v1/portfolios/{p1}/holdings", json={"symbol_key": "nvda", "quantity": "1", "avg_cost": "1"}, headers=AUTH)
    assert r.status_code == 422

    # ---------- 单组合汇总（USD）
    r = await client.get(f"/api/v1/portfolios/{p1}/summary", params={"currency": "USD"}, headers=AUTH)
    assert r.status_code == 200, r.text
    s = r.json()
    nvda = D("150") * D("141.22")
    moutai_native = D("100") * D("1516.44")
    qqq = D("38") * D("677.90")
    tlt = D("60") * D("80.34")
    total = nvda + moutai_native / FX + qqq + tlt
    assert Decimal(s["total_value"]) == q2(total)
    assert Decimal(s["fx"]["usd_cny"]) == FX
    assert s["display_currency"] == "USD"
    assert len(s["market_status"]) == 2

    today = {row["market"]: row for row in s["today_pnl"]}
    assert Decimal(today["CN"]["amount"]) == D("3004.00")
    assert today["CN"]["currency"] == "CNY"
    assert Decimal(today["US"]["amount"]) == D("922.28")
    assert today["US"]["currency"] == "USD"

    holdings = {h["symbol_key"]: h for h in s["holdings"]}
    assert set(holdings) == {"US:NVDA", "CN:600519", "US:QQQ", "US:TLT"}
    assert holdings["CN:600519"]["name"] == "贵州茅台"
    assert holdings["CN:600519"]["currency"] == "CNY"
    assert holdings["US:TLT"]["asset_type"] == "ETF"
    assert holdings["US:TLT"]["sector"] == "债券"
    assert holdings["US:NVDA"]["sector"] == "科技"
    assert holdings["CN:600519"]["sector"] == "消费"
    assert holdings["US:QQQ"]["sector"] == "宽基指数"
    assert holdings["US:NVDA"]["price_source"] == "fake"

    health = s["health"]
    codes = [w["code"] for w in health["warnings"]]
    assert codes.count("SINGLE_STOCK_CONCENTRATION") == 2
    assert "DEFENSIVE_ASSETS_LOW" in codes
    assert health["score"] == 70 and health["grade"] == "B"

    # ---------- 修改持仓
    r = await client.put(f"/api/v1/portfolios/{p1}/holdings/{nvda_holding_id}", json={"quantity": "120"}, headers=AUTH)
    assert r.status_code == 200
    assert Decimal(r.json()["holding"]["quantity"]) == D("120")
    assert Decimal(r.json()["holding"]["avg_cost"]) == D("90")

    # ---------- 标的详情 + 手动修正行业
    r = await client.get("/api/v1/assets/CN:600519", headers=AUTH)
    assert r.status_code == 200 and r.json()["name"] == "贵州茅台"
    r = await client.patch("/api/v1/assets/CN:600519", json={"sector": "白酒"}, headers=AUTH)
    assert r.status_code == 200
    assert r.json()["sector"] == "白酒" and r.json()["sector_source"] == "manual"
    r = await client.get(f"/api/v1/portfolios/{p1}/summary", headers=AUTH)
    assert {h["symbol_key"]: h for h in r.json()["holdings"]}["CN:600519"]["sector"] == "白酒"
    r = await client.get("/api/v1/assets/HK:00700", headers=AUTH)
    assert r.status_code == 422
    r = await client.get("/api/v1/assets/US:UNKNOWN", headers=AUTH)
    assert r.status_code == 404

    # ---------- 全部资产概览（跨组合合并同一标的）
    r = await client.post(f"/api/v1/portfolios/{p2}/holdings", json={"symbol_key": "CN:600519", "quantity": "100", "avg_cost": "1400"}, headers=AUTH)
    assert r.status_code == 200
    r = await client.get("/api/v1/portfolios/overview", params={"currency": "USD"}, headers=AUTH)
    assert r.status_code == 200, r.text
    ov = r.json()
    merged = {h["symbol_key"]: h for h in ov["holdings"]}
    assert Decimal(merged["CN:600519"]["quantity"]) == D("200")
    assert Decimal(merged["CN:600519"]["avg_cost"]) == D("1425")  # (1450+1400)/2
    assert merged["CN:600519"]["id"] is None
    assert {p["name"] for p in ov["portfolios"]} == {"美股长持", "A股核心"}
    p1_brief = next(p for p in ov["portfolios"] if p["id"] == p1)
    assert p1_brief["holdings_count"] == 4
    assert Decimal(ov["total_value"]) == q2(
        D("120") * D("141.22") + D("200") * D("1516.44") / FX + qqq + tlt
    )

    # ---------- 组合列表
    r = await client.get("/api/v1/portfolios", params={"currency": "USD"}, headers=AUTH)
    assert r.status_code == 200
    assert len(r.json()["items"]) == 2

    # ---------- 快照
    r = await client.post(f"/api/v1/portfolios/{p2}/snapshots", headers=AUTH)
    assert r.status_code == 200
    point = r.json()
    expected_cny = q2(D("100") * D("1516.44"))
    assert Decimal(point["total_value"]) == expected_cny
    # 重跑同一天 → 覆盖不新增
    r = await client.post(f"/api/v1/portfolios/{p2}/snapshots", headers=AUTH)
    assert r.status_code == 200
    r = await client.get(f"/api/v1/portfolios/{p2}/snapshots", params={"days": 30, "currency": "USD"}, headers=AUTH)
    pts = r.json()["points"]
    assert len(pts) == 1 and r.json()["currency"] == "USD"
    assert Decimal(pts[0]["total_value"]) == q2(D("100") * D("1516.44") / FX)
    r = await client.get(f"/api/v1/portfolios/{p1}/snapshots", headers=AUTH)
    assert r.json()["points"] == []

    # ---------- 行情状态 / 手动刷新
    r = await client.get("/api/v1/market/status", headers=AUTH)
    assert r.status_code == 200
    assert Decimal(r.json()["fx"]["usd_cny"]) == FX
    assert [m["market"] for m in r.json()["market_status"]] == ["CN", "US"]

    fake_provider.calls.clear()
    r = await client.post("/api/v1/market/refresh", json={"portfolio_id": p2}, headers=AUTH)
    assert r.status_code == 200
    body = r.json()
    assert body["updated"] == 1 and "CN:600519" in body["sources"]
    assert fake_provider.calls == [["CN:600519"]]  # 只刷新该组合的标的

    r = await client.post(f"/api/v1/portfolios/{p1}/refresh", headers=AUTH)
    assert r.status_code == 200 and len(r.json()["holdings"]) == 4

    # ---------- 删除持仓 / 组合
    r = await client.delete(f"/api/v1/portfolios/{p1}/holdings/{nvda_holding_id}", headers=AUTH)
    assert r.status_code == 204
    r = await client.delete(f"/api/v1/portfolios/{p1}", headers=AUTH)
    assert r.status_code == 204
    r = await client.get(f"/api/v1/portfolios/{p1}/summary", headers=AUTH)
    assert r.status_code == 404
    r = await client.get("/api/v1/portfolios", headers=AUTH)
    assert len(r.json()["items"]) == 1


async def test_quotes_are_cached_within_ttl(client, fake_provider):
    r = await client.post("/api/v1/portfolios", json={"name": "缓存测试"}, headers=AUTH)
    pid = r.json()["id"]
    await client.post(f"/api/v1/portfolios/{pid}/holdings", json={"symbol_key": "US:NVDA", "quantity": "1", "avg_cost": "1"}, headers=AUTH)
    fake_provider.calls.clear()
    # 已有缓存 → 搜索不再触发行情请求
    r = await client.get("/api/v1/assets/search", params={"q": "nvda"}, headers=AUTH)
    assert r.json()["items"][0]["last_price"] == "141.22"
    assert fake_provider.calls == []