from __future__ import annotations

from contextlib import asynccontextmanager
from datetime import date, datetime, timezone
from decimal import Decimal

import httpx
import pytest
from httpx import ASGITransport, AsyncClient

from app.config import Settings
from app.main import create_app
from app.services.providers.base import Quote
from app.services.search_service import SearchHit

T0 = datetime(2026, 12, 18, 16, 0, tzinfo=timezone.utc)

FAKE_QUOTES: dict[str, Quote] = {
    "US:NVDA": Quote("US:NVDA", Decimal("141.22"), Decimal("137.77"), "英伟达", "USD", T0, "fake"),
    "US:QQQ": Quote("US:QQQ", Decimal("677.90"), Decimal("667.39"), "纳指100ETF-Invesco", "USD", T0, "fake"),
    "US:TLT": Quote("US:TLT", Decimal("80.34"), Decimal("80.25"), "20年期以上美国国债ETF-iShares", "USD", T0, "fake"),
    "CN:600519": Quote("CN:600519", Decimal("1516.44"), Decimal("1486.40"), "贵州茅台", "CNY", T0, "fake"),
    "CN:510300": Quote("CN:510300", Decimal("4.078"), Decimal("4.069"), "沪深300ETF华泰柏瑞", "CNY", T0, "fake"),
}

FAKE_HITS: list[SearchHit] = [
    SearchHit("CN:600519", "600519", "CN", "STOCK", "贵州茅台", "gzmt", "CNY", "tencent"),
    SearchHit("US:NVDA", "NVDA", "US", "STOCK", "英伟达", "ywd", "USD", "tencent"),
    SearchHit("US:QQQ", "QQQ", "US", "ETF", "纳指100ETF-Invesco", None, "USD", "tencent"),
    SearchHit("US:TLT", "TLT", "US", "ETF", "20年期以上美国国债ETF-iShares", None, "USD", "tencent"),
    SearchHit("CN:510300", "510300", "CN", "ETF", "沪深300ETF华泰柏瑞", "hs300etfhtbr", "CNY", "tencent"),
]


class FakeQuoteProvider:
    name = "fake"

    def __init__(self, data: dict[str, Quote] | None = None) -> None:
        self.data = data if data is not None else FAKE_QUOTES
        self.calls: list[list[str]] = []

    async def fetch_quotes(self, symbol_keys: list[str]) -> dict[str, Quote]:
        self.calls.append(list(symbol_keys))
        return {k: self.data[k] for k in symbol_keys if k in self.data}


class FakeFxProvider:
    name = "fake_fx"

    def __init__(self, rate: Decimal = Decimal("6.7038")) -> None:
        self.rate = rate

    async def fetch_usd_cny(self) -> tuple[Decimal, date]:
        return self.rate, date(2026, 12, 18)


def fake_remote_search(query: str) -> list[SearchHit]:
    q = query.strip().lower()
    out = []
    for h in FAKE_HITS:
        if q in h.symbol_key.lower() or q in h.name.lower() or (h.pinyin and q in h.pinyin):
            out.append(h)
    return out


@asynccontextmanager
async def opened_client(app):
    async with app.router.lifespan_context(app):
        transport = ASGITransport(app=app)
        async with AsyncClient(transport=transport, base_url="http://testserver") as client:
            yield client


@pytest.fixture
def settings(tmp_path) -> Settings:
    return Settings(
        database_url=f"sqlite+aiosqlite:///{tmp_path}/test.db",
        api_token="test-token",
        enable_scheduler=False,
    )


@pytest.fixture
def fake_provider() -> FakeQuoteProvider:
    return FakeQuoteProvider()


@pytest.fixture
async def client(settings, fake_provider):
    app = create_app(
        settings,
        quote_providers=[fake_provider],
        fx_provider=FakeFxProvider(),
        remote_search=fake_remote_search,
    )
    async with opened_client(app) as c:
        yield c