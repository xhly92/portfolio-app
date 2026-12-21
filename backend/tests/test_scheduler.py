"""调度器任务逻辑测试（不真正等定时器，直接调用 job 协程）。"""
from __future__ import annotations

from sqlalchemy import select

from app.config import Settings
from app.main import create_app
from app.models import DailySnapshot
from app.scheduler import SchedulerManager
from conftest import FakeFxProvider, fake_remote_search, opened_client

AUTH = {"Authorization": "Bearer test-token"}


async def test_scheduler_jobs(tmp_path, monkeypatch, fake_provider):
    settings = Settings(
        database_url=f"sqlite+aiosqlite:///{tmp_path}/sched.db", api_token="test-token", enable_scheduler=False
    )
    app = create_app(
        settings,
        quote_providers=[fake_provider],
        fx_provider=FakeFxProvider(),
        remote_search=fake_remote_search,
    )
    async with opened_client(app) as c:
        r = await c.post("/api/v1/portfolios", json={"name": "混合组合"}, headers=AUTH)
        pid = r.json()["id"]
        for sym in ("CN:600519", "US:NVDA"):
            r = await c.post(
                f"/api/v1/portfolios/{pid}/holdings",
                json={"symbol_key": sym, "quantity": "10", "avg_cost": "100"},
                headers=AUTH,
            )
            assert r.status_code == 200

        mgr = SchedulerManager(settings, app.state.session_factory, app.state.services.market_service)

        # 1) 只有 A 股在交易时段 → 只刷新 CN 持仓标的
        monkeypatch.setattr("app.scheduler.market_in_session", lambda market: market == "CN")
        fake_provider.calls.clear()
        await mgr.tick_market_refresh()
        assert fake_provider.calls == [["CN:600519"]]

        # 2) 全部休市 → 外部行情调用为 0
        monkeypatch.setattr("app.scheduler.market_in_session", lambda market: False)
        fake_provider.calls.clear()
        await mgr.tick_market_refresh()
        assert fake_provider.calls == []

        # 3) 每日快照 job 为每个组合写入/覆盖当天快照
        await mgr.snapshot_job()
        await mgr.snapshot_job()  # 重复执行应覆盖而不是报唯一键冲突
        async with app.state.session_factory() as session:
            snaps = (await session.execute(select(DailySnapshot))).scalars().all()
            assert len(snaps) == 1
            assert str(snaps[0].portfolio_id) == pid
            assert snaps[0].fx_rate_usdcny is not None and snaps[0].total_value_cny > 0

        # 4) 汇率 job 正常执行
        await mgr.refresh_fx_job()