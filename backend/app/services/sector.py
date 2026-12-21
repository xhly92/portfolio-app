"""行业/板块分类（启发式）。

免费行情接口不返回行业字段，V1.0 采用「内置映射 + 名称关键词」的启发式分类：
- 美股：常见标的直接查表；
- A 股：按证券名称关键词归类；
- ETF：按基金名称关键词归类（债券 / 商品 / 宽基指数 / 红利策略 / 行业主题）。

分类结果写入 assets.sector，用户可通过 PATCH /api/v1/assets/{symbol_key} 手动覆盖（sector_source=manual）。
未命中任何规则时归为「其他」，「其他」不参与单一行业集中度预警。
"""
from __future__ import annotations

SECTOR_OTHER = "其他"
SECTOR_BOND = "债券"
SECTOR_COMMODITY = "商品"
SECTOR_BROAD = "宽基指数"
SECTOR_DIVIDEND = "红利策略"
SECTOR_TECH = "科技"
SECTOR_CONSUMER = "消费"
SECTOR_HEALTHCARE = "医药"
SECTOR_FINANCIAL = "金融"
SECTOR_ENERGY_MATERIALS = "能源与材料"
SECTOR_INDUSTRIAL = "工业制造"
SECTOR_UTILITIES_REALESTATE = "公用事业与地产"

US_SECTOR_MAP: dict[str, str] = {}
for _sector, _tickers in {
    SECTOR_TECH: "NVDA AAPL MSFT GOOGL GOOG META AVGO AMD TSM ORCL CRM ADBE NFLX QCOM INTC MU AMAT LRCX KLAC "
    "PLTR SMCI ARM ASML SNOW NOW PANW CRWD SHOP UBER ADSK TXN ADI NXPI MRVL DELL HPE IBM CSCO SAP "
    "BIDU TME SPOT ROKU DDOG MDB ZS OKTA TEAM WDAY VEEV ANET MCHP ON",
    SECTOR_CONSUMER: "AMZN TSLA WMT COST HD MCD NKE SBUX PG KO PEP PM MO TGT LOW BKNG ABNB LULU EL DIS "
    "BABA PDD JD NIO XPEV LI TCOM MELI F GM RIVN LCID",
    SECTOR_HEALTHCARE: "LLY UNH JNJ PFE MRK ABBV TMO ABT AMGN GILD CVS DHR BMY MRNA ISRG VRTX REGN",
    SECTOR_FINANCIAL: "JPM BAC WFC GS MS C V MA AXP BLK SCHW COF PYPL COIN BRK.B BRK.A",
    SECTOR_ENERGY_MATERIALS: "XOM CVX COP SLB EOG OXY LIN SHW FCX NEM DOW MPC PSX VLO",
    SECTOR_INDUSTRIAL: "BA CAT GE HON UPS UNP RTX LMT NOC DE MMM FDX ETN EMR",
    SECTOR_UTILITIES_REALESTATE: "NEE DUK SO D AEP EXC T VZ TMUS AMT PLD SPG O",
}.items():
    for _t in _tickers.split():
        US_SECTOR_MAP[_t] = _sector

# A 股常见标的直接查表（名称里往往不含行业关键词，如「贵州茅台」没有「酒」字）
CN_SECTOR_MAP: dict[str, str] = {
    "600519": SECTOR_CONSUMER,  # 贵州茅台
    "000858": SECTOR_CONSUMER,  # 五粮液
    "000568": SECTOR_CONSUMER,  # 泸州老窖
    "600809": SECTOR_CONSUMER,  # 山西汾酒
    "000333": SECTOR_CONSUMER,  # 美的集团
    "000651": SECTOR_CONSUMER,  # 格力电器
    "603288": SECTOR_CONSUMER,  # 海天味业
    "601888": SECTOR_CONSUMER,  # 中国中免
    "600887": SECTOR_CONSUMER,  # 伊利股份
    "601318": SECTOR_FINANCIAL,  # 中国平安
    "600036": SECTOR_FINANCIAL,  # 招商银行
    "601398": SECTOR_FINANCIAL,  # 工商银行
    "600030": SECTOR_FINANCIAL,  # 中信证券
    "000001": SECTOR_FINANCIAL,  # 平安银行
    "300750": SECTOR_INDUSTRIAL,  # 宁德时代
    "002594": SECTOR_INDUSTRIAL,  # 比亚迪
    "601899": SECTOR_ENERGY_MATERIALS,  # 紫金矿业
    "600309": SECTOR_ENERGY_MATERIALS,  # 万华化学
    "601857": SECTOR_ENERGY_MATERIALS,  # 中国石油
    "600028": SECTOR_ENERGY_MATERIALS,  # 中国石化
    "601088": SECTOR_ENERGY_MATERIALS,  # 中国神华
    "600900": SECTOR_UTILITIES_REALESTATE,  # 长江电力
    "600276": SECTOR_HEALTHCARE,  # 恒瑞医药
    "603259": SECTOR_HEALTHCARE,  # 药明康德
    "300760": SECTOR_HEALTHCARE,  # 迈瑞医疗
}

# 顺序即优先级（先命中先返回）
STOCK_KEYWORD_RULES: list[tuple[str, tuple[str, ...]]] = [
    (SECTOR_HEALTHCARE, ("药", "医", "生物", "疫苗", "健康")),
    (SECTOR_FINANCIAL, ("银行", "证券", "保险", "信托", "期货")),
    (SECTOR_TECH, ("科技", "电子", "半导体", "芯", "软件", "信息", "通信", "网络", "计算机", "智能", "数据", "传媒", "光电", "激光")),
    (SECTOR_CONSUMER, ("酒", "食品", "乳", "饮料", "农业", "牧", "养殖", "种业", "家电", "旅游", "酒店", "餐饮", "零售", "百货", "超市", "服装", "纺织", "文娱")),
    (SECTOR_ENERGY_MATERIALS, ("煤", "石油", "油气", "能源", "化工", "化学", "钢铁", "有色", "铝", "铜", "锂", "稀土", "矿", "水泥", "建材", "黄金")),
    (SECTOR_INDUSTRIAL, ("重工", "机械", "军工", "航空", "航天", "船舶", "汽车", "电气", "装备", "制造", "工程")),
    (SECTOR_UTILITIES_REALESTATE, ("电力", "水务", "燃气", "环保", "地产", "置业", "城建", "高速", "港口", "机场", "铁路")),
]

ETF_KEYWORD_RULES: list[tuple[str, tuple[str, ...]]] = [
    (SECTOR_BOND, ("债",)),
    (SECTOR_COMMODITY, ("黄金", "白银", "豆粕", "原油", "能源化工", "有色", "商品")),
    (SECTOR_DIVIDEND, ("红利", "股息")),
    (SECTOR_BROAD, (
        "沪深300", "上证50", "上证180", "中证500", "中证1000", "中证2000", "中证A500", "中证A50", "A500",
        "创业板", "科创50", "科创100", "科创综指", "北证50", "纳指", "纳斯达克", "标普", "道琼斯", "恒生",
        "恒指", "MSCI", "全指", "宽基", "上证综指", "深证100", "中证100", "中证800", "1000ETF", "500ETF", "300ETF",
    )),
]

DEFENSIVE_SECTORS = frozenset({SECTOR_BOND})


def classify_sector(symbol_key: str, name: str | None, asset_type: str) -> str:
    market, _, symbol = symbol_key.partition(":")
    name = name or ""
    lower_name = name.lower()
    if market == "US" and symbol.upper() in US_SECTOR_MAP:
        return US_SECTOR_MAP[symbol.upper()]
    if market == "CN" and asset_type != "ETF" and symbol in CN_SECTOR_MAP:
        return CN_SECTOR_MAP[symbol]
    if asset_type == "ETF":
        for sector, keywords in ETF_KEYWORD_RULES:
            if any(k in name for k in keywords):
                return sector
        for sector, keywords in STOCK_KEYWORD_RULES:
            if any(k in name for k in keywords):
                return sector
        return SECTOR_OTHER
    for sector, keywords in STOCK_KEYWORD_RULES:
        if any(k in name for k in keywords):
            return sector
    return SECTOR_OTHER


def guess_asset_type(symbol_key: str, name: str | None) -> str:
    """在只有名称、没有类型信息时（例如直接通过行情接口新增标的）推断股票/ETF。"""
    market, _, symbol = symbol_key.partition(":")
    if market == "CN" and len(symbol) == 6 and symbol.isdigit():
        # 沪市 5 开头 / 深市 1 开头为场内基金
        if symbol[0] == "5" or symbol[0] == "1":
            return "ETF"
        return "STOCK"
    name = (name or "").lower()
    if "etf" in name or "基金" in name or "指数" in name:
        return "ETF"
    return "STOCK"