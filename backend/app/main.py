"""FastAPI 应用入口。

启动: uvicorn app.main:app --host 0.0.0.0 --port 8000
"""
from __future__ import annotations

import logging
import uuid
from contextlib import asynccontextmanager

import httpx
from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware

from .cache import build_cache
from .config import Settings
from .container import Services
from .db import build_engine, build_session_factory
from .models import Base, User
from .routers import assets, holdings, market, portfolios
from .scheduler import SchedulerManager
from .services.market_service import MarketService
from .services.providers import FinnhubProvider, FrankfurterFxProvider, TencentProvider
from .services.search_service import SearchService

logger = logging.getLogger("app")


def create_app(
    settings: Settings | None = None,
    *,
    quote_providers=None,
    fx_provider=None,
    remote_search=None,
) -> FastAPI:
    """工厂函数。可注入假的行情源 / 汇率源 / 搜索源，用于自动化测试。"""
    settings = settings or Settings()
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s [%(name)s] %(message)s")

    @asynccontextmanager
    async def lifespan(app: FastAPI):
        engine = build_engine(settings)
        session_factory = build_session_factory(engine)

        async with engine.begin() as conn:
            await conn.run_sync(Base.metadata.create_all)

        # 单用户自用模式：启动时确保默认用户存在
        default_user_id = uuid.UUID(settings.default_user_id)
        async with session_factory() as session:
            if await session.get(User, default_user_id) is None:
                session.add(User(id=default_user_id, display_name="我"))
                await session.commit()

        cache = build_cache(settings.redis_url)
        http = httpx.AsyncClient(
            timeout=settings.http_timeout_seconds,
            follow_redirects=True,
            headers={"User-Agent": "PortfolioApp/1.0 (personal use)"},
        )
        providers = quote_providers or [
            TencentProvider(http),
            FinnhubProvider(http, settings.finnhub_api_key),
        ]
        fx = fx_provider or FrankfurterFxProvider(http)
        market_service = MarketService(settings, cache, providers, fx)
        search_service = SearchService(http, remote_search=remote_search)

        scheduler = None
        if settings.enable_scheduler:
            scheduler = SchedulerManager(settings, session_factory, market_service)
            scheduler.start()

        app.state.settings = settings
        app.state.session_factory = session_factory
        app.state.engine = engine
        app.state.services = Services(
            settings=settings,
            session_factory=session_factory,
            cache=cache,
            http=http,
            market_service=market_service,
            search_service=search_service,
            scheduler=scheduler,
        )
        try:
            yield
        finally:
            if scheduler is not None:
                scheduler.shutdown()
            await http.aclose()
            await cache.close()
            await engine.dispose()

    app = FastAPI(
        title=settings.app_name,
        version="1.0.0",
        description="跨市场投资组合管理 App 后端（A 股 + 美股，V1.0：无单只债券、无 AI 报告）。所有金额字段为十进制字符串。",
        lifespan=lifespan,
    )
    app.add_middleware(
        CORSMiddleware,
        allow_origins=["*"],
        allow_methods=["*"],
        allow_headers=["*"],
    )

    @app.get("/healthz", tags=["meta"], summary="健康检查（无需鉴权）")
    async def healthz() -> dict:
        return {"status": "ok"}

    app.include_router(portfolios.router)
    app.include_router(holdings.router)
    app.include_router(assets.router)
    app.include_router(market.router)
    return app


app = create_app()