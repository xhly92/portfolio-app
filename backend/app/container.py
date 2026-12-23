"""服务容器：把所有长生命周期对象挂在 app.state.services 上，便于测试时整体替换。"""
from __future__ import annotations

from dataclasses import dataclass

import httpx
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from .cache import Cache
from .config import Settings
from .scheduler import SchedulerManager
from .services.ai_service import AiDiagnosisService
from .services.content import ContentService
from .services.market_service import MarketService
from .services.providers.eastmoney import EastmoneyHistoryProvider
from .services.search_service import SearchService


@dataclass
class Services:
    settings: Settings
    session_factory: async_sessionmaker[AsyncSession]
    cache: Cache
    http: httpx.AsyncClient
    market_service: MarketService
    search_service: SearchService
    content_service: ContentService | None = None
    history_provider: EastmoneyHistoryProvider | None = None
    scheduler: SchedulerManager | None = None
    ai_service: AiDiagnosisService | None = None