"""定时任务（APScheduler，进程内）：盘中行情轮询、每日汇率同步、每日收盘快照。"""
from __future__ import annotations

import logging

from apscheduler.schedulers.asyncio import AsyncIOScheduler
from apscheduler.triggers.cron import CronTrigger
from apscheduler.triggers.interval import IntervalTrigger
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from .config import Settings
from .models import Portfolio, User
from .services.family_asset_service import upsert_month_snapshot
from .services.market_service import MarketService
from .services.portfolio_service import take_snapshot
from .timeutil import TZ_SH, market_in_session

logger = logging.getLogger(__name__)


class SchedulerManager:
    def __init__(self, settings: Settings, session_factory: async_sessionmaker[AsyncSession], market_service: MarketService) -> None:
        self.settings = settings
        self.session_factory = session_factory
        self.market_service = market_service
        self._scheduler = AsyncIOScheduler(timezone=TZ_SH)

    def start(self) -> None:
        s = self._scheduler
        s.add_job(
            self.tick_market_refresh,
            IntervalTrigger(seconds=self.settings.quote_poll_seconds),
            id="quote_tick",
            max_instances=1,
            coalesce=True,
        )
        s.add_job(
            self.refresh_fx_job,
            CronTrigger(hour=self.settings.fx_refresh_hour, minute=self.settings.fx_refresh_minute, timezone=TZ_SH),
            id="fx_daily",
            max_instances=1,
            coalesce=True,
        )
        if self.settings.enable_personal_api:
            s.add_job(
                self.snapshot_job,
                CronTrigger(hour=self.settings.snapshot_hour, minute=self.settings.snapshot_minute, timezone=TZ_SH),
                id="snapshot_daily",
                max_instances=1,
                coalesce=True,
            )
            s.add_job(
                self.family_networth_job,
                CronTrigger(
                    hour=self.settings.family_snapshot_hour,
                    minute=self.settings.family_snapshot_minute,
                    timezone=TZ_SH,
                ),
                id="family_networth_daily",
                max_instances=1,
                coalesce=True,
            )
        s.start()
        logger.info("scheduler started: poll=%ss snapshot=%02d:%02d family=%02d:%02d fx=%02d:%02d (Asia/Shanghai)",
                    self.settings.quote_poll_seconds, self.settings.snapshot_hour, self.settings.snapshot_minute,
                    self.settings.family_snapshot_hour, self.settings.family_snapshot_minute,
                    self.settings.fx_refresh_hour, self.settings.fx_refresh_minute)

    def shutdown(self) -> None:
        if self._scheduler.running:
            self._scheduler.shutdown(wait=False)

    # ------------------------------------------------------------------ jobs
    async def tick_market_refresh(self) -> None:
        """每 60 秒执行一次：只刷新当前处于交易时段的市场里、被持仓引用的标的。"""
        async with self.session_factory() as session:
            for market in ("CN", "US"):
                if not market_in_session(market):
                    continue
                try:
                    report = await self.market_service.refresh_held_symbols(session, market=market, force=True)
                    if report.updated or report.failed:
                        logger.info("tick refresh %s: updated=%s failed=%s", market, report.updated, report.failed)
                except Exception:  # 单次刷新失败不中断调度
                    logger.exception("tick refresh failed for market %s", market)

    async def refresh_fx_job(self) -> None:
        async with self.session_factory() as session:
            try:
                rate, rate_date, source = await self.market_service.get_fx_usd_cny(session, force=True)
                logger.info("fx refreshed: usd_cny=%s date=%s source=%s", rate, rate_date, source)
            except Exception:
                logger.exception("fx refresh failed")

    async def snapshot_job(self) -> None:
        async with self.session_factory() as session:
            try:
                portfolios = (await session.execute(select(Portfolio))).scalars().all()
                for p in portfolios:
                    await take_snapshot(session, self.market_service, p)
                logger.info("daily snapshots written: %s portfolios", len(portfolios))
            except Exception:
                logger.exception("daily snapshot job failed")

    async def family_networth_job(self) -> None:
        """每天 06:00：给每个用户写一条家庭净资产日快照（同时刷新当月月度快照）。"""
        async with self.session_factory() as session:
            try:
                users = (await session.execute(select(User.id))).scalars().all()
                for uid in users:
                    await upsert_month_snapshot(session, self.market_service, uid)
                logger.info("family net worth snapshot written: %s users", len(users))
            except Exception:
                logger.exception("family net worth snapshot job failed")