"""社区讨论多源聚合（StockTwits / Hacker News / 东方财富股吧）：纯解析函数 + 聚合 + 动态流配额（不触网）。"""
from __future__ import annotations

import asyncio
import json
from datetime import datetime, timedelta, timezone

import pytest

from app.cache import InMemoryCache
from app.services.content import (
    REASON_NOT_CONFIGURED,
    REASON_UPSTREAM_ERROR,
    ContentError,
    ContentService,
    NewsItem,
    BlueskyCommunityProvider,
    StockTwitsCommunityProvider,
    XueqiuCommunityProvider,
    parse_bluesky_posts,
    parse_guba_posts,
    parse_hn_hits,
    parse_stocktwits_messages,
    parse_xueqiu_posts,
    summarize_stocktwits_sentiment,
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


def _post(pid: str, title: str, *, url: str, published: datetime, source: str = "StockTwits") -> NewsItem:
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
    stocktwits = _StubCommunityProvider(
        "stocktwits",
        items=[
            _post("r1", "NVDA post A", url="https://stocktwits.com/trader/message/1", published=now - timedelta(minutes=5)),
            _post("r2", "NVDA post B", url="https://stocktwits.com/trader/message/2", published=now - timedelta(hours=3)),
        ],
    )
    guba = _StubCommunityProvider(
        "guba",
        items=[
            _post("g1", "英伟达讨论帖", url="https://guba.eastmoney.com/news,usnvda,1.html", published=now - timedelta(minutes=1), source="东方财富股吧"),
            _post("g2", "NVDA post A", url="https://other.example.com/x", published=now - timedelta(hours=2), source="Hacker News"),  # 同标题去重
        ],
    )
    content = ContentService(settings, InMemoryCache(), us_community_providers=[stocktwits, guba])
    body = await content.community_block("US:NVDA", "US", "NVDA")
    assert body["available"] is True
    assert body["source"] == "stocktwits+guba"
    assert [i["id"] for i in body["items"]] == ["g1", "r1", "r2"]
    assert all(i["kind"] == "community" and i["symbol_key"] == "US:NVDA" for i in body["items"])

    # 命中缓存，不重复调用源
    await content.community_block("US:NVDA", "US", "NVDA")
    assert len(stocktwits.calls) == 1 and len(guba.calls) == 1 and stocktwits.calls == [("NVDA", "US")]


async def test_community_block_drops_posts_older_than_30_days(settings):
    now = datetime.now(timezone.utc)
    stale = _StubCommunityProvider(
        "guba",
        items=[
            _post("old", "2019 年的老帖", url="https://guba.eastmoney.com/news,usnvda,9.html", published=now - timedelta(days=2000), source="东方财富股吧"),
            _post("mid", "半年前", url="https://guba.eastmoney.com/news,usnvda,8.html", published=now - timedelta(days=180), source="东方财富股吧"),
            _post("fresh", "今天的帖", url="https://guba.eastmoney.com/news,usnvda,7.html", published=now - timedelta(hours=1), source="东方财富股吧"),
        ],
    )
    content = ContentService(settings, InMemoryCache(), us_community_providers=[stale])
    body = await content.community_block("US:NVDA", "US", "NVDA")
    assert [i["id"] for i in body["items"]] == ["fresh"]


async def test_community_block_partial_and_total_failure(settings):
    now = datetime.now(timezone.utc)
    bad = _StubCommunityProvider("stocktwits", error=ContentError(REASON_UPSTREAM_ERROR, "timeout"))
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


async def test_build_feed_includes_community_items_with_per_symbol_cap(settings):
    settings.content_max_community_posts_per_symbol = 6
    now = datetime.now(timezone.utc)
    news = _StubNewsProvider(
        [NewsItem(id="n1", title="NVDA news", source="Reuters", url="https://reuters.com/nvda", published_at=now - timedelta(hours=1))]
    )
    posts = [
        _post(f"r{i}", f"社区帖 {i}", url=f"https://stocktwits.com/trader/message/{i}", published=now - timedelta(minutes=i))
        for i in range(8)
    ]
    community = _StubCommunityProvider("stocktwits", items=posts)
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
        "US:SYM0": [_post(f"a{i}", f"A 帖 {i}", url=f"https://stocktwits.com/trader/message/a{i}", published=now - timedelta(minutes=i)) for i in range(40)],
        "US:SYM1": [_post(f"b{i}", f"B 帖 {i}", url=f"https://stocktwits.com/trader/message/b{i}", published=now - timedelta(minutes=i)) for i in range(15)],
    }
    providers = [_StubCommunityProvider("stocktwits", items=posts["US:SYM0"]), _StubCommunityProvider("guba", items=posts["US:SYM1"])]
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


# --------------------------------------------------------------------------- StockTwits（散户讨论 + 情绪）

_NOW_ST = datetime(2026, 12, 24, 12, 0, tzinfo=timezone.utc)


def _st_msg(
    mid: int,
    body: str,
    *,
    sentiment: str | None = None,
    likes: int = 0,
    user: str = "trader",
    age_hours: float = 1.0,
) -> dict:
    return {
        "id": mid,
        "body": body,
        "created_at": (_NOW_ST - timedelta(hours=age_hours)).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "user": {"username": user},
        "likes": {"total": likes},
        "entities": {"sentiment": {"basic": sentiment}} if sentiment else {},
    }


def test_parse_stocktwits_messages_formats_and_filters():
    payload = {
        "messages": [
            _st_msg(1, "$NVDA breaking out, calls printing", sentiment="Bullish", likes=7),
            _st_msg(2, "NVDA looks weak into earnings", sentiment="Bearish"),
            _st_msg(3, "ok"),
            _st_msg(4, "very old NVDA post nobody cares", age_hours=24 * 400),
            "garbage",
        ]
    }
    items = parse_stocktwits_messages(payload, symbol="NVDA", now=_NOW_ST)
    assert [i.id for i in items] == ["stocktwits:1", "stocktwits:2"]
    assert items[0].source == "StockTwits" and items[0].kind == "community"
    assert items[0].url == "https://stocktwits.com/trader/message/1"
    assert items[0].title == "$NVDA breaking out, calls printing"
    assert items[0].summary == "看多 · 👍 7 · @trader"
    assert items[1].summary == "看空 · @trader"
    assert items[0].published_at == _NOW_ST - timedelta(hours=1)


def test_parse_stocktwits_messages_truncates_long_body():
    body = "NVDA " + "data center demand " * 20
    items = parse_stocktwits_messages({"messages": [_st_msg(9, body)]}, symbol="NVDA", now=_NOW_ST)
    assert len(items) == 1 and items[0].title.endswith("…") and len(items[0].title) <= 121


def test_summarize_stocktwits_sentiment_counts_tagged_messages():
    msgs = [_st_msg(i, f"bull {i}", sentiment="Bullish") for i in range(7)]
    msgs += [_st_msg(100 + i, f"bear {i}", sentiment="Bearish") for i in range(4)]
    msgs += [_st_msg(200, "no tag here")]
    item = summarize_stocktwits_sentiment({"messages": msgs}, symbol="NVDA")
    assert item is not None
    assert item.id == "stocktwits:sentiment:NVDA"
    assert item.title == "散户情绪：看多 7 · 看空 4（64% 看多）"
    assert item.summary is not None and "多空比 1.8 : 1" in item.summary
    assert item.source == "StockTwits 情绪"
    # 带情绪标签的样本不足 10 条时不输出汇总，避免误导
    assert summarize_stocktwits_sentiment({"messages": msgs[:5]}, symbol="NVDA") is None


class _FakeStockTwitsResponse:
    def __init__(self, status: int = 200, payload: dict | None = None) -> None:
        self.status_code = status
        self._payload = payload

    def json(self) -> dict:
        return self._payload


class _FakeStockTwitsHttp:
    """按调用顺序返回预置分页的假 httpx 客户端，并记录 params。"""

    def __init__(self, pages: list[dict] | None = None, *, status: int = 200, fail_from: int | None = None) -> None:
        self.pages = pages or [{"messages": []}]
        self.status = status
        self.fail_from = fail_from
        self.calls: list[dict] = []

    async def get(self, url, params=None, headers=None, timeout=None):  # noqa: ANN001
        self.calls.append(dict(params or {}))
        idx = len(self.calls) - 1
        if self.status != 200:
            return _FakeStockTwitsResponse(self.status, None)
        if self.fail_from is not None and idx >= self.fail_from:
            return _FakeStockTwitsResponse(500, None)
        return _FakeStockTwitsResponse(200, self.pages[min(idx, len(self.pages) - 1)])


async def test_stocktwits_provider_pages_dedupes_and_uses_cursor():
    page1 = {
        "messages": [_st_msg(1, "$NVDA rip", sentiment="Bullish", likes=3)],
        "cursor": {"more": True, "max": 111},
    }
    page2 = {
        "messages": [_st_msg(1, "$NVDA rip", sentiment="Bullish", likes=3), _st_msg(2, "NVDA dump", sentiment="Bearish")],
        "cursor": {"more": False},
    }
    http = _FakeStockTwitsHttp([page1, page2])
    items = await StockTwitsCommunityProvider(http).fetch_posts("NVDA", "US")
    # 两页里 id=1 重复，只保留一条
    assert [i.id for i in items] == ["stocktwits:1", "stocktwits:2"]
    assert http.calls[0]["limit"] == 30 and "max" not in http.calls[0]
    assert http.calls[1]["max"] == 111


async def test_stocktwits_provider_prepends_sentiment_summary():
    msgs = [_st_msg(i, f"NVDA msg {i}", sentiment="Bullish") for i in range(12)]
    items = await StockTwitsCommunityProvider(_FakeStockTwitsHttp([{"messages": msgs}])).fetch_posts("NVDA", "US")
    assert items[0].id == "stocktwits:sentiment:NVDA"
    assert len(items) == 13


async def test_stocktwits_provider_second_page_failure_keeps_first_page():
    page1 = {"messages": [_st_msg(1, "NVDA breakout")], "cursor": {"more": True, "max": 9}}
    http = _FakeStockTwitsHttp([page1], fail_from=1)
    items = await StockTwitsCommunityProvider(http).fetch_posts("NVDA", "US")
    assert [i.id for i in items] == ["stocktwits:1"]


async def test_stocktwits_provider_403_is_upstream_error():
    """Cloudflare 挑战页（403 HTML）按上游故障处理，交给股吧 / HN 兜底。"""
    with pytest.raises(ContentError):
        await StockTwitsCommunityProvider(_FakeStockTwitsHttp(status=403)).fetch_posts("NVDA", "US")


async def test_stocktwits_provider_skips_cn_and_caches_us():
    http = _FakeStockTwitsHttp([{"messages": [_st_msg(1, "NVDA up")]}])
    provider = StockTwitsCommunityProvider(http)
    assert await provider.fetch_posts("600519", "CN") == []
    assert http.calls == []
    await provider.fetch_posts("NVDA", "US")
    await provider.fetch_posts("NVDA", "US")
    assert len(http.calls) == 1


# --------------------------------------------------------------------------- 雪球（中文美股讨论）

_NOW_XQ = datetime(2026, 12, 24, 12, 0, tzinfo=timezone.utc)


def _xq_post(
    pid: int,
    text: str,
    *,
    likes: int = 3,
    replies: int = 1,
    user: str = "小明",
    age_min: float = 5.0,
    **extra,
) -> dict:
    post = {
        "id": pid,
        "text": text,
        "created_at": int((_NOW_XQ - timedelta(minutes=age_min)).timestamp() * 1000),
        "like_count": likes,
        "reply_count": replies,
        "user": {"screen_name": user},
        "target": f"/1234/{pid}",
    }
    post.update(extra)
    return post


def test_parse_xueqiu_posts_formats_and_filters():
    payload = {
        "list": [
            _xq_post(1, "英伟达这波数据中心需求是真的强，持仓不动"),
            _xq_post(2, "嗯"),  # 太短
            _xq_post(3, "被屏蔽的帖子内容", blocked=True),
            _xq_post(4, "很久以前的英伟达讨论帖", age_min=60 * 24 * 400),
            "garbage",
        ]
    }
    items = parse_xueqiu_posts(payload, symbol="NVDA", now=_NOW_XQ)
    assert [i.id for i in items] == ["xueqiu:1"]
    it = items[0]
    assert it.source == "雪球" and it.kind == "community"
    assert it.url == "https://xueqiu.com/1234/1"
    assert it.summary == "💬 1 · 👍 3 · @小明"
    assert it.published_at == _NOW_XQ - timedelta(minutes=5)


def test_parse_xueqiu_posts_prefers_text_and_truncates():
    long_text = "英伟达" + "算力需求持续超预期，" * 20
    html_desc = "<p>带标签的正文</p>"
    items = parse_xueqiu_posts(
        {"list": [_xq_post(7, long_text, description=html_desc), _xq_post(8, "", description=html_desc)]},
        symbol="NVDA",
        now=_NOW_XQ,
    )
    assert items[0].title.endswith("…") and len(items[0].title) <= 121
    assert items[1].title == "带标签的正文"


class _FakeXueqiuResponse:
    def __init__(self, status: int = 200, payload: dict | None = None, cookies: dict | None = None) -> None:
        self.status_code = status
        self._payload = payload
        self.cookies = cookies or {}

    def json(self) -> dict:
        return self._payload


class _FakeXueqiuHttp:
    """首页发 cookie、/query/ 分页返回；记录每次调用的 params 与 cookies。"""

    def __init__(self, pages: list[dict] | None = None, *, home_cookies: dict | None = None, api_status: int = 200) -> None:
        self.pages = pages or [{"list": []}]
        self.home_cookies = {"xq_a_token": "tok-1", "acw_tc": "abc"} if home_cookies is None else home_cookies
        self.api_status = api_status
        self.calls: list[dict] = []

    async def get(self, url, params=None, headers=None, cookies=None, timeout=None):  # noqa: ANN001
        self.calls.append({"url": url, "params": dict(params or {}), "cookies": dict(cookies or {})})
        if "/query/" in url:
            if self.api_status != 200:
                return _FakeXueqiuResponse(self.api_status, None)
            page = int((params or {}).get("page", 1))
            return _FakeXueqiuResponse(200, self.pages[min(page - 1, len(self.pages) - 1)])
        return _FakeXueqiuResponse(200, {}, self.home_cookies)


async def test_xueqiu_provider_bootstraps_cookie_then_pages():
    page1 = {"list": [_xq_post(1, "英伟达盘前走强", age_min=2), _xq_post(2, "NVDA 期权今天很活跃", age_min=10)]}
    page2 = {"list": [_xq_post(2, "NVDA 期权今天很活跃", age_min=10), _xq_post(3, "刚加了点英伟达", age_min=1)]}
    http = _FakeXueqiuHttp([page1, page2])
    items = await XueqiuCommunityProvider(http, pages=2).fetch_posts("NVDA", "US")

    # 首页换 cookie → 两页时间流，跨页去重 + 按时间倒序
    assert http.calls[0]["url"] == "https://xueqiu.com/"
    assert [i.id for i in items] == ["xueqiu:3", "xueqiu:1", "xueqiu:2"]
    query_calls = [c for c in http.calls if "/query/" in c["url"]]
    assert [c["params"]["page"] for c in query_calls] == [1, 2]
    assert query_calls[0]["params"]["symbol"] == "NVDA" and query_calls[0]["params"]["sort"] == "time"
    assert query_calls[0]["cookies"]["xq_a_token"] == "tok-1"


async def test_xueqiu_provider_caches_and_skips_cn():
    http = _FakeXueqiuHttp([{"list": [_xq_post(1, "英伟达很强")]}])
    provider = XueqiuCommunityProvider(http, pages=1)
    assert await provider.fetch_posts("600519", "CN") == []
    assert http.calls == []
    await provider.fetch_posts("NVDA", "US")
    calls_after_first = len([c for c in http.calls if "/query/" in c["url"]])
    await provider.fetch_posts("NVDA", "US")
    assert len([c for c in http.calls if "/query/" in c["url"]]) == calls_after_first == 1


async def test_xueqiu_provider_without_token_is_upstream_error():
    http = _FakeXueqiuHttp([{"list": []}], home_cookies={"acw_tc": "only"})
    with pytest.raises(ContentError):
        await XueqiuCommunityProvider(http).fetch_posts("NVDA", "US")


async def test_xueqiu_provider_second_page_failure_keeps_first_page():
    http = _FakeXueqiuHttp([{"list": [_xq_post(1, "英伟达很强")]}], api_status=200)
    provider = XueqiuCommunityProvider(http)
    # 第 1 页成功后把状态改成 500，模拟第 2 页失败
    orig = http.get

    async def flaky(url, **kw):
        if "/query/" in url and int((kw.get("params") or {}).get("page", 1)) == 2:
            http.calls.append({"url": url, "params": dict(kw.get("params") or {}), "cookies": {}})
            return _FakeXueqiuResponse(500, None)
        return await orig(url, **kw)

    http.get = flaky
    items = await provider.fetch_posts("NVDA", "US")
    assert [i.id for i in items] == ["xueqiu:1"]


async def test_xueqiu_provider_cools_down_when_token_unavailable():
    """拿不到匿名 token（WAF / IP 黑名单）后进入冷却期，不再逐标的打首页。"""
    http = _FakeXueqiuHttp([{"list": []}], home_cookies={})
    provider = XueqiuCommunityProvider(http)
    with pytest.raises(ContentError):
        await provider.fetch_posts("NVDA", "US")
    calls_after_first = len(http.calls)
    with pytest.raises(ContentError):
        await provider.fetch_posts("VOO", "US")
    assert len(http.calls) == calls_after_first  # 冷却期内零请求
    assert provider._fail_until > 0


# --------------------------------------------------------------------------- Bluesky（英文散户讨论）

_NOW_BSKY = datetime(2026, 12, 24, 12, 0, tzinfo=timezone.utc)


def _bsky_post(rkey: str, text: str, *, handle: str = "trader.bsky.social", likes: int = 0, replies: int = 0, age_min: float = 5.0) -> dict:
    return {
        "uri": f"at://did:plc:abcdef/app.bsky.feed.post/{rkey}",
        "cid": "bafyrei" + rkey,
        "author": {"handle": handle},
        "likeCount": likes,
        "replyCount": replies,
        "record": {
            "text": text,
            "createdAt": (_NOW_BSKY - timedelta(minutes=age_min)).strftime("%Y-%m-%dT%H:%M:%S.000Z"),
        },
    }


def test_parse_bluesky_posts_filters_by_symbol_and_formats():
    payload = {
        "posts": [
            _bsky_post("1", "$NVDA earnings look strong into the print", likes=12, replies=3),
            _bsky_post("2", "nvda just broke resistance", age_min=9),
            _bsky_post("3", "NVDAX is not a real ticker"),  # 尾随字母，不应命中
            _bsky_post("4", "Totally unrelated weekend plans"),
            _bsky_post("5", "ok"),  # 太短
            _bsky_post("6", "ancient NVDA take", age_min=60 * 24 * 400),
        ]
    }
    items = parse_bluesky_posts(payload, symbol="NVDA", now=_NOW_BSKY)
    assert [i.id for i in items] == ["bluesky:1", "bluesky:2"]
    it = items[0]
    assert it.kind == "community" and it.source == "Bluesky"
    assert it.url == "https://bsky.app/profile/trader.bsky.social/post/1"
    assert it.summary == "💬 3 · 👍 12 · @trader.bsky.social"
    assert it.published_at == _NOW_BSKY - timedelta(minutes=5)


def test_parse_bluesky_posts_short_ticker_needs_cashtag_or_uppercase():
    payload = {
        "posts": [
            _bsky_post("a", "AI capex keeps growing", likes=1),
            _bsky_post("b", "ai hype is over", likes=1),
            _bsky_post("c", "$AI looks toppy now", likes=1),
        ]
    }
    assert [i.id for i in parse_bluesky_posts(payload, symbol="AI", now=_NOW_BSKY)] == ["bluesky:a", "bluesky:c"]


def test_parse_bluesky_posts_three_letter_ticker_ignores_lowercase_noise():
    payload = {
        "posts": [
            _bsky_post("v1", "Voo 3h atrasado pqp", likes=1),  # 葡语「航班」，不应命中
            _bsky_post("v2", "$VOO is my core holding", likes=2),
            _bsky_post("v3", "Added to VOO again today", likes=1),
        ]
    }
    assert [i.id for i in parse_bluesky_posts(payload, symbol="VOO", now=_NOW_BSKY)] == ["bluesky:v2", "bluesky:v3"]


class _FakeBlueskyHttp:
    def __init__(self, payload: dict, *, status: int = 200) -> None:
        self.payload = payload
        self.status = status
        self.calls: list[dict] = []

    async def get(self, url, params=None, headers=None, timeout=None):  # noqa: ANN001
        self.calls.append({"url": url, "params": dict(params or {})})

        class _R:
            status_code = self.status
            text = ""

            def json(self_inner):  # noqa: ANN001
                return self.payload

        return _R()


async def test_bluesky_provider_queries_latest_and_caches():
    payload = {"posts": [_bsky_post("9", "$NVDA flows are wild today")], "cursor": "abc"}
    http = _FakeBlueskyHttp(payload)
    provider = BlueskyCommunityProvider(http)
    items = await provider.fetch_posts("nvda", "US")
    assert [i.id for i in items] == ["bluesky:9"]
    assert http.calls[0]["params"] == {"q": "NVDA", "limit": 50, "sort": "latest"}
    assert "api.bsky.app" in http.calls[0]["url"]
    await provider.fetch_posts("NVDA", "US")
    assert len(http.calls) == 1  # 命中缓存


async def test_bluesky_provider_skips_cn_and_raises_on_error():
    http = _FakeBlueskyHttp({"posts": []})
    provider = BlueskyCommunityProvider(http)
    assert await provider.fetch_posts("600519", "CN") == []
    assert http.calls == []

    with pytest.raises(ContentError):
        await BlueskyCommunityProvider(_FakeBlueskyHttp({}, status=503)).fetch_posts("NVDA", "US")
