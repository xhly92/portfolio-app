"""家庭资产（资产负债表）汇总与月度快照。

口径：
- 只有 4 类条目落库：cash（现金）/ fixed（固收）/ metal（贵金属）/ liability（负债）。
- 固收条目可带票面年化（annual_rate，百分数）与到期日（maturity_date）；贵金属条目按 克重 × 单价 记金额。
- 「投资」不落库：始终实时取 `build_overview(..., "CNY")` 的当前持仓市值合计（不含已实现盈亏），
  因此投资组合增删持仓/行情变化后，家庭资产页自动跟着变，不需要用户重复录入。
- 条目 amount 存原币种正数；USD 按当日 USD/CNY 折算成人民币后汇总。
- 快照按自然月（北京时间）存一条：同一自然月多次修改覆盖，跨月第一次修改新增。
"""
from __future__ import annotations

import uuid
from datetime import date, timedelta
from decimal import Decimal

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from ..models import FamilyAssetItem, FamilyAssetSnapshot, FamilyNetWorthDaily
from ..timeutil import today_sh_date
from .portfolio_service import build_overview, q2

ZERO = Decimal("0")

CATEGORY_LABELS = {
    "cash": "现金",
    "fixed": "固收",
    "metal": "贵金属",
    "investment": "投资",
    "liability": "负债",
}
# 可落库的 4 类（投资不落库）
ITEM_CATEGORIES = ("cash", "fixed", "metal", "liability")
ALL_CATEGORIES = ("cash", "fixed", "metal", "investment", "liability")


def to_cny(amount: Decimal, currency: str, fx_usd_cny: Decimal) -> Decimal:
    if (currency or "CNY").upper() == "USD":
        return q2(amount * fx_usd_cny)
    return q2(amount)


def _days_to(d: date | None, today: date) -> int | None:
    if d is None:
        return None
    return (d - today).days


def present_item(item: FamilyAssetItem, fx_usd_cny: Decimal, today: date | None = None) -> dict:
    today = today or today_sh_date()
    amount_cny = to_cny(Decimal(item.amount), item.currency, fx_usd_cny)
    rate = Decimal(item.annual_rate) if item.annual_rate is not None else None
    # 到期总收益：起息日 → 到期日 的天数 × 日息（本金 × 年化 / 100 / 365）
    term_days: int | None = None
    mature_interest: Decimal | None = None
    if item.start_date is not None and item.maturity_date is not None:
        term_days = (item.maturity_date - item.start_date).days
        if term_days > 0 and rate is not None:
            mature_interest = q2(
                amount_cny * rate / Decimal(100) * Decimal(term_days) / Decimal(365)
            )
    return {
        "id": item.id,
        "category": item.category,
        "name": item.name,
        "amount": q2(Decimal(item.amount)),
        "currency": item.currency,
        "amount_cny": amount_cny,
        "note": item.note,
        "sub_type": item.sub_type,
        "annual_rate": rate,
        # 年化按人民币金额估：本金 × 年化 / 100
        "annual_interest": q2(amount_cny * rate / 100) if rate is not None else None,
        "maturity_date": item.maturity_date,
        "days_to_maturity": _days_to(item.maturity_date, today),
        "start_date": item.start_date,
        "term_days": term_days,
        "mature_interest": mature_interest,
        "metal_kind": item.metal_kind,
        "metal_form": item.metal_form,
        "grams": Decimal(item.grams) if item.grams is not None else None,
        "unit_price": Decimal(item.unit_price) if item.unit_price is not None else None,
        "updated_at": item.updated_at,
    }


async def load_items(session: AsyncSession, user_id: uuid.UUID) -> list[FamilyAssetItem]:
    return list(
        (
            await session.execute(
                select(FamilyAssetItem)
                .where(FamilyAssetItem.user_id == user_id)
                .order_by(FamilyAssetItem.created_at, FamilyAssetItem.id)
            )
        )
        .scalars()
        .all()
    )


async def compute(session: AsyncSession, market_service, user_id: uuid.UUID) -> dict:
    """实时汇总：条目（含折算）+ 投资组合市值 → 总资产 / 总负债 / 净资产 / 分类构成。"""
    items = await load_items(session, user_id)
    overview = await build_overview(session, market_service, user_id, "CNY")
    fx = Decimal(str(overview["fx"]["usd_cny"]))
    investment_value = q2(Decimal(overview["total_value"]))
    portfolios_count = len(overview["portfolios"])

    today = today_sh_date()
    values: dict[str, Decimal] = {k: ZERO for k in ITEM_CATEGORIES}
    counts: dict[str, int] = {k: 0 for k in values}
    presented: list[dict] = []
    for it in items:
        cny = to_cny(Decimal(it.amount), it.currency, fx)
        if it.category not in values:
            # 历史分类（big_asset / other）已下线：不再计入总资产，也不出现在分类里
            continue
        values[it.category] = values.get(it.category, ZERO) + cny
        counts[it.category] = counts.get(it.category, 0) + 1
        presented.append(present_item(it, fx, today))

    total_assets = q2(values["cash"] + values["fixed"] + values["metal"] + investment_value)
    total_liabilities = q2(values["liability"])
    net_worth = q2(total_assets - total_liabilities)
    debt_ratio = q2(total_liabilities * 100 / total_assets) if total_assets > 0 else q2(ZERO)

    categories: list[dict] = []
    for key in ALL_CATEGORIES:
        is_liability = key == "liability"
        is_auto = key == "investment"
        if is_auto:
            value = investment_value
            count = portfolios_count
        else:
            value = q2(values[key])
            count = counts[key]
        if is_liability:
            weight = debt_ratio
        else:
            weight = q2(value * 100 / total_assets) if total_assets > 0 else q2(ZERO)
        categories.append(
            {
                "key": key,
                "label": CATEGORY_LABELS[key],
                "value": value,
                "weight": weight,
                "count": count,
                "is_auto": is_auto,
                "is_liability": is_liability,
            }
        )

    # 固收统计：加权年化 / 预计年利息 / 90 天内到期金额 / 最近到期日
    fixed_items = [it for it in presented if it["category"] == "fixed"]
    rated = [it for it in fixed_items if it["annual_rate"] is not None and it["amount_cny"] > 0]
    rated_sum = sum((it["amount_cny"] for it in rated), ZERO)
    weighted_rate = q2(sum((it["amount_cny"] * it["annual_rate"] for it in rated), ZERO) / rated_sum) if rated_sum > 0 else None
    annual_interest = q2(sum((it["annual_interest"] or ZERO for it in fixed_items), ZERO))
    interest_items = [it for it in fixed_items if it.get("mature_interest") is not None]
    total_interest = q2(sum((it["mature_interest"] for it in interest_items), ZERO))
    due_90d = q2(
        sum(
            (
                it["amount_cny"]
                for it in fixed_items
                if it["days_to_maturity"] is not None and 0 <= it["days_to_maturity"] <= 90
            ),
            ZERO,
        )
    )
    upcoming = [
        it for it in fixed_items if it["days_to_maturity"] is not None and it["days_to_maturity"] >= 0
    ]
    next_due = min((it["maturity_date"] for it in upcoming), default=None)

    hints = {
        # 大件资产分类已下线，保留字段仅为了老客户端不崩
        "big_asset_without_liability": False,
    }
    return {
        "fx": fx,
        "investment_value": investment_value,
        "portfolios_count": portfolios_count,
        "total_assets": total_assets,
        "total_liabilities": total_liabilities,
        "net_worth": net_worth,
        "debt_ratio": debt_ratio,
        "categories": categories,
        "items": presented,
        "hints": hints,
        "fixed_stats": {
            "weighted_rate": weighted_rate,
            "annual_interest": annual_interest,
            "due_in_90d": due_90d,
            "next_maturity": next_due,
            "rated_amount": q2(rated_sum),
            "total_interest": total_interest,
            "interest_count": len(interest_items),
        },
    }


async def build_summary(session: AsyncSession, market_service, user_id: uuid.UUID) -> dict:
    data = await compute(session, market_service, user_id)
    month = today_sh_date().strftime("%Y-%m")
    prev = (
        await session.execute(
            select(FamilyAssetSnapshot)
            .where(FamilyAssetSnapshot.user_id == user_id, FamilyAssetSnapshot.month < month)
            .order_by(FamilyAssetSnapshot.month.desc())
            .limit(1)
        )
    ).scalar_one_or_none()

    month_delta: Decimal | None = None
    month_delta_pct: Decimal | None = None
    if prev is not None:
        prev_net = Decimal(prev.net_worth)
        month_delta = q2(data["net_worth"] - prev_net)
        if prev_net > 0:
            month_delta_pct = q2(month_delta * 100 / prev_net)

    # 最近一次变动时间：取条目里最新的 updated_at（没有条目时为空）
    updated_at = max((it["updated_at"] for it in data["items"]), default=None)

    return {
        "currency": "CNY",
        "total_assets": data["total_assets"],
        "total_liabilities": data["total_liabilities"],
        "net_worth": data["net_worth"],
        "debt_ratio": data["debt_ratio"],
        "month_delta": month_delta,
        "month_delta_pct": month_delta_pct,
        "month_label": month,
        "updated_at": updated_at,
        "investment": {"value": data["investment_value"], "portfolios_count": data["portfolios_count"]},
        "categories": data["categories"],
        "items": data["items"],
        "hints": data["hints"],
        "fixed_stats": data["fixed_stats"],
    }


async def upsert_month_snapshot(
    session: AsyncSession, market_service, user_id: uuid.UUID, on_date: date | None = None
) -> FamilyAssetSnapshot:
    """写/覆盖「当月月度快照」+「当日日快照」。条目增删改后与每日 06:00 调度都会调用。

    只 compute 一次，两张表一起写；日行按 (user_id, trade_date) 幂等 upsert。
    """
    today = on_date or today_sh_date()
    month = today.strftime("%Y-%m")
    data = await compute(session, market_service, user_id)
    snap = (
        await session.execute(
            select(FamilyAssetSnapshot).where(
                FamilyAssetSnapshot.user_id == user_id, FamilyAssetSnapshot.month == month
            )
        )
    ).scalar_one_or_none()
    if snap is None:
        snap = FamilyAssetSnapshot(user_id=user_id, month=month)
        session.add(snap)
    snap.total_assets = data["total_assets"]
    snap.total_liabilities = data["total_liabilities"]
    snap.net_worth = data["net_worth"]

    cats = {c["key"]: Decimal(c["value"]) for c in data["categories"]}
    day = (
        await session.execute(
            select(FamilyNetWorthDaily).where(
                FamilyNetWorthDaily.user_id == user_id, FamilyNetWorthDaily.trade_date == today
            )
        )
    ).scalar_one_or_none()
    if day is None:
        day = FamilyNetWorthDaily(user_id=user_id, trade_date=today)
        session.add(day)
    day.total_assets = data["total_assets"]
    day.total_liabilities = data["total_liabilities"]
    day.net_worth = data["net_worth"]
    day.cash_value = q2(cats.get("cash", ZERO))
    day.fixed_value = q2(cats.get("fixed", ZERO))
    day.metal_value = q2(cats.get("metal", ZERO))
    day.invest_value = q2(cats.get("investment", ZERO))
    day.source = "actual"

    await session.commit()
    await session.refresh(snap)
    return snap


async def list_snapshots(session: AsyncSession, user_id: uuid.UUID, limit: int = 24) -> list[dict]:
    rows = list(
        (
            await session.execute(
                select(FamilyAssetSnapshot)
                .where(FamilyAssetSnapshot.user_id == user_id)
                .order_by(FamilyAssetSnapshot.month.desc())
                .limit(limit)
            )
        )
        .scalars()
        .all()
    )
    rows.reverse()
    points: list[dict] = []
    prev_net: Decimal | None = None
    for r in rows:
        net = q2(Decimal(r.net_worth))
        points.append(
            {
                "month": r.month,
                "total_assets": q2(Decimal(r.total_assets)),
                "total_liabilities": q2(Decimal(r.total_liabilities)),
                "net_worth": net,
                "delta": q2(net - prev_net) if prev_net is not None else None,
                "created_at": r.created_at,
            }
        )
        prev_net = net
    return points

# ---------------------------------------------------------------------------
# 净资产时间轴（日快照 family_net_worth_daily）
# ---------------------------------------------------------------------------

# 区间 → 天数（None 表示全量）。≤90 天按「日」出点，更长的区间按「月末」聚合。
RANGE_DAYS: dict[str, int | None] = {"1M": 30, "3M": 90, "6M": 180, "1Y": 365, "ALL": None}
RANGE_KEYS = ("1M", "3M", "6M", "1Y", "ALL")
CATEGORY_FIELDS = {
    "cash": "cash_value",
    "fixed": "fixed_value",
    "metal": "metal_value",
    "invest": "invest_value",
    "liability": "total_liabilities",
}


def month_end(month: str) -> date:
    """'YYYY-MM' → 该月最后一天。"""
    year, mon = int(month[:4]), int(month[5:7])
    nxt = date(year + 1, 1, 1) if mon == 12 else date(year, mon + 1, 1)
    return nxt - timedelta(days=1)


def _pct(delta: Decimal, base: Decimal | None) -> Decimal | None:
    if base is None or base == 0:
        return None
    return q2(delta * 100 / base)


async def _load_daily(
    session: AsyncSession, user_id: uuid.UUID, start: date | None = None
) -> list[FamilyNetWorthDaily]:
    stmt = select(FamilyNetWorthDaily).where(FamilyNetWorthDaily.user_id == user_id)
    if start is not None:
        stmt = stmt.where(FamilyNetWorthDaily.trade_date >= start)
    stmt = stmt.order_by(FamilyNetWorthDaily.trade_date)
    return list((await session.execute(stmt)).scalars().all())


def _month_last(rows: list[FamilyNetWorthDaily]) -> list[FamilyNetWorthDaily]:
    """按自然月收口：每个月只留最后一条（rows 需升序）。"""
    picked: dict[str, FamilyNetWorthDaily] = {}
    for r in rows:
        picked[r.trade_date.strftime("%Y-%m")] = r
    return [picked[k] for k in sorted(picked)]


def _point(row: FamilyNetWorthDaily, prev: Decimal | None) -> dict:
    net = q2(Decimal(row.net_worth))
    delta = q2(net - prev) if prev is not None else None
    return {
        "date": row.trade_date,
        "month": row.trade_date.strftime("%Y-%m"),
        "total_assets": q2(Decimal(row.total_assets)),
        "total_liabilities": q2(Decimal(row.total_liabilities)),
        "net_worth": net,
        "delta": delta,
        "delta_pct": _pct(delta, prev) if delta is not None else None,
        "source": row.source or "actual",
    }


def _summary(points: list[dict]) -> dict:
    if not points:
        return {
            "first_date": None,
            "last_date": None,
            "first": None,
            "last": None,
            "change": None,
            "change_pct": None,
            "max": None,
            "min": None,
            "max_drawdown": None,
            "avg_monthly_change": None,
            "months": 0,
        }
    values = [Decimal(p["net_worth"]) for p in points]
    first, last = values[0], values[-1]
    change = q2(last - first)
    peak = values[0]
    max_dd = ZERO
    for v in values:
        if v > peak:
            peak = v
        dd = peak - v
        if dd > max_dd:
            max_dd = dd
    months = len({p["month"] for p in points})
    avg_month = q2(change / (months - 1)) if months > 1 else None
    return {
        "first_date": points[0]["date"],
        "last_date": points[-1]["date"],
        "first": first,
        "last": last,
        "change": change,
        "change_pct": _pct(change, first),
        "max": max(values),
        "min": min(values),
        "max_drawdown": q2(max_dd),
        "avg_monthly_change": avg_month,
        "months": months,
    }


async def list_networth_series(
    session: AsyncSession, user_id: uuid.UUID, range_key: str = "6M", today: date | None = None
) -> dict:
    """净资产时间轴：区间内的折线点 + 区间摘要。

    - range=1M/3M：按「日」出点；
    - range=6M/1Y/ALL：按「月末」聚合（避免 180 个点挤在一起）；
    - ALL 但数据不足 120 天时仍按日出点，曲线更好看。
    """
    key = (range_key or "6M").upper()
    if key not in RANGE_DAYS:
        raise ValueError("区间只支持 1M / 3M / 6M / 1Y / ALL")
    today = today or today_sh_date()
    days = RANGE_DAYS[key]
    start = None if days is None else today - timedelta(days=days)
    rows = await _load_daily(session, user_id, start)
    if key == "ALL" and len(rows) <= 120:
        granularity = "day"
        picked = rows
    elif days is not None and days <= 90:
        granularity = "day"
        picked = rows
    else:
        granularity = "month"
        picked = _month_last(rows)

    points: list[dict] = []
    prev: Decimal | None = None
    for r in picked:
        p = _point(r, prev)
        points.append(p)
        prev = p["net_worth"]
    return {
        "currency": "CNY",
        "range": key,
        "granularity": granularity,
        "points": points,
        "summary": _summary(points),
    }


async def list_monthly_changes(
    session: AsyncSession, user_id: uuid.UUID, months: int = 12, today: date | None = None
) -> list[dict]:
    """每月一行：月末净值、较上月变化、环比%、以及各分类对变化的贡献。"""
    rows = _month_last(await _load_daily(session, user_id))
    items: list[dict] = []
    prev: FamilyNetWorthDaily | None = None
    for r in rows:
        net = q2(Decimal(r.net_worth))
        delta: Decimal | None = None
        delta_pct: Decimal | None = None
        change_by: dict | None = None
        if prev is not None:
            prev_net = q2(Decimal(prev.net_worth))
            delta = q2(net - prev_net)
            delta_pct = _pct(delta, prev_net)
            # 分类贡献只在前一期和本期都是系统实测时才给：补录点只有净值，拆不出分项
            if (prev.source or "actual") == "actual" and (r.source or "actual") == "actual":
                by: dict[str, Decimal | None] = {}
                for key, field in CATEGORY_FIELDS.items():
                    cur = getattr(r, field)
                    old = getattr(prev, field)
                    by[key] = q2(Decimal(cur) - Decimal(old)) if cur is not None and old is not None else None
                change_by = by if any(v is not None for v in by.values()) else None
        items.append(
            {
                "month": r.trade_date.strftime("%Y-%m"),
                "date": r.trade_date,
                "net_worth": net,
                "total_assets": q2(Decimal(r.total_assets)),
                "total_liabilities": q2(Decimal(r.total_liabilities)),
                "delta": delta,
                "delta_pct": delta_pct,
                "change_by": change_by,
                "source": r.source or "actual",
            }
        )
        prev = r
    return items[-months:] if months > 0 else items


async def backfill_net_worth(
    session: AsyncSession,
    user_id: uuid.UUID,
    month: str,
    net_worth: Decimal | None = None,
    total_assets: Decimal | None = None,
    total_liabilities: Decimal | None = None,
    today: date | None = None,
) -> dict:
    """补录某个历史月份的净资产（写到该月最后一天，source=manual）。

    三种填法：
    1. 只填 net_worth → total_assets 记成 net_worth、负债记 0（分类金额留空，图上只影响净值曲线）；
    2. 只填 total_assets（可带 total_liabilities）→ net = assets - liabilities；
    3. 三者都填 → 以 assets - liabilities 为准，net_worth 仅用于校验（不一致时按差值修正并回传）。
    """
    today = today or today_sh_date()
    if len(month) != 7 or month[4] != "-" or not (month[:4].isdigit() and month[5:].isdigit()):
        raise ValueError("月份格式应为 YYYY-MM")
    if not 1 <= int(month[5:]) <= 12:
        raise ValueError("月份格式应为 YYYY-MM")
    if month >= today.strftime("%Y-%m"):
        raise ValueError("当月和未来月份由系统自动记录，不需要补录")

    if total_assets is not None:
        liab = total_liabilities or ZERO
        assets = q2(total_assets)
        net = q2(assets - liab)
    elif net_worth is not None:
        net = q2(net_worth)
        assets = net
        liab = ZERO
    else:
        raise ValueError("请至少填写净资产")

    trade_date = month_end(month)
    row = (
        await session.execute(
            select(FamilyNetWorthDaily).where(
                FamilyNetWorthDaily.user_id == user_id, FamilyNetWorthDaily.trade_date == trade_date
            )
        )
    ).scalar_one_or_none()
    if row is not None and (row.source or "actual") != "manual":
        raise ValueError("该日期已有系统记录，不能覆盖")
    if row is None:
        row = FamilyNetWorthDaily(user_id=user_id, trade_date=trade_date)
        session.add(row)
    row.total_assets = assets
    row.total_liabilities = liab
    row.net_worth = net
    row.cash_value = None
    row.fixed_value = None
    row.metal_value = None
    row.invest_value = None
    row.source = "manual"
    await session.commit()
    return {
        "month": month,
        "date": trade_date,
        "net_worth": net,
        "total_assets": assets,
        "total_liabilities": liab,
        "source": "manual",
    }


async def delete_daily_point(session: AsyncSession, user_id: uuid.UUID, trade_date: date) -> None:
    """删除一条补录点（系统实测点不允许删）。"""
    row = (
        await session.execute(
            select(FamilyNetWorthDaily).where(
                FamilyNetWorthDaily.user_id == user_id, FamilyNetWorthDaily.trade_date == trade_date
            )
        )
    ).scalar_one_or_none()
    if row is None:
        raise ValueError("没有这个日期的记录")
    if (row.source or "actual") != "manual":
        raise ValueError("系统自动记录的点不能删除")
    await session.delete(row)
    await session.commit()