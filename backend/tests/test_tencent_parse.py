"""腾讯行情解析器单测（使用 2026-12-18 盘后抓取到的真实响应片段）。"""
from __future__ import annotations

from datetime import datetime, timezone
from decimal import Decimal

from app.services.providers.tencent import parse_tencent_response, to_tencent_code

CN_SAMPLE = (
    'v_sh600519="1~XD贵州茅~600519~1516.44~1486.40~1490.00~33470~18639~14831~1516.44~1~1516.42~7~1516.27~1~1516.01~2~1516.00~4~'
    '1517.34~7~1518.00~39~1518.11~1~1519.00~2~1519.10~1~~20261218161453~30.04~2.02~1522.00~1486.60~1516.44/33470/5044425977~'
    '33470~504443~0.27~23.07";\n'
    'v_sz000001="51~平安银行~000001~11.70~11.78~11.75~1442767~0~0~11.70~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~'
    '20261218161500~-0.08~-0.68~11.80~11.70~0";\n'
)

US_SAMPLE = (
    'v_usNVDA="200~英伟达~NVDA.OQ~141.22~137.77~137.69~380979974~0~0~141.77~200~0~0~0~0~0~0~0~0~141.79~500~0~0~0~0~0~0~0~0~'
    '~2026-12-18 16:00:02~3.45~2.50~141.72~134.57~USD~380979974~52944427456";\n'
    'v_usINVALID="";\n'
)


def test_to_tencent_code_mapping():
    assert to_tencent_code("CN:600519") == "sh600519"
    assert to_tencent_code("CN:510300") == "sh510300"
    assert to_tencent_code("CN:000001") == "sz000001"
    assert to_tencent_code("CN:159915") == "sz159915"
    assert to_tencent_code("US:NVDA") == "usNVDA"
    assert to_tencent_code("US:BRK.B") == "usBRK.B"
    assert to_tencent_code("CN:830799") is None  # 北交所暂不支持
    assert to_tencent_code("HK:00700") is None


def test_parse_cn_quotes():
    code_map = {"sh600519": "CN:600519", "sz000001": "CN:000001"}
    quotes = parse_tencent_response(CN_SAMPLE, code_map)
    assert set(quotes) == {"CN:600519", "CN:000001"}

    mt = quotes["CN:600519"]
    assert mt.price == Decimal("1516.44")
    assert mt.prev_close == Decimal("1486.40")
    # 腾讯接口对 A 股只返回 4 字以内短名（"XD贵州茅"），这里只验证去掉了 XD(除息) 前缀
    assert mt.name == "贵州茅"
    assert mt.currency == "CNY"
    assert mt.source == "tencent"
    assert mt.quote_ts is not None
    assert mt.quote_ts.astimezone(timezone.utc) == datetime(2026, 12, 18, 8, 14, 53, tzinfo=timezone.utc)

    pa = quotes["CN:000001"]
    assert pa.price == Decimal("11.70")
    assert pa.prev_close == Decimal("11.78")


def test_parse_us_quotes():
    code_map = {"usnvda": "US:NVDA"}
    quotes = parse_tencent_response(US_SAMPLE, code_map)
    assert set(quotes) == {"US:NVDA"}
    nvda = quotes["US:NVDA"]
    assert nvda.price == Decimal("141.22")
    assert nvda.prev_close == Decimal("137.77")
    assert nvda.name == "英伟达"
    assert nvda.currency == "USD"
    # 纽约时间 16:00:02 → 冬令时 UTC-5 → 21:00:02 UTC
    assert nvda.quote_ts is not None
    assert nvda.quote_ts.astimezone(timezone.utc) == datetime(2026, 12, 18, 21, 0, 2, tzinfo=timezone.utc)


def test_unknown_code_ignored():
    quotes = parse_tencent_response(CN_SAMPLE, {})
    assert quotes == {}

async def test_fetch_quotes_keeps_us_ticker_case_in_request():
    """回归：腾讯接口对美股代码大小写敏感，请求里必须是 usNVDA 而不是 usnvda。"""
    import httpx

    from app.services.providers.tencent import TencentProvider

    seen_urls: list[str] = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen_urls.append(str(request.url))
        return httpx.Response(200, content=US_SAMPLE.encode("gbk"))

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        provider = TencentProvider(client)
        quotes = await provider.fetch_quotes(["US:NVDA", "CN:600519"])
    assert quotes["US:NVDA"].price == Decimal("141.22")
    assert len(seen_urls) == 1
    assert "usNVDA" in seen_urls[0] and "usnvda" not in seen_urls[0]
    assert "sh600519" in seen_urls[0]
