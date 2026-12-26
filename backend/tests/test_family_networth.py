"""家庭净资产时间轴（日快照 / 区间序列 / 月度变化 / 补录）测试。"""
from __future__ import annotations

from datetime import date, timedelta
from decimal import Decimal

from app.timeutil import today_sh_date

AUTH = {"Authorization": "Bearer test-token"}


def _d(month: str) -> date:
    """'YYYY-MM' → 该月 15 日（用于造历史数据，避开月末边界）。"""
    return date(int(month[:4]), int(month[5:7]), 15)


async def _add_cash(client, amount: str, name: str = "现金") -> None:
    r = await client.post(
        "/api/v1/family-assets/items",
        json={"category": "cash", "name": name, "amount": amount, "currency": "CNY"},
        headers=AUTH,
    )
    assert r.status_code == 201, r.text


async def test_series_requires_auth(client):
    r = await client.get("/api/v1/family-assets/networth-series")
    assert r.status_code == 401


async def test_empty_series(client):
    r = await client.get("/api/v1/family-assets/networth-series?range=6M", headers=AUTH)
    assert r.status_code == 200
    body = r.json()
    assert body["points"] == []
    assert body["granularity"] == "month"
    assert body["summary"]["months"] == 0
    assert body["summary"]["change"] is None


async def test_item_write_creates_today_point(client):
    await _add_cash(client, "100000")
    r = await client.get("/api/v1/family-assets/networth-series?range=1M", headers=AUTH)
    body = r.json()
    assert body["granularity"] == "day"
    assert len(body["points"]) == 1
    p = body["points"][0]
    assert p["date"] == today_sh_date().isoformat()
    assert p["net_worth"] == "100000.00"
    assert p["source"] == "actual"
    assert p["delta"] is None


async def test_daily_point_is_idempotent(client):
    await _add_cash(client, "100000")
    await _add_cash(client, "50000", name="第二张卡")
    r = await client.get("/api/v1/family-assets/networth-series?range=1M", headers=AUTH)
    body = r.json()
    # 同一天只保留一条，金额是最新的合计
    assert len(body["points"]) == 1
    assert body["points"][0]["net_worth"] == "150000.00"


async def test_series_month_granularity_for_long_range(client, settings):
    """长区间按月聚合：手工塞 3 个月的历史点后，6M 应返回 3 个月末点。"""
    from sqlalchemy import select

    from app.db import build_engine, build_session_factory
    from app.models import FamilyNetWorthDaily, User

    engine = build_engine(settings)
    factory = build_session_factory(engine)
    today = today_sh_date()
    months = [(today.replace(day=1) - timedelta(days=31 * i)).strftime("%Y-%m") for i in (2, 1, 0)]
    async with factory() as session:
        uid = (await session.execute(select(User.id))).scalars().first()
        for idx, m in enumerate(months):
            session.add(
                FamilyNetWorthDaily(
                    user_id=uid,
                    trade_date=_d(m),
                    total_assets=Decimal(100000 + idx * 10000),
                    total_liabilities=Decimal(0),
                    net_worth=Decimal(100000 + idx * 10000),
                    cash_value=Decimal(100000 + idx * 10000),
                    source="actual",
                )
            )
        await session.commit()
    await engine.dispose()

    r = await client.get("/api/v1/family-assets/networth-series?range=6M", headers=AUTH)
    body = r.json()
    assert body["granularity"] == "month"
    assert len(body["points"]) == 3
    assert body["points"][0]["net_worth"] == "100000.00"
    assert body["points"][1]["delta"] == "10000.00"
    assert body["points"][1]["delta_pct"] == "10.00"
    s = body["summary"]
    assert s["change"] == "20000.00"
    assert s["change_pct"] == "20.00"
    assert s["max"] == "120000.00"
    assert s["min"] == "100000.00"
    assert s["max_drawdown"] == "0.00"
    assert s["avg_monthly_change"] == "10000.00"
    assert s["months"] == 3


async def test_series_rejects_bad_range(client):
    r = await client.get("/api/v1/family-assets/networth-series?range=2Y", headers=AUTH)
    assert r.status_code == 400
    assert "区间" in r.json()["detail"]


async def test_backfill_and_monthly_changes(client):
    today = today_sh_date()
    last_month = (today.replace(day=1) - timedelta(days=1)).strftime("%Y-%m")
    prev_month = (today.replace(day=1) - timedelta(days=32)).strftime("%Y-%m")

    r = await client.post(
        "/api/v1/family-assets/networth-backfill",
        json={"month": prev_month, "net_worth": "1000000"},
        headers=AUTH,
    )
    assert r.status_code == 201, r.text
    assert r.json()["source"] == "manual"

    r = await client.post(
        "/api/v1/family-assets/networth-backfill",
        json={"month": last_month, "total_assets": "1200000", "total_liabilities": "200000"},
        headers=AUTH,
    )
    assert r.status_code == 201, r.text
    assert r.json()["net_worth"] == "1000000.00"

    # 幂等：同月再补一次是覆盖，不是新增
    r = await client.post(
        "/api/v1/family-assets/networth-backfill",
        json={"month": last_month, "net_worth": "1300000"},
        headers=AUTH,
    )
    assert r.status_code == 201
    assert r.json()["net_worth"] == "1300000.00"

    m = await client.get("/api/v1/family-assets/monthly-changes?months=12", headers=AUTH)
    items = m.json()["items"]
    assert [i["month"] for i in items] == [prev_month, last_month]
    assert items[0]["delta"] is None  # 首月无对比
    assert items[1]["delta"] == "300000.00"
    assert items[1]["delta_pct"] == "30.00"
    # 补录点没有分类明细，change_by 为空
    assert items[1]["change_by"] is None


async def test_backfill_rejects_current_month_and_bad_format(client):
    cur = today_sh_date().strftime("%Y-%m")
    r = await client.post("/api/v1/family-assets/networth-backfill", json={"month": cur, "net_worth": "1"}, headers=AUTH)
    assert r.status_code == 400
    assert "当月" in r.json()["detail"]

    r = await client.post("/api/v1/family-assets/networth-backfill", json={"month": "2026-13", "net_worth": "1"}, headers=AUTH)
    assert r.status_code == 400  # 13 月非法
    assert "月份格式" in r.json()["detail"]

    r = await client.post("/api/v1/family-assets/networth-backfill", json={"month": "2020-01"}, headers=AUTH)
    assert r.status_code == 400
    assert "净资产" in r.json()["detail"]


async def test_delete_manual_point_only(client):
    today = today_sh_date()
    old = (today.replace(day=1) - timedelta(days=40)).strftime("%Y-%m")
    r = await client.post(
        "/api/v1/family-assets/networth-backfill", json={"month": old, "net_worth": "888888"}, headers=AUTH
    )
    assert r.status_code == 201
    target = r.json()["date"]

    # 系统实测点不能删
    await _add_cash(client, "1000")
    r = await client.delete(f"/api/v1/family-assets/networth-series/{today.isoformat()}", headers=AUTH)
    assert r.status_code == 400
    assert "自动记录" in r.json()["detail"]

    # 补录点可以删
    r = await client.delete(f"/api/v1/family-assets/networth-series/{target}", headers=AUTH)
    assert r.status_code == 204
    r = await client.delete(f"/api/v1/family-assets/networth-series/{target}", headers=AUTH)
    assert r.status_code == 400

async def test_today_snapshot_endpoint(client):
    """App 打开时间轴时补写当日点位：无数据也返回 201，且有资产后能写进去。"""
    r = await client.post("/api/v1/family-assets/networth-snapshot", headers=AUTH)
    assert r.status_code == 201, r.text
    body = r.json()
    assert body["source"] == "actual"
    assert body["date"]

    await _add_cash(client, "88888")
    r = await client.post("/api/v1/family-assets/networth-snapshot", headers=AUTH)
    assert r.status_code == 201, r.text
    assert Decimal(r.json()["net_worth"]) == Decimal("88888")

    series = (await client.get("/api/v1/family-assets/networth-series?range=1M", headers=AUTH)).json()
    assert len(series["points"]) == 1
    assert series["points"][0]["date"] == today_sh_date().isoformat()


async def test_today_snapshot_requires_auth(client):
    r = await client.post("/api/v1/family-assets/networth-snapshot")
    assert r.status_code == 401
