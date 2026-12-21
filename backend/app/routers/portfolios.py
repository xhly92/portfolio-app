from __future__ import annotations

import uuid
from datetime import timedelta

from fastapi import APIRouter, Depends, HTTPException, Query, Response, status
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from ..api_helpers import present_overview, present_summary
from ..container import Services
from ..deps import get_services, get_session, require_user
from ..models import DailySnapshot, Portfolio
from ..schemas import (
    Currency,
    OverviewOut,
    PortfolioBriefOut,
    PortfolioCreate,
    PortfolioListOut,
    PortfolioOut,
    PortfolioSummaryOut,
    PortfolioUpdate,
    SnapshotListOut,
    SnapshotPointOut,
)
from ..services.portfolio_service import (
    build_overview,
    build_summary,
    compute_summary,
    load_holding_views,
    refresh_missing_prices,
    snapshot_to_point,
    take_snapshot,
)
from ..timeutil import market_in_session, today_sh_date

router = APIRouter(prefix="/api/v1/portfolios", tags=["portfolios"])


def _brief(portfolio: Portfolio, metrics: dict) -> dict:
    return {
        "id": portfolio.id,
        "name": portfolio.name,
        "base_currency": portfolio.base_currency,
        "holdings_count": len(metrics["holdings"]),
        "total_value": metrics["total_value"],
        "total_cost": metrics["total_cost"],
        "total_pnl": metrics["total_pnl"],
        "total_pnl_pct": metrics["total_pnl_pct"],
        "today_pnl": metrics["today_pnl"],
        "health_score": metrics["health"]["score"],
        "health_grade": metrics["health"]["grade"],
    }


async def _get_portfolio_or_404(
    session: AsyncSession, user_id: uuid.UUID, portfolio_id: uuid.UUID
) -> Portfolio:
    portfolio = (
        await session.execute(
            select(Portfolio).where(Portfolio.id == portfolio_id, Portfolio.user_id == user_id)
        )
    ).scalar_one_or_none()
    if portfolio is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="组合不存在")
    return portfolio


# ---------------------------------------------------------------- 静态路径优先注册


@router.get("", response_model=PortfolioListOut, summary="获取全部组合及每个组合的简要汇总")
async def list_portfolios(
    currency: Currency = "CNY",
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
    services: Services = Depends(get_services),
) -> PortfolioListOut:
    market_service = services.market_service
    fx_rate, fx_date, fx_source = await market_service.get_fx_usd_cny(session)
    portfolios = (
        await session.execute(
            select(Portfolio).where(Portfolio.user_id == user_id).order_by(Portfolio.created_at)
        )
    ).scalars().all()
    views = await load_holding_views(session, [p.id for p in portfolios])
    views = await refresh_missing_prices(session, market_service, views)
    status_map = {m: market_in_session(m) for m in ("CN", "US")}
    items = []
    for p in portfolios:
        p_views = [v for v in views if v.portfolio_id == p.id]
        metrics = compute_summary(p_views, display_currency=currency, fx_usd_cny=fx_rate, market_status=status_map)
        items.append(_brief(p, metrics))
    return PortfolioListOut(
        display_currency=currency,
        fx={"usd_cny": fx_rate, "date": fx_date, "source": fx_source},
        items=items,
    )


@router.post("", response_model=PortfolioOut, status_code=status.HTTP_201_CREATED, summary="新建组合")
async def create_portfolio(
    payload: PortfolioCreate,
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
) -> Portfolio:
    portfolio = Portfolio(user_id=user_id, name=payload.name, base_currency=payload.base_currency)
    session.add(portfolio)
    await session.commit()
    await session.refresh(portfolio)
    return portfolio


@router.get("/overview", response_model=OverviewOut, summary="全部资产聚合视图（所有组合合并）")
async def portfolios_overview(
    currency: Currency = "CNY",
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
    services: Services = Depends(get_services),
) -> OverviewOut:
    raw = await build_overview(session, services.market_service, user_id, currency)
    return OverviewOut(**present_overview(raw))


@router.patch("/{portfolio_id}", response_model=PortfolioOut, summary="修改组合名称 / 基准币种")
async def update_portfolio(
    portfolio_id: uuid.UUID,
    payload: PortfolioUpdate,
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
) -> Portfolio:
    portfolio = await _get_portfolio_or_404(session, user_id, portfolio_id)
    if payload.name is not None:
        portfolio.name = payload.name.strip()
    if payload.base_currency is not None:
        portfolio.base_currency = payload.base_currency
    await session.commit()
    await session.refresh(portfolio)
    return portfolio


@router.delete("/{portfolio_id}", status_code=status.HTTP_204_NO_CONTENT, summary="删除组合（连同持仓与快照）")
async def delete_portfolio(
    portfolio_id: uuid.UUID,
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
) -> Response:
    portfolio = await _get_portfolio_or_404(session, user_id, portfolio_id)
    await session.delete(portfolio)
    await session.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.get("/{portfolio_id}/summary", response_model=PortfolioSummaryOut, summary="单组合聚合视图")
async def portfolio_summary(
    portfolio_id: uuid.UUID,
    currency: Currency | None = Query(default=None, description="展示币种，不传则使用组合的基准币种"),
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
    services: Services = Depends(get_services),
) -> PortfolioSummaryOut:
    portfolio = await _get_portfolio_or_404(session, user_id, portfolio_id)
    raw = await build_summary(session, services.market_service, portfolio, currency)
    return PortfolioSummaryOut(**present_summary(raw))


@router.post("/{portfolio_id}/refresh", response_model=PortfolioSummaryOut, summary="强制刷新该组合行情并返回最新汇总")
async def refresh_portfolio(
    portfolio_id: uuid.UUID,
    currency: Currency | None = Query(default=None),
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
    services: Services = Depends(get_services),
) -> PortfolioSummaryOut:
    portfolio = await _get_portfolio_or_404(session, user_id, portfolio_id)
    market_service = services.market_service
    views = await load_holding_views(session, [portfolio.id])
    if views:
        try:
            await market_service.refresh_quotes(session, [v.symbol_key for v in views], force=True)
        except Exception:
            pass  # 外部行情失败时用库内最新价兜底
    raw = await build_summary(session, market_service, portfolio, currency)
    return PortfolioSummaryOut(**present_summary(raw))


@router.get("/{portfolio_id}/snapshots", response_model=SnapshotListOut, summary="组合每日净值快照（历史收益曲线）")
async def list_snapshots(
    portfolio_id: uuid.UUID,
    days: int = Query(default=90, ge=1, le=3650),
    currency: Currency | None = Query(default=None),
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
) -> SnapshotListOut:
    portfolio = await _get_portfolio_or_404(session, user_id, portfolio_id)
    display_currency = currency or portfolio.base_currency
    cutoff = today_sh_date() - timedelta(days=days - 1)
    snaps = (
        await session.execute(
            select(DailySnapshot)
            .where(DailySnapshot.portfolio_id == portfolio.id, DailySnapshot.snapshot_date >= cutoff)
            .order_by(DailySnapshot.snapshot_date)
        )
    ).scalars().all()
    return SnapshotListOut(
        portfolio_id=portfolio.id,
        currency=display_currency,
        points=[snapshot_to_point(s, display_currency) for s in snaps],
    )


@router.post("/{portfolio_id}/snapshots", response_model=SnapshotPointOut, summary="立即生成/覆盖今日快照")
async def create_snapshot_now(
    portfolio_id: uuid.UUID,
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
    services: Services = Depends(get_services),
) -> SnapshotPointOut:
    portfolio = await _get_portfolio_or_404(session, user_id, portfolio_id)
    snap = await take_snapshot(session, services.market_service, portfolio)
    return SnapshotPointOut(**snapshot_to_point(snap, portfolio.base_currency))