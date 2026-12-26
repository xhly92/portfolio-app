"""个人数据全量导出（备份 Schema v1）。

服务端只做一件事：把当前库里属于本人的 8 类个人数据，按 `docs/15-个人数据本地化与导入导出方案.md`
§4.1 的字段与精度打包成一份自包含 JSON（内含 sha256 校验），供 Android 端「从备份恢复」一次性迁入手机本地。

约定（与 Android 端 BackupModels 严格对齐）：
- 金额/股数/汇率一律 **6 位小数字符串**，日期 `YYYY-MM-DD`，时间戳 ISO8601 UTC（`...Z`）；
- `checksum` = `sha256:` + 对 `data` 做规范化 JSON（键排序、无空格、UTF-8）后的十六进制摘要；
- 只导出本人的数据，`user_id` 不落进备份文件（单机无多用户概念）。
"""
from __future__ import annotations

import hashlib
import json
import uuid
from datetime import date, datetime, timezone
from decimal import Decimal

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from ..models import (
    AiReport,
    Asset,
    DailySnapshot,
    FamilyAssetItem,
    FamilyAssetSnapshot,
    FamilyNetWorthDaily,
    Holding,
    Portfolio,
)

BACKUP_FORMAT = "pfapp-backup"
BACKUP_SCHEMA_VERSION = 1
_BACKUP_SOURCE = "backend"

SIX = Decimal("0.000001")


def dec(value) -> str:
    """数值统一成 6 位十进制字符串（`None` 记 `0.000000`）。"""
    if value is None:
        return "0.000000"
    return f"{Decimal(value).quantize(SIX):f}"


def opt_dec(value) -> str | None:
    if value is None:
        return None
    return f"{Decimal(value).quantize(SIX):f}"


def ts(value: datetime | None) -> str | None:
    if value is None:
        return None
    if value.tzinfo is None:  # SQLite 读回是 naive UTC
        value = value.replace(tzinfo=timezone.utc)
    return value.astimezone(timezone.utc).isoformat().replace("+00:00", "Z")


def day(value: date | None) -> str | None:
    return value.isoformat() if value is not None else None


def canonical_json(payload) -> str:
    return json.dumps(payload, ensure_ascii=False, sort_keys=True, separators=(",", ":"))


def checksum_of(data: dict) -> str:
    return "sha256:" + hashlib.sha256(canonical_json(data).encode("utf-8")).hexdigest()


def _portfolio_row(p: Portfolio) -> dict:
    return {
        "id": str(p.id),
        "name": p.name,
        "base_currency": p.base_currency,
        "realized_pnl": dec(p.realized_pnl),
        "created_at": ts(p.created_at),
        "updated_at": ts(p.updated_at),
    }


def _holding_row(h: Holding) -> dict:
    return {
        "id": str(h.id),
        "portfolio_id": str(h.portfolio_id),
        "symbol_key": h.symbol_key,
        "quantity": dec(h.quantity),
        "avg_cost": dec(h.avg_cost),
        "created_at": ts(h.created_at),
        "updated_at": ts(h.updated_at),
    }


def _asset_row(a: Asset) -> dict:
    return {
        "symbol_key": a.symbol_key,
        "market": a.market,
        "asset_type": a.asset_type,
        "name": a.name,
        "name_en": a.name_en,
        "pinyin": a.pinyin,
        "currency": a.currency,
        "sector": a.sector,
        "sector_source": a.sector_source,
    }


def _daily_snapshot_row(s: DailySnapshot) -> dict:
    return {
        "portfolio_id": str(s.portfolio_id),
        "snapshot_date": day(s.snapshot_date),
        "total_value_cny": dec(s.total_value_cny),
        "total_value_usd": dec(s.total_value_usd),
        "total_cost_cny": dec(s.total_cost_cny),
        "total_cost_usd": dec(s.total_cost_usd),
        "fx_rate_usdcny": dec(s.fx_rate_usdcny),
        "created_at": ts(s.created_at),
    }


def _family_item_row(i: FamilyAssetItem) -> dict:
    return {
        "id": str(i.id),
        "category": i.category,
        "name": i.name,
        "amount": dec(i.amount),
        "currency": i.currency,
        "note": i.note,
        "sub_type": i.sub_type,
        "annual_rate": opt_dec(i.annual_rate),
        "start_date": day(i.start_date),
        "maturity_date": day(i.maturity_date),
        "metal_kind": i.metal_kind,
        "metal_form": i.metal_form,
        "grams": opt_dec(i.grams),
        "unit_price": opt_dec(i.unit_price),
        "created_at": ts(i.created_at),
        "updated_at": ts(i.updated_at),
    }


def _family_month_row(s: FamilyAssetSnapshot) -> dict:
    return {
        "month": s.month,
        "total_assets": dec(s.total_assets),
        "total_liabilities": dec(s.total_liabilities),
        "net_worth": dec(s.net_worth),
        "created_at": ts(s.created_at),
        "updated_at": ts(s.updated_at),
    }


def _family_daily_row(r: FamilyNetWorthDaily) -> dict:
    return {
        "trade_date": day(r.trade_date),
        "total_assets": dec(r.total_assets),
        "total_liabilities": dec(r.total_liabilities),
        "net_worth": dec(r.net_worth),
        "cash_value": opt_dec(r.cash_value),
        "fixed_value": opt_dec(r.fixed_value),
        "metal_value": opt_dec(r.metal_value),
        "invest_value": opt_dec(r.invest_value),
        "source": r.source,
        "created_at": ts(r.created_at),
        "updated_at": ts(r.updated_at),
    }


def _ai_report_row(r: AiReport) -> dict:
    return {
        "id": str(r.id),
        "scope_key": r.scope_key,
        "portfolio_id": str(r.portfolio_id) if r.portfolio_id else None,
        "input_hash": r.input_hash,
        "input_json": r.input_json,
        "report_json": r.report_json,
        "health_score": r.health_score,
        "model": r.model,
        "prompt_version": r.prompt_version,
        "tokens_in": r.tokens_in,
        "tokens_out": r.tokens_out,
        "created_at": ts(r.created_at),
    }


async def build_backup_data(session: AsyncSession, user_id: uuid.UUID) -> dict:
    """只读：把该用户的 8 类个人数据读成备份 Schema v1 的 `data` 段。"""
    portfolios = (
        await session.execute(
            select(Portfolio).where(Portfolio.user_id == user_id).order_by(Portfolio.created_at)
        )
    ).scalars().all()
    portfolio_ids = [p.id for p in portfolios]

    holdings: list[Holding] = []
    snapshots: list[DailySnapshot] = []
    if portfolio_ids:
        holdings = (
            await session.execute(
                select(Holding).where(Holding.portfolio_id.in_(portfolio_ids)).order_by(Holding.created_at)
            )
        ).unique().scalars().all()
        snapshots = (
            await session.execute(
                select(DailySnapshot)
                .where(DailySnapshot.portfolio_id.in_(portfolio_ids))
                .order_by(DailySnapshot.snapshot_date)
            )
        ).scalars().all()

    assets: list[Asset] = []
    symbols = sorted({h.symbol_key for h in holdings})
    if symbols:
        assets = (
            await session.execute(
                select(Asset).where(Asset.symbol_key.in_(symbols)).order_by(Asset.symbol_key)
            )
        ).scalars().all()

    family_items = (
        await session.execute(
            select(FamilyAssetItem)
            .where(FamilyAssetItem.user_id == user_id)
            .order_by(FamilyAssetItem.created_at)
        )
    ).scalars().all()
    family_months = (
        await session.execute(
            select(FamilyAssetSnapshot)
            .where(FamilyAssetSnapshot.user_id == user_id)
            .order_by(FamilyAssetSnapshot.month)
        )
    ).scalars().all()
    family_days = (
        await session.execute(
            select(FamilyNetWorthDaily)
            .where(FamilyNetWorthDaily.user_id == user_id)
            .order_by(FamilyNetWorthDaily.trade_date)
        )
    ).scalars().all()
    reports = (
        await session.execute(
            select(AiReport).where(AiReport.user_id == user_id).order_by(AiReport.created_at)
        )
    ).scalars().all()

    return {
        "portfolios": [_portfolio_row(p) for p in portfolios],
        "holdings": [_holding_row(h) for h in holdings],
        "assets": [_asset_row(a) for a in assets],
        "daily_snapshots": [_daily_snapshot_row(s) for s in snapshots],
        "family_asset_items": [_family_item_row(i) for i in family_items],
        "family_asset_snapshots": [_family_month_row(m) for m in family_months],
        "family_net_worth_daily": [_family_daily_row(r) for r in family_days],
        "ai_reports": [_ai_report_row(r) for r in reports],
        # 服务端不保存界面偏好，导出默认值，导入后由手机端设置覆盖
        "settings": {"display_currency": "CNY", "theme_mode": "SYSTEM"},
    }


async def build_backup_file(
    session: AsyncSession,
    user_id: uuid.UUID,
    *,
    app_version: str,
    exported_at: datetime | None = None,
) -> dict:
    data = await build_backup_data(session, user_id)
    return {
        "format": BACKUP_FORMAT,
        "schema_version": BACKUP_SCHEMA_VERSION,
        "exported_at": ts(exported_at or datetime.now(timezone.utc)),
        "app_version": app_version,
        "source": _BACKUP_SOURCE,
        "checksum": checksum_of(data),
        "data": data,
    }