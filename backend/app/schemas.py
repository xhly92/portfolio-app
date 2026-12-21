"""Pydantic 请求/响应模型。

约定：所有金额、价格、股数、权重、百分比字段均为 Decimal，JSON 序列化为**字符串**
（如 "1516.44"），客户端必须用 BigDecimal(字符串) 解析，禁止转 Double。
"""
from __future__ import annotations

import re
import uuid
from datetime import date, datetime
from decimal import Decimal
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator

Currency = Literal["CNY", "USD"]
MarketCode = Literal["CN", "US"]
SYMBOL_KEY_PATTERN = re.compile(r"^(CN|US):[A-Z0-9][A-Z0-9.\-]{0,15}$")


def normalize_symbol_key(value: str) -> str:
    key = value.strip().upper()
    if not SYMBOL_KEY_PATTERN.match(key):
        raise ValueError("symbol_key 格式应为 市场前缀:代码，例如 US:NVDA 或 CN:600519")
    return key


# --------------------------------------------------------------------------- 通用


class FxOut(BaseModel):
    usd_cny: Decimal
    date: date
    source: str


class MarketStatusItemOut(BaseModel):
    market: MarketCode
    label: str
    is_open: bool


class MarketStatusOut(BaseModel):
    fx: FxOut
    market_status: list[MarketStatusItemOut]
    server_time: datetime


# --------------------------------------------------------------------------- 组合


class PortfolioCreate(BaseModel):
    name: str = Field(min_length=1, max_length=64)
    base_currency: Currency = "CNY"

    @field_validator("name")
    @classmethod
    def _strip(cls, v: str) -> str:
        v = v.strip()
        if not v:
            raise ValueError("组合名称不能为空")
        return v


class PortfolioUpdate(BaseModel):
    name: str | None = Field(default=None, min_length=1, max_length=64)
    base_currency: Currency | None = None


class PortfolioOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: uuid.UUID
    name: str
    base_currency: str
    created_at: datetime


# --------------------------------------------------------------------------- 汇总


class TodayPnlOut(BaseModel):
    market: str
    label: str
    currency: str
    amount: Decimal  # 该市场原生币种下的今日盈亏
    amount_display: Decimal  # 折算到展示币种（仅用于展示，不做跨市场合并）
    pct: Decimal


class WarningOut(BaseModel):
    code: str
    level: str
    title: str
    message: str
    symbols: list[str]
    deducted: int


class HealthOut(BaseModel):
    score: int | None
    grade: str | None
    grade_label: str | None
    warnings: list[WarningOut]


class AllocationItemOut(BaseModel):
    key: str
    label: str
    weight: Decimal
    value: Decimal
    is_open: bool | None = None


class AllocationOut(BaseModel):
    by_asset_type: list[AllocationItemOut]
    by_market: list[AllocationItemOut]
    by_currency: list[AllocationItemOut]
    by_sector: list[AllocationItemOut]


class HoldingOut(BaseModel):
    id: uuid.UUID | None
    symbol_key: str
    symbol: str
    market: str
    asset_type: str
    name: str
    currency: str
    sector: str
    quantity: Decimal
    avg_cost: Decimal
    last_price: Decimal
    prev_close: Decimal
    price_ts: datetime | None
    price_source: str | None
    stale: bool
    market_value: Decimal  # 原生币种市值
    market_value_display: Decimal  # 展示币种市值
    weight: Decimal  # 占比 %
    pnl: Decimal  # 原生币种浮动盈亏
    pnl_display: Decimal
    pnl_pct: Decimal  # 相对买入成本的收益率 %
    today_pnl: Decimal  # 原生币种今日盈亏
    today_pnl_pct: Decimal


class PortfolioSummaryOut(BaseModel):
    portfolio: PortfolioOut
    display_currency: str
    fx: FxOut
    market_status: list[MarketStatusItemOut]
    total_value: Decimal
    total_cost: Decimal
    total_pnl: Decimal
    total_pnl_pct: Decimal
    today_pnl: list[TodayPnlOut]
    health: HealthOut
    allocation: AllocationOut
    holdings: list[HoldingOut]
    generated_at: datetime


class PortfolioBriefOut(BaseModel):
    id: uuid.UUID
    name: str
    base_currency: str
    holdings_count: int
    total_value: Decimal
    total_cost: Decimal
    total_pnl: Decimal
    total_pnl_pct: Decimal
    today_pnl: list[TodayPnlOut]
    health_score: int | None
    health_grade: str | None


class PortfolioListOut(BaseModel):
    display_currency: str
    fx: FxOut
    items: list[PortfolioBriefOut]


class OverviewOut(BaseModel):
    display_currency: str
    fx: FxOut
    market_status: list[MarketStatusItemOut]
    total_value: Decimal
    total_cost: Decimal
    total_pnl: Decimal
    total_pnl_pct: Decimal
    today_pnl: list[TodayPnlOut]
    health: HealthOut
    allocation: AllocationOut
    holdings: list[HoldingOut]
    portfolios: list[PortfolioBriefOut]
    generated_at: datetime


# --------------------------------------------------------------------------- 持仓


class HoldingCreate(BaseModel):
    symbol_key: str
    quantity: Decimal = Field(gt=0)
    avg_cost: Decimal = Field(gt=0)

    @field_validator("symbol_key")
    @classmethod
    def _norm_symbol(cls, v: str) -> str:
        return normalize_symbol_key(v)

    @field_validator("quantity", "avg_cost")
    @classmethod
    def _limit_scale(cls, v: Decimal) -> Decimal:
        if v > Decimal("1000000000000"):
            raise ValueError("数值过大")
        return v.quantize(Decimal("0.000001"))


class HoldingUpdate(BaseModel):
    quantity: Decimal | None = Field(default=None, gt=0)
    avg_cost: Decimal | None = Field(default=None, gt=0)

    @field_validator("quantity", "avg_cost")
    @classmethod
    def _limit_scale(cls, v: Decimal | None) -> Decimal | None:
        if v is not None and v > Decimal("1000000000000"):
            raise ValueError("数值过大")
        return v.quantize(Decimal("0.000001")) if v is not None else v


class HoldingBasicOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: uuid.UUID
    portfolio_id: uuid.UUID
    symbol_key: str
    quantity: Decimal
    avg_cost: Decimal
    updated_at: datetime


class HoldingMutationOut(BaseModel):
    holding: HoldingBasicOut
    merged: bool = Field(description="True 表示该标的原本已在组合中，本次按加权平均成本合并")


# --------------------------------------------------------------------------- 标的


class AssetSearchItemOut(BaseModel):
    symbol_key: str
    symbol: str
    market: str
    asset_type: str
    name: str
    pinyin: str | None
    currency: str
    last_price: Decimal | None = None
    prev_close: Decimal | None = None
    pct_chg: Decimal | None = None


class AssetSearchOut(BaseModel):
    items: list[AssetSearchItemOut]


class AssetDetailOut(BaseModel):
    symbol_key: str
    symbol: str
    market: str
    asset_type: str
    name: str
    pinyin: str | None
    currency: str
    sector: str | None
    sector_source: str
    last_price: Decimal
    prev_close: Decimal
    pct_chg: Decimal | None
    price_ts: datetime | None
    price_source: str | None
    stale: bool


class AssetSectorUpdate(BaseModel):
    sector: str = Field(min_length=1, max_length=64)

    @field_validator("sector")
    @classmethod
    def _strip(cls, v: str) -> str:
        v = v.strip()
        if not v:
            raise ValueError("行业名称不能为空")
        return v


# --------------------------------------------------------------------------- 快照


class SnapshotPointOut(BaseModel):
    date: date
    total_value: Decimal
    total_cost: Decimal
    pnl: Decimal
    pnl_pct: Decimal


class SnapshotListOut(BaseModel):
    portfolio_id: uuid.UUID
    currency: str
    points: list[SnapshotPointOut]


# --------------------------------------------------------------------------- 行情


class MarketRefreshRequest(BaseModel):
    portfolio_id: uuid.UUID | None = None


class MarketRefreshOut(BaseModel):
    updated: int
    sources: dict[str, str]
    failed: list[str]
    fx_updated: bool
    fx: FxOut


class HealthzOut(BaseModel):
    status: str = "ok"