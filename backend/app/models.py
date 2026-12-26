"""数据库表模型（V2.4：新增 ai_reports AI 诊断报告表）。"""
from __future__ import annotations

import uuid
from datetime import date, datetime, timezone
from decimal import Decimal

from sqlalchemy import (
    JSON,
    BigInteger,
    Date,
    DateTime,
    ForeignKey,
    Index,
    Integer,
    Numeric,
    String,
    UniqueConstraint,
    Uuid,
)
from sqlalchemy.orm import DeclarativeBase, Mapped, mapped_column, relationship

MONEY = Numeric(18, 6)


def utcnow() -> datetime:
    return datetime.now(timezone.utc)


class Base(DeclarativeBase):
    pass


class User(Base):
    __tablename__ = "users"

    id: Mapped[uuid.UUID] = mapped_column(Uuid, primary_key=True, default=uuid.uuid4)
    display_name: Mapped[str] = mapped_column(String(64), default="我")
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow)


class Portfolio(Base):
    __tablename__ = "portfolios"

    id: Mapped[uuid.UUID] = mapped_column(Uuid, primary_key=True, default=uuid.uuid4)
    user_id: Mapped[uuid.UUID] = mapped_column(Uuid, ForeignKey("users.id", ondelete="CASCADE"), index=True)
    name: Mapped[str] = mapped_column(String(64))
    base_currency: Mapped[str] = mapped_column(String(8), default="CNY")  # CNY / USD
    # 已实现盈亏（组合基准币种，手工维护）：用于补录之前已卖出持仓的累计盈亏，不计入持仓市值/浮动盈亏
    realized_pnl: Mapped[Decimal] = mapped_column(MONEY, default=Decimal("0"), server_default="0", nullable=False)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow)
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, onupdate=utcnow)

    holdings: Mapped[list["Holding"]] = relationship(
        back_populates="portfolio", cascade="all, delete-orphan", passive_deletes=True
    )


class Asset(Base):
    """全局标的目录 + 最新行情快照（所有用户共享）。"""

    __tablename__ = "assets"

    symbol_key: Mapped[str] = mapped_column(String(32), primary_key=True)  # 如 US:NVDA / CN:600519
    market: Mapped[str] = mapped_column(String(8))  # CN / US
    asset_type: Mapped[str] = mapped_column(String(16))  # STOCK / ETF
    name: Mapped[str] = mapped_column(String(128))
    name_en: Mapped[str | None] = mapped_column(String(128), nullable=True)
    pinyin: Mapped[str | None] = mapped_column(String(64), nullable=True)  # 拼音首字母，如 gzmt
    currency: Mapped[str] = mapped_column(String(8))  # CNY / USD
    sector: Mapped[str | None] = mapped_column(String(64), nullable=True)  # 行业/板块分类
    sector_source: Mapped[str] = mapped_column(String(16), default="auto")  # auto / manual
    last_price: Mapped[Decimal] = mapped_column(MONEY, default=Decimal("0"))
    prev_close: Mapped[Decimal] = mapped_column(MONEY, default=Decimal("0"))
    price_ts: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    price_source: Mapped[str | None] = mapped_column(String(16), nullable=True)
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, onupdate=utcnow)


class Holding(Base):
    __tablename__ = "holdings"
    __table_args__ = (UniqueConstraint("portfolio_id", "symbol_key", name="uq_holding_portfolio_symbol"),)

    id: Mapped[uuid.UUID] = mapped_column(Uuid, primary_key=True, default=uuid.uuid4)
    portfolio_id: Mapped[uuid.UUID] = mapped_column(
        Uuid, ForeignKey("portfolios.id", ondelete="CASCADE"), index=True
    )
    symbol_key: Mapped[str] = mapped_column(String(32), ForeignKey("assets.symbol_key"))
    quantity: Mapped[Decimal] = mapped_column(MONEY)
    avg_cost: Mapped[Decimal] = mapped_column(MONEY)  # 买入均价（标的原生币种）
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow)
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, onupdate=utcnow)

    portfolio: Mapped[Portfolio] = relationship(back_populates="holdings")
    asset: Mapped[Asset] = relationship(lazy="joined")


class DailySnapshot(Base):
    """每日收盘净值快照（同时存 CNY / USD 两种计价，切换基准币种无需反算）。"""

    __tablename__ = "daily_snapshots"
    __table_args__ = (UniqueConstraint("portfolio_id", "snapshot_date", name="uq_snapshot_portfolio_date"),)

    id: Mapped[int] = mapped_column(
        BigInteger().with_variant(Integer, "sqlite"), primary_key=True, autoincrement=True
    )
    portfolio_id: Mapped[uuid.UUID] = mapped_column(
        Uuid, ForeignKey("portfolios.id", ondelete="CASCADE"), index=True
    )
    snapshot_date: Mapped[date] = mapped_column(Date)
    total_value_cny: Mapped[Decimal] = mapped_column(MONEY)
    total_value_usd: Mapped[Decimal] = mapped_column(MONEY)
    total_cost_cny: Mapped[Decimal] = mapped_column(MONEY)
    total_cost_usd: Mapped[Decimal] = mapped_column(MONEY)
    fx_rate_usdcny: Mapped[Decimal] = mapped_column(MONEY)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow)


class FxRate(Base):
    __tablename__ = "fx_rates"

    rate_date: Mapped[date] = mapped_column(Date, primary_key=True)
    usd_cny: Mapped[Decimal] = mapped_column(MONEY)
    fetched_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow)


class FamilyAssetItem(Base):
    """家庭资产条目（现金 / 固收 / 贵金属 / 负债）。

    「投资」分类不落库：始终实时取投资组合的当前持仓市值（见 services/family_asset_service.py）。
    amount 存原币种正数金额（负债也存正数，展示时由客户端加负号）；
    固收额外存票面年化与到期日，贵金属额外存克重 / 单价（amount = 克重 × 单价）。
    """

    __tablename__ = "family_asset_items"

    id: Mapped[uuid.UUID] = mapped_column(Uuid, primary_key=True, default=uuid.uuid4)
    user_id: Mapped[uuid.UUID] = mapped_column(Uuid, ForeignKey("users.id", ondelete="CASCADE"), index=True)
    category: Mapped[str] = mapped_column(String(16))  # cash / fixed / metal / liability
    name: Mapped[str] = mapped_column(String(64))
    amount: Mapped[Decimal] = mapped_column(MONEY)
    currency: Mapped[str] = mapped_column(String(8), default="CNY")  # CNY / USD
    note: Mapped[str | None] = mapped_column(String(200), nullable=True)
    # 固收：sub_type = deposit / cd / bond / wealth；annual_rate 为年化百分数（3.15 表示 3.15%）
    sub_type: Mapped[str | None] = mapped_column(String(16), nullable=True)
    annual_rate: Mapped[Decimal | None] = mapped_column(Numeric(8, 4), nullable=True)
    # 起息日：这笔固收从哪天开始按年化计息（用来估「到期总收益」）
    start_date: Mapped[date | None] = mapped_column(Date, nullable=True)
    maturity_date: Mapped[date | None] = mapped_column(Date, nullable=True)
    # 贵金属：metal_kind = gold / silver；metal_form = bar / accumulate / etf / other
    metal_kind: Mapped[str | None] = mapped_column(String(8), nullable=True)
    metal_form: Mapped[str | None] = mapped_column(String(16), nullable=True)
    grams: Mapped[Decimal | None] = mapped_column(Numeric(18, 3), nullable=True)
    unit_price: Mapped[Decimal | None] = mapped_column(MONEY, nullable=True)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow)
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, onupdate=utcnow)


class FamilyAssetSnapshot(Base):
    """家庭净资产月度快照：同一自然月（北京时间）多次修改只保留最新一条。"""

    __tablename__ = "family_asset_snapshots"
    __table_args__ = (UniqueConstraint("user_id", "month", name="uq_family_snapshot_user_month"),)

    id: Mapped[int] = mapped_column(
        BigInteger().with_variant(Integer, "sqlite"), primary_key=True, autoincrement=True
    )
    user_id: Mapped[uuid.UUID] = mapped_column(Uuid, ForeignKey("users.id", ondelete="CASCADE"), index=True)
    month: Mapped[str] = mapped_column(String(7))  # YYYY-MM（Asia/Shanghai）
    total_assets: Mapped[Decimal] = mapped_column(MONEY)
    total_liabilities: Mapped[Decimal] = mapped_column(MONEY)
    net_worth: Mapped[Decimal] = mapped_column(MONEY)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow)
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, onupdate=utcnow)


class FamilyNetWorthDaily(Base):
    """家庭净资产日快照：同一自然日（Asia/Shanghai）只保留一条。

    - `source=actual`：系统实测（每天 06:00 调度器写入；条目增删改时也会 upsert 当天）；
    - `source=manual`：用户补录的历史月份（只有 net_worth 一定有值，分类金额可能为空）；
    - `source=estimated`：预留（用组合历史反推的估算点）。
    分类金额用于解释月度涨跌的分项贡献，补录行允许为空。
    """

    __tablename__ = "family_net_worth_daily"
    __table_args__ = (UniqueConstraint("user_id", "trade_date", name="uq_family_daily_user_date"),)

    id: Mapped[int] = mapped_column(
        BigInteger().with_variant(Integer, "sqlite"), primary_key=True, autoincrement=True
    )
    user_id: Mapped[uuid.UUID] = mapped_column(Uuid, ForeignKey("users.id", ondelete="CASCADE"), index=True)
    trade_date: Mapped[date] = mapped_column(Date, index=True)
    total_assets: Mapped[Decimal] = mapped_column(MONEY)
    total_liabilities: Mapped[Decimal] = mapped_column(MONEY)
    net_worth: Mapped[Decimal] = mapped_column(MONEY)
    cash_value: Mapped[Decimal | None] = mapped_column(MONEY, nullable=True)
    fixed_value: Mapped[Decimal | None] = mapped_column(MONEY, nullable=True)
    metal_value: Mapped[Decimal | None] = mapped_column(MONEY, nullable=True)
    invest_value: Mapped[Decimal | None] = mapped_column(MONEY, nullable=True)
    source: Mapped[str] = mapped_column(String(16), default="actual")
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow)
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, onupdate=utcnow)


class AiReport(Base):
    """AI 诊断报告：input_json 只存脱敏后的比例结构（无金额/股数/成本/组合名）。"""

    __tablename__ = "ai_reports"
    __table_args__ = (Index("ix_ai_reports_lookup", "user_id", "scope_key", "created_at"),)

    id: Mapped[uuid.UUID] = mapped_column(Uuid, primary_key=True, default=uuid.uuid4)
    user_id: Mapped[uuid.UUID] = mapped_column(Uuid, ForeignKey("users.id", ondelete="CASCADE"), index=True)
    scope_key: Mapped[str] = mapped_column(String(48))  # "overview" 或 portfolio_id 字符串
    portfolio_id: Mapped[uuid.UUID | None] = mapped_column(
        Uuid, ForeignKey("portfolios.id", ondelete="CASCADE"), nullable=True, index=True
    )
    input_hash: Mapped[str] = mapped_column(String(64), index=True)
    input_json: Mapped[dict] = mapped_column(JSON)  # 脱敏输入（审计 / 复现）
    report_json: Mapped[dict] = mapped_column(JSON)  # 规范化后的 4 段报告 + disclaimer
    health_score: Mapped[int | None] = mapped_column(Integer, nullable=True)
    model: Mapped[str] = mapped_column(String(64))
    prompt_version: Mapped[str] = mapped_column(String(16), default="ai-diag-v1")
    tokens_in: Mapped[int] = mapped_column(Integer, default=0)
    tokens_out: Mapped[int] = mapped_column(Integer, default=0)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow)