from __future__ import annotations

import uuid

from fastapi import APIRouter, Depends, HTTPException, status
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from ..api_helpers import market_status_list
from ..container import Services
from ..deps import get_services, get_session, require_user
from ..models import Asset, Holding, Portfolio
from ..schemas import FxOut, MarketRefreshOut, MarketRefreshRequest, MarketStatusOut
from ..timeutil import market_in_session, now_utc

router = APIRouter(prefix="/api/v1/market", tags=["market"])


@router.get("/status", response_model=MarketStatusOut, summary="汇率 + 各市场是否处于交易时段")
async def market_status(
    session: AsyncSession = Depends(get_session),
    services: Services = Depends(get_services),
    _: uuid.UUID = Depends(require_user),
) -> MarketStatusOut:
    rate, rate_date, source = await services.market_service.get_fx_usd_cny(session)
    return MarketStatusOut(
        fx=FxOut(usd_cny=rate, date=rate_date, source=source),
        market_status=market_status_list({m: market_in_session(m) for m in ("CN", "US")}),
        server_time=now_utc(),
    )


@router.post("/refresh", response_model=MarketRefreshOut, summary="强制刷新行情与汇率（下拉刷新）")
async def refresh_market(
    payload: MarketRefreshRequest | None = None,
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
    services: Services = Depends(get_services),
) -> MarketRefreshOut:
    market_service = services.market_service
    fx_updated = False
    rate, rate_date, source = await market_service.get_fx_usd_cny(session)
    try:
        rate, rate_date, source = await market_service.get_fx_usd_cny(session, force=True)
        fx_updated = True
    except Exception:
        pass

    stmt = (
        select(Asset.symbol_key)
        .join(Holding, Holding.symbol_key == Asset.symbol_key)
        .distinct()
    )
    if payload is not None and payload.portfolio_id is not None:
        owned = (
            await session.execute(
                select(Portfolio.id).where(Portfolio.id == payload.portfolio_id, Portfolio.user_id == user_id)
            )
        ).scalar_one_or_none()
        if owned is None:
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="组合不存在")
        stmt = stmt.where(Holding.portfolio_id == payload.portfolio_id)

    symbols = list((await session.execute(stmt)).scalars().all())
    report = await market_service.refresh_quotes(session, symbols, force=True)
    return MarketRefreshOut(
        updated=len(report.updated),
        sources=report.updated,
        failed=report.failed,
        fx_updated=fx_updated,
        fx=FxOut(usd_cny=rate, date=rate_date, source=source),
    )