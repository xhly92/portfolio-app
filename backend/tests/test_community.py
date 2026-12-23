"""社区讨论多源聚合（Reddit / Hacker News / 东方财富股吧）：纯解析函数 + 聚合 + 动态流配额（不触网）。"""
from __future__ import annotations

import json
from datetime import datetime, timedelta, timezone

from app.cache import InMemoryCache
from app.services.content import (
    REASON_NOT_CONFIGURED,
    REASON_UPSTREAM_ERROR,
    ContentError,
    ContentService,
    NewsItem,
    parse_arctic_posts,
    parse_guba_posts,
    parse_hn_hits,
    parse_pullpush_posts,
)

STOCK_ROW = {
    "post_id": 1813053962,
    "post_title": "英伟达周二要大跌8-16%，本周要大跌20-30%",
    "post_type": 0,
    "post_top_status": 0,
    "post_state": 0,
    "user_nickname": "三牛牛牛牛",
    "post_click_count": 17,
    "post_comment_count": 2,
    "post_publish_time": "2026-12-22 12:46:41",
}


def _guba_html(rows: list[dict], bar_code: str = "usnvda") -> str:
    payload = {"bar_code": bar_code, "count": len(rows), "re": rows}
    return (
        "<html><head><title>股吧</title></head><body>"
        f"<script>window.article_list={json.dumps(payload, ensure_ascii=False)};</script>"
        "</body></html>"
    )


# --------------------------------------------------------------------------- 纯解析函数


def test_parse_guba_posts_keeps_only_user_posts():
    now = datetime.now(timezone.utc)
    recent = (now - timedelta(hours=2)).astimezone(timezone(timedelta(hours=8))).strftime("%Y-%m-%d %H:%M:%S")
    rows = [
        {**STOCK_ROW, "post_publish_time": recent},
        {**STOCK_ROW, "post_id": 2, "post_type": 1, "post_title": "英伟达资讯搬运"},
        {**STOCK_ROW, "post_id": 3, "post_type": 20, "post_title": "财富号自媒体文章"},
        {**STOCK_ROW, "post_id": 4, "post_title": "x"},  # 标题过短
        {**STOCK_ROW, "post_id": 5, "post_state": 2, "post_title": "已删除的帖子"},
        {**STOCK_ROW, "post_id": 6, "post_publish_time": "2020-01-01 00:00:00", "post_title": "太老的帖子"},
    ]
    items = parse_guba_posts(_guba_html(rows), symbol="NVDA", market="US")
    assert len(items) == 1
    it = items[0]
    assert it.kind == "community"
    assert it.title.startswith("英伟达周二要大跌")
    assert it.source == "东方财富股吧"
    assert it.url == "https://guba.eastmoney.com/news,usnvda,1813053962.html"
    assert it.summary == "阅读 17 · 评论 2 · 三牛牛牛牛"
    # 股吧时间按北京时间解析，转成 UTC（比北京时间晚 8 小时）
    expected_utc = datetime.strptime(recent, "%Y-%m-%d %H:%M:%S").replace(
        tzinfo=timezone(timedelta(hours=8))
    ).astimezone(timezone.utc)
    assert it.published_at == expected_utc


def test_parse_guba_posts_bad_html_returns_empty():
    assert parse_guba_posts("<html>no data</html>", symbol="600519", market="CN") == []
    assert parse_guba_posts("article_list={not json", symbol="600519", market="CN") == []


def test_parse_pullpush_posts_filters_and_formats():
    now = datetime(2026, 12, 22, 12, 0, tzinfo=timezone.utc)
    fresh = (now - timedelta(days=3)).timestamp()
    old = (now - timedelta(days=400)).timestamp()
    payload = {
        "data": [
            {
                "id": "abc",
                "title": "NVDA earnings preview",
                "selftext": "Data center demand looks strong." * 8,
                "subreddit": "stocks",
                "permalink": "/r/stocks/comments/abc/nvda_earnings_preview/",
                "created_utc": fresh,
                "score": 42,
                "num_comments": 17,
                "stickied": False,
            },
            {"id": "pinned", "title": "Daily discussion", "subreddit": "stocks", "created_utc": fresh, "stickied": True},
            {"id": "gone", "title": "[removed]", "subreddit": "stocks", "created_utc": fresh},
            {"id": "nsfw", "title": "NVDA talk", "subreddit": "stocks", "created_utc": fresh, "over_18": True},
            {"id": "ancient", "title": "NVDA in 2024", "subreddit": "stocks", "created_utc": old},
        ]
    }
    items = parse_pullpush_posts(payload, symbol="NVDA", now=now)
    assert len(items) == 1
    it = items[0]
    assert it.kind == "community"
    assert it.source == "Reddit · r/stocks"
    assert it.url == "https://www.reddit.com/r/stocks/comments/abc/nvda_earnings_preview/"
    assert it.summary is not None and it.summary.endswith("👍 42 · 💬 17")
    assert "Data center demand" in it.summary and "…" in it.summary
    assert it.published_at == datetime.fromtimestamp(fresh, tz=timezone.utc)


def test_parse_hn_hits_filters_low_points_and_builds_fallback_url():
    payload = {
        "hits": [
            {
                "objectID": "111",
                "title": "Nvidia Reinstates Jensen Huang as CEO",
                "url": "https://example.com/nvidia",
                "points": 2871,
                "num_comments": 3836,
                "created_at_i": 1795442418,
            },
            {
                "objectID": "222",
                "title": "Ask HN: NVDA?",
                "url": None,
                "points": 7,
                "num_comments": 3,
                "created_at_i": 1795442418,
            },
            {"objectID": "333", "title": "Low engagement", "points": 2, "num_comments": 0, "created_at_i": 1795442418},
        ]
    }
    items = parse_hn_hits(payload, symbol="NVDA")
    assert [i.id for i in items] == ["hn:111", "hn:222"]
    assert items[0].source == "Hacker News" and items[0].kind == "community"
    assert items[0].url == "https://example.com/nvidia"
    assert items[0].summary == "▲ 2871 · 💬 3836"
    assert items[1].url == "https://news.ycombinator.com/item?id=222"


# --------------------------------------------------------------------------- 聚合


class _StubCommunityProvider:
    def __init__(self, name, items=None, error=None):
        self.name = name
        self.items = items or []
        self.error = error
        self.calls: list[tuple[str, str]] = []

    async def fetch_posts(self, symbol, market):
        self.calls.append((symbol, market))
        if self.error is not None:
            raise self.error
        return list(self.items)


def _post(pid: str, title: str, *, url: str, published: datetime, source: str = "Reddit · r/stocks") -> NewsItem:
    return NewsItem(
        id=pid,
        title=title,
        summary="👍 10 · 💬 2",
        source=source,
        url=url,
        published_at=published,
        kind="community",
    )


async def test_community_block_merges_sources_dedupes_and_caches(settings):
    now = datetime.now(timezone.utc)
    reddit = _StubCommunityProvider(
        "reddit",
        items=[
            _post("r1", "NVDA post A", url="https://www.reddit.com/r/stocks/comments/1", published=now - timedelta(minutes=5)),
            _post("r2", "NVDA post B", url="https://www.reddit.com/r/stocks/comments/2", published=now - timedelta(hours=3)),
        ],
    )
    guba = _StubCommunityProvider(
        "guba",
        items=[
            _post("g1", "英伟达讨论帖", url="https://guba.eastmoney.com/news,usnvda,1.html", published=now - timedelta(minutes=1), source="东方财富股吧"),
            _post("g2", "NVDA post A", url="https://other.example.com/x", published=now - timedelta(hours=2), source="Hacker News"),  # 同标题去重
        ],
    )
    content = ContentService(settings, InMemoryCache(), us_community_providers=[reddit, guba])
    body = await content.community_block("US:NVDA", "US", "NVDA")
    assert body["available"] is True
    assert body["source"] == "reddit+guba"
    assert [i["id"] for i in body["items"]] == ["g1", "r1", "r2"]
    assert all(i["kind"] == "community" and i["symbol_key"] == "US:NVDA" for i in body["items"])

    # 命中缓存，不重复调用源
    await content.community_block("US:NVDA", "US", "NVDA")
    assert len(reddit.calls) == 1 and len(guba.calls) == 1 and reddit.calls == [("NVDA", "US")]


async def test_community_block_partial_and_total_failure(settings):
    now = datetime.now(timezone.utc)
    bad = _StubCommunityProvider("reddit", error=ContentError(REASON_UPSTREAM_ERROR, "timeout"))
    ok = _StubCommunityProvider(
        "guba",
        items=[_post("g1", "英伟达讨论帖", url="https://guba.eastmoney.com/news,usnvda,1.html", published=now, source="东方财富股吧")],
    )
    content = ContentService(settings, InMemoryCache(), us_community_providers=[bad, ok])
    body = await content.community_block("US:NVDA", "US", "NVDA")
    assert body["available"] is True and body["source"] == "guba"
    assert [i["id"] for i in body["items"]] == ["g1"]

    content2 = ContentService(settings, InMemoryCache(), us_community_providers=[bad])
    body2 = await content2.community_block("US:NVDA", "US", "NVDA")
    assert body2 == {"available": False, "reason": REASON_UPSTREAM_ERROR}

    content3 = ContentService(settings, InMemoryCache())
    assert (await content3.community_block("US:NVDA", "US", "NVDA"))["reason"] == REASON_NOT_CONFIGURED

    # 关闭开关后即使注入了源也不抓取
    settings.content_community_enabled = False
    content4 = ContentService(settings, InMemoryCache(), us_community_providers=[ok])
    assert (await content4.community_block("US:NVDA", "US", "NVDA"))["reason"] == REASON_NOT_CONFIGURED


# --------------------------------------------------------------------------- 动态流


class _StubNewsProvider:
    name = "finnhub"

    def __init__(self, items):
        self.items = items

    async def fetch_news(self, symbol):
        return list(self.items)


def _raw_holdings(n: int) -> dict:
    holdings = []
    for i in range(n):
        sym = f"SYM{i}"
        holdings.append(
            {
                "symbol_key": f"US:{sym}",
                "market": "US",
                "symbol": sym,
                "market_value_display": str(1000 - i),
            }
        )
    return {"holdings": holdings, "health": {"warnings": []}}


async def test_parse_arctic_posts_filters_by_symbol_in_title_or_body():
    now = datetime(2026, 12, 22, 12, 0, tzinfo=timezone.utc)
    fresh = (now - timedelta(hours=2)).timestamp()
    payload = {
        "data": [
            {"id": "1", "title": "VOO vs SCHD for long term", "selftext": "", "subreddit": "ETFs", "created_utc": fresh, "score": 12, "num_comments": 8},
            {"id": "2", "title": "My 3 fund portfolio", "selftext": "60% VTI 30% VOO 10% bonds", "subreddit": "Bogleheads", "created_utc": fresh, "score": 5, "num_comments": 1},
            {"id": "3", "title": "VTI only portfolio", "selftext": "No broad index here", "subreddit": "Bogleheads", "created_utc": fresh, "score": 9},
            {"id": "4", "title": "Unrelated earnings", "selftext": "Apple beat estimates", "subreddit": "stocks", "created_utc": fresh, "score": 99},
            {"id": "5", "title": "SPMO momentum discussion", "selftext": "", "subreddit": "ETFs", "created_utc": fresh, "score": 3},
            {"id": "6", "title": "VOO removed", "selftext": "", "subreddit": "stocks", "created_utc": fresh, "removed_by_category": "moderator"},
        ]
    }
    ids = [i.id for i in parse_arctic_posts(payload, symbol="VOO", now=now)]
    assert ids == ["reddit:1", "reddit:2"]
    assert [i.id for i in parse_arctic_posts(payload, symbol="SPMO", now=now)] == ["reddit:5"]


async def test_build_feed_includes_community_items_with_per_symbol_cap(settings):
    settings.content_max_community_posts_per_symbol = 6
    now = datetime.now(timezone.utc)
    news = _StubNewsProvider(
        [NewsItem(id="n1", title="NVDA news", source="Reuters", url="https://reuters.com/nvda", published_at=now - timedelta(hours=1))]
    )
    posts = [
        _post(f"r{i}", f"社区帖 {i}", url=f"https://www.reddit.com/r/stocks/comments/{i}", published=now - timedelta(minutes=i))
        for i in range(8)
    ]
    community = _StubCommunityProvider("reddit", items=posts)
    content = ContentService(
        settings,
        InMemoryCache(),
        us_news_providers=[news],
        us_community_providers=[community],
    )
    feed = await content.build_feed({"holdings": [{"symbol_key": "US:NVDA", "market": "US", "symbol": "NVDA", "market_value_display": "1000"}], "health": {"warnings": []}}, scope="overview", limit=50)
    community_items = [it for it in feed["items"] if it["kind"] == "community"]
    # 单只标的社区池上限 6 条（来源里共 8 条），按时间倒序取最新 6 条
    assert [it["title"] for it in community_items] == [f"社区帖 {i}" for i in range(6)]
    assert all(it["id"].startswith("community:US:NVDA:") for it in community_items)
    assert any(it["kind"] == "news" for it in feed["items"])


async def test_build_feed_caps_total_community_items(settings):
    settings.content_max_community_feed_items = 12
    now = datetime.now(timezone.utc)
    posts = [
        _post(f"p{i}", f"帖子 {i}", url=f"https://guba.eastmoney.com/news,us,{i}.html", published=now - timedelta(minutes=i), source="东方财富股吧")
        for i in range(8)
    ]
    community = _StubCommunityProvider("guba", items=posts)
    content = ContentService(settings, InMemoryCache(), us_community_providers=[community])
    feed = await content.build_feed(_raw_holdings(6), scope="overview", limit=100)
    community_items = [it for it in feed["items"] if it["kind"] == "community"]
    # 6 只持仓：单只 12 // 6 = 2 条，合计不超过 content_max_community_feed_items=12
    assert len(community_items) == 12
    assert len({it["symbol_key"] for it in community_items}) == 6


async def test_build_feed_returns_at_least_50_community_items_for_two_holdings(settings):
    """默认配额下，2 只持仓的社区帖至少能返回 50 条（用户在「社区」筛选里要求的数量）。"""
    now = datetime.now(timezone.utc)
    holdings = _raw_holdings(2)
    posts = {
        "US:SYM0": [_post(f"a{i}", f"A 帖 {i}", url=f"https://www.reddit.com/r/stocks/comments/a{i}", published=now - timedelta(minutes=i)) for i in range(40)],
        "US:SYM1": [_post(f"b{i}", f"B 帖 {i}", url=f"https://www.reddit.com/r/investing/comments/b{i}", published=now - timedelta(minutes=i)) for i in range(15)],
    }
    providers = [_StubCommunityProvider("reddit", items=posts["US:SYM0"]), _StubCommunityProvider("guba", items=posts["US:SYM1"])]
    content = ContentService(settings, InMemoryCache(), us_community_providers=providers)
    feed = await content.build_feed(holdings, scope="overview", limit=200)
    community_items = [it for it in feed["items"] if it["kind"] == "community"]
    assert len(community_items) >= 50


async def test_build_feed_without_community_providers_unchanged(settings):
    content = ContentService(settings, InMemoryCache())
    feed = await content.build_feed(_raw_holdings(1), scope="overview", limit=20)
    assert not any(it["kind"] == "community" for it in feed["items"])

def test_parse_hn_hits_requires_symbol_or_alias_in_title():
    """Algolia 是模糊检索：SPMO 这类非公司名代码会匹配到无关帖，必须按标题关键词再过滤。"""
    payload = {
        "hits": [
            {
                "objectID": "444",
                "title": "GitHub Sponsors still owes open source developers thousands",
                "url": "https://example.com/sponsors",
                "points": 120,
                "num_comments": 80,
                "created_at_i": 1795442418,
            },
            {
                "objectID": "555",
                "title": "Nvidia beats earnings expectations",
                "url": "https://example.com/nvda",
                "points": 50,
                "num_comments": 20,
                "created_at_i": 1795442418,
            },
        ]
    }
    assert parse_hn_hits(payload, symbol="SPMO") == []
    assert [i.id for i in parse_hn_hits(payload, symbol="NVDA")] == ["hn:555"]
