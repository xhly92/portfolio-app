from __future__ import annotations

from datetime import date, timedelta
from decimal import Decimal

AUTH = {"Authorization": "Bearer test-token"}


async def test_family_assets_fixed_income_category(client):
    """「固收」是独立落库分类，要计入总资产并单独出现在 categories 里。"""
    r = await client.post(
        "/api/v1/family-assets/items",
        json={"category": "fixed", "name": "三年期大额存单", "amount": "200000", "currency": "CNY"},
        headers=AUTH,
    )
    assert r.status_code == 201, r.text
    assert r.json()["category"] == "fixed"
    item_id = r.json()["id"]

    body = (await client.get("/api/v1/family-assets/summary", headers=AUTH)).json()
    cats = {c["key"]: c for c in body["categories"]}
    assert cats["fixed"]["label"] == "固收"
    assert cats["fixed"]["value"] == "200000.00"
    assert cats["fixed"]["count"] == 1
    assert body["total_assets"] == "200000.00"
    assert body["net_worth"] == "200000.00"
    # 固收与贵金属互不影响
    assert cats["metal"]["value"] == "0.00"

    r = await client.delete(f"/api/v1/family-assets/items/{item_id}", headers=AUTH)
    assert r.status_code in (200, 204)


async def test_family_assets_rejects_unknown_category(client):
    r = await client.post(
        "/api/v1/family-assets/items",
        json={"category": "gold", "name": "金条", "amount": "10000", "currency": "CNY"},
        headers=AUTH,
    )
    assert r.status_code == 422

async def test_family_assets_fixed_rate_and_maturity(client):
    """固收条目要能存年化与到期日，并汇总加权年化 / 年利息 / 90 天内到期。"""
    due = date.today() + timedelta(days=60)
    r = await client.post(
        "/api/v1/family-assets/items",
        json={
            "category": "fixed",
            "name": "工行3年期定存",
            "amount": "300000",
            "currency": "CNY",
            "sub_type": "deposit",
            "annual_rate": "3.15",
            "maturity_date": due.isoformat(),
        },
        headers=AUTH,
    )
    assert r.status_code == 201, r.text
    item = r.json()
    assert item["sub_type"] == "deposit"
    assert item["annual_rate"] == "3.1500"
    assert item["annual_interest"] == "9450.00"  # 300000 × 3.15%
    assert item["days_to_maturity"] == 60  # 60 天（今天到 due）

    # 另一笔不带到期日的活期理财
    r = await client.post(
        "/api/v1/family-assets/items",
        json={
            "category": "fixed",
            "name": "银行活期理财",
            "amount": "100000",
            "currency": "CNY",
            "sub_type": "wealth",
            "annual_rate": "1.85",
        },
        headers=AUTH,
    )
    assert r.status_code == 201, r.text
    assert r.json()["maturity_date"] is None
    assert r.json()["days_to_maturity"] is None

    body = (await client.get("/api/v1/family-assets/summary", headers=AUTH)).json()
    stats = body["fixed_stats"]
    # 加权年化 = (300000×3.15 + 100000×1.85) / 400000 = 2.825
    assert Decimal(stats["weighted_rate"]) == Decimal("2.83") or Decimal(stats["weighted_rate"]) == Decimal("2.8250")
    assert Decimal(stats["annual_interest"]) > 0
    assert stats["due_in_90d"] == "300000.00"
    assert stats["next_maturity"] == due.isoformat()
