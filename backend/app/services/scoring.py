"""确定性组合体检引擎（0 幻觉、0 Token 成本）。

规则（初始 100 分起扣，结果钳制在 0-100）：
R1 单只个股集中度：非 ETF 单只股票权重 > 25% → 红灯，扣 10 分，每超 5 个百分点再扣 2 分（单只最多扣 20，本规则合计最多扣 30）
R2 单一市场暴露：A 股或美股单一市场权重 > 85% → 黄灯，扣 8 分
R3 单一行业集中度：单一行业权重 > 40% → 红灯，扣 10 分，每超 10 个百分点再扣 2 分（单行业最多扣 15）；
   「其他/未分类」、宽基指数、债券不属于行业，不参与 R3
R4 防御资产缺失：债券类资产权重 < 10% → 黄灯，扣 8 分
"""
from __future__ import annotations

from dataclasses import dataclass, field
from decimal import Decimal, ROUND_FLOOR

from .sector import DEFENSIVE_SECTORS, SECTOR_OTHER

MARKET_LABELS = {"CN": "A股", "US": "美股"}
# 「其他/未分类」以及宽基指数、债券这类非行业分类不参与 R3 行业集中度统计
UNCLASSIFIED_SECTORS = frozenset({None, "", SECTOR_OTHER, "未分类", "宽基指数", "债券"})


@dataclass(frozen=True)
class ScoringConfig:
    single_stock_threshold: Decimal = Decimal("25")
    single_stock_base_deduct: int = 10
    single_stock_step: Decimal = Decimal("5")
    single_stock_step_deduct: int = 2
    single_stock_max_deduct: int = 20
    single_stock_rule_cap: int = 30

    market_threshold: Decimal = Decimal("85")
    market_deduct: int = 8

    sector_threshold: Decimal = Decimal("40")
    sector_base_deduct: int = 10
    sector_step: Decimal = Decimal("10")
    sector_step_deduct: int = 2
    sector_max_deduct: int = 15

    defensive_min: Decimal = Decimal("10")
    defensive_deduct: int = 8


DEFAULT_CONFIG = ScoringConfig()


@dataclass(slots=True)
class WeightItem:
    symbol_key: str
    name: str
    asset_type: str  # STOCK / ETF
    market: str  # CN / US
    sector: str | None
    weight: Decimal  # 百分比权重，0-100


@dataclass(slots=True)
class WarningItem:
    code: str
    level: str  # red / yellow
    title: str
    message: str
    symbols: list[str]
    deducted: int

    def to_dict(self) -> dict:
        return {
            "code": self.code,
            "level": self.level,
            "title": self.title,
            "message": self.message,
            "symbols": self.symbols,
            "deducted": self.deducted,
        }


@dataclass(slots=True)
class HealthResult:
    score: int | None
    grade: str | None
    grade_label: str | None
    warnings: list[WarningItem] = field(default_factory=list)


def grade_for(score: int) -> tuple[str, str]:
    if score >= 85:
        return "A", "优秀"
    if score >= 70:
        return "B", "良好"
    if score >= 55:
        return "C", "一般"
    return "D", "需关注"


def _steps_over(value: Decimal, threshold: Decimal, step: Decimal) -> int:
    if value <= threshold:
        return 0
    return int(((value - threshold) / step).to_integral_value(rounding=ROUND_FLOOR))


def evaluate(items: list[WeightItem], config: ScoringConfig = DEFAULT_CONFIG) -> HealthResult:
    if not items:
        return HealthResult(score=None, grade=None, grade_label=None, warnings=[])

    warnings: list[WarningItem] = []

    # R1 单只个股集中度
    stock_offenders = sorted(
        (i for i in items if i.asset_type != "ETF" and i.weight > config.single_stock_threshold),
        key=lambda i: i.weight,
        reverse=True,
    )
    r1_applied = 0
    for item in stock_offenders:
        raw = config.single_stock_base_deduct + config.single_stock_step_deduct * _steps_over(
            item.weight, config.single_stock_threshold, config.single_stock_step
        )
        raw = min(raw, config.single_stock_max_deduct)
        deducted = max(0, min(raw, config.single_stock_rule_cap - r1_applied))
        r1_applied += deducted
        warnings.append(
            WarningItem(
                code="SINGLE_STOCK_CONCENTRATION",
                level="red",
                title="单一个股集中度偏高",
                message=(
                    f"{item.name}（{item.symbol_key.split(':', 1)[1]}）占组合 {item.weight:.1f}%，"
                    f"超过 {config.single_stock_threshold:.0f}% 的单一个股警戒线"
                ),
                symbols=[item.symbol_key],
                deducted=deducted,
            )
        )

    # R2 单一市场暴露
    market_weights: dict[str, Decimal] = {}
    for item in items:
        market_weights[item.market] = market_weights.get(item.market, Decimal("0")) + item.weight
    if market_weights:
        top_market, top_weight = max(market_weights.items(), key=lambda kv: kv[1])
        if top_weight > config.market_threshold:
            warnings.append(
                WarningItem(
                    code="MARKET_CONCENTRATION",
                    level="yellow",
                    title="单一市场暴露过高",
                    message=(
                        f"{MARKET_LABELS.get(top_market, top_market)}占组合 {top_weight:.1f}%，"
                        f"超过 {config.market_threshold:.0f}%，跨市场分散度不足"
                    ),
                    symbols=[],
                    deducted=config.market_deduct,
                )
            )

    # R3 单一行业集中度
    sector_weights: dict[str, Decimal] = {}
    for item in items:
        if item.sector in UNCLASSIFIED_SECTORS:
            continue
        sector_weights[item.sector] = sector_weights.get(item.sector, Decimal("0")) + item.weight  # type: ignore[index]
    sector_offenders = sorted(
        ((s, w) for s, w in sector_weights.items() if w > config.sector_threshold),
        key=lambda kv: kv[1],
        reverse=True,
    )
    for sector, weight in sector_offenders:
        deducted = min(
            config.sector_max_deduct,
            config.sector_base_deduct
            + config.sector_step_deduct * _steps_over(weight, config.sector_threshold, config.sector_step),
        )
        warnings.append(
            WarningItem(
                code="SECTOR_CONCENTRATION",
                level="red",
                title="单一行业过度集中",
                message=f"「{sector}」行业占组合 {weight:.1f}%，超过 {config.sector_threshold:.0f}% 的行业集中度警戒线",
                symbols=[i.symbol_key for i in items if i.sector == sector],
                deducted=deducted,
            )
        )

    # R4 防御资产缺失
    defensive_weight = sum((i.weight for i in items if i.sector in DEFENSIVE_SECTORS), Decimal("0"))
    if defensive_weight < config.defensive_min:
        warnings.append(
            WarningItem(
                code="DEFENSIVE_ASSETS_LOW",
                level="yellow",
                title="防御资产不足",
                message=(
                    f"债券类防御资产占组合 {defensive_weight:.1f}%，低于 {config.defensive_min:.0f}% 的建议下限，"
                    "组合波动可能偏高"
                ),
                symbols=[],
                deducted=config.defensive_deduct,
            )
        )

    total_deduct = sum(w.deducted for w in warnings)
    score = max(0, min(100, 100 - total_deduct))
    grade, grade_label = grade_for(score)
    level_order = {"red": 0, "yellow": 1}
    warnings.sort(key=lambda w: (level_order.get(w.level, 2), -w.deducted))
    return HealthResult(score=score, grade=grade, grade_label=grade_label, warnings=warnings)