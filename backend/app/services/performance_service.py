"""收益走势（日 / 周 / 月 / 年）——纯函数计算 + 数据源编排。

口径（同步写在 docs/03-功能说明.md F-19）:
- 收益率以「持仓成本价」为基准（与首页「累计总收益」同口径）:
    收益率 = (持仓市值 + 已实现盈亏) ÷ 持仓成本 − 1
  持仓成本 = Σ(当前持股数 × 成本价)，按最新汇率折算到展示币种；已实现盈亏同样按最新汇率折算。
  USD 持仓的历史市值按当日历史汇率折算，所以曲线里也包含汇率变动的影响。
- 日  = 跨市场「最近交易日」分时：取每只持仓各自最近一个交易日的分时序列（北京时间），
        窗口从最早开盘的会话开始到当前时刻。
- 周 / 月 / 年 = 近 7 / 30 / 365 个自然日，用东方财富前复权日 K 收盘价逐日计算市值。
- 没有交易流水：按「当前持仓股数」回溯估算，不反映历史加减仓（已在前端标注「估算」）。
- 若某只标的没有历史数据，用最新价/昨收兜底（曲线仍可返回，不报错）；若持仓成本为 0，
  退回用窗口内首个点的市值作基准（曲线从 0% 起）。
"""
from __future__ import annotations

import asyncio
import bisect
import uuid
from datetime import date, datetime, timedelta
from decimal import Decimal
from math import ceil

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from ..cache import Cache
from ..models import Portfolio
from ..timeutil import TZ_SH, now_sh, today_sh_date
from .portfolio_service import (
    ZERO,
    HoldingView,
    convert_currency,
    get_owned_portfolio,
    load_holding_views,
    merge_views_by_symbol,
    q2,
)
from .providers.eastmoney import DailyBar, IntradaySeries

RANGES = ("day", "week", "month", "year")
RANGE_DAYS = {"week": 7, "month": 30, "year": 365}
KLINE_LIMIT = 320  # 320 个交易日 ≈ 15 个月，足够覆盖「年」窗口 + 窗口前基准日
MAX_INTRADAY_POINTS = 240
KLINE_CACHE_TTL = 600
INTRADAY_CACHE_TTL = 60
FX_HISTORY_CACHE_TTL = 6 * 3600


# --------------------------------------------------------------------------- 纯函数


def _ffill(dates: list[date], values: list[Decimal], target: date) -> Decimal | None:
    """取 <= target 的最后一个值；target 早于序列起点时取第一个值。"""
    if not dates:
        return None
    idx = bisect.bisect_right(dates, target) - 1
    if idx < 0:
        return values[0]
    return values[idx]


def _empty_curve(range_key: str, currency: str) -> dict:
    return {
        "range": range_key,
        "currency": currency,
        "points": [],
        "base_value": ZERO,
        "range_return": ZERO,
        "range_return_pct": ZERO,
        "start_date": "",
        "end_date": "",
    }


def _holding_cost(views: list[HoldingView], currency: str, fx_latest: Decimal) -> Decimal:
    """当前持仓总成本（展示币种）：Σ 股数 × 成本价，按最新汇率折算。"""
    total = ZERO
    for v in views:
        if v.quantity > 0 and v.avg_cost > 0:
            total += convert_currency(v.quantity * v.avg_cost, v.currency, currency, fx_latest)
    return total


def build_daily_curve(
    views: list[HoldingView],
    bars_by_symbol: dict[str, list[DailyBar]],
    fx_history: dict[date, Decimal],
    fx_latest: Decimal,
    *,
    currency: str,
    range_key: str,
    today: date,
    realized_pnl: Decimal = ZERO,
) -> dict:
    """周/月/年 日线级别收益率曲线（纯函数，收益率以持仓成本价为基准）。"""
    if range_key not in RANGE_DAYS:
        raise ValueError(f"unsupported range: {range_key}")
    if not views:
        return _empty_curve(range_key, currency)

    days = RANGE_DAYS[range_key]
    window_start = today - timedelta(days=days)

    fx_dates = sorted(fx_history)
    fx_values = [fx_history[d] for d in fx_dates]

    def fx_at(d: date) -> Decimal:
        rate = _ffill(fx_dates, fx_values, d)
        return rate if rate is not None and rate > 0 else fx_latest

    # 每只持仓的日收盘序列（按日期升序）；没有历史数据的标的用最新价兜底（平线，取今天一个点）
    series: list[tuple[HoldingView, list[date], list[Decimal]]] = []
    all_bar_dates: set[date] = set()
    for v in views:
        bars = sorted(bars_by_symbol.get(v.symbol_key) or [], key=lambda b: b.date)
        if bars:
            ds = [b.date for b in bars]
            cs = [b.close for b in bars]
        else:
            fallback = v.last_price if v.last_price > 0 else v.prev_close
            ds = [today]
            cs = [fallback]
        series.append((v, ds, cs))
        all_bar_dates.update(ds)

    if not all_bar_dates:
        return _empty_curve(range_key, currency)

    def value_at(d: date) -> Decimal:
        total = ZERO
        for v, ds, cs in series:
            px = _ffill(ds, cs, d)
            if px is None or px <= 0:
                continue
            total += convert_currency(v.quantity * px, v.currency, currency, fx_at(d))
        return total

    sorted_dates = sorted(all_bar_dates)
    point_dates = [d for d in sorted_dates if window_start <= d <= today]
    if not point_dates:
        point_dates = [sorted_dates[-1]]

    # 基准 = 持仓成本（展示币种）；没有成本价时退回用窗口内首个点的市值作基准
    cost = _holding_cost(views, currency, fx_latest)
    if cost > 0:
        base_value = cost
        add_realized = realized_pnl
    else:
        base_value = value_at(point_dates[0])
        add_realized = ZERO
    if base_value <= 0:
        return _empty_curve(range_key, currency)

    points: list[dict] = []
    last_value = ZERO
    last_ret = ZERO
    for d in point_dates:
        val = value_at(d)
        ret = ((val + add_realized) / base_value - 1) * 100
        last_value, last_ret = val, ret
        points.append({"label": d.isoformat(), "value": q2(val), "return_pct": q2(ret)})

    return {
        "range": range_key,
        "currency": currency,
        "points": points,
        "base_value": q2(base_value),
        "range_return": q2(last_value + add_realized - base_value),
        "range_return_pct": q2(last_ret),
        "start_date": points[0]["label"],
        "end_date": points[-1]["label"],
    }


def build_intraday_curve(
    views: list[HoldingView],
    intraday_by_symbol: dict[str, IntradaySeries],
    fx_latest: Decimal,
    *,
    currency: str,
    now: datetime,
    realized_pnl: Decimal = ZERO,
) -> dict:
    """日 = 跨市场最近交易日分时收益率曲线（纯函数，收益率以持仓成本价为基准）。now 为北京时间 aware datetime。"""
    if not views:
        return _empty_curve("day", currency)

    series_list: list[tuple[HoldingView, IntradaySeries | None, list[datetime], list[Decimal]]] = []
    for v in views:
        s = intraday_by_symbol.get(v.symbol_key)
        if s and s.points:
            ts = [p[0] for p in s.points]
            pxs = [p[1] for p in s.points]
            series_list.append((v, s, ts, pxs))
        else:
            series_list.append((v, None, [], []))

    starts = [ts[0] for _, s, ts, _ in series_list if s is not None and ts]
    ends = [ts[-1] for _, s, ts, _ in series_list if s is not None and ts]
    if not starts or not ends:
        return _empty_curve("day", currency)

    window_start = min(starts)
    last_ts = max(ends)
    window_end = min(now, last_ts) if now >= window_start else last_ts
    if window_end < window_start:
        window_end = window_start

    def base_price(v: HoldingView, s: IntradaySeries | None) -> Decimal:
        if s is not None and s.prev_close > 0:
            return s.prev_close
        if v.prev_close > 0:
            return v.prev_close
        return v.last_price

    # 基准 = 持仓成本（展示币种）；没有成本价时退回用昨收市值作基准
    cost = _holding_cost(views, currency, fx_latest)
    if cost > 0:
        base_value = cost
        add_realized = realized_pnl
    else:
        base_value = ZERO
        for v, s, _, _ in series_list:
            px = base_price(v, s)
            if px > 0:
                base_value += convert_currency(v.quantity * px, v.currency, currency, fx_latest)
        add_realized = ZERO
    if base_value <= 0:
        return _empty_curve("day", currency)

    span_minutes = max(1, int((window_end - window_start).total_seconds() // 60))
    step = max(1, ceil(span_minutes / MAX_INTRADAY_POINTS))
    grid: list[datetime] = []
    t = window_start
    while t < window_end:
        grid.append(t)
        t += timedelta(minutes=step)
    grid.append(window_end)

    def price_at(v: HoldingView, s: IntradaySeries | None, ts: list[datetime], pxs: list[Decimal], at: datetime) -> Decimal:
        if s is None or not ts:
            return base_price(v, s)
        if at < ts[0]:
            return base_price(v, s)
        idx = bisect.bisect_right(ts, at) - 1
        return pxs[idx] if idx >= 0 else base_price(v, s)

    points: list[dict] = []
    last_value = ZERO
    last_ret = ZERO
    for at in grid:
        val = ZERO
        for v, s, ts, pxs in series_list:
            px = price_at(v, s, ts, pxs, at)
            if px > 0:
                val += convert_currency(v.quantity * px, v.currency, currency, fx_latest)
        ret = ((val + add_realized) / base_value - 1) * 100
        last_value, last_ret = val, ret
        points.append({"label": at.strftime("%H:%M"), "value": q2(val), "return_pct": q2(ret)})

    return {
        "range": "day",
        "currency": currency,
        "points": points,
        "base_value": q2(base_value),
        "range_return": q2(last_value + add_realized - base_value),
        "range_return_pct": q2(last_ret),
        "start_date": window_start.strftime("%Y-%m-%d %H:%M"),
        "end_date": window_end.strftime("%Y-%m-%d %H:%M"),
    }


# --------------------------------------------------------------------------- 缓存 + 数据源编排


def _bars_to_json(bars: list[DailyBar]) -> list[list[str]]:
    return [[b.date.isoformat(), str(b.close)] for b in bars]


def _bars_from_json(raw: list) -> list[DailyBar]:
    out: list[DailyBar] = []
    for item in raw or []:
        try:
            out.append(DailyBar(date=date.fromisoformat(item[0]), close=Decimal(str(item[1]))))
        except (ValueError, IndexError, TypeError):
            continue
    return out


def _intraday_to_json(s: IntradaySeries) -> dict:
    return {
        "prev_close": str(s.prev_close),
        "points": [[ts.isoformat(), str(px)] for ts, px in s.points],
    }


def _intraday_from_json(raw: dict) -> IntradaySeries | None:
    try:
        prev_close = Decimal(str(raw["prev_close"]))
        pts: list[tuple[datetime, Decimal]] = []
        for ts_raw, px_raw in raw.get("points") or []:
            try:
                ts = datetime.fromisoformat(ts_raw)
                if ts.tzinfo is None:
                    ts = ts.replace(tzinfo=TZ_SH)
                pts.append((ts.astimezone(TZ_SH), Decimal(str(px_raw))))
            except (ValueError, TypeError):
                continue
        if not pts:
            return None
        return IntradaySeries(prev_close=prev_close, points=pts)
    except (KeyError, TypeError, ValueError):
        return None


async def _load_bars(provider, cache: Cache, symbol_key: str) -> list[DailyBar]:
    key = f"hist:kline:{symbol_key}"
    cached = await cache.get_json(key)
    if cached:
        bars = _bars_from_json(cached)
        if bars:
            return bars
    try:
        bars = await provider.fetch_daily_bars(symbol_key, KLINE_LIMIT)
    except Exception:
        bars = None
    if bars:
        await cache.set_json(key, _bars_to_json(bars), KLINE_CACHE_TTL)
        return bars
    return []


async def _load_intraday(provider, cache: Cache, symbol_key: str) -> IntradaySeries | None:
    key = f"hist:intraday:{symbol_key}"
    cached = await cache.get_json(key)
    if cached:
        s = _intraday_from_json(cached)
        if s is not None:
            return s
    try:
        s = await provider.fetch_intraday(symbol_key)
    except Exception:
        s = None
    if s is not None:
        await cache.set_json(key, _intraday_to_json(s), INTRADAY_CACHE_TTL)
    return s


async def _load_fx_history(market_service, cache: Cache, start: date, end: date) -> dict[date, Decimal]:
    """历史 USD/CNY 汇率；失败时退化为空字典（调用方用最新汇率兜底）。"""
    key = f"hist:fx:{start.isoformat()}:{end.isoformat()}"
    cached = await cache.get_json(key)
    if cached:
        out: dict[date, Decimal] = {}
        for d_str, rate_str in cached.items():
            try:
                out[date.fromisoformat(d_str)] = Decimal(str(rate_str))
            except (ValueError, TypeError):
                continue
        if out:
            return out
    fx_provider = getattr(market_service, "fx_provider", None)
    fetch = getattr(fx_provider, "fetch_usd_cny_history", None)
    if fetch is None:
        return {}
    try:
        data = await fetch(start, end)
    except Exception:
        data = None
    if data:
        await cache.set_json(key, {d.isoformat(): str(r) for d, r in data.items()}, FX_HISTORY_CACHE_TTL)
        return data
    return {}


async def build_performance_curve(
    session: AsyncSession,
    market_service,
    history_provider,
    user_id: uuid.UUID,
    portfolio_id: uuid.UUID | None,
    currency: str | None,
    range_key: str,
    *,
    now: datetime | None = None,
) -> dict:
    """读取持仓 → 拉历史序列 → 组装收益曲线。portfolio_id=None 表示「全部资产」。"""
    if range_key not in RANGES:
        raise ValueError(f"unsupported range: {range_key}")

    if portfolio_id is not None:
        portfolio = await get_owned_portfolio(session, user_id, portfolio_id)
        if portfolio is None:
            raise LookupError("组合不存在")
        display_currency = (currency or portfolio.base_currency or "CNY").upper()
        views = await load_holding_views(session, [portfolio.id])
        realized_sources = [(Decimal(portfolio.realized_pnl or 0), portfolio.base_currency or "CNY")]
    else:
        portfolios = (
            await session.execute(
                select(Portfolio).where(Portfolio.user_id == user_id).order_by(Portfolio.created_at)
            )
        ).scalars().all()
        display_currency = (currency or "CNY").upper()
        all_views = await load_holding_views(session, [p.id for p in portfolios])
        views = merge_views_by_symbol(all_views)
        realized_sources = [(Decimal(p.realized_pnl or 0), p.base_currency or "CNY") for p in portfolios]

    fx_latest, _, _ = await market_service.get_fx_usd_cny(session)
    # 已实现盈亏按最新汇率折算到展示币种（与首页「累计总收益」同口径）
    realized_display = sum(
        (convert_currency(amount, ccy, display_currency, fx_latest) for amount, ccy in realized_sources),
        ZERO,
    )
    cache: Cache = market_service.cache
    current_sh = (now or now_sh()).astimezone(TZ_SH)
    today = current_sh.date()

    if range_key == "day":
        symbols = list(dict.fromkeys(v.symbol_key for v in views))
        intraday_by_symbol: dict[str, IntradaySeries] = {}
        for key in symbols:
            s = await _load_intraday(history_provider, cache, key)
            if s is not None:
                intraday_by_symbol[key] = s
        return build_intraday_curve(
            views,
            intraday_by_symbol,
            fx_latest,
            currency=display_currency,
            now=current_sh,
            realized_pnl=realized_display,
        )

    days = RANGE_DAYS[range_key]
    window_start = today - timedelta(days=days)
    symbols = list(dict.fromkeys(v.symbol_key for v in views))
    bars_by_symbol: dict[str, list[DailyBar]] = {}
    for key in symbols:
        bars = await _load_bars(history_provider, cache, key)
        if bars:
            bars_by_symbol[key] = bars
    fx_history = await _load_fx_history(
        market_service, cache, window_start - timedelta(days=14), today
    )
    return build_daily_curve(
        views,
        bars_by_symbol,
        fx_history,
        fx_latest,
        currency=display_currency,
        range_key=range_key,
        today=today,
        realized_pnl=realized_display,
    )


# --------------------------------------------------------------------------- 无状态历史序列（本地化后由手机算曲线）

# 客户端区间 → 自然日窗口（与 App 收益页的 1M/3M/6M/1Y 对应）
HISTORY_RANGE_DAYS: dict[str, int] = {
    "1M": 30,
    "3M": 90,
    "6M": 180,
    "1Y": 365,
    "day": 7,
    "week": 7,
    "month": 30,
    "year": 365,
}


async def build_symbol_history(
    history_provider,
    cache: Cache,
    market_service,
    symbol_keys: list[str],
    range_key: str,
    *,
    today: date | None = None,
) -> dict:
    """按标的返回区间收盘价序列 + 历史汇率序列（客户端自己算组合收益曲线）。

    只接收 symbol_key 列表，既不查个人表也不落库；K 线与汇率都走缓存。
    """
    days = HISTORY_RANGE_DAYS.get(range_key, 180)
    today = today or today_sh_date()
    start = today - timedelta(days=days)
    keys = list(dict.fromkeys(symbol_keys))

    async def _one(key: str) -> dict:
        bars = await _load_bars(history_provider, cache, key)
        window = [b for b in bars if start <= b.date <= today]
        return {
            "symbol_key": key,
            "currency": "CNY" if key.startswith("CN:") else "USD",
            "bars": [{"date": b.date, "close": b.close} for b in window],
        }

    series = await asyncio.gather(*[_one(k) for k in keys]) if keys else []
    fx_history = await _load_fx_history(market_service, cache, start, today)
    return {
        "range": range_key,
        "start": start,
        "end": today,
        "series": list(series),
        "fx_history": [{"date": d, "usd_cny": r} for d, r in sorted(fx_history.items())],
    }