"""翻译层单测：不触网（httpx.MockTransport 假翻译源），验证批量、缓存、词表、降级与接口中文化。"""
from __future__ import annotations

from datetime import date, datetime, timedelta, timezone
from decimal import Decimal

import httpx
import pytest

from app.cache import InMemoryCache
from app.main import create_app
from app.services.content import (
    ContentService,
    DividendData,
    NewsItem,
    RatingAction,
    RatingData,
    RatingPeriod,
    Translator,
    glossary_lookup,
    needs_translation,
)
from conftest import FakeFxProvider, FakeQuoteProvider, fake_remote_search, opened_client
from test_insights import FakeContentProvider

AUTH = {"Authorization": "Bearer test-token"}


def _translator(handler, cache: InMemoryCache | None = None) -> Translator:
    http = httpx.AsyncClient(transport=httpx.MockTransport(handler))
    return Translator(http, cache if cache is not None else InMemoryCache())


def test_glossary_and_needs_translation():
    assert glossary_lookup("Overweight") == "增持"
    assert glossary_lookup("equal-weight") == "中性"
    assert glossary_lookup("Goldman Sachs") == "高盛"
    assert glossary_lookup("Reuters") == "路透社"
    assert glossary_lookup("Unknown Firm") is None
    assert needs_translation("Nvidia beats estimates") is True
    assert needs_translation("贵州茅台公告") is False
    assert needs_translation("12345") is False
    assert needs_translation("") is False


async def test_translate_texts_batch_dedupe_and_cache():
    calls: list[list[str]] = []

    def handler(request: httpx.Request) -> httpx.Response:
        qs = request.url.params.get_list("q")
        calls.append(qs)
        return httpx.Response(200, json=[f"译文:{q}" for q in qs])

    tr = _translator(handler)
    res = await tr.translate_texts(["Apple rises", None, "贵州茅台公告", "Apple rises", "Buy"])
    assert res == ["译文:Apple rises", None, "贵州茅台公告", "译文:Apple rises", "买入"]
    # 去重后只提交 1 条，且固定词表/中文不提交
    assert calls == [["Apple rises"]]

    # 第二次命中译文缓存，不再请求
    res2 = await tr.translate_texts(["Apple rises"])
    assert res2 == ["译文:Apple rises"]
    assert len(calls) == 1


async def test_translate_falls_back_to_mymemory_then_original():
    seen: list[str] = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen.append(str(request.url))
        if "clients5" in str(request.url):
            return httpx.Response(500)
        q = request.url.params["q"]
        if q == "bad text":
            return httpx.Response(200, json={"responseData": {"translatedText": "MYMEMORY WARNING: quota"}})
        return httpx.Response(200, json={"responseData": {"translatedText": "你好世界"}})

    tr = _translator(handler)
    assert await tr.translate_text("Hello world") == "你好世界"
    # 兜底也失败：回退原文，不抛异常
    assert await tr.translate_text("bad text") == "bad text"
    assert any("mymemory" in u for u in seen)


async def test_translate_chunks_large_batch():
    calls: list[int] = []

    def handler(request: httpx.Request) -> httpx.Response:
        qs = request.url.params.get_list("q")
        calls.append(len(qs))
        return httpx.Response(200, json=[f"译:{q}" for q in qs])

    tr = _translator(handler)
    texts = [f"headline number {i} about stocks" for i in range(20)]
    res = await tr.translate_texts(texts)
    assert res == [f"译:{t}" for t in texts]
    assert len(calls) == 2 and sum(calls) == 20  # max_batch=16 → 16 + 4


async def _seed_portfolio(client) -> str:
    r = await client.post("/api/v1/portfolios", json={"name": "测试组合", "base_currency": "CNY"}, headers=AUTH)
    pid = r.json()["id"]
    r = await client.post(
        f"/api/v1/portfolios/{pid}/holdings",
        json={"symbol_key": "US:NVDA", "quantity": "100", "avg_cost": "100"},
        headers=AUTH,
    )
    assert r.status_code == 200
    return pid


async def test_insights_and_feed_are_translated_to_chinese(settings):
    now = datetime.now(timezone.utc)
    news = [
        NewsItem(
            id="finnhub:1",
            title="Nvidia beats earnings estimates",
            summary="Strong data center demand",
            source="Reuters",
            url="https://example.com/1",
            published_at=now - timedelta(hours=1),
        )
    ]
    rating = RatingData(
        periods=[RatingPeriod(period="2026-12", strong_buy=12, buy=8, hold=2, sell=1, strong_sell=0)],
        actions=[
            RatingAction(
                date=date(2026, 12, 18),
                firm="Goldman Sachs",
                from_grade="Hold",
                to_grade="Overweight",
                action="up",
            )
        ],
    )
    mapping = {
        "Nvidia beats earnings estimates": "英伟达业绩超预期",
        "Strong data center demand": "数据中心需求强劲",
    }

    def handler(request: httpx.Request) -> httpx.Response:
        qs = request.url.params.get_list("q")
        return httpx.Response(200, json=[mapping.get(q, f"译:{q}") for q in qs])

    translator = _translator(handler)
    us = FakeContentProvider(news=news, rating=rating, earnings=None)
    us_div = FakeContentProvider(dividends=DividendData(currency="USD", frequency="quarterly"))
    content = ContentService(
        settings, InMemoryCache(), us_provider=us, us_dividend_provider=us_div, cn_provider=FakeContentProvider(), translator=translator
    )
    app = create_app(
        settings,
        quote_providers=[FakeQuoteProvider()],
        fx_provider=FakeFxProvider(),
        remote_search=fake_remote_search,
        content_service=content,
    )

    async with opened_client(app) as client:
        await _seed_portfolio(client)
        r = await client.get("/api/v1/assets/US:NVDA/insights", headers=AUTH)
        assert r.status_code == 200
        body = r.json()
        item = body["news"]["items"][0]
        assert item["title"] == "英伟达业绩超预期"
        assert item["summary"] == "数据中心需求强劲"
        assert item["source"] == "路透社"  # 常见来源走固定词表
        action = body["rating"]["actions"][0]
        assert action["firm"] == "高盛"
        assert action["from_grade"] == "持有"
        assert action["to_grade"] == "增持"

        r2 = await client.get("/api/v1/portfolios/overview/feed", params={"limit": 50}, headers=AUTH)
        assert r2.status_code == 200
        items = r2.json()["items"]
        news_item = next(i for i in items if i["kind"] == "news")
        assert news_item["title"] == "英伟达业绩超预期"
        assert news_item["summary"] == "数据中心需求强劲"
        rating_item = next(i for i in items if i["kind"] == "rating")
        assert "高盛" in rating_item["title"] and "持有 → 增持" in rating_item["title"]
        # 缓存生效：翻译/上游都只算一次
        assert us.calls["news"] == 1 and us.calls["rating"] == 1

async def test_translate_endpoint_batches_to_chinese(settings):
    def handler(request: httpx.Request) -> httpx.Response:
        qs = request.url.params.get_list("q")
        return httpx.Response(200, json=[f"译:{q}" for q in qs])

    content = ContentService(
        settings,
        InMemoryCache(),
        us_provider=FakeContentProvider(),
        us_dividend_provider=FakeContentProvider(),
        cn_provider=FakeContentProvider(),
        translator=_translator(handler),
    )
    app = create_app(
        settings,
        quote_providers=[FakeQuoteProvider()],
        fx_provider=FakeFxProvider(),
        remote_search=fake_remote_search,
        content_service=content,
    )
    async with opened_client(app) as client:
        r0 = await client.post("/api/v1/translate", json={"texts": ["Hello world"]})
        assert r0.status_code == 401
        r = await client.post(
            "/api/v1/translate",
            json={"texts": ["Hello world", "贵州茅台公告", "Overweight", ""]},
            headers=AUTH,
        )
        assert r.status_code == 200
        # 英文走翻译、中文/词表/空串原样返回且顺序一致
        assert r.json()["translations"] == ["译:Hello world", "贵州茅台公告", "增持", ""]
