"""备份导出接口：个人数据打包成 pfapp-backup / schema_version=1（含 sha256 校验）。"""
from __future__ import annotations

import json

from app.main import create_app
from app.services.backup_service import canonical_json, checksum_of
from conftest import FakeFxProvider, FakeHistoryProvider, FakeQuoteProvider, fake_remote_search, opened_client

AUTH = {"Authorization": "Bearer test-token"}


async def _seed(client):
    r = await client.post(
        "/api/v1/portfolios",
        json={"name": "美股长持", "base_currency": "USD", "realized_pnl": "1234.5"},
        headers=AUTH,
    )
    assert r.status_code == 201, r.text
    pid = r.json()["id"]
    r = await client.post(
        f"/api/v1/portfolios/{pid}/holdings",
        json={"symbol_key": "US:NVDA", "quantity": "100", "avg_cost": "120.5"},
        headers=AUTH,
    )
    assert r.status_code == 200, r.text
    r = await client.post(f"/api/v1/portfolios/{pid}/snapshots", headers=AUTH)
    assert r.status_code in (200, 201), r.text
    r = await client.post(
        "/api/v1/family-assets/items",
        json={"category": "cash", "name": "活期", "amount": "10000", "currency": "CNY"},
        headers=AUTH,
    )
    assert r.status_code in (200, 201), r.text
    return pid


async def test_backup_export_contains_all_sections(settings):
    app = create_app(
        settings,
        quote_providers=[FakeQuoteProvider()],
        fx_provider=FakeFxProvider(),
        remote_search=fake_remote_search,
        history_provider=FakeHistoryProvider(),
    )
    async with opened_client(app) as client:
        await _seed(client)
        r = await client.get("/api/v1/backup/export", headers=AUTH)
        assert r.status_code == 200, r.text
        assert r.headers["content-type"].startswith("application/json")
        assert "portfolio-backup-migration.json" in r.headers["content-disposition"]

        body = r.json()
        assert body["format"] == "pfapp-backup"
        assert body["schema_version"] == 1
        assert body["source"] == "backend"
        assert body["exported_at"].endswith("Z")

        data = body["data"]
        for key in (
            "portfolios",
            "holdings",
            "assets",
            "daily_snapshots",
            "family_asset_items",
            "family_asset_snapshots",
            "family_net_worth_daily",
            "ai_reports",
            "settings",
        ):
            assert key in data, key

        assert len(data["portfolios"]) == 1
        portfolio = data["portfolios"][0]
        assert portfolio["name"] == "美股长持"
        assert portfolio["realized_pnl"] == "1234.500000"

        assert len(data["holdings"]) == 1
        holding = data["holdings"][0]
        assert holding["symbol_key"] == "US:NVDA"
        assert holding["quantity"] == "100.000000"
        assert holding["avg_cost"] == "120.500000"

        assert [a["symbol_key"] for a in data["assets"]] == ["US:NVDA"]
        assert len(data["daily_snapshots"]) == 1
        assert data["daily_snapshots"][0]["total_value_cny"]
        assert len(data["family_asset_items"]) == 1
        assert data["family_asset_items"][0]["amount"] == "10000.000000"

        # checksum 必须与 data 段规范化 JSON 的 sha256 一致，且 user_id 绝不外泄
        assert body["checksum"] == checksum_of(data)
        raw = r.text
        assert "user_id" not in raw
        assert str(settings.default_user_id) not in raw


async def test_backup_export_checksum_detects_tampering():
    data = {"portfolios": [{"id": "p1", "name": "组合"}], "holdings": []}
    digest = checksum_of(data)
    assert digest.startswith("sha256:")
    assert len(digest) == len("sha256:") + 64

    tampered = {"portfolios": [{"id": "p1", "name": "组合（改）"}], "holdings": []}
    assert checksum_of(tampered) != digest
    # 键顺序不影响校验值（规范化 JSON 按键排序）
    assert checksum_of({"holdings": [], "portfolios": [{"name": "组合", "id": "p1"}]}) == digest
    assert json.loads(canonical_json(data)) == data