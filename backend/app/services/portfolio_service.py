"""组合聚合计算（纯函数，Decimal 精确运算）+ 数据库读取编排。

口径说明（与产品确认）：
- 总资产 / 累计收益：按展示币种统一折算（USD→CNY 乘汇率，CNY→USD 除汇率）。
- 今日盈亏：**按市场分开统计，不相加**。A 股用 A 股昨收、人民币计价；美股用美股昨收、美元计价。
  每个市场另外给出按展示币种折算的 amount_display，方便前端展示，但不做跨市场合并。
"""
from __future__ import annotations

import uuid
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from decimal import Decimal, ROUND_HALF_UP

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from ..models import Asset, DailySnapshot, Holding, Portfolio
from .market_service import MarketService
from .scoring import MARKET_LABELS, WeightItem, evaluate

CENT = Decimal("0.01")
FOUR_DP = Decimal("0.0001")
ZERO = Decimal("0")
SUPPORTED_CURRENCIES = ("CNY", "USD")
CURRENCY_LABELS = {"CNY": "人民币", "USD": "美元"}
ASSET_TYPE_LABELS = {"STOCK": "股票", "ETF": "ETF"}
UNCLASSIFIED_SECTOR = "其他"
DEFAULT_STALE_AFTER = timedelta(days=4)  # 覆盖周末 + 一般节假日


def q2(value: Decimal) -> Decimal:
    return value.quantize(CENT, rounding=ROUND_HALF_UP)


def q4(value: Decimal) -> Decimal:
    return value.quantize(FOUR_DP, rounding=ROUND_HALF_UP)


def as_utc(dt: datetime | None) -> datetime | None:
    """SQLite 读回的时间戳是 naive（写入时已统一为 UTC），这里补回 UTC 时区；Postgres 直接转 UTC。"""
    if dt is None:
        return None
    if dt.tzinfo is None:
        return dt.replace(tzinfo=timezone.utc)
    return dt.astimezone(timezone.utc)


def convert_currency(amount: Decimal, from_ccy: str, to_ccy: str, fx_usd_cny: Decimal) -> Decimal:
    if from_ccy == to_ccy:
        return amount
    if from_ccy == "USD" and to_ccy == "CNY":
        return amount * fx_usd_cny
    if from_ccy == "CNY" and to_ccy == "USD":
        return amount / fx_usd_cny
    raise ValueError(f"unsupported currency conversion: {from_ccy}->{to_ccy}")


@dataclass(slots=True)
class HoldingView:
    holding_id: uuid.UUID | None
    portfolio_id: uuid.UUID | None
    symbol_key: str
    market: str
    asset_type: str
    name: str
    currency: str
    sector: str | None
    quantity: Decimal
    avg_cost: Decimal
    last_price: Decimal
    prev_close: Decimal
    price_ts: datetime | None
    price_source: str | None = None


def view_from_holding(holding: Holding) -> HoldingView:
    a: Asset = holding.asset
    return HoldingView(
        holding_id=holding.id,
        portfolio_id=holding.portfolio_id,
        symbol_key=a.symbol_key,
        market=a.market,
        asset_type=a.asset_type,
        name=a.name,
        currency=a.currency,
        sector=a.sector,
        quantity=Decimal(holding.quantity),
        avg_cost=Decimal(holding.avg_cost),
        last_price=Decimal(a.last_price or 0),
        prev_close=Decimal(a.prev_close or 0),
        price_ts=a.price_ts,
        price_source=a.price_source,
    )


def merge_views_by_symbol(views: list[HoldingView]) -> list[HoldingView]:
    """把多个组合里的同一标的合并为一个视图（全部资产 Tab 用）。"""
    buckets: dict[str, list[HoldingView]] = {}
    for v in views:
        buckets.setdefault(v.symbol_key, []).append(v)
    merged: list[HoldingView] = []
    for group in buckets.values():
        first = group[0]
        total_qty = sum((g.quantity for g in group), ZERO)
        total_cost = sum((g.quantity * g.avg_cost for g in group), ZERO)
        avg_cost = (total_cost / total_qty) if total_qty > 0 else ZERO
        merged.append(
            HoldingView(
                holding_id=None,
                portfolio_id=None,
                symbol_key=first.symbol_key,
                market=first.market,
                asset_type=first.asset_type,
                name=first.name,
                currency=first.currency,
                sector=first.sector,
                quantity=total_qty,
                avg_cost=avg_cost,
                last_price=first.last_price,
                prev_close=first.prev_close,
                price_ts=first.price_ts,
                price_source=first.price_source,
            )
        )
    return merged


# --------------------------------------------------------------------------- 纯计算


def compute_summary(
    views: list[HoldingView],
    *,
    display_currency: str,
    fx_usd_cny: Decimal,
    market_status: dict[str, bool],
    now: datetime | None = None,
    stale_after: timedelta = DEFAULT_STALE_AFTER,
    realized_pnl: Decimal = ZERO,
) -> dict:
    now = now or datetime.now(timezone.utc)
    if display_currency not in SUPPORTED_CURRENCIES:
        raise ValueError(f"unsupported currency: {display_currency}")

    holding_rows: list[dict] = []
    holdings_value = ZERO  # 仅持仓市值合计（计算权重/分布用，不含已实现盈亏）
    total_cost = ZERO
    prev_value_display = ZERO
    per_market_today: dict[str, dict[str, Decimal]] = {}
    raw: list[dict] = []

    for v in views:
        mv_native = v.quantity * v.last_price
        cost_native = v.quantity * v.avg_cost
        pnl_native = mv_native - cost_native
        pnl_pct = (pnl_native / cost_native * 100) if cost_native > 0 else ZERO
        today_change = (v.last_price - v.prev_close) if v.prev_close > 0 else ZERO
        today_native = (v.quantity * (v.last_price - v.prev_close)) if v.prev_close > 0 else ZERO
        today_pct = ((v.last_price - v.prev_close) / v.prev_close * 100) if v.prev_close > 0 else ZERO

        mv_display = convert_currency(mv_native, v.currency, display_currency, fx_usd_cny)
        cost_display = convert_currency(cost_native, v.currency, display_currency, fx_usd_cny)
        pnl_display = mv_display - cost_display
        today_display = convert_currency(today_native, v.currency, display_currency, fx_usd_cny)
        prev_display = convert_currency(v.quantity * v.prev_close, v.currency, display_currency, fx_usd_cny)

        holdings_value += mv_display
        total_cost += cost_display
        prev_value_display += prev_display

        bucket = per_market_today.setdefault(
            v.market, {"amount": ZERO, "prev_value": ZERO, "currency": v.currency}
        )
        bucket["amount"] += today_native
        bucket["prev_value"] += v.quantity * v.prev_close

        price_ts_utc = as_utc(v.price_ts)
        stale = v.last_price <= 0 or price_ts_utc is None or (now - price_ts_utc) > stale_after
        raw.append(
            {
                "view": v,
                "mv_native": mv_native,
                "mv_display": mv_display,
                "cost_display": cost_display,
                "pnl_native": pnl_native,
                "pnl_display": pnl_display,
                "pnl_pct": pnl_pct,
                "today_change": today_change,
                "today_native": today_native,
                "today_display": today_display,
                "today_pct": today_pct,
                "stale": stale,
                "price_ts_utc": price_ts_utc,
            }
        )

    # 总资产净值只算当前持仓市值（不含已实现盈亏）；累计总收益 = (总资产净值 + 已实现盈亏) - 当前持仓总成本
    total_value = holdings_value
    total_pnl = (total_value + realized_pnl) - total_cost
    total_pnl_pct = (total_pnl / total_cost * 100) if total_cost > 0 else ZERO

    weights: dict[int, Decimal] = {}
    for idx, r in enumerate(raw):
        w = (r["mv_display"] / holdings_value * 100) if holdings_value > 0 else ZERO
        weights[idx] = w
        v: HoldingView = r["view"]
        holding_rows.append(
            {
                "id": v.holding_id,
                "symbol_key": v.symbol_key,
                "symbol": v.symbol_key.split(":", 1)[1],
                "market": v.market,
                "asset_type": v.asset_type,
                "name": v.name,
                "currency": v.currency,
                "sector": v.sector or UNCLASSIFIED_SECTOR,
                "quantity": q4(v.quantity),
                "avg_cost": q4(v.avg_cost),
                "last_price": q4(v.last_price),
                "prev_close": q4(v.prev_close),
                "price_ts": r["price_ts_utc"],
                "price_source": v.price_source,
                "stale": r["stale"],
                "market_value": q2(r["mv_native"]),
                "market_value_display": q2(r["mv_display"]),
                "weight": q2(w),
                "pnl": q2(r["pnl_native"]),
                "pnl_display": q2(r["pnl_display"]),
                "pnl_pct": q2(r["pnl_pct"]),
                "today_change": q4(r["today_change"]),
                "today_pnl": q2(r["today_native"]),
                "today_pnl_pct": q2(r["today_pct"]),
                "today_pnl_display": q2(r["today_display"]),
                # 对组合今日的贡献（百分点）：该持仓今日盈亏折算值 / 组合昨日总市值 × 100
                "today_contribution_pct": q2(
                    (r["today_display"] / prev_value_display * 100) if prev_value_display > 0 else ZERO
                ),
            }
        )
    holding_rows.sort(key=lambda h: h["market_value_display"], reverse=True)

    today_pnl_rows: list[dict] = []
    for market in ("CN", "US"):
        if market not in per_market_today:
            continue
        b = per_market_today[market]
        amount = b["amount"]
        prev_value = b["prev_value"]
        pct = (amount / prev_value * 100) if prev_value > 0 else ZERO
        amount_display = convert_currency(amount, b["currency"], display_currency, fx_usd_cny)
        today_pnl_rows.append(
            {
                "market": market,
                "label": MARKET_LABELS.get(market, market),
                "currency": b["currency"],
                "amount": q2(amount),
                "amount_display": q2(amount_display),
                "pct": q2(pct),
            }
        )

    # 分布统计
    def _group(field: str, label_fn) -> list[dict]:
        agg: dict[str, dict] = {}
        for r in raw:
            v: HoldingView = r["view"]
            key = getattr(v, field) or UNCLASSIFIED_SECTOR
            item = agg.setdefault(key, {"key": key, "label": label_fn(key), "value": ZERO, "meta": {}})
            item["value"] += r["mv_display"]
            if field == "market":
                item["meta"]["is_open"] = bool(market_status.get(key, False))
        out = []
        for item in agg.values():
            weight = (item["value"] / holdings_value * 100) if holdings_value > 0 else ZERO
            row = {"key": item["key"], "label": item["label"], "weight": q2(weight), "value": q2(item["value"])}
            if field == "market":
                row["is_open"] = item["meta"]["is_open"]
            out.append(row)
        out.sort(key=lambda x: x["value"], reverse=True)
        return out

    allocation = {
        "by_asset_type": _group("asset_type", lambda k: ASSET_TYPE_LABELS.get(k, k)),
        "by_market": _group("market", lambda k: MARKET_LABELS.get(k, k)),
        "by_currency": _group("currency", lambda k: CURRENCY_LABELS.get(k, k)),
        "by_sector": _group("sector", lambda k: k or UNCLASSIFIED_SECTOR),
    }

    # 体检引擎（权重与展示币种无关）
    weight_items = [
        WeightItem(
            symbol_key=r["view"].symbol_key,
            name=r["view"].name,
            asset_type=r["view"].asset_type,
            market=r["view"].market,
            sector=r["view"].sector,
            weight=q2(weights[idx]),
        )
        for idx, r in enumerate(raw)
    ]
    health = evaluate(weight_items)

    return {
        "display_currency": display_currency,
        "total_value": q2(total_value),
        "total_cost": q2(total_cost),
        "total_pnl": q2(total_pnl),
        "total_pnl_pct": q2(total_pnl_pct),
        "realized_pnl": q2(realized_pnl),
        "prev_value_display": q2(prev_value_display),
        "today_pnl": today_pnl_rows,
        "health": {
            "score": health.score,
            "grade": health.grade,
            "grade_label": health.grade_label,
            "warnings": [w.to_dict() for w in health.warnings],
        },
        "allocation": allocation,
        "holdings": holding_rows,
    }


# --------------------------------------------------------------------------- 数据库编排


async def get_owned_portfolio(session: AsyncSession, user_id: uuid.UUID, portfolio_id: uuid.UUID) -> Portfolio | None:
    stmt = select(Portfolio).where(Portfolio.id == portfolio_id, Portfolio.user_id == user_id)
    return (await session.execute(stmt)).scalar_one_or_none()


async def load_holding_views(session: AsyncSession, portfolio_ids: list[uuid.UUID]) -> list[HoldingView]:
    if not portfolio_ids:
        return []
    stmt = (
        select(Holding)
        .where(Holding.portfolio_id.in_(portfolio_ids))
        .order_by(Holding.created_at)
    )
    holdings = (await session.execute(stmt)).unique().scalars().all()
    return [view_from_holding(h) for h in holdings]


async def refresh_missing_prices(session: AsyncSession, market_service: MarketService, views: list[HoldingView]) -> list[HoldingView]:
    """对尚未有价格的持仓做一次实时补拉（例如刚入库、或首次启动）。"""
    missing = [v.symbol_key for v in views if v.last_price <= 0]
    if not missing:
        return views
    try:
        await market_service.refresh_quotes(session, missing, force=True)
    except Exception:  # 补拉失败不阻塞汇总，前端会看到 stale=true
        return views
    refreshed: list[HoldingView] = []
    for v in views:
        if v.symbol_key in missing:
            asset = await session.get(Asset, v.symbol_key)
            if asset is not None:
                await session.refresh(asset)
                if asset.last_price > 0:
                    v = HoldingView(
                        holding_id=v.holding_id,
                        portfolio_id=v.portfolio_id,
                        symbol_key=v.symbol_key,
                        market=v.market,
                        asset_type=v.asset_type,
                        name=asset.name,
                        currency=asset.currency,
                        sector=asset.sector,
                        quantity=v.quantity,
                        avg_cost=v.avg_cost,
                        last_price=Decimal(asset.last_price),
                        prev_close=Decimal(asset.prev_close),
                        price_ts=asset.price_ts,
                        price_source=asset.price_source,
                    )
        refreshed.append(v)
    return refreshed


async def build_summary(
    session: AsyncSession,
    market_service: MarketService,
    portfolio: Portfolio,
    display_currency: str | None = None,
) -> dict:
    currency = (display_currency or portfolio.base_currency or "CNY").upper()
    fx_rate, fx_date, fx_source = await market_service.get_fx_usd_cny(session)
    from ..timeutil import market_in_session

    status = {m: market_in_session(m) for m in ("CN", "US")}
    views = await load_holding_views(session, [portfolio.id])
    views = await refresh_missing_prices(session, market_service, views)
    realized_display = convert_currency(
        Decimal(portfolio.realized_pnl or 0), portfolio.base_currency, currency, fx_rate
    )
    result = compute_summary(
        views,
        display_currency=currency,
        fx_usd_cny=fx_rate,
        market_status=status,
        realized_pnl=realized_display,
    )
    result.update(
        {
            "portfolio": portfolio,
            "fx": {"usd_cny": fx_rate, "date": fx_date, "source": fx_source},
            "market_status": status,
        }
    )
    return result


async def build_overview(
    session: AsyncSession, market_service: MarketService, user_id: uuid.UUID, display_currency: str | None = None
) -> dict:
    from ..timeutil import market_in_session

    currency = (display_currency or "CNY").upper()
    fx_rate, fx_date, fx_source = await market_service.get_fx_usd_cny(session)
    status = {m: market_in_session(m) for m in ("CN", "US")}

    portfolios = (
        await session.execute(
            select(Portfolio).where(Portfolio.user_id == user_id).order_by(Portfolio.created_at)
        )
    ).scalars().all()
    views = await load_holding_views(session, [p.id for p in portfolios])
    views = await refresh_missing_prices(session, market_service, views)

    merged = merge_views_by_symbol(views)
    realized_total_display = sum(
        (
            convert_currency(Decimal(p.realized_pnl or 0), p.base_currency, currency, fx_rate)
            for p in portfolios
        ),
        ZERO,
    )
    result = compute_summary(
        merged,
        display_currency=currency,
        fx_usd_cny=fx_rate,
        market_status=status,
        realized_pnl=realized_total_display,
    )

    # 每个组合的简要汇总
    portfolio_briefs: list[dict] = []
    for p in portfolios:
        p_views = [v for v in views if v.portfolio_id == p.id]
        p_realized_base = Decimal(p.realized_pnl or 0)
        p_realized_display = convert_currency(p_realized_base, p.base_currency, currency, fx_rate)
        metrics = compute_summary(
            p_views,
            display_currency=currency,
            fx_usd_cny=fx_rate,
            market_status=status,
            realized_pnl=p_realized_display,
        )
        portfolio_briefs.append(
            {
                "id": p.id,
                "name": p.name,
                "base_currency": p.base_currency,
                "holdings_count": len(p_views),
                "total_value": metrics["total_value"],
                "total_cost": metrics["total_cost"],
                "total_pnl": metrics["total_pnl"],
                "total_pnl_pct": metrics["total_pnl_pct"],
                "realized_pnl": metrics["realized_pnl"],
                "realized_pnl_base": q2(p_realized_base),
                "today_pnl": metrics["today_pnl"],
                "health_score": metrics["health"]["score"],
                "health_grade": metrics["health"]["grade"],
            }
        )

    result.update(
        {
            "fx": {"usd_cny": fx_rate, "date": fx_date, "source": fx_source},
            "market_status": status,
            "portfolios": portfolio_briefs,
        }
    )
    return result


# --------------------------------------------------------------------------- 每日快照


async def take_snapshot(
    session: AsyncSession, market_service: MarketService, portfolio: Portfolio, snapshot_date=None
) -> DailySnapshot:
    from ..timeutil import today_sh_date

    snap_date = snapshot_date or today_sh_date()
    fx_rate, _, _ = await market_service.get_fx_usd_cny(session)
    views = await load_holding_views(session, [portfolio.id])
    views = await refresh_missing_prices(session, market_service, views)
    cny = compute_summary(views, display_currency="CNY", fx_usd_cny=fx_rate, market_status={})
    usd = compute_summary(views, display_currency="USD", fx_usd_cny=fx_rate, market_status={})

    existing = (
        await session.execute(
            select(DailySnapshot).where(
                DailySnapshot.portfolio_id == portfolio.id, DailySnapshot.snapshot_date == snap_date
            )
        )
    ).scalar_one_or_none()
    if existing is None:
        existing = DailySnapshot(portfolio_id=portfolio.id, snapshot_date=snap_date)
        session.add(existing)
    existing.total_value_cny = cny["total_value"]
    existing.total_value_usd = usd["total_value"]
    existing.total_cost_cny = cny["total_cost"]
    existing.total_cost_usd = usd["total_cost"]
    existing.fx_rate_usdcny = fx_rate
    await session.commit()
    return existing


def snapshot_to_point(snap: DailySnapshot, currency: str) -> dict:
    if currency == "USD":
        value, cost = Decimal(snap.total_value_usd), Decimal(snap.total_cost_usd)
    else:
        value, cost = Decimal(snap.total_value_cny), Decimal(snap.total_cost_cny)
    pnl = value - cost
    pnl_pct = (pnl / cost * 100) if cost > 0 else ZERO
    return {
        "date": snap.snapshot_date,
        "total_value": q2(value),
        "total_cost": q2(cost),
        "pnl": q2(pnl),
        "pnl_pct": q2(pnl_pct),
    }