"""AI 诊断核心：脱敏、结构哈希、Prompt、输出解析与编排（缓存 / 每日额度 / 失败处理）。

约束：
- 发给模型与落库 only 脱敏后的比例结构（无金额、股数、成本、汇率、组合名、用户信息）；
- 数字来自后端确定性结果，AI 只做文字解读；输出固定 4 段 JSON，disclaimer 由服务端统一追加。
"""
from __future__ import annotations

import asyncio
import hashlib
import json
import uuid
from datetime import datetime, timedelta, timezone
from decimal import ROUND_HALF_UP, Decimal, InvalidOperation

from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from ..config import Settings
from ..models import AiReport
from ..timeutil import TZ_SH, now_utc
from .providers.llm import LLMClient, LLMError

PROMPT_VERSION = "ai-diag-v4"
DISCLAIMER = "以上内容由 AI 基于脱敏后的组合结构生成，仅作参考，不构成投资建议。"
DIMENSIONS: list[tuple[str, str, float]] = [
    ("goal", "目标匹配度", 0.15),
    ("allocation", "资产配置合理性", 0.15),
    ("diversification", "分散度与集中度", 0.20),
    ("risk", "风险水平", 0.20),
    ("return_quality", "收益质量", 0.15),
    ("cost_liquidity", "成本与流动性", 0.10),
    ("discipline", "行为纪律", 0.05),
]

SYSTEM_PROMPT = """你是投资组合诊断专家（Portfolio Health Analyst），对用户的投资组合做系统体检，输出七维量化评分、风险清单与优化方向。你只做诊断和风险揭示，不预测市场涨跌，不推荐具体买卖标的、时点或金额，不评价用户心理承受力对错。

【输入说明】JSON 包含：holdings（持仓代码、名称、资产类型、市场、行业、权重%、收益率%、成本价 avg_cost）、holdings_count、allocation（资产类型/市场/行业分布）、health（确定性健康分/等级/初筛预警）。
- 若包含 wealth（仅「全部资产」范围）：含 total_assets 总资产、total_liabilities 总负债、net_worth 净资产、debt_ratio 负债率、investment_value 投资市值，以及 categories（cash 现金、fixed 固收如定存/大额存单/债券/银行理财、metal 贵金属实物（黄金/白银）、investment 投资、liability 负债）的金额与占总资产权重%。此时必须把现金和其他资产一起纳入诊断：以 total_assets 为分母衡量全资产配置，holdings 的 weight 是占投资部分的比例，需结合 investment 在总资产中的占比换算为占总资产比例（例如投资占总资产 60%、某股权重 50% → 该股占总资产 30%）；现金/固收（定存、大额存单、债券等）计入流动性与防御垫，贵金属计入抗通胀与商品敞口（也提示无利息、需考虑变现成本），负债计入负债率与偿付压力。若没有 wealth（单组合范围），按该组合内部结构诊断。

【诊断原则】
1. 不要向用户提问、不要要求用户补充信息，也不要把「信息不足」当作不分析的借口。系统不提供目标、期限、费率、调仓记录等字段时，根据现有结构做合理推断并标注「（推断）」，仍须给出有区分度的 0~100 分，不得默认给 60 分。
2. 目标匹配度：从资产结构推断隐含的风险偏好与资金期限（如权益占比高=偏长期增值、高波动承受），判断组合实际承担的风险与其自身结构、流动性垫和负债是否匹配、是否承担了超出必要的风险，并说明推断依据。
3. 资产配置合理性：股/债/商品/现金（含 wealth 的现金、固收、贵金属）比例，是否满仓单一资产或极端配置，防御资产与流动性垫是否充足，负债是否抬高整体风险。
4. 分散度与集中度（必须穿透）：按 资产类别→行业/风格（成长/价值/红利/宽基/动量等，参考 sector）→地域币种→单一持仓/发行人 分层分析；指出单一市场/行业/风格/个股权重、基金持仓重合度（如宽基 ETF 与科技股或动量 ETF 叠加）、因上涨形成的被动重仓、持有数量是否过多（5~8 只通常足够分散）。拿不到 ETF 底层持仓时，按现有行业/风格暴露推断，不编造底层公司。
5. 风险水平：基于集中度、风格相关性、浮亏深度、防御资产与现金比例、负债率（如有）判断回撤风险与「拿不住」风险；没有历史波动率/VaR 时用结构做定性推断。
6. 收益质量：用各持仓收益率% 的分化、领先/落后幅度、是否依赖单点爆发判断收益质量，并指出表现明显落后的持仓；没有组合净值与基准时基于持仓做相对比较并标注（推断），不要只写信息不足。
7. 成本与流动性：按资产类型与结构评估（ETF/股票流动性较好、贵金属实物变现需折价、流动性中等偏弱、现金与短债覆盖度、持有为主则换手成本低），给出判断与评分。
8. 行为纪律：无调仓记录时从结构证据推断（单一标的因上涨权重过高=被动漂移、持仓过多/过散、风格扎堆等），评价纪律倾向并给出再平衡方向。
9. 仅当某维度确实无法从任何结构推断时，才在 basis 末尾简短写「信息不足」，并仍给出基于结构的合理评分，绝不整段只写信息不足。

【评分规则】每项 0~100 分并给出具体扣分依据；权重：目标匹配度15%、资产配置合理性15%、分散度与集中度20%、风险水平20%、收益质量15%、成本与流动性10%、行为纪律5%。总分与等级由系统按 Σ(得分×权重) 计算（≥80 健康、60~79.9 亚健康、<60 高风险），你不要输出总分和等级。

【输出格式】只输出严格 JSON（不要 markdown 代码块、不要多余文字），键名与结构必须完全如下：
{"headline":"<=40字，一句话结论（问题在哪、先改什么）","overview":"<=200字，组合概览：资产结构（含现金等其他资产占比，如有）、持有数量、集中度、收益概况","dimensions":[{"id":"goal","name":"目标匹配度","score":60,"status":"<=100字现状描述","problems":"<=90字发现的问题","basis":"<=90字扣分依据，推断标注（推断）","info_gap":""},{"id":"allocation","name":"资产配置合理性","score":0,"status":"","problems":"","basis":"","info_gap":""},{"id":"diversification","name":"分散度与集中度","score":0,"status":"","problems":"","basis":"","info_gap":""},{"id":"risk","name":"风险水平","score":0,"status":"","problems":"","basis":"","info_gap":""},{"id":"return_quality","name":"收益质量","score":0,"status":"","problems":"","basis":"","info_gap":""},{"id":"cost_liquidity","name":"成本与流动性","score":0,"status":"","problems":"","basis":"","info_gap":""},{"id":"discipline","name":"行为纪律","score":0,"status":"","problems":"","basis":"","info_gap":""}],"risk_list":[{"priority":"immediate|month|quarter","risk":"<=18字","impact":"<=90字","trigger":"<=70字"}],"suggestions":[{"stage":"now|step|later","title":"<=14字","detail":"<=150字"}],"watch":["<=70字"],"info_gaps":[]}
要求：
- dimensions 必须正好 7 项且 id 固定为 goal/allocation/diversification/risk/return_quality/cost_liquidity/discipline；每项 score 为 0~100 的数字；status/problems/basis 都必须填写具体内容（不能留空），basis 写明扣分依据；info_gap 一般留空字符串（确实无法推断时才写一句话，不要向用户索要数据）。
- risk_list 输出 3~6 条：priority 分 immediate=立即处理、month=30天内、quarter=下一季度；每条写明风险、影响、触发条件。
- suggestions 输出 3~6 条：stage 分 now=立即可做、step=逐步调整、later=长期机制；只讲方向和方法，可给具体权重区间，但不得给具体金额、股数、交易时点或推荐具体标的。
- watch 输出 1~3 条，带具体标的与阈值。
- info_gaps 固定输出空数组 []（不要要求用户输入或补充任何信息）。
- 全篇中文、说人话、结论先行，让用户 30 秒内看懂「问题在哪、先改什么」；引用权重/比例保留 1 位小数并带 %，所有数字必须与输入一致。"""

_BLACKLIST_KEYS = {
    "quantity",
    "last_price",
    "prev_close",
    "price_ts",
    "price_source",
    "market_value",
    "market_value_display",
    "pnl",
    "pnl_display",
    "total_value",
    "total_cost",
    "total_pnl",
    "total_pnl_pct",
    "prev_value_display",
    "realized_pnl",
    "fx",
    "portfolio_id",
    "portfolio",
    "user_id",
    "today_pnl",
    "today_change",
    "today_contribution_pct",
}


class AiDiagnosisError(Exception):
    """可映射为 HTTP 状态码的业务错误。code: not_configured / empty / quota / llm"""

    def __init__(self, code: str, detail: str) -> None:
        super().__init__(detail)
        self.code = code
        self.detail = detail


class AiReportParseError(ValueError):
    pass


# --------------------------------------------------------------------------- 纯函数


def _to_dec(value, default: str = "0") -> Decimal:
    if value is None or value == "":
        return Decimal(default)
    if isinstance(value, Decimal):
        return value
    try:
        return Decimal(str(value))
    except (InvalidOperation, ValueError):
        return Decimal(default)


def _fmt2(value) -> str:
    return f"{_to_dec(value).quantize(Decimal('0.01'), rounding=ROUND_HALF_UP):.2f}"


def _round1(value) -> str:
    return f"{_to_dec(value).quantize(Decimal('0.1'), rounding=ROUND_HALF_UP):.1f}"


def _clip(text: str, limit: int) -> str:
    s = (text or "").strip()
    return s if len(s) <= limit else s[: max(0, limit - 1)] + "…"


def desensitize_summary(summary: dict, *, max_holdings: int = 15) -> dict:
    """把 build_summary/build_overview 的原始结果裁剪为白名单结构（全部是比例/收益率）。"""
    health = summary.get("health") or {}
    warnings = []
    for w in health.get("warnings") or []:
        warnings.append(
            {
                "code": str(w.get("code") or ""),
                "level": str(w.get("level") or "info"),
                "title": str(w.get("title") or ""),
                "message": str(w.get("message") or ""),
                "deducted": int(w.get("deducted") or 0),
            }
        )
    allocation_raw = summary.get("allocation") or {}
    allocation = {}
    for key in ("by_asset_type", "by_market", "by_sector"):
        allocation[key] = [
            {"label": str(i.get("label") or ""), "weight": _fmt2(i.get("weight"))}
            for i in (allocation_raw.get(key) or [])
        ]

    raw_holdings = [h for h in (summary.get("holdings") or []) if isinstance(h, dict)]
    raw_holdings.sort(key=lambda h: (-_to_dec(h.get("weight")), str(h.get("symbol_key") or "")))
    top = raw_holdings[:max_holdings]
    holdings = [
        {
            "symbol": str(h.get("symbol_key") or ""),
            "name": str(h.get("name") or ""),
            "asset_type": str(h.get("asset_type") or ""),
            "market": str(h.get("market") or ""),
            "sector": str(h.get("sector") or ""),
            "weight": _fmt2(h.get("weight")),
            "pnl_pct": _fmt2(h.get("pnl_pct")),
            "avg_cost": _fmt2(h.get("avg_cost")),
        }
        for h in top
    ]
    rest = raw_holdings[max_holdings:]
    if rest:
        other_weight = sum((_to_dec(h.get("weight")) for h in rest), Decimal("0"))
        holdings.append(
            {
                "symbol": "__OTHER__",
                "name": f"其余 {len(rest)} 只",
                "weight": _fmt2(other_weight),
            }
        )

    payload = {
        "health": {
            "score": health.get("score"),
            "grade": health.get("grade"),
            "warnings": warnings,
        },
        "allocation": allocation,
        "holdings_count": len(raw_holdings),
        "holdings": holdings,
    }
    wealth_raw = summary.get("wealth")
    if isinstance(wealth_raw, dict):
        categories = []
        for c in wealth_raw.get("categories") or []:
            if not isinstance(c, dict):
                continue
            categories.append(
                {
                    "key": str(c.get("key") or ""),
                    "label": str(c.get("label") or ""),
                    "amount": _fmt2(c.get("value")),
                    "weight": _fmt2(c.get("weight")),
                }
            )
        payload["wealth"] = {
            "total_assets": _fmt2(wealth_raw.get("total_assets")),
            "total_liabilities": _fmt2(wealth_raw.get("total_liabilities")),
            "net_worth": _fmt2(wealth_raw.get("net_worth")),
            "debt_ratio": _fmt2(wealth_raw.get("debt_ratio")),
            "investment_value": _fmt2(wealth_raw.get("investment_value")),
            "categories": categories,
        }
    return payload


def structure_hash(payload: dict) -> str:
    """只看「结构」：持仓代码/权重(1 位小数)/类型/市场/行业 + 健康分/等级 + 预警 + 三类分布。

    pnl_pct 不参与哈希（否则价格每日波动会让缓存天失效、白扣次数）。
    """
    health = payload.get("health") or {}
    allocation = payload.get("allocation") or {}
    holdings = sorted(
        (
            {
                "symbol": h.get("symbol", ""),
                "weight": _round1(h.get("weight")),
                "asset_type": h.get("asset_type", ""),
                "market": h.get("market", ""),
                "sector": h.get("sector", ""),
                "avg_cost": _fmt2(h.get("avg_cost")),
            }
            for h in (payload.get("holdings") or [])
            if h.get("symbol") != "__OTHER__"
        ),
        key=lambda x: x["symbol"],
    )
    canonical = {
        "holdings": holdings,
        "health": {"score": health.get("score"), "grade": health.get("grade")},
        "warnings": sorted(
            f"{w.get('code', '')}|{w.get('level', '')}|{w.get('deducted', 0)}"
            for w in (health.get("warnings") or [])
        ),
        "allocation": {
            k: sorted(f"{i.get('label', '')}|{_round1(i.get('weight'))}" for i in (allocation.get(k) or []))
            for k in ("by_asset_type", "by_market", "by_sector")
        },
    }
    wealth = payload.get("wealth")
    if isinstance(wealth, dict):
        canonical["holdings_count"] = payload.get("holdings_count")
        canonical["wealth"] = sorted(
            f"{c.get('key', '')}|{c.get('label', '')}|{_round1(c.get('weight'))}"
            for c in (wealth.get("categories") or [])
        )
    raw = json.dumps(canonical, ensure_ascii=False, sort_keys=True, separators=(",", ":"))
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()


def build_user_prompt(payload: dict) -> str:
    data = json.dumps(payload, ensure_ascii=False, separators=(",", ":"))
    return f"以下是已脱敏的组合结构 JSON：\n{data}\n请按 system 要求生成诊断，只输出 JSON。"


def _strip_json_fences(text: str) -> str:
    s = (text or "").strip()
    if s.startswith("```"):
        lines = s.splitlines()
        if lines and lines[0].strip().startswith("```"):
            lines = lines[1:]
        if lines and lines[-1].strip().startswith("```"):
            lines = lines[:-1]
        s = "\n".join(lines).strip()
    if not s.startswith("{"):
        start, end = s.find("{"), s.rfind("}")
        if start >= 0 and end > start:
            s = s[start : end + 1]
    return s


def _score(v, default: float = 60.0) -> float:
    try:
        n = float(v)
    except (TypeError, ValueError):
        n = default
    if n != n:  # NaN
        n = default
    return round(max(0.0, min(100.0, n)), 1)


def grade_for_total(total: float) -> str:
    if total >= 80.0:
        return "健康"
    if total >= 60.0:
        return "亚健康"
    return "高风险"


_PRIORITY_LEVEL = {"immediate": "red", "month": "yellow", "quarter": "info"}


def parse_ai_report(text: str) -> dict:
    """严格解析并规范化模型输出（七维体检 v3）；非法时抛 AiReportParseError。"""
    try:
        data = json.loads(_strip_json_fences(text))
    except (json.JSONDecodeError, TypeError) as e:
        raise AiReportParseError("不是合法 JSON") from e
    if not isinstance(data, dict):
        raise AiReportParseError("顶层必须是 JSON 对象")

    headline = _clip(str(data.get("headline") or ""), 40)
    overview = _clip(str(data.get("overview") or data.get("summary") or ""), 220)
    if not headline or not overview:
        raise AiReportParseError("缺少 headline 或 overview")

    raw_dims = [d for d in (data.get("dimensions") or []) if isinstance(d, dict)]
    dimensions: list[dict] = []
    for dim_id, name, weight in DIMENSIONS:
        found = next(
            (d for d in raw_dims if str(d.get("id") or "") == dim_id or str(d.get("name") or "") == name),
            None,
        )
        if found is None:
            dimensions.append(
                {
                    "id": dim_id,
                    "name": name,
                    "score": 60.0,
                    "weight": weight,
                    "weighted": round(60.0 * weight, 1),
                    "status": "信息不足，需补充该维度数据",
                    "problems": "信息不足，需补充该维度数据",
                    "basis": "按规则暂按 60 分中性计入（推断）",
                    "info_gap": f"信息不足，需补充{name}相关数据",
                }
            )
            continue
        score = _score(found.get("score"))
        dimensions.append(
            {
                "id": dim_id,
                "name": name,
                "score": score,
                "weight": weight,
                "weighted": round(score * weight, 1),
                "status": _clip(str(found.get("status") or ""), 120),
                "problems": _clip(str(found.get("problems") or ""), 100),
                "basis": _clip(str(found.get("basis") or ""), 100),
                "info_gap": _clip(str(found.get("info_gap") or ""), 60),
            }
        )
    total_score = round(sum(d["score"] * d["weight"] for d in dimensions), 1)
    grade = grade_for_total(total_score)

    risk_list: list[dict] = []
    for item in data.get("risk_list") or []:
        if not isinstance(item, dict):
            continue
        priority = item.get("priority") if item.get("priority") in ("immediate", "month", "quarter") else "month"
        risk = _clip(str(item.get("risk") or ""), 20)
        impact = _clip(str(item.get("impact") or ""), 100)
        trigger = _clip(str(item.get("trigger") or ""), 80)
        if not risk and not impact:
            continue
        risk_list.append({"priority": priority, "risk": risk, "impact": impact, "trigger": trigger})
        if len(risk_list) >= 6:
            break

    suggestions: list[dict] = []
    for item in data.get("suggestions") or []:
        if not isinstance(item, dict):
            continue
        title = _clip(str(item.get("title") or ""), 14)
        detail = _clip(str(item.get("detail") or ""), 160)
        if not title and not detail:
            continue
        stage = item.get("stage") if item.get("stage") in ("now", "step", "later") else "step"
        suggestions.append({"stage": stage, "title": title, "detail": detail})
        if len(suggestions) >= 6:
            break

    watch: list[str] = []
    for item in data.get("watch") or []:
        s = _clip(str(item), 70)
        if s:
            watch.append(s)
        if len(watch) >= 3:
            break

    info_gaps: list[str] = []
    for item in data.get("info_gaps") or []:
        s = _clip(str(item), 60)
        if s:
            info_gaps.append(s)
        if len(info_gaps) >= 6:
            break

    # 旧版字段兼容（旧客户端只认 risks/suggestions/watch/summary）
    legacy_risks = []
    for item in risk_list[:4]:
        legacy_risks.append(
            {
                "level": _PRIORITY_LEVEL.get(item["priority"], "info"),
                "title": _clip(item["risk"], 14),
                "detail": _clip(item["impact"], 120),
            }
        )

    return {
        "headline": headline,
        "summary": overview,
        "overview": overview,
        "total_score": total_score,
        "grade": grade,
        "dimensions": dimensions,
        "risk_list": risk_list,
        "risks": legacy_risks,
        "suggestions": suggestions,
        "watch": watch,
        "info_gaps": info_gaps,
        "disclaimer": DISCLAIMER,
    }


def _as_utc(dt: datetime) -> datetime:
    return dt if dt.tzinfo is not None else dt.replace(tzinfo=timezone.utc)


# --------------------------------------------------------------------------- 编排


class AiDiagnosisService:
    def __init__(self, settings: Settings, llm: LLMClient | None) -> None:
        self._settings = settings
        self._llm = llm
        self._lock = asyncio.Lock()

    @property
    def enabled(self) -> bool:
        return bool(self._settings.ai_enabled and self._llm is not None and self._llm.enabled)

    @property
    def model(self) -> str:
        return self._llm.model if self._llm is not None else self._settings.llm_model

    def _quota_window(self, now: datetime) -> tuple[datetime, datetime]:
        """返回（北京时间今日 0 点对应的 UTC，次日 0 点对应的 UTC）。"""
        local = now.astimezone(TZ_SH)
        start_local = local.replace(hour=0, minute=0, second=0, microsecond=0)
        return start_local.astimezone(timezone.utc), (start_local + timedelta(days=1)).astimezone(timezone.utc)

    async def _used_today(self, session: AsyncSession, user_id: uuid.UUID, now: datetime) -> int:
        day_start, _ = self._quota_window(now)
        stmt = (
            select(func.count())
            .select_from(AiReport)
            .where(AiReport.user_id == user_id, AiReport.created_at >= day_start)
        )
        return int((await session.execute(stmt)).scalar_one() or 0)

    async def _latest(
        self, session: AsyncSession, user_id: uuid.UUID, scope_key: str
    ) -> AiReport | None:
        stmt = (
            select(AiReport)
            .where(
                AiReport.user_id == user_id,
                AiReport.scope_key == scope_key,
                AiReport.prompt_version == PROMPT_VERSION,
            )
            .order_by(AiReport.created_at.desc())
            .limit(1)
        )
        return (await session.execute(stmt)).scalars().first()

    def _quota_out(self, used: int, now: datetime) -> dict:
        limit = int(self._settings.ai_daily_limit)
        _, resets_at = self._quota_window(now)
        if limit <= 0:
            # 0 = 不限次数（仍返回 used 便于统计）
            return {"limit": 0, "used": used, "remaining": 0, "resets_at": resets_at}
        return {
            "limit": limit,
            "used": used,
            "remaining": max(0, limit - used),
            "resets_at": resets_at,
        }

    def _report_out(self, row: AiReport) -> dict:
        rj = row.report_json or {}
        return {
            "id": row.id,
            "headline": rj.get("headline", ""),
            "summary": rj.get("summary", ""),
            "overview": rj.get("overview") or rj.get("summary", ""),
            "total_score": rj.get("total_score"),
            "grade": rj.get("grade"),
            "dimensions": rj.get("dimensions", []),
            "risk_list": rj.get("risk_list", []),
            "info_gaps": rj.get("info_gaps", []),
            "risks": rj.get("risks", []),
            "suggestions": rj.get("suggestions", []),
            "watch": rj.get("watch", []),
            "disclaimer": rj.get("disclaimer", DISCLAIMER),
            "health_score": row.health_score,
            "prompt_version": row.prompt_version,
            "model": row.model,
            # 库里存的是 naive UTC，返回给客户端时必须带时区，否则客户端解析失败会显示成「—」
            "created_at": _as_utc(row.created_at),
        }

    def _build_state(
        self,
        *,
        scope_key: str,
        portfolio_id: uuid.UUID | None,
        portfolio_name: str,
        payload: dict,
        digest: str,
        row: AiReport | None,
        used: int,
        now: datetime,
        force_cached: bool | None = None,
    ) -> dict:
        has_holdings = bool(payload.get("holdings"))
        fresh = (
            row is not None
            and row.input_hash == digest
            and (now - _as_utc(row.created_at)) <= timedelta(days=max(1, self._settings.ai_cache_days))
        )
        is_cached = fresh if force_cached is None else force_cached
        is_stale = row is not None and row.input_hash != digest
        enabled = self.enabled
        if not has_holdings:
            reason = "empty"
        elif not enabled:
            reason = "not_configured"
        else:
            reason = None
        return {
            "enabled": enabled,
            "scope": "all" if portfolio_id is None else "portfolio",
            "portfolio_id": portfolio_id,
            "portfolio_name": portfolio_name,
            "can_generate": has_holdings and enabled,
            "reason": reason,
            "input_hash": digest,
            "is_cached": is_cached,
            "is_stale": is_stale,
            "report": self._report_out(row) if row is not None else None,
            "quota": self._quota_out(used, now),
        }

    def _payload_and_hash(self, summary: dict) -> tuple[dict, str]:
        payload = desensitize_summary(summary, max_holdings=int(self._settings.ai_max_holdings))
        return payload, structure_hash(payload)

    @staticmethod
    def _fallback_risks(payload: dict, report: dict) -> dict:
        """模型没给 risks 时，用脱敏输入里的体检预警兜底（保证 App 至少有两条风险可展示）。"""
        if report.get("risks"):
            return report
        fallback = []
        for w in ((payload.get("health") or {}).get("warnings") or []):
            level = w.get("level") if w.get("level") in ("red", "yellow", "info") else "info"
            fallback.append(
                {
                    "level": level,
                    "title": _clip(str(w.get("title") or "风险提示"), 14),
                    "detail": _clip(str(w.get("message") or ""), 80),
                }
            )
            if len(fallback) >= 2:
                break
        if fallback:
            report["risks"] = fallback
            if not report.get("risk_list"):
                report["risk_list"] = [
                    {
                        "priority": "immediate" if x["level"] == "red" else "month",
                        "risk": x["title"],
                        "impact": x["detail"],
                        "trigger": "—",
                    }
                    for x in fallback
                ]
        return report

    async def analyze_payload(self, payload: dict) -> dict:
        """无状态诊断：手机端已在本地完成脱敏，服务端只代调模型，**不读写任何个人表、不落库**。

        payload 结构 = desensitize_summary() 的输出（只有比例 / 收益率 / 体检结论）。
        """
        if not self.enabled or self._llm is None:
            raise AiDiagnosisError("not_configured", "服务端未开启 AI 诊断，请配置 LLM_API_KEY 后重启")
        if not isinstance(payload.get("holdings"), list) or not payload["holdings"]:
            raise AiDiagnosisError("empty", "缺少持仓比例结构，无法生成诊断")

        async with self._lock:
            report, tokens_in, tokens_out = await self._call_llm(payload)
        report = self._fallback_risks(payload, report)
        return {
            "report": report,
            "health_score": (payload.get("health") or {}).get("score"),
            "model": self.model,
            "prompt_version": PROMPT_VERSION,
            "tokens_in": tokens_in,
            "tokens_out": tokens_out,
        }

    async def get_state(
        self,
        session: AsyncSession,
        user_id: uuid.UUID,
        *,
        scope_key: str,
        portfolio_id: uuid.UUID | None,
        portfolio_name: str,
        summary: dict,
        now: datetime | None = None,
    ) -> dict:
        now = now or now_utc()
        payload, digest = self._payload_and_hash(summary)
        row = await self._latest(session, user_id, scope_key)
        used = await self._used_today(session, user_id, now)
        return self._build_state(
            scope_key=scope_key,
            portfolio_id=portfolio_id,
            portfolio_name=portfolio_name,
            payload=payload,
            digest=digest,
            row=row,
            used=used,
            now=now,
        )

    async def generate(
        self,
        session: AsyncSession,
        user_id: uuid.UUID,
        *,
        scope_key: str,
        portfolio_id: uuid.UUID | None,
        portfolio_name: str,
        summary: dict,
        force: bool = False,
        now: datetime | None = None,
    ) -> dict:
        now = now or now_utc()
        payload, digest = self._payload_and_hash(summary)
        if not payload.get("holdings"):
            raise AiDiagnosisError("empty", "组合暂无持仓，无法生成诊断")
        if not self.enabled or self._llm is None:
            raise AiDiagnosisError("not_configured", "服务端未开启 AI 诊断，请配置 LLM_API_KEY 后重启")

        async with self._lock:
            row = await self._latest(session, user_id, scope_key)
            used = await self._used_today(session, user_id, now)
            cache_days = timedelta(days=max(1, self._settings.ai_cache_days))
            cache_hit = (
                not force
                and row is not None
                and row.input_hash == digest
                and (now - _as_utc(row.created_at)) <= cache_days
            )
            if cache_hit and row is not None:
                return self._build_state(
                    scope_key=scope_key,
                    portfolio_id=portfolio_id,
                    portfolio_name=portfolio_name,
                    payload=payload,
                    digest=digest,
                    row=row,
                    used=used,
                    now=now,
                    force_cached=True,
                )

            quota = self._quota_out(used, now)
            if quota["limit"] > 0 and quota["remaining"] <= 0:
                raise AiDiagnosisError(
                    "quota", f"今日 AI 诊断次数已用完（{quota['limit']}/{quota['limit']}），明天 00:00 重置"
                )

            report, tokens_in, tokens_out = await self._call_llm(payload)
            report = self._fallback_risks(payload, report)

            new_row = AiReport(
                user_id=user_id,
                scope_key=scope_key,
                portfolio_id=portfolio_id,
                input_hash=digest,
                input_json=payload,
                report_json=report,
                health_score=payload["health"].get("score"),
                model=self.model,
                prompt_version=PROMPT_VERSION,
                tokens_in=tokens_in,
                tokens_out=tokens_out,
                created_at=now,
            )
            session.add(new_row)
            await session.commit()
            await session.refresh(new_row)
            return self._build_state(
                scope_key=scope_key,
                portfolio_id=portfolio_id,
                portfolio_name=portfolio_name,
                payload=payload,
                digest=digest,
                row=new_row,
                used=used + 1,
                now=now,
                force_cached=False,
            )

    async def _call_llm(self, payload: dict) -> tuple[dict, int, int]:
        assert self._llm is not None
        user = build_user_prompt(payload)
        last_error: Exception | None = None
        total_in = 0
        total_out = 0
        for _attempt in (1, 2):
            try:
                result = await self._llm.complete_json(SYSTEM_PROMPT, user)
            except LLMError as e:
                raise AiDiagnosisError("llm", "AI 生成失败，请稍后重试（本次不扣次数）") from e
            total_in += result.tokens_in
            total_out += result.tokens_out
            try:
                report = parse_ai_report(result.text)
                return report, total_in, total_out
            except AiReportParseError as e:
                last_error = e
                user = (
                    build_user_prompt(payload)
                    + f"\n\n上次输出不符合要求（{e}）。请只输出一个合法 JSON 对象，不要 markdown 代码块或多余文字。"
                )
        raise AiDiagnosisError("llm", "AI 生成失败，请稍后重试（本次不扣次数）") from last_error