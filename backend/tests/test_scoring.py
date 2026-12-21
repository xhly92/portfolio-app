"""确定性体检引擎单测。"""
from __future__ import annotations

from decimal import Decimal

from app.services.scoring import WeightItem, evaluate


def w(symbol, name, asset_type, market, sector, weight) -> WeightItem:
    return WeightItem(symbol, name, asset_type, market, sector, Decimal(str(weight)))


def codes(result) -> list[str]:
    return [x.code for x in result.warnings]


def test_empty_portfolio_has_no_score():
    result = evaluate([])
    assert result.score is None
    assert result.grade is None
    assert result.warnings == []


def test_diversified_portfolio_scores_100():
    items = [
        w("US:NVDA", "英伟达", "STOCK", "US", "科技", 15),
        w("CN:600519", "贵州茅台", "STOCK", "CN", "消费", 20),
        w("US:QQQ", "纳指100ETF", "ETF", "US", "宽基指数", 25),
        w("US:TLT", "20年美债ETF", "ETF", "US", "债券", 25),
        w("CN:510300", "沪深300ETF", "ETF", "CN", "宽基指数", 15),
    ]
    result = evaluate(items)
    assert result.warnings == []
    assert result.score == 100
    assert result.grade == "A"


def test_single_stock_over_25_triggers_red_and_scales_with_excess():
    # 30% → 10 + 2*floor((30-25)/5) = 12；其余用债券 ETF 填满，避免触发其它规则
    items = [
        w("US:NVDA", "英伟达", "STOCK", "US", "科技", 30),
        w("US:TLT", "20年美债ETF", "ETF", "US", "债券", 30),
        w("US:QQQ", "纳指100ETF", "ETF", "US", "宽基指数", 25),
        w("CN:510300", "沪深300ETF", "ETF", "CN", "宽基指数", 15),
    ]
    result = evaluate(items)
    assert codes(result) == ["SINGLE_STOCK_CONCENTRATION"]
    assert result.warnings[0].level == "red"
    assert result.warnings[0].deducted == 12
    assert result.score == 88
    assert result.grade == "A"


def test_etf_is_exempt_from_single_stock_and_non_industry_sectors():
    # 宽基指数 ETF、债券 ETF 占比高都不算"单只个股"或"单一行业"集中
    items = [
        w("US:QQQ", "纳指100ETF", "ETF", "US", "宽基指数", 35),
        w("CN:510300", "沪深300ETF", "ETF", "CN", "宽基指数", 25),
        w("US:TLT", "美债ETF", "ETF", "US", "债券", 40),
    ]
    result = evaluate(items)
    assert result.warnings == []
    assert result.score == 100


def test_single_stock_deduction_capped_at_20():
    items = [w("US:NVDA", "英伟达", "STOCK", "US", "科技", 60), w("US:TLT", "美债ETF", "ETF", "US", "债券", 40)]
    result = evaluate(items)
    single = [x for x in result.warnings if x.code == "SINGLE_STOCK_CONCENTRATION"]
    assert len(single) == 1 and single[0].deducted == 20  # 10+2*7=24 → 封顶 20
    # 同时触发 单一行业(科技 60% → 10 + 2*floor(20/10) = 14) 与 单一市场(美股 100% → 8)
    assert "SECTOR_CONCENTRATION" in codes(result)
    assert "MARKET_CONCENTRATION" in codes(result)
    assert result.score == 100 - 20 - 14 - 8


def test_multiple_single_stock_offenders_rule_cap_30():
    items = [
        w("US:A", "A", "STOCK", "US", "科技", 32),  # 10+2*1 = 12
        w("US:B", "B", "STOCK", "US", "消费", 30),  # 10+2*1 = 12
        w("US:C", "C", "STOCK", "US", "医药", 28),  # 10+2*0 = 10
        w("US:TLT", "美债ETF", "ETF", "US", "债券", 10),
    ]
    result = evaluate(items)
    single = [x for x in result.warnings if x.code == "SINGLE_STOCK_CONCENTRATION"]
    assert len(single) == 3
    assert sum(x.deducted for x in single) == 30  # 12+12+10=34 → 规则封顶 30


def test_sector_concentration_red():
    items = [
        w("US:A", "A", "STOCK", "US", "科技", 25),
        w("US:B", "B", "STOCK", "US", "科技", 20),
        w("US:TLT", "美债ETF", "ETF", "US", "债券", 35),
        w("CN:510300", "沪深300ETF", "ETF", "CN", "宽基指数", 20),
    ]
    result = evaluate(items)
    sector = [x for x in result.warnings if x.code == "SECTOR_CONCENTRATION"]
    assert len(sector) == 1
    assert sector[0].level == "red"
    assert sector[0].deducted == 10  # 45% → 10 + 2*floor(5/10) = 10
    assert set(sector[0].symbols) == {"US:A", "US:B"}
    # 市场：US = 25+20+35 = 80% 不触发；债券 35% OK
    assert "MARKET_CONCENTRATION" not in codes(result)


def test_unclassified_sector_excluded_from_sector_rule():
    items = [
        w("US:X", "某公司", "STOCK", "US", "其他", 22),
        w("CN:Y", "某公司", "STOCK", "CN", "其他", 22),
        w("US:Z", "某公司", "STOCK", "US", "其他", 22),
        w("US:TLT", "美债ETF", "ETF", "US", "债券", 34),
    ]
    result = evaluate(items)
    assert "SECTOR_CONCENTRATION" not in codes(result)


def test_market_concentration_yellow():
    items = [
        w("US:NVDA", "英伟达", "STOCK", "US", "科技", 20),
        w("US:QQQ", "纳指100ETF", "ETF", "US", "宽基指数", 30),
        w("US:TLT", "美债ETF", "ETF", "US", "债券", 36),
        w("CN:510300", "沪深300ETF", "ETF", "CN", "宽基指数", 14),
    ]
    result = evaluate(items)
    market = [x for x in result.warnings if x.code == "MARKET_CONCENTRATION"]
    assert len(market) == 1
    assert market[0].level == "yellow"
    assert market[0].deducted == 8
    assert "86.0%" in market[0].message


def test_defensive_assets_low_yellow():
    items = [
        w("US:QQQ", "纳指100ETF", "ETF", "US", "宽基指数", 60),
        w("CN:510300", "沪深300ETF", "ETF", "CN", "宽基指数", 35),
        w("US:TLT", "美债ETF", "ETF", "US", "债券", 5),
    ]
    result = evaluate(items)
    assert codes(result) == ["DEFENSIVE_ASSETS_LOW"]
    assert result.warnings[0].level == "yellow"
    assert result.score == 92


def test_score_never_below_zero_with_extreme_config():
    from dataclasses import replace

    from app.services.scoring import DEFAULT_CONFIG

    cfg = replace(DEFAULT_CONFIG, market_deduct=60, defensive_deduct=60, sector_base_deduct=60)
    items = [w("US:NVDA", "英伟达", "STOCK", "US", "科技", 100)]
    result = evaluate(items, cfg)
    assert result.score == 0  # 扣分超过 100 时钳制为 0
    assert result.grade == "D"


def test_grade_boundaries():
    from app.services.scoring import grade_for

    assert grade_for(100) == ("A", "优秀")
    assert grade_for(85) == ("A", "优秀")
    assert grade_for(84) == ("B", "良好")
    assert grade_for(70) == ("B", "良好")
    assert grade_for(69) == ("C", "一般")
    assert grade_for(55) == ("C", "一般")
    assert grade_for(54) == ("D", "需关注")
    assert grade_for(0) == ("D", "需关注")