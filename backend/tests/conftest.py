from __future__ import annotations

from contextlib import asynccontextmanager
from datetime import date, datetime, timedelta, timezone
from decimal import Decimal

import httpx
import pytest
from httpx import ASGITransport, AsyncClient

from app.config import Settings
from app.main import create_app
from app.services.providers.base import Quote
from app.services.search_service import SearchHit
from app.timeutil import TZ_SH, today_sh_date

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

    async def fetch_usd_cny_history(self, start: date, end: date) -> dict[date, Decimal]:
        out: dict[date, Decimal] = {}
        cur = start
        while cur <= end:
            out[cur] = self.rate
            cur = cur + timedelta(days=1)
        return out


class FakeHistoryProvider:
    """假的东财历史序列源：按「今天」为终点生成近 10 个自然日的平滑上涨日线 + 当日分时。"""

    name = "fake_history"

    def __init__(self, base_prices: dict[str, Decimal] | None = None) -> None:
        self.base_prices = base_prices or {
            "CN:600519": Decimal("1450"),
            "US:NVDA": Decimal("125"),
            "US:QQQ": Decimal("600"),
            "US:TLT": Decimal("80"),
            "CN:510300": Decimal("4"),
        }
        self.calls: list[str] = []

    def _today(self) -> date:
        return today_sh_date()

    async def fetch_daily_bars(self, symbol_key: str, limit: int = 320):
        from app.services.providers.eastmoney import DailyBar

        self.calls.append(f"bars:{symbol_key}")
        base = self.base_prices.get(symbol_key)
        if base is None:
            return None
        today = self._today()
        bars: list[DailyBar] = []
        for i in range(9, -1, -1):
            d = today - timedelta(days=i)
            px = (base * (Decimal("100") + Decimal(10 - i)) / Decimal("100")).quantize(Decimal("0.0001"))
            bars.append(DailyBar(date=d, close=px))
        return bars

    async def fetch_intraday(self, symbol_key: str):
        from app.services.providers.eastmoney import IntradaySeries

        self.calls.append(f"intraday:{symbol_key}")
        base = self.base_prices.get(symbol_key)
        if base is None:
            return None
        today = self._today()
        start = datetime(today.year, today.month, today.day, 9, 30, tzinfo=TZ_SH)
        pts = [(start + timedelta(minutes=i), base + Decimal(i) / Decimal("100")) for i in range(0, 61, 5)]
        return IntradaySeries(prev_close=base, points=pts)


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
    # 测试隔离：不读取本机 .env 里的真实 FINNHUB_API_KEY，默认关闭外部资讯（需要时由用例自行注入假 provider）
    return Settings(
        database_url=f"sqlite+aiosqlite:///{tmp_path}/test.db",
        api_token="test-token",
        enable_scheduler=False,
        finnhub_api_key="",
        content_extra_news_enabled=False,
        llm_api_key="",
    )


@pytest.fixture
def fake_provider() -> FakeQuoteProvider:
    return FakeQuoteProvider()


@pytest.fixture
def fake_history() -> FakeHistoryProvider:
    return FakeHistoryProvider()


@pytest.fixture
def fake_fx() -> FakeFxProvider:
    return FakeFxProvider()





@pytest.fixture
async def client(settings, fake_provider, fake_history):
    app = create_app(
        settings,
        quote_providers=[fake_provider],
        fx_provider=FakeFxProvider(),
        remote_search=fake_remote_search,
        history_provider=fake_history,
    )
    async with opened_client(app) as c:
        yield c