from __future__ import annotations

import uuid
from decimal import Decimal, ROUND_HALF_UP

from fastapi import APIRouter, Depends, HTTPException, Response, status
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from ..container import Services
from ..deps import get_services, get_session, require_user
from ..models import Asset, Holding, Portfolio
from ..schemas import HoldingCreate, HoldingMutationOut, HoldingUpdate
from ..services.portfolio_service import q4

router = APIRouter(prefix="/api/v1/portfolios/{portfolio_id}/holdings", tags=["holdings"])

SIX_DP = Decimal("0.000001")


async def _get_portfolio(session: AsyncSession, user_id: uuid.UUID, portfolio_id: uuid.UUID) -> Portfolio:
    portfolio = (
        await session.execute(
            select(Portfolio).where(Portfolio.id == portfolio_id, Portfolio.user_id == user_id)
        )
    ).scalar_one_or_none()
    if portfolio is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="组合不存在")
    return portfolio


async def _ensure_asset(session: AsyncSession, services: Services, symbol_key: str) -> Asset:
    """确保标的已入库且有价格；不存在则按需实时拉取一次行情（顺带写入名称/类型/分类）。"""
    asset = await session.get(Asset, symbol_key)
    if asset is not None and asset.last_price > 0:
        return asset
    try:
        await services.market_service.refresh_quotes(session, [symbol_key], force=True)
    except Exception:
        pass
    asset = await session.get(Asset, symbol_key)
    if asset is not None:
        await session.refresh(asset)
    if asset is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail=f"无法识别的标的 {symbol_key}：行情源未返回该代码，请检查市场前缀与代码",
        )
    return asset


@router.post("", response_model=HoldingMutationOut, summary="新增持仓（同一标的已存在时按加权平均成本合并）")
async def add_holding(
    portfolio_id: uuid.UUID,
    payload: HoldingCreate,
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
    services: Services = Depends(get_services),
) -> HoldingMutationOut:
    await _get_portfolio(session, user_id, portfolio_id)
    await _ensure_asset(session, services, payload.symbol_key)

    existing = (
        await session.execute(
            select(Holding).where(
                Holding.portfolio_id == portfolio_id, Holding.symbol_key == payload.symbol_key
            )
        )
    ).scalar_one_or_none()

    merged = existing is not None
    if existing is None:
        holding = Holding(
            portfolio_id=portfolio_id,
            symbol_key=payload.symbol_key,
            quantity=payload.quantity.quantize(SIX_DP),
            avg_cost=payload.avg_cost.quantize(SIX_DP),
        )
        session.add(holding)
    else:
        old_qty = Decimal(existing.quantity)
        old_cost = old_qty * Decimal(existing.avg_cost)
        new_qty = (old_qty + payload.quantity).quantize(SIX_DP)
        new_avg = ((old_cost + payload.quantity * payload.avg_cost) / new_qty).quantize(
            SIX_DP, rounding=ROUND_HALF_UP
        )
        existing.quantity = new_qty
        existing.avg_cost = new_avg
        holding = existing

    await session.commit()
    await session.refresh(holding)
    return HoldingMutationOut(holding=holding, merged=merged)


@router.put("/{holding_id}", response_model=HoldingMutationOut, summary="修改持仓股数 / 成本均价")
async def update_holding(
    portfolio_id: uuid.UUID,
    holding_id: uuid.UUID,
    payload: HoldingUpdate,
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
) -> HoldingMutationOut:
    await _get_portfolio(session, user_id, portfolio_id)
    holding = (
        await session.execute(
            select(Holding).where(Holding.id == holding_id, Holding.portfolio_id == portfolio_id)
        )
    ).scalar_one_or_none()
    if holding is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="持仓不存在")
    if payload.quantity is not None:
        holding.quantity = payload.quantity.quantize(SIX_DP)
    if payload.avg_cost is not None:
        holding.avg_cost = payload.avg_cost.quantize(SIX_DP)
    await session.commit()
    await session.refresh(holding)
    return HoldingMutationOut(holding=holding, merged=False)


@router.delete("/{holding_id}", status_code=status.HTTP_204_NO_CONTENT, summary="删除持仓")
async def delete_holding(
    portfolio_id: uuid.UUID,
    holding_id: uuid.UUID,
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
) -> Response:
    await _get_portfolio(session, user_id, portfolio_id)
    holding = (
        await session.execute(
            select(Holding).where(Holding.id == holding_id, Holding.portfolio_id == portfolio_id)
        )
    ).scalar_one_or_none()
    if holding is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="持仓不存在")
    await session.delete(holding)
    await session.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)