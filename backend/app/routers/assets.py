from __future__ import annotations

import uuid
from datetime import datetime, timezone
from decimal import Decimal, ROUND_HALF_UP

from fastapi import APIRouter, Depends, HTTPException, Query, status
from sqlalchemy.ext.asyncio import AsyncSession

from ..container import Services
from ..deps import get_services, get_session, require_personal_api, require_user
from ..models import Asset
from ..schemas import (
    AssetDetailOut,
    AssetSearchItemOut,
    AssetSearchOut,
    AssetSectorUpdate,
    InsightsOut,
    normalize_symbol_key,
)
from ..services.alerts import DEFAULT_ALERT_CONFIG, evaluate_alerts
from ..services.portfolio_service import as_utc, build_overview, q2, q4
from ..timeutil import today_sh_date

router = APIRouter(prefix="/api/v1/assets", tags=["assets"], dependencies=[Depends(require_user)])


def _pct_chg(price: Decimal, prev_close: Decimal) -> Decimal | None:
    if prev_close is None or prev_close <= 0:
        return None
    return q2((price - prev_close) / prev_close * 100)


@router.get("/search", response_model=AssetSearchOut, summary="搜索 A 股 / 美股 / ETF（代码、中文名、拼音首字母）")
async def search_assets(
    q: str = Query(min_length=1, max_length=32, description="代码 / 名称 / 拼音首字母，如 NVDA、茅台、gzmt"),
    limit: int = Query(default=20, ge=1, le=50),
    with_quote: bool = Query(default=True, description="是否附带最新价与涨跌幅（会触发一次批量报价）"),
    session: AsyncSession = Depends(get_session),
    services: Services = Depends(get_services),
) -> AssetSearchOut:
    hits = await services.search_service.search(session, q, limit)
    if hits:
        await services.market_service.remember_assets(session, hits)
    quote_map = {}
    if with_quote and hits:
        keys = [h.symbol_key for h in hits]
        try:
            await services.market_service.refresh_quotes(session, keys, force=False)
            quote_map = await services.market_service.get_cached_quotes(keys)
        except Exception:
            quote_map = {}
    items: list[AssetSearchItemOut] = []
    for h in hits:
        quote = quote_map.get(h.symbol_key)
        items.append(
            AssetSearchItemOut(
                symbol_key=h.symbol_key,
                symbol=h.symbol,
                market=h.market,
                asset_type=h.asset_type,
                name=h.name,
                pinyin=h.pinyin,
                currency=h.currency,
                last_price=quote.price if quote else None,
                prev_close=quote.prev_close if quote else None,
                pct_chg=_pct_chg(quote.price, quote.prev_close) if quote else None,
            )
        )
    return AssetSearchOut(items=items)


async def _get_or_fetch_asset(session: AsyncSession, services: Services, raw_symbol_key: str) -> Asset:
    try:
        key = normalize_symbol_key(raw_symbol_key)
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_CONTENT, detail=str(exc)) from exc
    asset = await session.get(Asset, key)
    if asset is None or asset.last_price <= 0:
        try:
            await services.market_service.refresh_quotes(session, [key], force=True)
        except Exception:
            pass
        asset = await session.get(Asset, key)
        if asset is not None:
            await session.refresh(asset)
    if asset is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail=f"标的不存在：{key}")
    return asset


def _present(asset: Asset) -> AssetDetailOut:
    return AssetDetailOut(
        symbol_key=asset.symbol_key,
        symbol=asset.symbol_key.split(":", 1)[1],
        market=asset.market,
        asset_type=asset.asset_type,
        name=asset.name,
        pinyin=asset.pinyin,
        currency=asset.currency,
        sector=asset.sector,
        sector_source=asset.sector_source,
        last_price=q4(Decimal(asset.last_price or 0)),
        prev_close=q4(Decimal(asset.prev_close or 0)),
        pct_chg=_pct_chg(Decimal(asset.last_price or 0), Decimal(asset.prev_close or 0)),
        price_ts=as_utc(asset.price_ts),
        price_source=asset.price_source,
        stale=asset.last_price is None or Decimal(asset.last_price) <= 0 or asset.price_ts is None,
    )


@router.get("/{symbol_key}", response_model=AssetDetailOut, summary="标的详情（不存在时按需拉取一次行情）")
async def get_asset(
    symbol_key: str,
    session: AsyncSession = Depends(get_session),
    services: Services = Depends(get_services),
) -> AssetDetailOut:
    asset = await _get_or_fetch_asset(session, services, symbol_key)
    return _present(asset)


@router.patch("/{symbol_key}", response_model=AssetDetailOut, summary="手动修正标的行业分类")
async def update_asset_sector(
    symbol_key: str,
    payload: AssetSectorUpdate,
    session: AsyncSession = Depends(get_session),
    services: Services = Depends(get_services),
) -> AssetDetailOut:
    asset = await _get_or_fetch_asset(session, services, symbol_key)
    asset.sector = payload.sector
    asset.sector_source = "manual"
    await session.commit()
    await session.refresh(asset)
    return _present(asset)


_LEVEL_ORDER = {"red": 0, "yellow": 1, "info": 2}


@router.get(
    "/{symbol_key}/insights",
    response_model=InsightsOut,
    dependencies=[Depends(require_personal_api)],
    summary="个股资讯 / 评级趋势 / 分红 / 风险提醒（每块独立 available，失败只隐藏不报错）",
)
async def get_asset_insights(
    symbol_key: str,
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
    services: Services = Depends(get_services),
) -> InsightsOut:
    asset = await _get_or_fetch_asset(session, services, symbol_key)
    key = asset.symbol_key
    symbol = key.split(":", 1)[1]
    content = services.content_service
    if content is None:
        unavailable = {"available": False, "reason": "not_configured"}
        return InsightsOut(
            symbol_key=key,
            market=asset.market,
            as_of=datetime.now(timezone.utc),
            news=unavailable,
            rating=unavailable,
            dividends=unavailable,
            warnings=[],
        )

    # 风险提醒：先看该标的是否在用户持仓里（合并视图），再叠加体检里点名该标的的预警
    raw = await build_overview(session, services.market_service, user_id)
    row = next((h for h in raw["holdings"] if h["symbol_key"] == key), None)
    warnings: list[dict] = []
    if row is not None:
        events: dict[str, dict] = {}
        if asset.market == "US":
            earnings = await content.earnings_date(key, asset.market, symbol)
            if earnings is not None:
                events[key] = {"earnings_date": earnings}
        alerts = evaluate_alerts([row], events=events, today=today_sh_date(), config=DEFAULT_ALERT_CONFIG)
        warnings.extend(a.to_dict() for a in alerts)
    for w in raw["health"]["warnings"]:
        if key in (w.get("symbols") or []):
            warnings.append({**w, "source": "health"})
    warnings.sort(key=lambda w: _LEVEL_ORDER.get(w.get("level") or "", 9))

    try:
        last_price = Decimal(asset.last_price) if asset.last_price is not None else None
    except Exception:
        last_price = None
    if last_price is not None and last_price <= 0:
        last_price = None

    insights = await content.get_insights(
        symbol_key=key,
        market=asset.market,
        symbol=symbol,
        currency=asset.currency,
        last_price=last_price,
        warnings=warnings,
    )
    return InsightsOut(**insights)