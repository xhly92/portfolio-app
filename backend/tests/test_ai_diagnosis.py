"""AI 诊断：纯函数（脱敏/哈希/解析） + 接口端到端（假 LLM，不触网）。"""
from __future__ import annotations

import copy
import json
import uuid
from contextlib import asynccontextmanager
from decimal import Decimal

import pytest
from httpx import ASGITransport, AsyncClient

from app.config import Settings
from app.main import create_app
from app.services.ai_service import (
    _BLACKLIST_KEYS,
    DISCLAIMER,
    AiReportParseError,
    desensitize_summary,
    parse_ai_report,
    structure_hash,
)
from app.services.providers.llm import LLMError, LLMResult
from conftest import (
    FakeFxProvider,
    FakeHistoryProvider,
    FakeQuoteProvider,
    fake_remote_search,
    opened_client,
)

AUTH = {"Authorization": "Bearer test-token"}

VALID_REPORT = {
    "headline": "整体稳健，但英伟达集中度偏高、防御资产不足",
    "overview": "组合以美股宽基和科技股为主，共 3 只持仓，英伟达 31.60%、纳指100ETF 57.60%、20年期美债ETF 10.80%，债券类资产占比偏低，回撤缓冲不足。",
    "dimensions": [
        {"id": "goal", "name": "目标匹配度", "score": 60, "status": "信息不足，需补充投资目标与期限数据", "problems": "信息不足，需补充XX数据", "basis": "按规则暂按 60 分中性计入", "info_gap": "需补充投资目标与期限"},
        {"id": "allocation", "name": "资产配置合理性", "score": 72, "status": "股票类资产占比 89.20%", "problems": "债券类资产仅 10.80%，防御资产偏少", "basis": "债券低于 10% 下限边缘", "info_gap": ""},
        {"id": "diversification", "name": "分散度与集中度", "score": 68, "status": "前两大持仓合计 89.20%", "problems": "英伟达权重 31.60% 超过 25% 上限", "basis": "单一个股权重过高", "info_gap": "需补充 ETF 底层持仓"},
        {"id": "risk", "name": "风险水平", "score": 70, "status": "科技与宽基相关性强", "problems": "缺少历史波动率与最大回撤数据", "basis": "依据集中度定性判断（推断）", "info_gap": "需补充历史净值与回撤数据"},
        {"id": "return_quality", "name": "收益质量", "score": 66, "status": "各持仓收益率分化明显", "problems": "无法对比基准", "basis": "仅有持仓收益率，缺组合净值", "info_gap": "需补充基准与净值数据"},
        {"id": "cost_liquidity", "name": "成本与流动性", "score": 60, "status": "信息不足，需补充费率数据", "problems": "信息不足，需补充XX数据", "basis": "按规则暂按 60 分中性计入", "info_gap": "需补充费率与锁定期数据"},
        {"id": "discipline", "name": "行为纪律", "score": 60, "status": "信息不足，需补充调仓记录", "problems": "信息不足，需补充XX数据", "basis": "按规则暂按 60 分中性计入", "info_gap": "需补充调仓与定投记录"},
    ],
    "risk_list": [
        {"priority": "immediate", "risk": "英伟达权重过高", "impact": "权重 31.60%，超过 25% 上限，波动会被放大。", "trigger": "权重持续高于 25.0%"},
        {"priority": "month", "risk": "防御资产不足", "impact": "债券类资产仅 10.80%，回撤缓冲偏弱。", "trigger": "债券类占比低于 10.0%"},
    ],
    "suggestions": [
        {"stage": "now", "title": "降低英伟达权重", "detail": "把单只个股权重降到 25.0% 以下，可分步调整。"},
        {"stage": "step", "title": "补足防御资产", "detail": "把债券 ETF 占比提高到 10.0% 以上。"},
    ],
    "watch": ["科技行业权重接近 40.0% 红线，留意行业集中预警。"],
    "info_gaps": ["需补充总金额与持仓金额", "需补充投资目标与期限"],
}

class FakeLLM:
    enabled = True
    model = "fake-llm"

    def __init__(self, responses: list | None = None) -> None:
        self.responses = responses if responses is not None else [json.dumps(VALID_REPORT, ensure_ascii=False)]
        self.calls: list[dict] = []

    async def complete_json(self, system: str, user: str) -> LLMResult:
        self.calls.append({"system": system, "user": user})
        item = self.responses[min(len(self.calls) - 1, len(self.responses) - 1)]
        if isinstance(item, Exception):
            raise item
        return LLMResult(text=item, tokens_in=120, tokens_out=60)


def _settings(tmp_path, **overrides) -> Settings:
    kwargs = dict(
        database_url=f"sqlite+aiosqlite:///{tmp_path}/ai.db",
        api_token="test-token",
        enable_scheduler=False,
        finnhub_api_key="",
        content_extra_news_enabled=False,
        llm_api_key="test-key",
    )
    kwargs.update(overrides)
    return Settings(**kwargs)


@asynccontextmanager
async def ai_client(settings: Settings, llm: FakeLLM | None):
    app = create_app(
        settings,
        quote_providers=[FakeQuoteProvider()],
        fx_provider=FakeFxProvider(),
        remote_search=fake_remote_search,
        history_provider=FakeHistoryProvider(),
        llm_client=llm,
    )
    async with opened_client(app) as c:
        yield c


async def _seed_portfolio(client: AsyncClient, name: str = "美股长持", base: str = "USD") -> str:
    r = await client.post("/api/v1/portfolios", json={"name": name, "base_currency": base}, headers=AUTH)
    assert r.status_code == 201, r.text
    pid = r.json()["id"]
    for sym, qty, cost in [("US:NVDA", "100", "100"), ("US:QQQ", "38", "500"), ("US:TLT", "60", "95")]:
        r = await client.post(
            f"/api/v1/portfolios/{pid}/holdings",
            json={"symbol_key": sym, "quantity": qty, "avg_cost": cost},
            headers=AUTH,
        )
        assert r.status_code == 200, r.text
    return pid


# --------------------------------------------------------------------------- 纯函数


def _sample_summary() -> dict:
    return {
        "total_value": Decimal("44702"),
        "total_cost": Decimal("30000"),
        "portfolio": {"name": "我的私密组合", "id": "secret"},
        "fx": {"usd_cny": Decimal("6.7038")},
        "health": {
            "score": 72,
            "grade": "B",
            "warnings": [
                {"code": "R1", "level": "red", "title": "单一个股集中度偏高", "message": "英伟达权重 31.6%", "deducted": 10}
            ],
        },
        "allocation": {
            "by_asset_type": [{"label": "ETF", "weight": Decimal("68.42"), "value": Decimal("30580")}],
            "by_market": [{"label": "美股", "weight": Decimal("100"), "value": Decimal("44702")}],
            "by_sector": [{"label": "科技", "weight": Decimal("31.60"), "value": Decimal("14122")}],
        },
        "holdings": [
            {
                "symbol_key": "US:NVDA", "name": "英伟达", "asset_type": "STOCK", "market": "US", "sector": "科技",
                "quantity": Decimal("100"), "avg_cost": Decimal("100"), "last_price": Decimal("141.22"),
                "market_value": Decimal("14122"), "market_value_display": Decimal("14122"), "pnl": Decimal("4122"),
                "pnl_display": Decimal("4122"), "weight": Decimal("31.60"), "pnl_pct": Decimal("41.22"),
                "today_pnl": Decimal("345"), "today_change": Decimal("3.45"), "today_contribution_pct": Decimal("0.77"),
            },
            {
                "symbol_key": "US:QQQ", "name": "纳指100ETF", "asset_type": "ETF", "market": "US", "sector": "宽基指数",
                "quantity": Decimal("38"), "avg_cost": Decimal("500"), "market_value": Decimal("25760"),
                "weight": Decimal("57.60"), "pnl_pct": Decimal("35.58"),
            },
            {
                "symbol_key": "US:TLT", "name": "20年期美债ETF", "asset_type": "ETF", "market": "US", "sector": "债券",
                "quantity": Decimal("60"), "avg_cost": Decimal("95"), "market_value": Decimal("4820"),
                "weight": Decimal("10.80"), "pnl_pct": Decimal("-15.43"),
            },
        ],
    }


def test_desensitize_strips_amounts_and_caps_holdings():
    payload = desensitize_summary(_sample_summary(), max_holdings=2)
    text = json.dumps(payload, ensure_ascii=False)
    for key in _BLACKLIST_KEYS:
        assert f'"{key}"' not in text, f"脱敏后不应出现 {key}"
    assert "我的私密组合" not in text
    # 按权重降序：QQQ 57.60 > NVDA 31.60，TLT 10.80 被折叠为 __OTHER__
    assert [h["symbol"] for h in payload["holdings"]] == ["US:QQQ", "US:NVDA", "__OTHER__"]
    assert payload["holdings"][1]["weight"] == "31.60"
    assert payload["holdings"][1]["pnl_pct"] == "41.22"
    assert payload["holdings"][-1]["weight"] == "10.80"
    assert set(payload["allocation"]) == {"by_asset_type", "by_market", "by_sector"}
    assert payload["health"]["warnings"][0]["deducted"] == 10


def test_structure_hash_stable_and_sensitive():
    base = desensitize_summary(_sample_summary(), max_holdings=15)
    h = structure_hash(base)

    # 仅 pnl_pct 变化 → 不变
    p = copy.deepcopy(base)
    p["holdings"][0]["pnl_pct"] = "-99.99"
    assert structure_hash(p) == h

    # 持仓顺序变化 → 不变
    p = copy.deepcopy(base)
    p["holdings"].reverse()
    assert structure_hash(p) == h

    # 权重（1 位小数）变化 → 变（NVDA 31.60）
    p = copy.deepcopy(base)
    p["holdings"][1]["weight"] = "32.60"
    assert structure_hash(p) != h

    # 权重微小变化（同 1 位小数）→ 不变
    p = copy.deepcopy(base)
    p["holdings"][1]["weight"] = "31.64"
    assert structure_hash(p) == h

    # 健康分变化 → 变
    p = copy.deepcopy(base)
    p["health"]["score"] = 73
    assert structure_hash(p) != h

    # 预警变化 → 变
    p = copy.deepcopy(base)
    p["health"]["warnings"][0]["level"] = "yellow"
    assert structure_hash(p) != h

    # 行业分布变化 → 变
    p = copy.deepcopy(base)
    p["allocation"]["by_sector"][0]["weight"] = "35.00"
    assert structure_hash(p) != h


def test_parse_ai_report_fences_truncation_and_errors():
    fenced = "```json\n" + json.dumps(VALID_REPORT, ensure_ascii=False) + "\n```"
    rep = parse_ai_report(fenced)
    assert rep["headline"] == VALID_REPORT["headline"]
    assert rep["disclaimer"] == DISCLAIMER
    assert len(rep["dimensions"]) == 7
    assert len(rep["risk_list"]) == 2 and rep["risk_list"][0]["priority"] == "immediate"
    # 加权总分与等级由服务端计算：goal60/allocation72/diversification68/risk70/return66/cost60/discipline60
    expected = round(60 * 0.15 + 72 * 0.15 + 68 * 0.20 + 70 * 0.20 + 66 * 0.15 + 60 * 0.10 + 60 * 0.05, 1)
    assert rep["total_score"] == expected and rep["grade"] == "亚健康"
    assert rep["suggestions"][0]["stage"] == "now"
    assert len(rep["info_gaps"]) == 2
    assert len(rep["risks"]) == 2 and rep["risks"][0]["level"] == "red"

    with pytest.raises(AiReportParseError):
        parse_ai_report("抱歉，我无法生成")
    with pytest.raises(AiReportParseError):
        parse_ai_report("{}")

    long_report = {
        "headline": "长" * 60,
        "overview": "概" * 300,
        "dimensions": [
            {"id": "goal", "score": 200, "status": "现" * 200, "problems": "问" * 200, "basis": "依" * 200, "info_gap": "缺" * 100}
        ],
        "risk_list": [{"priority": "weird", "risk": "险" * 50, "impact": "影" * 200, "trigger": "触" * 200}],
        "suggestions": [{"stage": "unknown", "title": "建" * 30, "detail": "议" * 300}],
        "watch": ["观" * 100, "二", "三", "四"],
        "info_gaps": ["缺" * 100, "二"],
    }
    rep2 = parse_ai_report(json.dumps(long_report, ensure_ascii=False))
    assert len(rep2["headline"]) == 40
    assert len(rep2["overview"]) == 220
    assert len(rep2["dimensions"]) == 7
    goal = rep2["dimensions"][0]
    assert goal["score"] == 100.0 and goal["weighted"] == 15.0  # 分数夹到 0~100
    assert len(goal["status"]) == 120 and len(goal["problems"]) == 100 and len(goal["basis"]) == 100 and len(goal["info_gap"]) == 60
    # 缺失的 6 个维度按规则 60 分中性计入
    assert all(d["score"] == 60.0 for d in rep2["dimensions"][1:])
    assert rep2["total_score"] == 66.0 and rep2["grade"] == "亚健康"
    r0 = rep2["risk_list"][0]
    assert r0["priority"] == "month" and len(r0["risk"]) == 20 and len(r0["impact"]) == 100 and len(r0["trigger"]) == 80
    assert rep2["suggestions"][0]["stage"] == "step" and len(rep2["suggestions"][0]["detail"]) == 160
    assert len(rep2["watch"]) == 3 and len(rep2["watch"][0]) == 70
    assert len(rep2["info_gaps"]) == 2 and len(rep2["info_gaps"][0]) == 60

# --------------------------------------------------------------------------- 接口


async def test_get_state_empty_quota_and_auth(tmp_path):
    async with ai_client(_settings(tmp_path), FakeLLM()) as client:
        r = await client.get("/api/v1/ai-diagnosis")
        assert r.status_code == 401

        r = await client.get("/api/v1/ai-diagnosis", headers=AUTH)
        assert r.status_code == 200, r.text
        body = r.json()
        assert body["enabled"] is True
        assert body["scope"] == "all" and body["portfolio_name"] == "全部资产"
        assert body["can_generate"] is False and body["reason"] == "empty"
        assert body["report"] is None
        assert body["quota"]["limit"] == 0 and body["quota"]["used"] == 0 and body["quota"]["remaining"] == 0
        # 次日 0 点（北京时间）= 16:00 UTC
        assert body["quota"]["resets_at"].endswith("T16:00:00Z") or body["quota"]["resets_at"].endswith("+00:00")

        r = await client.post("/api/v1/ai-diagnosis", json={}, headers=AUTH)
        assert r.status_code == 422
        assert "暂无持仓" in r.json()["detail"]


async def test_not_configured_without_llm(tmp_path):
    async with ai_client(_settings(tmp_path, llm_api_key=""), None) as client:
        pid = await _seed_portfolio(client)
        r = await client.get("/api/v1/ai-diagnosis", params={"portfolio_id": pid}, headers=AUTH)
        assert r.status_code == 200
        body = r.json()
        assert body["enabled"] is False
        assert body["can_generate"] is False and body["reason"] == "not_configured"
        assert body["scope"] == "portfolio" and body["portfolio_name"] == "美股长持"

        r = await client.post("/api/v1/ai-diagnosis", json={"portfolio_id": pid}, headers=AUTH)
        assert r.status_code == 503
        assert "LLM_API_KEY" in r.json()["detail"]


async def test_generate_cache_force_and_desensitized_prompt(tmp_path):
    llm = FakeLLM()
    async with ai_client(_settings(tmp_path), llm) as client:
        pid = await _seed_portfolio(client)
        url = "/api/v1/ai-diagnosis"

        # 首次生成
        r = await client.post(url, json={}, headers=AUTH)
        assert r.status_code == 200, r.text
        body = r.json()
        assert body["is_cached"] is False and body["is_stale"] is False
        assert body["quota"]["used"] == 1 and body["quota"]["limit"] == 0
        assert body["report"]["headline"] == VALID_REPORT["headline"]
        assert body["report"]["disclaimer"] == DISCLAIMER
        assert body["report"]["model"] == "fake-llm"
        first_id = body["report"]["id"]
        assert len(llm.calls) == 1

        # Prompt 脱敏检查
        prompt = llm.calls[0]["user"]
        assert "US:NVDA" in prompt and '"weight":"' in prompt and '"pnl_pct":"' in prompt
        for key in _BLACKLIST_KEYS:
            assert f'"{key}"' not in prompt, f"prompt 泄漏了 {key}"
        assert "我的" not in prompt and "美股长持" not in prompt

        # GET 读取缓存（不扣次数）
        r = await client.get(url, headers=AUTH)
        assert r.status_code == 200
        state = r.json()
        assert state["is_cached"] is True and state["is_stale"] is False
        assert state["report"]["id"] == first_id
        assert state["quota"]["used"] == 1

        # 同结构再次 POST → 返回缓存，不调 LLM、不扣次数
        r = await client.post(url, json={}, headers=AUTH)
        assert r.status_code == 200
        again = r.json()
        assert again["is_cached"] is True and again["report"]["id"] == first_id
        assert again["quota"]["used"] == 1
        assert len(llm.calls) == 1

        # force=true → 绕开缓存，重新生成并扣次数
        r = await client.post(url, json={"force": True}, headers=AUTH)
        assert r.status_code == 200
        forced = r.json()
        assert forced["is_cached"] is False and forced["report"]["id"] != first_id
        assert forced["quota"]["used"] == 2
        assert len(llm.calls) == 2

        # 单组合 scope 与全部资产互不干扰
        r = await client.get(url, params={"portfolio_id": pid}, headers=AUTH)
        assert r.status_code == 200
        pstate = r.json()
        assert pstate["scope"] == "portfolio" and pstate["report"] is None
        assert pstate["quota"]["used"] == 2  # 额度按用户合并计数


async def test_stale_after_structure_change(tmp_path):
    llm = FakeLLM()
    async with ai_client(_settings(tmp_path), llm) as client:
        pid = await _seed_portfolio(client)
        r = await client.post("/api/v1/ai-diagnosis", json={}, headers=AUTH)
        assert r.status_code == 200
        first_id = r.json()["report"]["id"]

        # 加一只持仓 → 结构变化
        r = await client.post(
            f"/api/v1/portfolios/{pid}/holdings",
            json={"symbol_key": "CN:600519", "quantity": "1", "avg_cost": "1450"},
            headers=AUTH,
        )
        assert r.status_code == 200

        r = await client.get("/api/v1/ai-diagnosis", headers=AUTH)
        assert r.status_code == 200
        state = r.json()
        assert state["is_stale"] is True and state["is_cached"] is False
        assert state["report"]["id"] == first_id  # 旧报告仍可展示

        r = await client.post("/api/v1/ai-diagnosis", json={}, headers=AUTH)
        assert r.status_code == 200
        fresh = r.json()
        assert fresh["is_stale"] is False and fresh["is_cached"] is False
        assert fresh["report"]["id"] != first_id
        assert fresh["quota"]["used"] == 2


async def test_daily_limit_429(tmp_path):
    llm = FakeLLM()
    async with ai_client(_settings(tmp_path, ai_daily_limit=1), llm) as client:
        pid = await _seed_portfolio(client, base="USD")
        r = await client.post("/api/v1/ai-diagnosis", json={"portfolio_id": pid}, headers=AUTH)
        assert r.status_code == 200

        # 即使换一个 scope 也共享用户当日额度
        r = await client.post("/api/v1/ai-diagnosis", json={}, headers=AUTH)
        assert r.status_code == 429
        assert "已用完" in r.json()["detail"]
        assert len(llm.calls) == 1

        r = await client.get("/api/v1/ai-diagnosis", headers=AUTH)
        assert r.status_code == 200
        assert r.json()["quota"]["remaining"] == 0
        assert r.json()["report"] is None


async def test_llm_failure_does_not_consume_quota(tmp_path):
    llm = FakeLLM(responses=[LLMError("boom")])
    async with ai_client(_settings(tmp_path), llm) as client:
        await _seed_portfolio(client)
        r = await client.post("/api/v1/ai-diagnosis", json={}, headers=AUTH)
        assert r.status_code == 502
        assert "不扣次数" in r.json()["detail"]
        assert len(llm.calls) == 1

        r = await client.get("/api/v1/ai-diagnosis", headers=AUTH)
        assert r.status_code == 200
        state = r.json()
        assert state["report"] is None and state["quota"]["used"] == 0 and state["quota"]["limit"] == 0


async def test_parse_failure_retries_once_then_fails(tmp_path):
    llm = FakeLLM(responses=["这不是 JSON", "这也不是 JSON"])
    async with ai_client(_settings(tmp_path), llm) as client:
        await _seed_portfolio(client)
        r = await client.post("/api/v1/ai-diagnosis", json={}, headers=AUTH)
        assert r.status_code == 502
        assert len(llm.calls) == 2
        assert "上次输出不符合要求" in llm.calls[1]["user"]

        r = await client.get("/api/v1/ai-diagnosis", headers=AUTH)
        assert r.json()["report"] is None and r.json()["quota"]["used"] == 0


async def test_parse_failure_then_retry_success(tmp_path):
    llm = FakeLLM(responses=["oops", json.dumps(VALID_REPORT, ensure_ascii=False)])
    async with ai_client(_settings(tmp_path), llm) as client:
        await _seed_portfolio(client)
        r = await client.post("/api/v1/ai-diagnosis", json={}, headers=AUTH)
        assert r.status_code == 200, r.text
        assert len(llm.calls) == 2
        assert r.json()["quota"]["used"] == 1 and r.json()["report"] is not None


async def test_unknown_portfolio_404_and_scope_isolation(tmp_path):
    llm = FakeLLM()
    async with ai_client(_settings(tmp_path), llm) as client:
        p1 = await _seed_portfolio(client, name="组合一")
        p2 = await _seed_portfolio(client, name="组合二")
        missing = str(uuid.uuid4())

        r = await client.get("/api/v1/ai-diagnosis", params={"portfolio_id": missing}, headers=AUTH)
        assert r.status_code == 404 and "组合不存在" in r.json()["detail"]
        r = await client.post("/api/v1/ai-diagnosis", json={"portfolio_id": missing}, headers=AUTH)
        assert r.status_code == 404

        r = await client.post("/api/v1/ai-diagnosis", json={"portfolio_id": p1}, headers=AUTH)
        assert r.status_code == 200
        assert r.json()["report"] is not None

        r = await client.get("/api/v1/ai-diagnosis", params={"portfolio_id": p2}, headers=AUTH)
        assert r.status_code == 200
        assert r.json()["report"] is None

        r = await client.get("/api/v1/ai-diagnosis", headers=AUTH)
        assert r.status_code == 200
        assert r.json()["report"] is None  # overview 与单组合隔离


async def test_report_fallback_risks_from_warnings(tmp_path):
    report_without_risks = dict(VALID_REPORT, risks=[])
    llm = FakeLLM(responses=[json.dumps(report_without_risks, ensure_ascii=False)])
    async with ai_client(_settings(tmp_path), llm) as client:
        await _seed_portfolio(client)
        r = await client.post("/api/v1/ai-diagnosis", json={}, headers=AUTH)
        assert r.status_code == 200, r.text
        risks = r.json()["report"]["risks"]
        assert len(risks) >= 1  # 模型没给风险时用确定性预警兜底
        assert risks[0]["level"] in ("red", "yellow", "info")
async def test_daily_limit_zero_means_unlimited(tmp_path):
    llm = FakeLLM()
    async with ai_client(_settings(tmp_path), llm) as client:
        pid = await _seed_portfolio(client)
        for i in range(5):
            r = await client.post("/api/v1/ai-diagnosis", json={"force": True}, headers=AUTH)
            assert r.status_code == 200, f"第 {i + 1} 次生成应成功: {r.text}"
            body = r.json()
            assert body["quota"]["limit"] == 0 and body["quota"]["used"] == i + 1
        assert len(llm.calls) == 5

def test_desensitize_includes_cost_and_wealth_and_hash_changes():
    summary = _sample_summary()
    summary["wealth"] = {
        "total_assets": Decimal("74502"),
        "total_liabilities": Decimal("0"),
        "net_worth": Decimal("74502"),
        "debt_ratio": Decimal("0"),
        "investment_value": Decimal("44702"),
        "categories": [
            {"key": "investment", "label": "投资", "value": Decimal("44702"), "weight": Decimal("60.00")},
            {"key": "cash", "label": "现金", "value": Decimal("29800"), "weight": Decimal("40.00")},
        ],
    }
    payload = desensitize_summary(summary, max_holdings=15)
    assert payload["holdings_count"] == 3
    # 按权重降序：QQQ 57.60 (avg_cost 500) 在前
    assert payload["holdings"][0]["avg_cost"] == "500.00"
    assert payload["wealth"]["total_assets"] == "74502.00"
    assert payload["wealth"]["categories"][1]["label"] == "现金"
    assert payload["wealth"]["categories"][1]["weight"] == "40.00"
    h1 = structure_hash(payload)
    assert "US:NVDA" in h1 or len(h1) == 64

    # 现金占比变化 → 结构哈希变化（触发旧报告 stale）
    import copy as _copy

    p2 = _copy.deepcopy(payload)
    p2["wealth"]["categories"][1]["weight"] = "50.00"
    assert structure_hash(p2) != h1

    # 成本价变化 → 结构哈希变化
    p3 = _copy.deepcopy(payload)
    p3["holdings"][0]["avg_cost"] = "501.00"
    assert structure_hash(p3) != h1


async def test_overview_prompt_includes_wealth_from_family_assets(tmp_path):
    llm = FakeLLM()
    async with ai_client(_settings(tmp_path), llm) as client:
        await _seed_portfolio(client)
        r = await client.post(
            "/api/v1/family-assets/items",
            json={"category": "cash", "name": "活期存款", "amount": "30000", "currency": "CNY"},
            headers=AUTH,
        )
        assert r.status_code == 201, r.text
        r = await client.post("/api/v1/ai-diagnosis", json={}, headers=AUTH)
        assert r.status_code == 200, r.text
        prompt = llm.calls[0]["user"]
        assert '"wealth"' in prompt and '"cash"' in prompt and "活期存款" not in prompt
        assert '"avg_cost"' in prompt and '"holdings_count"' in prompt
        body = r.json()
        assert body["report"]["prompt_version"] == "ai-diag-v4"
        assert body["report"]["total_score"] is not None and body["report"]["grade"] in ("健康", "亚健康", "高风险")
