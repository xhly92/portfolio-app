"""无状态网关接口：行情快照 / 历史 K 线 / 动态流 / AI 诊断转发。

这四个接口的共同约束：**只接收 symbol_key 或脱敏比例结构，不读任何个人表、不写个人表**。
"""
from __future__ import annotations

from datetime import datetime, timedelta, timezone
from decimal import Decimal

from app.cache import InMemoryCache
from app.config import Settings
from app.main import create_app
from app.services.content import ContentService, NewsItem
from conftest import (
    FakeFxProvider,
    FakeHistoryProvider,
    FakeQuoteProvider,
    fake_remote_search,
    opened_client,
)
from test_ai_diagnosis import VALID_REPORT, FakeLLM

AUTH = {"Authorization": "Bearer test-token"}


def _settings(tmp_path, **overrides) -> Settings:
    kwargs = dict(
        database_url=f"sqlite+aiosqlite:///{tmp_path}/stateless.db",
        api_token="test-token",
        enable_scheduler=False,
        finnhub_api_key="",
        content_extra_news_enabled=False,
        llm_api_key="test-key",
    )
    kwargs.update(overrides)
    return Settings(**kwargs)


def _app(settings: Settings, *, news=None, llm: FakeLLM | None = None):
    content = ContentService(
        settings,
        InMemoryCache(),
        us_provider=_FakeNewsProvider(news or []),
        cn_provider=_FakeNewsProvider(news or []),
    )
    return create_app(
        settings,
        quote_providers=[FakeQuoteProvider()],
        fx_provider=FakeFxProvider(),
        remote_search=fake_remote_search,
        history_provider=FakeHistoryProvider(),
        content_service=content,
        llm_client=llm,
    )


class _FakeNewsProvider:
    name = "fake_news"

    def __init__(self, news):
        self.news = news

    async def fetch_news(self, symbol):
        return list(self.news)

    async def fetch_rating(self, symbol):
        return None

    async def fetch_dividends(self, symbol):
        return None


# --------------------------------------------------------------------------- 行情 / 历史


async def test_batch_quotes_returns_prices_without_personal_data(tmp_path):
    app = _app(_settings(tmp_path))
    async with opened_client(app) as client:
        r = await client.post(
            "/api/v1/market/quotes",
            json={"symbol_keys": ["us:nvda", "CN:600519", "US:UNKNOWN"]},
            headers=AUTH,
        )
        assert r.status_code == 200, r.text
        body = r.json()
        # 大小写被规范化，且去重
        keys = [q["symbol_key"] for q in body["quotes"]]
        assert keys == ["US:NVDA", "CN:600519"]
        nvda = body["quotes"][0]
        assert Decimal(nvda["price"]) == Decimal("141.22")
        assert Decimal(nvda["change"]) == Decimal("3.45")
        assert nvda["currency"] == "USD"
        assert nvda["name"] == "英伟达"
        assert body["failed"] == ["US:UNKNOWN"]


async def test_batch_quotes_rejects_bad_symbol(tmp_path):
    app = _app(_settings(tmp_path))
    async with opened_client(app) as client:
        r = await client.post("/api/v1/market/quotes", json={"symbol_keys": ["NVDA"]}, headers=AUTH)
        assert r.status_code == 422


async def test_batch_history_returns_bars_and_fx(tmp_path):
    app = _app(_settings(tmp_path))
    async with opened_client(app) as client:
        r = await client.post(
            "/api/v1/market/history",
            json={"symbol_keys": ["US:NVDA", "CN:600519"], "range": "1M"},
            headers=AUTH,
        )
        assert r.status_code == 200, r.text
        body = r.json()
        assert body["range"] == "1M"
        assert Decimal(body["latest_fx"]) == Decimal("6.7038")
        assert len(body["series"]) == 2
        first = body["series"][0]
        assert first["symbol_key"] == "US:NVDA"
        assert first["currency"] == "USD"
        assert first["bars"], "应返回区间内的日 K"
        assert len(body["fx_history"]) > 0


# --------------------------------------------------------------------------- 动态流


async def test_content_feed_aggregates_by_symbol_keys(tmp_path):
    now = datetime.now(timezone.utc)
    news = [
        NewsItem(
            id="n1",
            title="英伟达发布新一代芯片",
            summary="summary",
            source="Reuters",
            url="https://example.com/1",
            published_at=now - timedelta(hours=2),
        )
    ]
    app = _app(_settings(tmp_path), news=news)
    async with opened_client(app) as client:
        r = await client.post(
            "/api/v1/content/feed",
            json={"symbol_keys": ["US:NVDA"], "limit": 10},
            headers=AUTH,
        )
        assert r.status_code == 200, r.text
        body = r.json()
        assert body["scope"] == "symbols"
        assert body["items"], "应聚合出新闻条目"
        item = body["items"][0]
        assert item["kind"] == "news"
        assert item["symbol_key"] == "US:NVDA"


# --------------------------------------------------------------------------- AI 诊断


def _desensitized_payload() -> dict:
    return {
        "health": {"score": 72, "grade": "亚健康", "warnings": []},
        "allocation": {"by_asset_type": [], "by_market": [], "by_sector": []},
        "holdings_count": 1,
        "holdings": [
            {
                "symbol": "US:NVDA",
                "name": "英伟达",
                "asset_type": "STOCK",
                "market": "US",
                "sector": "科技",
                "weight": "100.00",
                "pnl_pct": "12.00",
                "avg_cost": "100.00",
            }
        ],
    }


async def test_ai_analyze_is_stateless(tmp_path):
    llm = FakeLLM()
    app = _app(_settings(tmp_path), llm=llm)
    async with opened_client(app) as client:
        r = await client.post(
            "/api/v1/ai-diagnosis/analyze",
            json={"payload": _desensitized_payload(), "scope": "overview"},
            headers=AUTH,
        )
        assert r.status_code == 200, r.text
        body = r.json()
        assert body["report"]["headline"] == VALID_REPORT["headline"]
        assert body["model"] == "fake-llm"
        assert body["prompt_version"]
        assert len(llm.calls) == 1
        # 关键：脱敏 payload 原样送模型，没有金额 / 股数
        sent = llm.calls[0]["user"]
        assert "US:NVDA" in sent
        assert "10000" not in sent

        # 不落库：再查状态时没有缓存报告
        r = await client.get("/api/v1/ai-diagnosis", headers=AUTH)
        assert r.status_code == 200, r.text
        assert r.json()["report"] is None


async def test_ai_analyze_without_holdings_is_rejected(tmp_path):
    app = _app(_settings(tmp_path), llm=FakeLLM())
    async with opened_client(app) as client:
        r = await client.post(
            "/api/v1/ai-diagnosis/analyze",
            json={"payload": {"health": {}, "holdings": []}},
            headers=AUTH,
        )
        assert r.status_code == 422

async def test_personal_api_can_be_turned_off(tmp_path):
    """阶段 6：ENABLE_PERSONAL_API=0 时，旧的有状态个人数据接口全部下线，网关接口照常。"""
    settings = _settings(tmp_path, enable_personal_api=False)
    news = [
        NewsItem(
            id="n1",
            title="英伟达发布新一代芯片",
            summary="summary",
            source="Reuters",
            url="https://example.com/1",
            published_at=datetime.now(timezone.utc) - timedelta(hours=2),
        )
    ]
    app = _app(settings, news=news)
    async with opened_client(app) as client:
        for path in (
            "/api/v1/portfolios",
            "/api/v1/family-assets/summary",
            "/api/v1/backup/export",
        ):
            r = await client.get(path, headers=AUTH)
            assert r.status_code == 404, f"{path} 仍然可用：{r.status_code}"

        # 无状态网关仍然可用：健康检查 + 动态流
        assert (await client.get("/healthz")).status_code == 200
        r = await client.post(
            "/api/v1/content/feed",
            json={"symbol_keys": ["US:NVDA"], "limit": 10, "offset": 0},
            headers=AUTH,
        )
        assert r.status_code == 200, r.text
        assert r.json()["items"], r.text

        # 依赖个人表的「同 router 旧接口」也要一起下线（否则删表后只会 500）
        for path in ("/api/v1/ai-diagnosis", "/api/v1/market/refresh"):
            r = await client.get(path, headers=AUTH) if path.endswith("diagnosis") else await client.post(path, headers=AUTH)
            assert r.status_code in (404, 405), f"{path} 仍然挂着：{r.status_code}"

        # 个人表一张都不建
        import sqlite3

        conn = sqlite3.connect(f"{tmp_path}/stateless.db")
        try:
            names = {r[0] for r in conn.execute("SELECT name FROM sqlite_master WHERE type='table'")}
        finally:
            conn.close()
        assert "portfolios" not in names
        assert "holdings" not in names
        assert "ai_reports" not in names

