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
from .routers import (
    ai_diagnosis,
    assets,
    backup,
    content,
    family_assets,
    holdings,
    market,
    portfolios,
    translate,
)
from .scheduler import SchedulerManager
from .services.ai_service import AiDiagnosisService
from .services.market_service import MarketService
from .services.content import (
    BlueskyCommunityProvider,
    ContentService,
    EastmoneyContentProvider,
    FinnhubContentProvider,
    GoogleNewsProvider,
    GubaCommunityProvider,
    HackerNewsCommunityProvider,
    SeekingAlphaNewsProvider,
    StockTwitsCommunityProvider,
    Translator,
    XueqiuCommunityProvider,
    YahooContentProvider,
)
from .services.providers import (
    EastmoneyHistoryProvider,
    FinnhubProvider,
    FrankfurterFxProvider,
    TencentProvider,
)
from .services.providers.llm import LLMClient, OpenAICompatibleLLM
from .services.search_service import SearchService

logger = logging.getLogger("app")


def _ensure_schema_upgrades(sync_conn) -> None:
    """轻量迁移：create_all 不会给已存在的表加列，这里补齐新增列（SQLite / Postgres 通用）。"""
    from sqlalchemy import inspect, text

    inspector = inspect(sync_conn)
    if "portfolios" not in inspector.get_table_names():
        return
    columns = {c["name"] for c in inspector.get_columns("portfolios")}
    if "realized_pnl" not in columns:
        sync_conn.execute(
            text("ALTER TABLE portfolios ADD COLUMN realized_pnl NUMERIC(18, 6) NOT NULL DEFAULT 0")
        )

    if "family_asset_items" in inspector.get_table_names():
        fam_cols = {c["name"] for c in inspector.get_columns("family_asset_items")}
        for name, ddl in (
            ("sub_type", "VARCHAR(16)"),
            ("annual_rate", "NUMERIC(8, 4)"),
            ("start_date", "DATE"),
            ("maturity_date", "DATE"),
            ("metal_kind", "VARCHAR(8)"),
            ("metal_form", "VARCHAR(16)"),
            ("grams", "NUMERIC(18, 3)"),
            ("unit_price", "NUMERIC(18, 6)"),
        ):
            if name not in fam_cols:
                sync_conn.execute(text(f"ALTER TABLE family_asset_items ADD COLUMN {name} {ddl}"))


def _personal_tables():
    """阶段 6：个人数据相关的表名。ENABLE_PERSONAL_API=0 时不建、不恢复这些表。"""
    return {
        "portfolios",
        "holdings",
        "daily_snapshots",
        "family_asset_items",
        "family_asset_snapshots",
        "family_net_worth_daily",
        "ai_reports",
    }


# 阶段 6：这些路由虽然挂在「网关 router」里，但实现依赖已删除的个人表。
# 它们不在这里摘除（FastAPI 的 included router 是嵌套结构），而是各自挂
# `Depends(require_personal_api)`，关闭开关时统一回 404。


def create_app(
    settings: Settings | None = None,
    *,
    quote_providers=None,
    fx_provider=None,
    remote_search=None,
    content_service: ContentService | None = None,
    history_provider=None,
    llm_client: LLMClient | None = None,
) -> FastAPI:
    """工厂函数。可注入假的行情源 / 汇率源 / 搜索源 / 资讯服务 / 历史行情源 / LLM 客户端，用于自动化测试。"""
    settings = settings or Settings()
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s [%(name)s] %(message)s")

    @asynccontextmanager
    async def lifespan(app: FastAPI):
        engine = build_engine(settings)
        session_factory = build_session_factory(engine)

        async with engine.begin() as conn:
            if settings.enable_personal_api:
                await conn.run_sync(Base.metadata.create_all)
            else:
                # 阶段 6：个人表不再创建（已归档删除的不会被 create_all 又建回来）
                skip = _personal_tables()
                tables = [t for name, t in Base.metadata.tables.items() if name not in skip]
                await conn.run_sync(lambda sync_conn: Base.metadata.create_all(sync_conn, tables=tables))
            await conn.run_sync(_ensure_schema_upgrades)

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
        history = history_provider or EastmoneyHistoryProvider(http)
        market_service = MarketService(settings, cache, providers, fx)
        search_service = SearchService(http, remote_search=remote_search)
        llm = llm_client if llm_client is not None else OpenAICompatibleLLM(http, settings)
        ai_service = AiDiagnosisService(settings, llm)
        translator = (
            Translator(http, cache, ttl_seconds=settings.content_translate_ttl_seconds)
            if settings.content_translate_enabled
            else None
        )
        finnhub_content = FinnhubContentProvider(http, settings.finnhub_api_key)
        yahoo_content = YahooContentProvider(http)
        eastmoney_content = EastmoneyContentProvider(
            http, with_news_search=settings.content_extra_news_enabled
        )
        us_news_providers = [finnhub_content]
        if settings.content_extra_news_enabled:
            us_news_providers += [yahoo_content, SeekingAlphaNewsProvider(http), GoogleNewsProvider(http)]
        # 社区讨论源：美股 = Bluesky(英文散户) + 雪球(中文) + [StockTwits +] Hacker News + 东方财富美股吧；A 股 = 东方财富股吧
        guba_community = GubaCommunityProvider(http)
        us_community_providers = [BlueskyCommunityProvider(http), XueqiuCommunityProvider(http)]
        if settings.content_stocktwits_enabled:
            us_community_providers.append(StockTwitsCommunityProvider(http))
        us_community_providers += [HackerNewsCommunityProvider(http), guba_community]
        cn_community_providers = [guba_community]
        content = content_service or ContentService(
            settings,
            cache,
            us_provider=finnhub_content,
            us_news_providers=us_news_providers,
            us_dividend_provider=yahoo_content,
            cn_provider=eastmoney_content,
            us_community_providers=us_community_providers,
            cn_community_providers=cn_community_providers,
            translator=translator,
        )

        scheduler = None
        if settings.enable_scheduler:
            scheduler = SchedulerManager(settings, session_factory, market_service)
            scheduler.start()

        app.state.settings = settings
        app.state.translator = getattr(content, "translator", None) or translator
        app.state.session_factory = session_factory
        app.state.engine = engine
        app.state.services = Services(
            settings=settings,
            session_factory=session_factory,
            cache=cache,
            http=http,
            market_service=market_service,
            search_service=search_service,
            content_service=content,
            history_provider=history,
            scheduler=scheduler,
            ai_service=ai_service,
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
        description="跨市场投资组合管理 App 后端（A 股 + 美股，V2.4：新增 AI 诊断）。所有金额字段为十进制字符串。",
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

    # 无状态网关（任何模式都提供）：行情、资讯、翻译、AI 脱敏分析
    app.include_router(assets.router)
    app.include_router(ai_diagnosis.router)
    app.include_router(market.router)
    app.include_router(translate.router)
    app.include_router(content.router)

    # 兼容旧客户端的有状态个人数据接口：Local-First 之后只在 ENABLE_PERSONAL_API=1 时挂载
    if settings.enable_personal_api:
        app.include_router(portfolios.router)
        app.include_router(holdings.router)
        app.include_router(family_assets.router)
        app.include_router(backup.router)
    return app


app = create_app()