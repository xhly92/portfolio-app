"""家庭资产（资产负债表）接口：汇总、条目 CRUD、月度快照。"""
from __future__ import annotations

import uuid
from datetime import date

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
    MonthlyChangesOut,
    NetWorthBackfillIn,
    NetWorthBackfillOut,
    NetWorthSeriesOut,
)
from ..services.family_asset_service import (
    backfill_net_worth,
    build_summary,
    delete_daily_point,
    list_monthly_changes,
    list_networth_series,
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
        sub_type=payload.sub_type,
        annual_rate=payload.annual_rate,
        start_date=payload.start_date,
        maturity_date=payload.maturity_date,
        metal_kind=payload.metal_kind,
        metal_form=payload.metal_form,
        grams=payload.grams,
        unit_price=payload.unit_price,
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
    item.sub_type = payload.sub_type
    item.annual_rate = payload.annual_rate
    item.start_date = payload.start_date
    item.maturity_date = payload.maturity_date
    item.metal_kind = payload.metal_kind
    item.metal_form = payload.metal_form
    item.grams = payload.grams
    item.unit_price = payload.unit_price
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

# --------------------------------------------------------------------------- 净资产时间轴


@router.post(
    "/networth-snapshot",
    response_model=NetWorthBackfillOut,
    status_code=status.HTTP_201_CREATED,
    summary="补写「今天」的净资产点位（App 打开时间轴时调用，幂等）",
)
async def family_networth_today_snapshot(
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
    services: Services = Depends(get_services),
) -> NetWorthBackfillOut:
    snap = await upsert_month_snapshot(session, services.market_service, user_id)
    await session.commit()
    return NetWorthBackfillOut(
        month=snap.month,
        date=snap.updated_at.date() if snap.updated_at else date.today(),
        net_worth=snap.net_worth,
        total_assets=snap.total_assets,
        total_liabilities=snap.total_liabilities,
        source="actual",
    )


@router.get("/networth-series", response_model=NetWorthSeriesOut, summary="家庭净资产时间轴（日/月末折线 + 区间摘要）")
async def family_networth_series(
    range: str = Query(default="6M", description="1M / 3M / 6M / 1Y / ALL", alias="range"),
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
) -> NetWorthSeriesOut:
    try:
        data = await list_networth_series(session, user_id, range_key=range)
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc
    return NetWorthSeriesOut(**data)


@router.get("/monthly-changes", response_model=MonthlyChangesOut, summary="每月净资产变化（含分类贡献）")
async def family_monthly_changes(
    months: int = Query(default=12, ge=1, le=60),
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
) -> MonthlyChangesOut:
    items = await list_monthly_changes(session, user_id, months=months)
    return MonthlyChangesOut(currency="CNY", items=items)


@router.post(
    "/networth-backfill",
    response_model=NetWorthBackfillOut,
    status_code=status.HTTP_201_CREATED,
    summary="补录历史月份的净资产（source=manual，写到该月最后一天，幂等）",
)
async def family_networth_backfill(
    payload: NetWorthBackfillIn,
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
) -> NetWorthBackfillOut:
    try:
        data = await backfill_net_worth(
            session,
            user_id,
            month=payload.month,
            net_worth=payload.net_worth,
            total_assets=payload.total_assets,
            total_liabilities=payload.total_liabilities,
        )
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc
    return NetWorthBackfillOut(**data)


@router.delete(
    "/networth-series/{trade_date}",
    status_code=status.HTTP_204_NO_CONTENT,
    summary="删除一条补录点（系统实测点不可删）",
)
async def family_networth_delete_point(
    trade_date: date,
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
) -> Response:
    try:
        await delete_daily_point(session, user_id, trade_date)
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc
    return Response(status_code=status.HTTP_204_NO_CONTENT)
