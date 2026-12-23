"""家庭资产（资产负债表）接口：汇总、条目 CRUD、月度快照。"""
from __future__ import annotations

import uuid

from fastapi import APIRouter, Depends, HTTPException, Query, Response, status
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from ..container import Services
from ..deps import get_services, get_session, require_user
from ..models import FamilyAssetItem
from ..schemas import (
    FamilyAssetItemCreate,
    FamilyAssetItemOut,
    FamilyAssetSnapshotListOut,
    FamilyAssetSummaryOut,
)
from ..services.family_asset_service import (
    build_summary,
    list_snapshots,
    present_item,
    upsert_month_snapshot,
)

router = APIRouter(prefix="/api/v1/family-assets", tags=["family-assets"])


async def _get_item_or_404(session: AsyncSession, user_id: uuid.UUID, item_id: uuid.UUID) -> FamilyAssetItem:
    item = (
        await session.execute(
            select(FamilyAssetItem).where(FamilyAssetItem.id == item_id, FamilyAssetItem.user_id == user_id)
        )
    ).scalar_one_or_none()
    if item is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="条目不存在")
    return item


@router.get("/summary", response_model=FamilyAssetSummaryOut, summary="家庭资产总览（净资产 / 构成 / 条目 / 提示）")
async def family_asset_summary(
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
    services: Services = Depends(get_services),
) -> FamilyAssetSummaryOut:
    raw = await build_summary(session, services.market_service, user_id)
    return FamilyAssetSummaryOut(**raw)


@router.post(
    "/items",
    response_model=FamilyAssetItemOut,
    status_code=status.HTTP_201_CREATED,
    summary="新增家庭资产条目（并刷新当月快照）",
)
async def create_family_asset_item(
    payload: FamilyAssetItemCreate,
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
    services: Services = Depends(get_services),
) -> FamilyAssetItemOut:
    item = FamilyAssetItem(
        user_id=user_id,
        category=payload.category,
        name=payload.name,
        amount=payload.amount,
        currency=payload.currency,
        note=payload.note,
    )
    session.add(item)
    await session.commit()
    await session.refresh(item)
    await upsert_month_snapshot(session, services.market_service, user_id)
    await session.refresh(item)
    fx, _, _ = await services.market_service.get_fx_usd_cny(session)
    return FamilyAssetItemOut(**present_item(item, fx))


@router.put("/items/{item_id}", response_model=FamilyAssetItemOut, summary="整条替换家庭资产条目（并刷新当月快照）")
async def update_family_asset_item(
    item_id: uuid.UUID,
    payload: FamilyAssetItemCreate,
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
    services: Services = Depends(get_services),
) -> FamilyAssetItemOut:
    item = await _get_item_or_404(session, user_id, item_id)
    item.category = payload.category
    item.name = payload.name
    item.amount = payload.amount
    item.currency = payload.currency
    item.note = payload.note
    await session.commit()
    await upsert_month_snapshot(session, services.market_service, user_id)
    await session.refresh(item)
    fx, _, _ = await services.market_service.get_fx_usd_cny(session)
    return FamilyAssetItemOut(**present_item(item, fx))


@router.delete("/items/{item_id}", status_code=status.HTTP_204_NO_CONTENT, summary="删除家庭资产条目（并刷新当月快照）")
async def delete_family_asset_item(
    item_id: uuid.UUID,
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
    services: Services = Depends(get_services),
) -> Response:
    item = await _get_item_or_404(session, user_id, item_id)
    await session.delete(item)
    await session.commit()
    await upsert_month_snapshot(session, services.market_service, user_id)
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.get("/snapshots", response_model=FamilyAssetSnapshotListOut, summary="家庭净资产月度快照（升序，含较上一期变动）")
async def family_asset_snapshots(
    limit: int = Query(default=24, ge=1, le=120),
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
) -> FamilyAssetSnapshotListOut:
    points = await list_snapshots(session, user_id, limit=limit)
    return FamilyAssetSnapshotListOut(currency="CNY", points=points)