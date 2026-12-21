"""数据库表模型（V1.0：不含单只债券、不含 AI 报告表）。"""
from __future__ import annotations

import uuid
from datetime import date, datetime, timezone
from decimal import Decimal

from sqlalchemy import (
    BigInteger,
    Date,
    DateTime,
    ForeignKey,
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