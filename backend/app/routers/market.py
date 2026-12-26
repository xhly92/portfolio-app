from __future__ import annotations

import uuid
from decimal import Decimal

from fastapi import APIRouter, Depends, HTTPException, status
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from ..api_helpers import market_status_list
from ..container import Services
from ..deps import get_services, get_session, require_personal_api, require_user
from ..models import Asset, Holding, Portfolio
from ..schemas import (
    FxHistoryPointOut,
    FxOut,
    HistoryBarOut,
    HistoryIn,
    HistoryOut,
    MarketRefreshOut,
    MarketRefreshRequest,
    MarketStatusOut,
    QuoteSnapshotOut,
    QuotesOut,
    SymbolHistoryOut,
    SymbolKeysIn,
)
from ..services.performance_service import build_symbol_history
from ..services.portfolio_service import (
    DEFAULT_STALE_AFTER,
    ZERO,
    as_utc,
    q2,
    q4,
)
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


@router.post("/refresh", response_model=MarketRefreshOut, dependencies=[Depends(require_personal_api)], summary="强制刷新行情与汇率（下拉刷新，旧接口：依赖个人持仓表）")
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


@router.post(
    "/quotes",
    response_model=QuotesOut,
    summary="批量取最新报价（客户端只传 symbol_key，不读写任何个人表）",
)
async def batch_quotes(
    payload: SymbolKeysIn,
    session: AsyncSession = Depends(get_session),
    services: Services = Depends(get_services),
    _: uuid.UUID = Depends(require_user),
) -> QuotesOut:
    keys = payload.symbol_keys
    now = now_utc()
    if not keys:
        return QuotesOut(as_of=now, quotes=[], failed=[])

    report = await services.market_service.refresh_quotes(session, keys, force=False)
    rows = (
        await session.execute(select(Asset).where(Asset.symbol_key.in_(keys)))
    ).scalars().all()
    assets = {a.symbol_key: a for a in rows}

    quotes: list[QuoteSnapshotOut] = []
    failed: list[str] = []
    for key in keys:
        asset = assets.get(key)
        price = Decimal(asset.last_price or 0) if asset is not None else ZERO
        if asset is None or price <= 0:
            failed.append(key)
            continue
        prev_close = Decimal(asset.prev_close or 0)
        change = (price - prev_close) if prev_close > 0 else ZERO
        change_pct = (change / prev_close * 100) if prev_close > 0 else ZERO
        price_ts = as_utc(asset.price_ts)
        stale = price_ts is None or (now - price_ts) > DEFAULT_STALE_AFTER
        quotes.append(
            QuoteSnapshotOut(
                symbol_key=key,
                price=q4(price),
                prev_close=q4(prev_close),
                change=q4(change),
                change_pct=q2(change_pct),
                currency=asset.currency,
                name=asset.name,
                quote_ts=price_ts,
                source=asset.price_source,
                stale=stale,
            )
        )

    # report.failed 里是从未取到过价格的标的；已在上面统一归类，避免重复
    return QuotesOut(as_of=now, quotes=quotes, failed=failed)


@router.post(
    "/history",
    response_model=HistoryOut,
    summary="批量取区间日 K 与历史汇率（客户端本地算收益曲线）",
)
async def batch_history(
    payload: HistoryIn,
    session: AsyncSession = Depends(get_session),
    services: Services = Depends(get_services),
    _: uuid.UUID = Depends(require_user),
) -> HistoryOut:
    rate, _, _ = await services.market_service.get_fx_usd_cny(session)
    data = await build_symbol_history(
        services.history_provider,
        services.market_service.cache,
        services.market_service,
        payload.symbol_keys,
        payload.range,
    )
    return HistoryOut(
        range=str(data["range"]),
        as_of=now_utc(),
        latest_fx=Decimal(rate),
        series=[
            SymbolHistoryOut(
                symbol_key=item["symbol_key"],
                currency=item["currency"],
                bars=[HistoryBarOut(date=b["date"], close=Decimal(b["close"])) for b in item["bars"]],
            )
            for item in data["series"]
        ],
        fx_history=[
            FxHistoryPointOut(date=p["date"], usd_cny=Decimal(p["usd_cny"])) for p in data["fx_history"]
        ],
    )