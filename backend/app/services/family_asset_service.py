"""家庭资产（资产负债表）汇总与月度快照。

口径：
- 只有 4 类条目落库：cash（现金）/ big_asset（大件资产）/ other（其他资产）/?liability（负债）。
- 「投资」不落库：始终实时取 `build_overview(..., "CNY")` 的当前持仓市值合计（不含已实现盈亏），
  因此投资组合增删持仓/行情变化后，家庭资产页自动跟着变，不需要用户重复录入。
- 条目 amount 存原币种正数；USD 按当日 USD/CNY 折算成人民币后汇总。
- 快照按自然月（北京时间）存一条：同一自然月多次修改覆盖，跨月第一次修改新增。
"""
from __future__ import annotations

import uuid
from decimal import Decimal

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from ..models import FamilyAssetItem, FamilyAssetSnapshot
from ..timeutil import today_sh_date
from .portfolio_service import build_overview, q2

ZERO = Decimal("0")

CATEGORY_LABELS = {
    "cash": "现金",
    "investment": "投资",
    "big_asset": "大件资产",
    "other": "其他资产",
    "liability": "负债",
}
ITEM_CATEGORIES = ("cash", "big_asset", "other", "liability")  # 可落库的 4 类
ALL_CATEGORIES = ("cash", "investment", "big_asset", "other", "liability")


def to_cny(amount: Decimal, currency: str, fx_usd_cny: Decimal) -> Decimal:
    if (currency or "CNY").upper() == "USD":
        return q2(amount * fx_usd_cny)
    return q2(amount)


def present_item(item: FamilyAssetItem, fx_usd_cny: Decimal) -> dict:
    return {
        "id": item.id,
        "category": item.category,
        "name": item.name,
        "amount": q2(Decimal(item.amount)),
        "currency": item.currency,
        "amount_cny": to_cny(Decimal(item.amount), item.currency, fx_usd_cny),
        "note": item.note,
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

    values: dict[str, Decimal] = {k: ZERO for k in ("cash", "big_asset", "other", "liability")}
    counts: dict[str, int] = {k: 0 for k in values}
    presented: list[dict] = []
    for it in items:
        cny = to_cny(Decimal(it.amount), it.currency, fx)
        values[it.category] = values.get(it.category, ZERO) + cny
        counts[it.category] = counts.get(it.category, 0) + 1
        presented.append(present_item(it, fx))

    total_assets = q2(values["cash"] + values["big_asset"] + values["other"] + investment_value)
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

    hints = {
        "big_asset_without_liability": counts["big_asset"] > 0 and counts["liability"] == 0,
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
    }


async def upsert_month_snapshot(session: AsyncSession, market_service, user_id: uuid.UUID) -> FamilyAssetSnapshot:
    """写/覆盖当前自然月的快照。任何条目增删改后调用。"""
    month = today_sh_date().strftime("%Y-%m")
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