"""新闻多源聚合 + Seeking Alpha 付费墙过滤：纯解析函数与聚合逻辑（不触网）。"""
from __future__ import annotations

from datetime import datetime, timezone

from app.cache import InMemoryCache
from app.services.content import (
    REASON_UPSTREAM_ERROR,
    ContentError,
    ContentService,
    NewsItem,
    filter_news_items,
    filter_for_symbol,
    is_paywalled_url,
    parse_market_currents,
    parse_news_search_response,
    parse_yahoo_rss,
)

YAHOO_RSS = """<?xml version="1.0" encoding="UTF-8"?>
<rss version="2.0"><channel>
  <item>
    <title>Nvidia&#39;s next leg &amp; more</title>
    <link>https://stocktwits.com/news-articles/markets/nvda-foo/cNdhTuaRaEw?.tsrc=rss</link>
    <description>&lt;p&gt;Analysts see &lt;b&gt;upside&lt;/b&gt; in data center demand.&lt;/p&gt;</description>
    <guid isPermaLink="false">guid-1</guid>
    <pubDate>Tue, 22 Dec 2026 04:07:20 +0000</pubDate>
  </item>
  <item>
    <title>Nvidia stock: what investors should know</title>
    <link>https://www.fool.com/investing/2026/12/21/nvda-what-knows/</link>
    <description>Short summary</description>
    <guid isPermaLink="false">guid-2</guid>
    <pubDate>Mon, 21 Dec 2026 20:00:00 +0000</pubDate>
  </item>
  <item>
    <title>Premium analysis that is paywalled</title>
    <link>https://seekingalpha.com/article/4979568-premium-analysis</link>
    <description>teaser</description>
    <guid isPermaLink="false">guid-3</guid>
    <pubDate>Mon, 21 Dec 2026 19:00:00 +0000</pubDate>
  </item>
</channel></rss>"""

SA_FEED = """<?xml version="1.0"?>
<rss version="2.0"><channel>
  <title>Breaking News on Seeking Alpha</title>
  <item>
    <title>Delek, PBF refineries to receive $26M in U.S. government funds</title>
    <link>https://seekingalpha.com/news/4685544-delek-pbf-refineries?utm_source=feed_news_all</link>
    <category domain="https://seekingalpha.com/symbol/PBF">pbf</category>
    <category domain="https://seekingalpha.com/symbol/DK">dk</category>
    <pubDate>Mon, 21 Dec 2026 20:14:40 -0500</pubDate>
    <guid>https://seekingalpha.com/news/4685544-delek-pbf-refineries?utm_source=feed_news_all</guid>
  </item>
  <item>
    <title>Nvidia hits new high on AI demand</title>
    <link>https://seekingalpha.com/news/4685545-nvidia-hits-new-high</link>
    <category domain="https://seekingalpha.com/symbol/NVDA">nvda</category>
    <category domain="https://seekingalpha.com/symbol/BRK.B">brk.b</category>
    <pubDate>Tue, 22 Dec 2026 01:00:00 -0500</pubDate>
    <guid>https://seekingalpha.com/news/4685545-nvidia-hits-new-high</guid>
  </item>
</channel></rss>"""

EM_SEARCH = (
    'cb({"code":0,"result":{"cmsArticleWebOld":['
    '{"date":"2026-12-21 17:11:00","code":"202612213960284229",'
    '"title":"33股特大单净流入资金超2亿元","content":"<em>600519</em> 贵州茅台 今日主力资金净流入","mediaName":"证券时报网",'
    '"url":"https://finance.eastmoney.com/a/202612213960284229.html"},'
    '{"date":"2026-12-20 12:57:25","code":"202612203959826039",'
    '"title":"茅台集团：2027年&nbsp;推进渠道转型","content":"121 字的正文",'
    '"mediaName":"澎湃新闻","url":"https://finance.eastmoney.com/a/202612203959826039.html"}'
    "]}})"
)


# --------------------------------------------------------------------------- 解析纯函数


def test_parse_yahoo_rss():
    items = parse_yahoo_rss(YAHOO_RSS)
    assert len(items) == 3
    first = items[0]
    assert first.title == "Nvidia's next leg & more"
    assert first.source == "StockTwits"
    assert first.summary == "Analysts see upside in data center demand."
    assert first.published_at == datetime(2026, 12, 22, 4, 7, 20, tzinfo=timezone.utc)
    assert first.url.startswith("https://stocktwits.com/")
    assert items[1].source == "Motley Fool"
    assert items[2].source == "Seeking Alpha"
    assert all(i.id.startswith("yahoo:") for i in items)


def test_parse_seeking_alpha_market_currents():
    rows = parse_market_currents(SA_FEED)
    assert len(rows) == 2
    nvda = filter_for_symbol(rows, "NVDA")
    assert len(nvda) == 1
    assert nvda[0].title == "Nvidia hits new high on AI demand"
    assert nvda[0].source == "Seeking Alpha"
    # 链接去掉 utm 查询串；/news/ 路径免费
    assert nvda[0].url == "https://seekingalpha.com/news/4685545-nvidia-hits-new-high"
    # 时区换算：-0500 01:00 → 06:00 UTC
    assert nvda[0].published_at == datetime(2026, 12, 22, 6, 0, tzinfo=timezone.utc)
    # 股票代码里的点归一化成连字符（BRK.B == BRK-B）
    assert len(filter_for_symbol(rows, "BRK-B")) == 1
    pbf = filter_for_symbol(rows, "PBF")
    assert len(pbf) == 1 and pbf[0].url == "https://seekingalpha.com/news/4685544-delek-pbf-refineries"


def test_parse_eastmoney_news_search():
    items = parse_news_search_response(EM_SEARCH)
    assert len(items) == 2
    first = items[0]
    assert first.title == "33股特大单净流入资金超2亿元"
    assert first.source == "证券时报网"
    assert first.url == "https://finance.eastmoney.com/a/202612213960284229.html"
    assert first.published_at == datetime(2026, 12, 21, 9, 11, tzinfo=timezone.utc)  # 北京时间 17:11
    assert "600519" in (first.summary or "") and "<em>" not in (first.summary or "")
    assert items[1].title == "茅台集团：2027年 推进渠道转型"


# --------------------------------------------------------------------------- 付费墙过滤 + 去重


def test_is_paywalled_url_only_blocks_seeking_alpha_articles():
    assert is_paywalled_url("https://seekingalpha.com/article/4979568-high-templar") is True
    assert is_paywalled_url("https://seekingalpha.com/amp/article/4979568-x") is True
    assert is_paywalled_url("https://seekingalpha.com/news/4685544-delek") is False
    assert is_paywalled_url("http://www.seekingalpha.com/news/4685544-delek") is False
    assert is_paywalled_url("https://stocktwits.com/news-articles/x") is False
    assert is_paywalled_url("https://finance.eastmoney.com/a/123.html") is False
    assert is_paywalled_url(None) is False


def test_filter_news_items_drops_sa_article_and_dedupes():
    t1 = datetime(2026, 12, 21, 10, 0, tzinfo=timezone.utc)
    items = [
        NewsItem(id="a", title="SA premium", source="Seeking Alpha", url="https://seekingalpha.com/article/1-x", published_at=t1),
        NewsItem(id="b", title="NVDA news", source="Seeking Alpha", url="https://seekingalpha.com/news/2-y", published_at=t1),
        NewsItem(
            id="c",
            title="NVDA news (dup by url)",
            source="Finnhub",
            url="https://seekingalpha.com/news/2-y?utm_source=feed",
            published_at=t1,
        ),
        NewsItem(id="d", title="Same title", source="Yahoo", url="https://example.com/a", published_at=t1),
        NewsItem(id="e", title="same  TITLE", source="Other", url="https://other.com/b", published_at=t1),
        NewsItem(id="f", title="Other outlet", source="Reuters", url="https://reuters.com/markets/nvda", published_at=t1),
    ]
    out = filter_news_items(items)
    assert [i.id for i in out] == ["b", "d", "f"]


# --------------------------------------------------------------------------- 多源聚合


class _StubNewsProvider:
    def __init__(self, name, items=None, error=None):
        self.name = name
        self.items = items or []
        self.error = error
        self.calls = 0

    async def fetch_news(self, symbol):
        self.calls += 1
        if self.error is not None:
            raise self.error
        return list(self.items)


async def test_news_block_merges_sources_and_filters_paywall(settings):
    now = datetime.now(timezone.utc)
    from datetime import timedelta

    p_finnhub = _StubNewsProvider(
        "finnhub",
        items=[
            NewsItem(id="sa:paid", title="Paid SA analysis", source="Seeking Alpha", url="https://seekingalpha.com/article/9-paid", published_at=now - timedelta(minutes=5)),
            NewsItem(id="sa:free", title="Free SA news", source="Seeking Alpha", url="https://seekingalpha.com/news/9-free", published_at=now - timedelta(minutes=10)),
            NewsItem(id="fh:dup", title="Shared story", source="Reuters", url="https://www.reuters.com/markets/nvda?utm=1", published_at=now - timedelta(hours=2)),
        ],
    )
    p_yahoo = _StubNewsProvider(
        "yahoo",
        items=[
            NewsItem(id="yh:newest", title="Newest Yahoo story", source="StockTwits", url="https://stocktwits.com/news/nvda", published_at=now - timedelta(minutes=1)),
            NewsItem(id="yh:dup", title="Shared story copy", source="Reuters", url="https://reuters.com/markets/nvda", published_at=now - timedelta(hours=1)),
        ],
    )
    content = ContentService(settings, InMemoryCache(), us_news_providers=[p_finnhub, p_yahoo])
    body = await content.news_block("US:NVDA", "US", "NVDA")
    assert body["available"] is True
    assert body["source"] == "finnhub+yahoo"
    ids = [i["id"] for i in body["items"]]
    # 同 URL 去重保留较新的 yh:dup；SA 付费分析文章（/article/）被剔除，免费快讯（/news/）保留
    assert ids == ["yh:newest", "sa:free", "yh:dup"]
    assert all("seekingalpha.com/article/" not in (i["url"] or "") for i in body["items"])
    # 命中缓存，不重复调用
    await content.news_block("US:NVDA", "US", "NVDA")
    assert p_finnhub.calls == 1 and p_yahoo.calls == 1


async def test_news_block_partial_and_total_failure(settings):
    ok = _StubNewsProvider(
        "yahoo",
        items=[NewsItem(id="y1", title="Yahoo story", source="StockTwits", url="https://stocktwits.com/n/1")],
    )
    bad = _StubNewsProvider("finnhub", error=ContentError(REASON_UPSTREAM_ERROR, "boom"))
    content = ContentService(settings, InMemoryCache(), us_news_providers=[bad, ok])
    body = await content.news_block("US:NVDA", "US", "NVDA")
    assert body["available"] is True and body["source"] == "yahoo"
    assert [i["id"] for i in body["items"]] == ["y1"]

    content2 = ContentService(settings, InMemoryCache(), us_news_providers=[bad])
    body2 = await content2.news_block("US:NVDA", "US", "NVDA")
    assert body2 == {"available": False, "reason": REASON_UPSTREAM_ERROR}

    content3 = ContentService(settings, InMemoryCache())
    assert (await content3.news_block("US:NVDA", "US", "NVDA"))["reason"] == "not_configured"