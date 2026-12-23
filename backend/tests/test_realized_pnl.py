"""已实现盈亏（realized_pnl）：组合级手工字段，基准币种存储，接口按展示币种折算。"""
from __future__ import annotations

from decimal import Decimal

AUTH = {"Authorization": "Bearer test-token"}
FX = Decimal("6.7038")


async def test_realized_pnl_crud_and_conversion(client, fake_provider):
    # 默认 0
    r = await client.post("/api/v1/portfolios", json={"name": "美股长持", "base_currency": "USD"}, headers=AUTH)
    assert r.status_code == 201
    usd_id = r.json()["id"]
    assert Decimal(r.json()["realized_pnl"]) == 0

    # 创建时带已实现盈亏（可为负）
    r = await client.post(
        "/api/v1/portfolios",
        json={"name": "A股红利", "base_currency": "CNY", "realized_pnl": "-250.5"},
        headers=AUTH,
    )
    assert r.status_code == 201
    cny_id = r.json()["id"]
    assert Decimal(r.json()["realized_pnl"]) == Decimal("-250.5")

    # 修改已实现盈亏
    r = await client.patch(f"/api/v1/portfolios/{usd_id}", json={"realized_pnl": "100"}, headers=AUTH)
    assert r.status_code == 200
    assert Decimal(r.json()["realized_pnl"]) == 100

    r = await client.patch(f"/api/v1/portfolios/{cny_id}", json={"realized_pnl": "50"}, headers=AUTH)
    assert r.status_code == 200
    assert Decimal(r.json()["realized_pnl"]) == 50

    # 单组合汇总：展示币种 CNY 时 USD 组合的已实现盈亏按汇率折算
    r = await client.get(f"/api/v1/portfolios/{usd_id}/summary", params={"currency": "CNY"}, headers=AUTH)
    assert r.status_code == 200
    body = r.json()
    assert Decimal(body["realized_pnl"]) == (Decimal("100") * FX).quantize(Decimal("0.01"))
    # 展示币种 USD 时原样
    r = await client.get(f"/api/v1/portfolios/{usd_id}/summary", params={"currency": "USD"}, headers=AUTH)
    assert Decimal(r.json()["realized_pnl"]) == 100

    # 列表：每个组合的 realized_pnl（展示币种）+ realized_pnl_base（基准币种）
    r = await client.get("/api/v1/portfolios", params={"currency": "USD"}, headers=AUTH)
    items = {p["id"]: p for p in r.json()["items"]}
    assert Decimal(items[usd_id]["realized_pnl_base"]) == 100
    assert Decimal(items[cny_id]["realized_pnl_base"]) == 50
    assert Decimal(items[cny_id]["realized_pnl"]) == (Decimal("50") / FX).quantize(Decimal("0.01"))

    # 全部资产聚合：所有组合已实现盈亏合计（展示币种）
    r = await client.get("/api/v1/portfolios/overview", params={"currency": "CNY"}, headers=AUTH)
    assert r.status_code == 200
    expected = Decimal("100") * FX + Decimal("50")
    assert Decimal(r.json()["realized_pnl"]) == expected.quantize(Decimal("0.01"))


async def test_realized_pnl_included_in_total_value_and_total_pnl(client, fake_provider):
    r = await client.post(
        "/api/v1/portfolios",
        json={"name": "测试", "base_currency": "USD", "realized_pnl": "999.99"},
        headers=AUTH,
    )
    pid = r.json()["id"]
    r = await client.post(
        f"/api/v1/portfolios/{pid}/holdings",
        json={"symbol_key": "US:NVDA", "quantity": "10", "avg_cost": "100"},
        headers=AUTH,
    )
    assert r.status_code == 200
    r = await client.get(f"/api/v1/portfolios/{pid}/summary", params={"currency": "USD"}, headers=AUTH)
    body = r.json()
    # 总资产净值只算当前持仓市值 1412.20；累计总收益 = (1412.20 + 999.99) - 1000 = 1412.19
    assert Decimal(body["realized_pnl"]) == Decimal("999.99")
    assert Decimal(body["total_cost"]) == Decimal("1000.00")
    assert Decimal(body["total_value"]) == Decimal("1412.20")
    assert Decimal(body["total_pnl"]) == Decimal("1412.19")
    assert Decimal(body["total_pnl_pct"]) == Decimal("141.22")
    # 持仓权重与分布仍按持仓市值计算（不受已实现影响）
    assert Decimal(body["holdings"][0]["weight"]) == Decimal("100.00")
    assert Decimal(body["allocation"]["by_market"][0]["weight"]) == Decimal("100.00")

    # 改为负的已实现盈亏：总资产净值仍是 1412.20，累计总收益随已实现盈亏下降
    r = await client.patch(f"/api/v1/portfolios/{pid}", json={"realized_pnl": "-200"}, headers=AUTH)
    assert r.status_code == 200
    body = (await client.get(f"/api/v1/portfolios/{pid}/summary", params={"currency": "USD"}, headers=AUTH)).json()
    assert Decimal(body["total_value"]) == Decimal("1412.20")
    assert Decimal(body["total_pnl"]) == Decimal("212.20")
    assert Decimal(body["total_pnl_pct"]) == Decimal("21.22")
    assert Decimal(body["holdings"][0]["weight"]) == Decimal("100.00")