"""SmartBox 搜索解析器单测（转义格式来自真实响应）。"""
from __future__ import annotations

from app.services.search_service import parse_smartbox_response

CN_SAMPLE = r'v_hint="sh~600519~\u8d35\u5dde\u8305\u53f0~gzmt~GP-A^sz~399300~\u6caa\u6df1300~hs300~ZS^sz~000001~\u5e73\u5b89\u94f6\u884c~payh~GP-A^sh~510300~\u6caa\u6df1300ETF\u534e\u6cf0\u67cf\u745e~hs300etfhtbr~ETF"'

US_SAMPLE = (
    r'v_hint="sz~300029~\u5929\u9f99\u9000~tlt~GP-A^us~tlt.oq~20\u5e74\u671f\u4ee5\u4e0a\u7f8e\u56fd\u56fd\u503aetfishares~20nqysmggzetfishares~GP'
    r'^us~aapl.oq~Apple~apple~GP^us~brk.b~Berkshire Hathaway~berkshire~GP"'
)

EMPTY_SAMPLE = 'v_hint="N"'


def test_parse_cn_hits_filters_index_and_maps_types():
    hits = parse_smartbox_response(CN_SAMPLE)
    keys = [h.symbol_key for h in hits]
    assert "CN:600519" in keys
    assert "CN:510300" in keys
    assert "CN:399300" not in keys  # 指数(ZS)被过滤

    moutai = next(h for h in hits if h.symbol_key == "CN:600519")
    assert moutai.name == "贵州茅台"
    assert moutai.pinyin == "gzmt"
    assert moutai.asset_type == "STOCK"
    assert moutai.currency == "CNY"

    etf = next(h for h in hits if h.symbol_key == "CN:510300")
    assert etf.asset_type == "ETF"


def test_parse_us_hits_strips_exchange_suffix():
    hits = parse_smartbox_response(US_SAMPLE)
    by_key = {h.symbol_key: h for h in hits}
    assert "CN:300029" in by_key  # A 股结果保留
    assert "US:TLT" in by_key
    assert by_key["US:TLT"].asset_type == "ETF"  # 名称含 etf
    assert by_key["US:AAPL"].name == "Apple"
    assert by_key["US:AAPL"].asset_type == "STOCK"
    assert by_key["US:BRK.B"].asset_type == "STOCK"  # .B 不是交易所后缀，保留


def test_empty_hint():
    assert parse_smartbox_response(EMPTY_SAMPLE) == []
    assert parse_smartbox_response("") == []