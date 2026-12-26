"""Pydantic 请求/响应模型。

约定：所有金额、价格、股数、权重、百分比字段均为 Decimal，JSON 序列化为**字符串**
（如 "1516.44"），客户端必须用 BigDecimal(字符串) 解析，禁止转 Double。
"""
from __future__ import annotations

import datetime as _dt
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
    realized_pnl: Decimal = Field(default=Decimal("0"))  # 已实现盈亏（组合基准币种，可为负）

    @field_validator("name")
    @classmethod
    def _strip(cls, v: str) -> str:
        v = v.strip()
        if not v:
            raise ValueError("组合名称不能为空")
        return v

    @field_validator("realized_pnl")
    @classmethod
    def _limit_realized(cls, v: Decimal) -> Decimal:
        if v > Decimal("1000000000000") or v < Decimal("-1000000000000"):
            raise ValueError("数值过大")
        return v.quantize(Decimal("0.000001"))


class PortfolioUpdate(BaseModel):
    name: str | None = Field(default=None, min_length=1, max_length=64)
    base_currency: Currency | None = None
    realized_pnl: Decimal | None = None  # 已实现盈亏（组合基准币种，可为负）

    @field_validator("realized_pnl")
    @classmethod
    def _limit_realized(cls, v: Decimal | None) -> Decimal | None:
        if v is None:
            return v
        if v > Decimal("1000000000000") or v < Decimal("-1000000000000"):
            raise ValueError("数值过大")
        return v.quantize(Decimal("0.000001"))


class PortfolioOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: uuid.UUID
    name: str
    base_currency: str
    realized_pnl: Decimal  # 已实现盈亏（组合基准币种）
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
    today_change: Decimal  # 原生币种每股涨跌额（last_price - prev_close）
    today_pnl: Decimal  # 原生币种今日盈亏
    today_pnl_pct: Decimal
    today_pnl_display: Decimal  # 展示币种今日盈亏（折算）
    today_contribution_pct: Decimal  # 对组合今日的贡献（百分点）= 今日盈亏折算 / 组合昨日总市值 * 100


class PortfolioSummaryOut(BaseModel):
    portfolio: PortfolioOut
    display_currency: str
    fx: FxOut
    market_status: list[MarketStatusItemOut]
    total_value: Decimal
    total_cost: Decimal
    total_pnl: Decimal
    total_pnl_pct: Decimal
    realized_pnl: Decimal  # 已实现盈亏（展示币种，由组合基准币种折算；不含浮动盈亏）
    prev_value_display: Decimal  # 昨日总市值（展示币种，Σ quantity*prev_close 折算）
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
    realized_pnl: Decimal  # 已实现盈亏（展示币种）
    realized_pnl_base: Decimal  # 已实现盈亏（组合基准币种，编辑页回填用）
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
    realized_pnl: Decimal  # 全部组合已实现盈亏合计（展示币种）
    prev_value_display: Decimal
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


# --------------------------------------------------------------------------- 资讯 / 评级 / 分红 / 动态流


class NewsItemOut(BaseModel):
    id: str
    kind: str = "news"  # news | community | rating | dividend | warning
    title: str
    summary: str | None = None
    source: str | None = None
    url: str | None = None
    published_at: datetime | None = None
    symbol_key: str | None = None


class ContentBlockOut(BaseModel):
    """不可用时的统一形态：{"available": false, "reason": "..."}"""

    available: bool
    reason: str | None = None  # not_configured | not_entitled | upstream_error | not_supported


class NewsBlockOut(ContentBlockOut):
    source: str | None = None
    items: list[NewsItemOut] = []


class RatingPeriodOut(BaseModel):
    period: str  # YYYY-MM
    strong_buy: int = 0
    buy: int = 0
    hold: int = 0
    sell: int = 0
    strong_sell: int = 0


class RatingActionOut(BaseModel):
    date: _dt.date | None = None  # 字段名与类型同名会触发注解求值冲突，这里用别名
    firm: str | None = None
    from_grade: str | None = None
    to_grade: str | None = None
    action: str  # up | down | init | reiterate | maintain | change
    title: str | None = None
    url: str | None = None


class RatingBlockOut(ContentBlockOut):
    source: str | None = None
    periods: list[RatingPeriodOut] = []
    actions: list[RatingActionOut] = []


class DividendItemOut(BaseModel):
    ex_date: date | None = None
    pay_date: date | None = None
    amount: Decimal  # 每股派息（原币种，含税）


class DividendBlockOut(ContentBlockOut):
    source: str | None = None
    currency: str | None = None
    frequency: str | None = None
    ttm_amount: Decimal | None = None
    yield_pct: Decimal | None = None
    items: list[DividendItemOut] = []


class AlertOut(BaseModel):
    code: str
    level: str  # red | yellow | info
    title: str
    message: str
    symbols: list[str] = []
    source: str = "alert"  # alert（本地规则）| health（体检规则）


class InsightsOut(BaseModel):
    symbol_key: str
    market: str
    as_of: datetime
    news: NewsBlockOut
    rating: RatingBlockOut
    dividends: DividendBlockOut
    warnings: list[AlertOut] = []


class SentimentOut(BaseModel):
    label: str  # 利多 | 中性 | 利空
    score: float  # -1 ~ 1


class FeedItemOut(BaseModel):
    id: str
    kind: str  # news | community | rating | dividend | warning
    title: str
    summary: str | None = None
    source: str | None = None
    url: str | None = None
    published_at: datetime | None = None
    symbol_key: str | None = None
    level: str | None = None  # warning 级别：red | yellow | info
    sentiment: SentimentOut | None = None  # 仅新闻：本地词表自算的情绪


class FeedOut(BaseModel):
    scope: str  # portfolio:<uuid> | overview
    as_of: datetime
    items: list[FeedItemOut]
    has_more: bool = False


# --------------------------------------------------------------------------- 家庭资产

FamilyAssetCategoryKey = Literal["cash", "fixed", "metal", "liability"]
FamilyAssetFixedKind = Literal["deposit", "cd", "bond", "wealth"]
FamilyAssetMetalKind = Literal["gold", "silver"]
FamilyAssetMetalForm = Literal["bar", "accumulate", "etf", "other"]


def _check_family_amount(v: Decimal) -> Decimal:
    if v < Decimal("0") or v > Decimal("1000000000000"):
        raise ValueError("金额必须在 0 到 1 万亿之间")
    return v.quantize(Decimal("0.000001"))


class FamilyAssetItemCreate(BaseModel):
    """新增 / 整条替换家庭资产条目。amount 传正数（负债也填剩余金额的正数）。"""

    category: FamilyAssetCategoryKey
    name: str = Field(min_length=1, max_length=64)
    amount: Decimal
    currency: Currency = "CNY"
    note: str | None = Field(default=None, max_length=200)
    # 固收：品种 + 年化(%) + 到期日（不填表示活期/无固定期限）
    sub_type: FamilyAssetFixedKind | None = None
    annual_rate: Decimal | None = None
    start_date: date | None = None  # 起息日：从这天起按年化计息
    maturity_date: date | None = None
    # 贵金属：品种 / 形态 / 克重 / 单价
    metal_kind: FamilyAssetMetalKind | None = None
    metal_form: FamilyAssetMetalForm | None = None
    grams: Decimal | None = None
    unit_price: Decimal | None = None

    @field_validator("name")
    @classmethod
    def _strip_name(cls, v: str) -> str:
        v = v.strip()
        if not v:
            raise ValueError("名称不能为空")
        return v

    @field_validator("note")
    @classmethod
    def _strip_note(cls, v: str | None) -> str | None:
        if v is None:
            return None
        v = v.strip()
        return v or None

    @field_validator("amount")
    @classmethod
    def _check_amount(cls, v: Decimal) -> Decimal:
        return _check_family_amount(v)


class FamilyAssetItemOut(BaseModel):
    id: uuid.UUID
    category: str
    name: str
    amount: Decimal  # 原币金额（正数）
    currency: str
    amount_cny: Decimal  # 折算成人民币的金额
    note: str | None = None
    sub_type: str | None = None
    annual_rate: Decimal | None = None  # 年化百分数，3.15 = 3.15%
    annual_interest: Decimal | None = None  # 一年利息估算（人民币）
    maturity_date: date | None = None
    days_to_maturity: int | None = None  # 距到期天数（负数表示已过期）
    start_date: date | None = None  # 起息日
    term_days: int | None = None  # 起息日 → 到期日 的天数
    mature_interest: Decimal | None = None  # 到期总收益 = 本金 × 年化/100 × 天数/365
    metal_kind: str | None = None
    metal_form: str | None = None
    grams: Decimal | None = None
    unit_price: Decimal | None = None
    updated_at: datetime


class FamilyAssetFixedStatsOut(BaseModel):
    weighted_rate: Decimal | None = None  # 加权年化（只统计填了年化的条目）
    annual_interest: Decimal = Decimal("0")  # 预计年利息合计
    due_in_90d: Decimal = Decimal("0")  # 90 天内到期金额
    next_maturity: date | None = None
    rated_amount: Decimal = Decimal("0")
    total_interest: Decimal = Decimal("0")  # 已知起息日的固收，到期总收益合计
    interest_count: int = 0  # 能算出到期总收益的条目数


class FamilyAssetCategoryOut(BaseModel):
    key: str  # cash / fixed / metal / investment / liability
    label: str
    value: Decimal  # 负债为正数金额
    weight: Decimal  # 资产类 = 占总资产百分比；负债 = 资产负债率
    count: int = 0
    is_auto: bool = False
    is_liability: bool = False


class FamilyAssetInvestmentOut(BaseModel):
    value: Decimal
    portfolios_count: int


class FamilyAssetHintsOut(BaseModel):
    big_asset_without_liability: bool = False


class FamilyAssetSummaryOut(BaseModel):
    currency: str = "CNY"
    total_assets: Decimal
    total_liabilities: Decimal
    net_worth: Decimal
    debt_ratio: Decimal  # 百分比，如 25.11
    month_delta: Decimal | None = None  # 较上一个有快照月份净资产的变动
    month_delta_pct: Decimal | None = None
    month_label: str  # YYYY-MM
    updated_at: datetime | None = None
    investment: FamilyAssetInvestmentOut
    categories: list[FamilyAssetCategoryOut]
    items: list[FamilyAssetItemOut]
    hints: FamilyAssetHintsOut
    fixed_stats: FamilyAssetFixedStatsOut = FamilyAssetFixedStatsOut()


class FamilyAssetSnapshotOut(BaseModel):
    month: str  # YYYY-MM
    total_assets: Decimal
    total_liabilities: Decimal
    net_worth: Decimal
    delta: Decimal | None = None  # 较上一条快照的净资产差额
    created_at: datetime


class FamilyAssetSnapshotListOut(BaseModel):
    currency: str = "CNY"
    points: list[FamilyAssetSnapshotOut]


# --------------------------------------------------------------- 净资产时间轴（日快照）


class NetWorthPointOut(BaseModel):
    date: date
    month: str  # YYYY-MM
    total_assets: Decimal
    total_liabilities: Decimal
    net_worth: Decimal
    delta: Decimal | None = None
    delta_pct: Decimal | None = None
    source: str = "actual"  # actual / manual / estimated


class NetWorthSummaryOut(BaseModel):
    first_date: date | None = None
    last_date: date | None = None
    first: Decimal | None = None
    last: Decimal | None = None
    change: Decimal | None = None
    change_pct: Decimal | None = None
    max: Decimal | None = None
    min: Decimal | None = None
    max_drawdown: Decimal | None = None
    avg_monthly_change: Decimal | None = None
    months: int = 0


class NetWorthSeriesOut(BaseModel):
    currency: str = "CNY"
    range: str
    granularity: str  # day / month
    points: list[NetWorthPointOut]
    summary: NetWorthSummaryOut


class MonthlyChangeOut(BaseModel):
    month: str
    date: date
    net_worth: Decimal
    total_assets: Decimal
    total_liabilities: Decimal
    delta: Decimal | None = None
    delta_pct: Decimal | None = None
    change_by: dict[str, Decimal | None] | None = None  # cash / fixed / metal / invest / liability
    source: str = "actual"


class MonthlyChangesOut(BaseModel):
    currency: str = "CNY"
    items: list[MonthlyChangeOut]


class NetWorthBackfillIn(BaseModel):
    month: str = Field(pattern=r"^\d{4}-\d{2}$", description="要补录的月份 YYYY-MM（不能是当月/未来）")
    net_worth: Decimal | None = Field(default=None, description="只填净值时，总资产按净值记、负债记 0")
    total_assets: Decimal | None = None
    total_liabilities: Decimal | None = None


class NetWorthBackfillOut(BaseModel):
    month: str
    date: date
    net_worth: Decimal
    total_assets: Decimal
    total_liabilities: Decimal
    source: str


# --------------------------------------------------------------------------- 收益走势（日 / 周 / 月 / 年）


class PerformancePointOut(BaseModel):
    label: str  # 日线为 YYYY-MM-DD；分时为 HH:mm（北京时间）
    value: Decimal  # 展示币种下的组合市值
    return_pct: Decimal  # 相对持仓成本价的累计收益率 %


class PerformanceCurveOut(BaseModel):
    portfolio_id: uuid.UUID | None = None  # 不传表示「全部资产」
    range: Literal["day", "week", "month", "year"]
    currency: str
    points: list[PerformancePointOut]
    base_value: Decimal
    range_return: Decimal  # 累计收益额（期末市值 + 已实现盈亏 − 持仓成本，展示币种）
    range_return_pct: Decimal  # 累计收益率 %（相对持仓成本价）
    start_date: str  # 日线 YYYY-MM-DD；分时 YYYY-MM-DD HH:mm
    end_date: str
    estimated: bool = True  # 按当前持仓回溯估算，不含历史调仓


# --------------------------------------------------------------------------- AI 诊断


class AiRiskOut(BaseModel):
    level: Literal["red", "yellow", "info"] = "info"
    title: str
    detail: str


class AiSuggestionOut(BaseModel):
    stage: Literal["now", "step", "later"] | None = None
    title: str
    detail: str


class AiDimensionOut(BaseModel):
    id: str
    name: str
    score: float
    weight: float
    weighted: float
    status: str = ""
    problems: str = ""
    basis: str = ""
    info_gap: str = ""


class AiRiskItemOut(BaseModel):
    priority: Literal["immediate", "month", "quarter"] = "month"
    risk: str
    impact: str
    trigger: str = ""


class AiReportOut(BaseModel):
    id: uuid.UUID
    headline: str
    summary: str
    overview: str = ""
    total_score: float | None = None
    grade: str | None = None
    dimensions: list[AiDimensionOut] = Field(default_factory=list)
    risk_list: list[AiRiskItemOut] = Field(default_factory=list)
    info_gaps: list[str] = Field(default_factory=list)
    risks: list[AiRiskOut]
    suggestions: list[AiSuggestionOut]
    watch: list[str]
    disclaimer: str
    health_score: int | None = None
    prompt_version: str
    model: str
    created_at: datetime


class AiQuotaOut(BaseModel):
    limit: int
    used: int
    remaining: int
    resets_at: datetime  # 下次重置时刻（北京时间次日 0 点，UTC 表示）


class AiDiagnosisStateOut(BaseModel):
    enabled: bool  # 服务端是否已开启（AI_ENABLED 且配置了 LLM_API_KEY）
    scope: Literal["all", "portfolio"]
    portfolio_id: uuid.UUID | None = None
    portfolio_name: str
    can_generate: bool
    reason: Literal["empty", "not_configured"] | None = None
    input_hash: str
    is_cached: bool  # 报告与当前结构一致且仍在复用期内（0 Token）
    is_stale: bool  # 有旧报告但持仓结构已变化
    report: AiReportOut | None = None
    quota: AiQuotaOut


class AiDiagnosisGenerateIn(BaseModel):
    portfolio_id: uuid.UUID | None = None
    force: bool = False


# --------------------------------------------------------------------------- 无状态网关（本地化后 Android 只调用这些接口）


class SymbolKeysIn(BaseModel):
    """客户端只传标的代码列表，不传任何金额 / 股数 / 成本。"""

    symbol_keys: list[str] = Field(default_factory=list, max_length=300)

    @field_validator("symbol_keys")
    @classmethod
    def _normalize(cls, v: list[str]) -> list[str]:
        out: list[str] = []
        for raw in v:
            key = normalize_symbol_key(raw)
            if key not in out:
                out.append(key)
        return out


class QuoteSnapshotOut(BaseModel):
    symbol_key: str
    price: Decimal
    prev_close: Decimal
    change: Decimal
    change_pct: Decimal
    currency: str
    name: str | None = None
    quote_ts: datetime | None = None
    source: str | None = None
    stale: bool = False


class QuotesOut(BaseModel):
    as_of: datetime
    quotes: list[QuoteSnapshotOut]
    failed: list[str] = Field(default_factory=list)


class HistoryIn(SymbolKeysIn):
    range: Literal["1M", "3M", "6M", "1Y", "day", "week", "month", "year"] = "6M"


class HistoryBarOut(BaseModel):
    date: date
    close: Decimal


class SymbolHistoryOut(BaseModel):
    symbol_key: str
    currency: str
    bars: list[HistoryBarOut] = Field(default_factory=list)


class FxHistoryPointOut(BaseModel):
    date: date
    usd_cny: Decimal


class HistoryOut(BaseModel):
    range: str
    as_of: datetime
    latest_fx: Decimal
    series: list[SymbolHistoryOut]
    fx_history: list[FxHistoryPointOut] = Field(default_factory=list)


class ContentFeedIn(SymbolKeysIn):
    limit: int = Field(default=20, ge=1, le=100)
    offset: int = Field(default=0, ge=0)


class ContentFeedOut(BaseModel):
    scope: str
    as_of: datetime
    items: list[FeedItemOut]
    has_more: bool = False


class AiAnalyzeIn(BaseModel):
    """手机端在本地完成脱敏后上传：只有比例、收益率与体检结论，没有金额/股数/成本。"""

    payload: dict
    scope: str = "overview"


class AiAnalyzeOut(BaseModel):
    report: dict  # 与 AiReportOut 同结构（含 headline/dimensions/risk_list/suggestions/disclaimer）
    generated_at: datetime
    model: str
    prompt_version: str
    tokens_in: int = 0
    tokens_out: int = 0