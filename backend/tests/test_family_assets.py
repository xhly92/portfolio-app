from __future__ import annotations

from decimal import Decimal

AUTH = {"Authorization": "Bearer test-token"}


async def test_family_assets_require_auth(client):
    r = await client.get("/api/v1/family-assets/summary")
    assert r.status_code == 401


async def test_family_assets_empty_summary(client):
    r = await client.get("/api/v1/family-assets/summary", headers=AUTH)
    assert r.status_code == 200
    body = r.json()
    assert body["total_assets"] == "0.00"
    assert body["total_liabilities"] == "0.00"
    assert body["net_worth"] == "0.00"
    assert body["debt_ratio"] == "0.00"
    assert body["investment"] == {"value": "0.00", "portfolios_count": 0}
    assert body["items"] == []
    assert [c["key"] for c in body["categories"]] == ["cash", "fixed", "metal", "investment", "liability"]
    assert body["fixed_stats"]["weighted_rate"] is None
    assert body["fixed_stats"]["annual_interest"] == "0.00"


async def test_family_assets_crud_and_summary(client):
    # 先建一个组合 + 一只美股持仓：投资资产应自动计入家庭总资产（USD → CNY 折算）
    p = await client.post("/api/v1/portfolios", json={"name": "美股长持", "base_currency": "USD"}, headers=AUTH)
    pid = p.json()["id"]
    h = await client.post(
        f"/api/v1/portfolios/{pid}/holdings",
        json={"symbol_key": "US:NVDA", "quantity": "10", "avg_cost": "100"},
        headers=AUTH,
    )
    assert h.status_code in (200, 201)
    # 10 × 141.22 USD × 6.7038 = 9467.10636 → 9467.11
    inv_expected = Decimal("9467.11")

    r = await client.post(
        "/api/v1/family-assets/items",
        json={"category": "cash", "name": "招行工资卡", "amount": "128500", "currency": "CNY"},
        headers=AUTH,
    )
    assert r.status_code == 201, r.text
    cash_id = r.json()["id"]
    assert r.json()["amount"] == "128500.00"
    assert r.json()["amount_cny"] == "128500.00"

    # USD 条目按当日汇率折算
    r = await client.post(
        "/api/v1/family-assets/items",
        json={"category": "cash", "name": "美元现金", "amount": "4200", "currency": "USD"},
        headers=AUTH,
    )
    assert r.status_code == 201, r.text
    assert r.json()["amount_cny"] == "28155.96"  # 4200 × 6.7038

    # 记一笔实物黄金：贵金属分类计入总资产，克重 × 单价 = 金额
    r = await client.post(
        "/api/v1/family-assets/items",
        json={
            "category": "metal",
            "name": "金条 100g",
            "amount": "65000",
            "currency": "CNY",
            "metal_kind": "gold",
            "metal_form": "bar",
            "grams": "100",
            "unit_price": "650",
        },
        headers=AUTH,
    )
    assert r.status_code == 201, r.text
    metal_id = r.json()["id"]
    assert r.json()["metal_kind"] == "gold"
    assert r.json()["grams"] == "100.000"

    r = await client.get("/api/v1/family-assets/summary", headers=AUTH)
    body = r.json()
    total_assets = inv_expected + Decimal("128500") + Decimal("28155.96") + Decimal("65000")
    assert Decimal(body["total_assets"]) == total_assets
    assert Decimal(body["net_worth"]) == total_assets
    assert Decimal(body["investment"]["value"]) == inv_expected
    assert body["investment"]["portfolios_count"] == 1
    cats = {c["key"]: c for c in body["categories"]}
    assert Decimal(cats["metal"]["value"]) == Decimal("65000")
    assert cats["metal"]["count"] == 1
    assert Decimal(cats["cash"]["value"]) == Decimal("156655.96")
    assert cats["cash"]["count"] == 2
    assert cats["investment"]["is_auto"] is True
    assert cats["investment"]["count"] == 1
    assert Decimal(cats["investment"]["value"]) == inv_expected
    assert len(body["items"]) == 3

    # 记一笔房贷 → 净资产 = 总资产 - 负债
    r = await client.post(
        "/api/v1/family-assets/items",
        json={"category": "liability", "name": "房贷（剩余本金）", "amount": "1050000", "currency": "CNY"},
        headers=AUTH,
    )
    assert r.status_code == 201, r.text
    loan_id = r.json()["id"]

    r = await client.get("/api/v1/family-assets/summary", headers=AUTH)
    body = r.json()
    assert Decimal(body["total_liabilities"]) == Decimal("1050000")
    assert Decimal(body["net_worth"]) == total_assets - Decimal("1050000")
    debt_ratio = (Decimal("1050000") * 100 / total_assets).quantize(Decimal("0.01"))
    assert Decimal(body["debt_ratio"]) == debt_ratio
    cats = {c["key"]: c for c in body["categories"]}
    assert cats["liability"]["is_liability"] is True
    assert Decimal(cats["liability"]["weight"]) == debt_ratio

    # 修改（整条替换）
    r = await client.put(
        f"/api/v1/family-assets/items/{cash_id}",
        json={"category": "cash", "name": "招行工资卡", "amount": "130000", "currency": "CNY", "note": "工资"},
        headers=AUTH,
    )
    assert r.status_code == 200, r.text
    assert r.json()["amount"] == "130000.00"
    assert r.json()["note"] == "工资"

    # 同一个月内多次修改：月度快照只保留一条，且等于最新净资产
    r = await client.get("/api/v1/family-assets/snapshots", headers=AUTH)
    pts = r.json()["points"]
    assert len(pts) == 1
    s = await client.get("/api/v1/family-assets/summary", headers=AUTH)
    assert pts[0]["month"] == s.json()["month_label"]
    assert Decimal(pts[0]["net_worth"]) == Decimal(s.json()["net_worth"])
    assert pts[0]["delta"] is None

    # 删除
    r = await client.delete(f"/api/v1/family-assets/items/{metal_id}", headers=AUTH)
    assert r.status_code == 204
    r = await client.delete(f"/api/v1/family-assets/items/{loan_id}", headers=AUTH)
    assert r.status_code == 204
    body = (await client.get("/api/v1/family-assets/summary", headers=AUTH)).json()
    assert len(body["items"]) == 2  # 两张现金卡还在
    assert all(i["category"] == "cash" for i in body["items"])
    assert Decimal(body["total_liabilities"]) == Decimal("0")


async def test_family_assets_validation_and_404(client):
    bad_category = await client.post(
        "/api/v1/family-assets/items",
        json={"category": "investment", "name": "不能手动记投资", "amount": "100", "currency": "CNY"},
        headers=AUTH,
    )
    assert bad_category.status_code == 422

    negative = await client.post(
        "/api/v1/family-assets/items",
        json={"category": "cash", "name": "负数", "amount": "-1", "currency": "CNY"},
        headers=AUTH,
    )
    assert negative.status_code == 422

    blank = await client.post(
        "/api/v1/family-assets/items",
        json={"category": "cash", "name": "   ", "amount": "1", "currency": "CNY"},
        headers=AUTH,
    )
    assert blank.status_code == 422

    missing = await client.put(
        "/api/v1/family-assets/items/00000000-0000-0000-0000-000000000000",
        json={"category": "cash", "name": "x", "amount": "1", "currency": "CNY"},
        headers=AUTH,
    )
    assert missing.status_code == 404
    missing_del = await client.delete(
        "/api/v1/family-assets/items/00000000-0000-0000-0000-000000000000", headers=AUTH
    )
    assert missing_del.status_code == 404