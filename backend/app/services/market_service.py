"""行情服务层：缓存优先的批量报价、Redis/内存缓存、数据源降级链、资产元数据落库、汇率同步。"""
from __future__ import annotations

import logging
from datetime import date, datetime, timezone
from decimal import Decimal

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from ..cache import Cache
from ..config import Settings
from ..models import Asset, FxRate, Holding, utcnow
from ..timeutil import today_sh_date
from .providers import FinnhubProvider, FrankfurterFxProvider, Quote, QuoteProvider
from .sector import classify_sector, guess_asset_type

logger = logging.getLogger(__name__)

QUOTE_CACHE_PREFIX = "quote:"


def market_of(asset: Asset) -> str:
    return asset.market or asset.symbol_key.split(":", 1)[0]
FX_CACHE_KEY = "fx:usd_cny"


class QuoteRefreshReport:
    def __init__(self) -> None:
        self.updated: dict[str, str] = {}  # symbol_key -> source
        self.failed: list[str] = []

    def to_dict(self) -> dict:
        return {"updated": len(self.updated), "sources": self.updated, "failed": self.failed}


class MarketService:
    def __init__(
        self,
        settings: Settings,
        cache: Cache,
        providers: list[QuoteProvider],
        fx_provider: FrankfurterFxProvider,
    ) -> None:
        self.settings = settings
        self.cache = cache
        self.providers = providers  # 按优先级排列，前一个源缺失的标的交给后面的源
        self.fx_provider = fx_provider

    # ------------------------------------------------------------------ 行情
    async def get_cached_quotes(self, symbol_keys: list[str]) -> dict[str, Quote]:
        result: dict[str, Quote] = {}
        for key in symbol_keys:
            raw = await self.cache.get_json(QUOTE_CACHE_PREFIX + key)
            if raw:
                try:
                    result[key] = Quote.from_dict(raw)
                except (KeyError, ValueError):
                    continue
        return result

    async def _fetch_and_store(self, session: AsyncSession, symbol_keys: list[str]) -> tuple[dict[str, Quote], list[str]]:
        """依次尝试各行情源，取第一个能返回该标的的源。"""
        pending = list(dict.fromkeys(symbol_keys))
        fetched: dict[str, Quote] = {}
        for provider in self.providers:
            if not pending:
                break
            if isinstance(provider, FinnhubProvider) and not provider.enabled:
                continue
            try:
                quotes = await provider.fetch_quotes(pending)
            except Exception:  # 单个数据源异常不影响其它源
                logger.exception("quote provider %s failed", provider.name)
                continue
            for key, quote in quotes.items():
                if key in pending:
                    fetched[key] = quote
            pending = [k for k in pending if k not in fetched]

        if fetched:
            await self._persist_quotes(session, fetched)
            for key, quote in fetched.items():
                await self.cache.set_json(
                    QUOTE_CACHE_PREFIX + key, quote.to_dict(), self.settings.quote_cache_ttl_seconds
                )
        return fetched, pending

    async def _persist_quotes(self, session: AsyncSession, quotes: dict[str, Quote]) -> None:
        if not quotes:
            return
        rows = (await session.execute(select(Asset).where(Asset.symbol_key.in_(list(quotes))))).scalars().all()
        existing = {a.symbol_key: a for a in rows}
        now = utcnow()
        for key, quote in quotes.items():
            asset = existing.get(key)
            if asset is None:
                market, _, symbol = key.partition(":")
                name = quote.name or symbol
                asset_type = guess_asset_type(key, name)
                asset = Asset(
                    symbol_key=key,
                    market=market,
                    asset_type=asset_type,
                    name=name,
                    currency=quote.currency or ("CNY" if market == "CN" else "USD"),
                    sector=classify_sector(key, name, asset_type),
                    sector_source="auto",
                )
                session.add(asset)
            else:
                # 腾讯搜索接口返回的美股名称是全小写（如「纳指100etfinvesco」），行情接口名称更规范
                # （如「纳指100ETF-Invesco」），美股在行情名称更长时用它覆盖；A 股行情名称是截断短名，不覆盖搜索得到的全名
                if quote.name and (not asset.name or (market_of(asset) == "US" and len(quote.name) > len(asset.name))):
                    asset.name = quote.name
            asset.last_price = quote.price
            asset.prev_close = quote.prev_close
            # 统一归一化为 UTC 存储（SQLite 读回为 naive UTC，Postgres 为 timestamptz）
            asset.price_ts = quote.quote_ts.astimezone(timezone.utc) if quote.quote_ts else now
            asset.price_source = quote.source
            asset.updated_at = now
        await session.flush()

    async def refresh_quotes(self, session: AsyncSession, symbol_keys: list[str], force: bool = False) -> QuoteRefreshReport:
        """刷新一批标的的行情。force=False 时命中未过期缓存直接跳过。"""
        report = QuoteRefreshReport()
        keys = list(dict.fromkeys(symbol_keys))
        if not keys:
            return report
        if not force:
            cached = await self.get_cached_quotes(keys)
            keys = [k for k in keys if k not in cached]
            if not keys:
                return report
        _, failed = await self._fetch_and_store(session, keys)
        report.failed = failed
        rows = (await session.execute(select(Asset).where(Asset.symbol_key.in_(symbol_keys)))).scalars().all()
        for a in rows:
            if a.price_source:
                report.updated[a.symbol_key] = a.price_source
        await session.commit()
        return report

    async def refresh_held_symbols(
        self, session: AsyncSession, market: str | None = None, force: bool = True
    ) -> QuoteRefreshReport:
        stmt = (
            select(Asset.symbol_key, Asset.market)
            .join(Holding, Holding.symbol_key == Asset.symbol_key)
            .distinct()
        )
        if market:
            stmt = stmt.where(Asset.market == market)
        rows = (await session.execute(stmt)).all()
        return await self.refresh_quotes(session, [r[0] for r in rows], force=force)

    async def remember_assets(self, session: AsyncSession, hits: list) -> None:
        """把搜索结果中的完整中文名、拼音首字母、类型写入 assets 目录（行情接口只返回截断的短名，且无拼音）。"""
        changed = False
        for hit in hits:
            asset = await session.get(Asset, hit.symbol_key)
            if asset is None:
                market = hit.symbol_key.split(":", 1)[0]
                asset = Asset(
                    symbol_key=hit.symbol_key,
                    market=market,
                    asset_type=hit.asset_type,
                    name=hit.name,
                    name_en=hit.name if market == "US" and hit.name and hit.name.isascii() else None,
                    pinyin=hit.pinyin,
                    currency=hit.currency,
                    sector=classify_sector(hit.symbol_key, hit.name, hit.asset_type),
                    sector_source="auto",
                )
                session.add(asset)
                changed = True
            else:
                if hit.name and asset.name != hit.name:
                    asset.name = hit.name
                    changed = True
                if hit.pinyin and asset.pinyin != hit.pinyin:
                    asset.pinyin = hit.pinyin
                    changed = True
                if hit.asset_type and asset.asset_type != hit.asset_type:
                    asset.asset_type = hit.asset_type
                    changed = True
                if asset.sector_source != "manual":
                    new_sector = classify_sector(hit.symbol_key, hit.name, hit.asset_type)
                    if new_sector != asset.sector:
                        asset.sector = new_sector
                        changed = True
        if changed:
            await session.commit()

    # ------------------------------------------------------------------ 汇率
    async def get_fx_usd_cny(self, session: AsyncSession, force: bool = False) -> tuple[Decimal, date, str]:
        """返回 (USD→CNY 汇率, 汇率日期, 来源)。优先级：今日缓存 → 数据库最新 → 实时拉取 → 任意历史兜底。"""
        today = today_sh_date()
        if not force:
            raw = await self.cache.get_json(FX_CACHE_KEY)
            if raw and raw.get("date") == today.isoformat():
                return Decimal(raw["usd_cny"]), date.fromisoformat(raw["date"]), "cache"

        db_row = (
            await session.execute(select(FxRate).order_by(FxRate.rate_date.desc()).limit(1))
        ).scalar_one_or_none()
        if db_row is not None and not force and db_row.rate_date >= today:
            await self.cache.set_json(
                FX_CACHE_KEY,
                {"usd_cny": str(db_row.usd_cny), "date": db_row.rate_date.isoformat()},
                6 * 3600,
            )
            return db_row.usd_cny, db_row.rate_date, "db"

        fetched = await self.fx_provider.fetch_usd_cny()
        if fetched is not None:
            rate, rate_date = fetched
            existing = await session.get(FxRate, rate_date)
            if existing is None:
                session.add(FxRate(rate_date=rate_date, usd_cny=rate, fetched_at=utcnow()))
            else:
                existing.usd_cny = rate
                existing.fetched_at = utcnow()
            await session.commit()
            await self.cache.set_json(FX_CACHE_KEY, {"usd_cny": str(rate), "date": rate_date.isoformat()}, 6 * 3600)
            return rate, rate_date, "frankfurter"

        if db_row is not None:
            # 外部接口失败时使用最近一次已知汇率兜底
            return db_row.usd_cny, db_row.rate_date, "db-fallback"
        raise RuntimeError("无法获取 USD/CNY 汇率：外部接口不可用且数据库无历史汇率")