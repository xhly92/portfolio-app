"""insights / feed 接口测试：全部用假资讯 provider，不触网。"""
from __future__ import annotations

from datetime import date, datetime, timedelta, timezone
from decimal import Decimal

from app.cache import InMemoryCache
from app.main import create_app
from app.services.content import (
    REASON_NOT_CONFIGURED,
    REASON_NOT_ENTITLED,
    ContentError,
    ContentService,
    DividendData,
    DividendItem,
    NewsItem,
    RatingAction,
    RatingData,
    RatingPeriod,
)
from conftest import FakeFxProvider, FakeQuoteProvider, fake_remote_search, opened_client

AUTH = {"Authorization": "Bearer test-token"}


class FakeContentProvider:
    name = "fake"

    def __init__(self, *, news=None, rating=None, dividends=None, earnings=None, errors=None):
        self.news = news or []
        self.rating = rating
        self.dividends = dividends
        self.earnings = earnings
        self.errors = errors or {}
        self.calls = {"news": 0, "rating": 0, "dividends": 0, "earnings": 0}

    async def fetch_news(self, symbol):
        self.calls["news"] += 1
        if "news" in self.errors:
            raise self.errors["news"]
        return list(self.news)

    async def fetch_rating(self, symbol):
        self.calls["rating"] += 1
        if "rating" in self.errors:
            raise self.errors["rating"]
        return self.rating or RatingData()

    async def fetch_dividends(self, symbol):
        self.calls["dividends"] += 1
        if "dividends" in self.errors:
            raise self.errors["dividends"]
        return self.dividends or DividendData()

    async def fetch_earnings_date(self, symbol):
        self.calls["earnings"] += 1
        if "earnings" in self.errors:
            raise self.errors["earnings"]
        return self.earnings


def _build_app(settings, quote_provider, *, us=None, us_div=None, cn=None):
    content = ContentService(
        settings, InMemoryCache(), us_provider=us, us_dividend_provider=us_div, cn_provider=cn
    )
    return create_app(
        settings,
        quote_providers=[quote_provider],
        fx_provider=FakeFxProvider(),
        remote_search=fake_remote_search,
        content_service=content,
    )


async def _seed_portfolio(client, holdings=(("US:NVDA", "100", "100"),)):
    r = await client.post("/api/v1/portfolios", json={"name": "测试组合", "base_currency": "CNY"}, headers=AUTH)
    pid = r.json()["id"]
    for sym, qty, cost in holdings:
        r = await client.post(
            f"/api/v1/portfolios/{pid}/holdings", json={"symbol_key": sym, "quantity": qty, "avg_cost": cost}, headers=AUTH
        )
        assert r.status_code == 200
    return pid


def _us_fakes():
    now = datetime.now(timezone.utc)
    news = [
        NewsItem(
            id="finnhub:1",
            title="Older headline",
            summary="old",
            source="Reuters",
            url="https://example.com/1",
            published_at=now - timedelta(hours=30),
        ),
        NewsItem(
            id="finnhub:2",
            title="Newer headline",
            summary="new",
            source="Bloomberg",
            url="https://example.com/2",
            published_at=now - timedelta(hours=2),
        ),
    ]
    rating = RatingData(
        periods=[
            RatingPeriod(period="2026-12", strong_buy=12, buy=21, hold=13, sell=3, strong_sell=2),
            RatingPeriod(period="2026-11", strong_buy=11, buy=19, hold=15, sell=3, strong_sell=1),
        ],
        actions=[
            RatingAction(
                date=date(2026, 12, 18),
                firm="Goldman Sachs",
                from_grade="Hold",
                to_grade="Buy",
                action="up",
            )
        ],
    )
    ex1 = date.today() - timedelta(days=20)
    ex2 = date.today() - timedelta(days=110)
    dividends = DividendData(
        currency="USD",
        frequency="quarterly",
        ttm_amount=Decimal("0.50"),
        items=[
            DividendItem(ex_date=ex1, amount=Decimal("0.25")),
            DividendItem(ex_date=ex2, amount=Decimal("0.25")),
        ],
    )
    return news, rating, dividends


async def test_insights_us_full_and_cache(settings):
    news, rating, dividends = _us_fakes()
    us = FakeContentProvider(news=news, rating=rating, earnings=date.today() + timedelta(days=3))
    us_div = FakeContentProvider(dividends=dividends)
    app = _build_app(settings, FakeQuoteProvider(), us=us, us_div=us_div, cn=FakeContentProvider())

    async with opened_client(app) as client:
        await _seed_portfolio(client)
        r = await client.get("/api/v1/assets/US:NVDA/insights", headers=AUTH)
        assert r.status_code == 200
        body = r.json()
        assert body["symbol_key"] == "US:NVDA" and body["market"] == "US"

        # 新闻按时间倒序 + 带 symbol_key
        assert body["news"]["available"] is True and body["news"]["source"] == "fake"
        assert [i["title"] for i in body["news"]["items"]] == ["Newer headline", "Older headline"]
        assert body["news"]["items"][0]["symbol_key"] == "US:NVDA"

        # 评级趋势 + 变动
        assert body["rating"]["available"] is True
        assert body["rating"]["periods"][0]["period"] == "2026-12"
        assert body["rating"]["periods"][0]["strong_buy"] == 12
        assert body["rating"]["actions"][0]["firm"] == "Goldman Sachs"

        # 分红 + 股息率 = 0.50 / 141.22 * 100 ≈ 0.35
        assert body["dividends"]["available"] is True
        assert body["dividends"]["currency"] == "USD"
        assert body["dividends"]["frequency"] == "quarterly"
        assert body["dividends"]["ttm_amount"] == "0.50"
        assert body["dividends"]["yield_pct"] == "0.35"
        assert len(body["dividends"]["items"]) == 2

        # 风险提醒：EARNINGS_SOON（本地规则）+ 体检里点名该标的的预警
        codes = [(w["code"], w["source"]) for w in body["warnings"]]
        assert ("EARNINGS_SOON", "alert") in codes
        assert any(w["code"] == "SINGLE_STOCK_CONCENTRATION" and w["source"] == "health" for w in body["warnings"])

        # 第二次请求命中缓存，不再调 provider
        r2 = await client.get("/api/v1/assets/US:NVDA/insights", headers=AUTH)
        assert r2.status_code == 200
        assert us.calls["news"] == 1 and us.calls["rating"] == 1 and us_div.calls["dividends"] == 1


async def test_insights_degrades_per_block(settings):
    us = FakeContentProvider(
        errors={
            "news": ContentError(REASON_NOT_CONFIGURED),
            "rating": ContentError(REASON_NOT_CONFIGURED),
        }
    )
    us_div = FakeContentProvider(errors={"dividends": ContentError(REASON_NOT_ENTITLED)})
    app = _build_app(settings, FakeQuoteProvider(), us=us, us_div=us_div, cn=FakeContentProvider())

    async with opened_client(app) as client:
        r = await client.get("/api/v1/assets/US:NVDA/insights", headers=AUTH)
        assert r.status_code == 200
        body = r.json()
        assert body["news"] == {"available": False, "reason": "not_configured"} or (
            body["news"]["available"] is False and body["news"]["reason"] == "not_configured"
        )
        assert body["rating"]["available"] is False and body["rating"]["reason"] == "not_configured"
        assert body["dividends"]["available"] is False and body["dividends"]["reason"] == "not_entitled"
        assert body["warnings"] == []


async def test_insights_cn_uses_cn_provider(settings):
    now = datetime.now(timezone.utc)
    cn = FakeContentProvider(
        news=[
            NewsItem(
                id="eastmoney:AN1",
                title="贵州茅台:2026年中期权益分派实施公告",
                summary="分配方案实施",
                source="东方财富公告",
                url="https://data.eastmoney.com/notices/detail/600519/AN1.html",
                published_at=now - timedelta(days=1),
            )
        ],
        rating=RatingData(
            periods=[RatingPeriod(period="2026-11", strong_buy=5, buy=8, hold=2, sell=0, strong_sell=0)],
        ),
        dividends=DividendData(
            currency="CNY",
            frequency="annual",
            ttm_amount=Decimal("51.5"),
            items=[DividendItem(ex_date=date(2026, 12, 18), amount=Decimal("25.6"))],
        ),
    )
    app = _build_app(settings, FakeQuoteProvider(), us=FakeContentProvider(), us_div=FakeContentProvider(), cn=cn)

    async with opened_client(app) as client:
        r = await client.get("/api/v1/assets/CN:600519/insights", headers=AUTH)
        assert r.status_code == 200
        body = r.json()
        assert body["news"]["available"] is True
        assert body["news"]["items"][0]["source"] == "东方财富公告"
        assert body["rating"]["periods"][0]["strong_buy"] == 5
        # 股息率 = 51.5 / 1516.44 * 100 ≈ 3.40
        assert body["dividends"]["yield_pct"] == "3.40"
        assert body["dividends"]["currency"] == "CNY"


async def test_feed_merges_warnings_news_and_ratings(settings):
    news, rating, dividends = _us_fakes()
    us = FakeContentProvider(news=news, rating=rating, earnings=None)
    us_div = FakeContentProvider(dividends=dividends)
    app = _build_app(settings, FakeQuoteProvider(), us=us, us_div=us_div, cn=FakeContentProvider())

    async with opened_client(app) as client:
        pid = await _seed_portfolio(client)

        r = await client.get("/api/v1/portfolios/overview/feed", params={"limit": 50}, headers=AUTH)
        assert r.status_code == 200
        body = r.json()
        assert body["scope"] == "overview"
        kinds = [i["kind"] for i in body["items"]]
        assert "warning" in kinds and "news" in kinds and "rating" in kinds and "dividend" in kinds
        # warning 置顶
        first_non_warning = next(idx for idx, k in enumerate(kinds) if k != "warning")
        assert all(k == "warning" for k in kinds[:first_non_warning])
        assert all(k != "warning" for k in kinds[first_non_warning:])
        # 评级变动 item 文案
        rating_item = next(i for i in body["items"] if i["kind"] == "rating")
        assert "Goldman Sachs" in rating_item["title"] and "Hold → Buy" in rating_item["title"]
        assert rating_item["symbol_key"] == "US:NVDA"
        # 新闻带 url；同一篇新闻跨标的不重复 id（LazyColumn key 必须唯一）
        news_item = next(i for i in body["items"] if i["kind"] == "news")
        assert news_item["url"].startswith("https://example.com/")
        ids = [i["id"] for i in body["items"]]
        assert len(ids) == len(set(ids))
        assert all(i["id"].startswith("news:US:NVDA:") for i in body["items"] if i["kind"] == "news")
        # 分红条目：最近两期除息，带除息日与每股派息
        div_items = [i for i in body["items"] if i["kind"] == "dividend"]
        assert len(div_items) == 2
        assert all("除息" in i["title"] and i["published_at"] for i in div_items)

        # 单组合同样可用
        r2 = await client.get(f"/api/v1/portfolios/{pid}/feed", params={"limit": 50}, headers=AUTH)
        assert r2.status_code == 200
        assert r2.json()["scope"] == f"portfolio:{pid}"

        # 分页：limit=2 → has_more
        r3 = await client.get(f"/api/v1/portfolios/{pid}/feed", params={"limit": 2}, headers=AUTH)
        assert r3.status_code == 200
        assert len(r3.json()["items"]) == 2 and r3.json()["has_more"] is True

        # 缓存生效：新闻只拉了一次
        assert us.calls["news"] == 1


async def test_feed_when_no_content_configured(client):
    """默认 client（无 Finnhub key、真实 provider 未配置）→ 动态流仍返回 200，只剩本地 warnings。"""
    pid = await _seed_portfolio(client)
    r = await client.get(f"/api/v1/portfolios/{pid}/feed", headers=AUTH)
    assert r.status_code == 200
    body = r.json()
    assert body["scope"] == f"portfolio:{pid}"
    kinds = {i["kind"] for i in body["items"]}
    # 无 key 时新闻/评级为空；美股分红走免 key 的 Yahoo 兜底；社区讨论源（Reddit/HN/股吧）免 key 也可用
    assert "warning" in kinds and kinds <= {"warning", "dividend", "community"}

    r = await client.get("/api/v1/assets/US:NVDA/insights", headers=AUTH)
    assert r.status_code == 200
    b = r.json()
    assert b["news"]["available"] is False and b["news"]["reason"] == "not_configured"


async def test_feed_requires_auth(client):
    r = await client.get("/api/v1/portfolios/overview/feed")
    assert r.status_code == 401
    r = await client.get("/api/v1/assets/US:NVDA/insights")
    assert r.status_code == 401

async def test_feed_rating_trend_fallback_when_no_actions(settings):
    """免费档拿不到评级变动明细时，用最近一期评级分布补一条 rating 流条目。"""
    us = FakeContentProvider(
        rating=RatingData(
            periods=[RatingPeriod(period="2026-12", strong_buy=3, buy=7, hold=5, sell=1, strong_sell=0)],
            actions=[],
        ),
        earnings=None,
    )
    app = _build_app(settings, FakeQuoteProvider(), us=us, us_div=FakeContentProvider(), cn=FakeContentProvider())
    async with opened_client(app) as client:
        pid = await _seed_portfolio(client)
        r = await client.get(f"/api/v1/portfolios/{pid}/feed", params={"limit": 50}, headers=AUTH)
        assert r.status_code == 200
        rating_items = [i for i in r.json()["items"] if i["kind"] == "rating"]
        assert len(rating_items) == 1
        assert "买入 10" in rating_items[0]["title"] and "持有 5" in rating_items[0]["title"]
        assert "卖出 1" in rating_items[0]["title"]
        assert rating_items[0]["published_at"].startswith("2026-12-01")
