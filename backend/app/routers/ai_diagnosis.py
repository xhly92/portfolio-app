"""AI 诊断：GET 读状态/缓存报告（不消耗次数）、POST 生成（缓存命中不扣次数）。"""
from __future__ import annotations

import uuid

from fastapi import APIRouter, Depends, HTTPException, Query, status
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from ..container import Services
from ..deps import get_services, get_session, require_personal_api, require_user
from ..models import Portfolio
from ..schemas import AiAnalyzeIn, AiAnalyzeOut, AiDiagnosisGenerateIn, AiDiagnosisStateOut
from ..services.ai_service import AiDiagnosisError
from ..timeutil import now_utc
from ..services.portfolio_service import build_overview, build_summary

router = APIRouter(prefix="/api/v1/ai-diagnosis", tags=["ai-diagnosis"])

_ERROR_STATUS = {
    "not_configured": status.HTTP_503_SERVICE_UNAVAILABLE,
    "empty": status.HTTP_422_UNPROCESSABLE_ENTITY,
    "quota": status.HTTP_429_TOO_MANY_REQUESTS,
    "llm": status.HTTP_502_BAD_GATEWAY,
}


async def _load_scope(
    session: AsyncSession,
    services: Services,
    user_id: uuid.UUID,
    portfolio_id: uuid.UUID | None,
) -> tuple[str, str, dict]:
    """返回（scope_key, 展示名, 原始 summary dict）。"""
    if portfolio_id is None:
        raw = await build_overview(session, services.market_service, user_id, "CNY")
        # 「全部资产」范围把家庭/其他资产（现金、大额资产、其他、负债）一并纳入总资产体检
        from ..services import family_asset_service

        fam = await family_asset_service.compute(session, services.market_service, user_id)
        raw["wealth"] = {
            "total_assets": fam["total_assets"],
            "total_liabilities": fam["total_liabilities"],
            "net_worth": fam["net_worth"],
            "debt_ratio": fam["debt_ratio"],
            "investment_value": fam["investment_value"],
            "categories": fam["categories"],
        }
        return "overview", "全部资产", raw
    portfolio = (
        await session.execute(
            select(Portfolio).where(Portfolio.id == portfolio_id, Portfolio.user_id == user_id)
        )
    ).scalar_one_or_none()
    if portfolio is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="组合不存在")
    raw = await build_summary(session, services.market_service, portfolio, None)
    return str(portfolio.id), portfolio.name, raw


def _service(services: Services):
    if services.ai_service is None:  # 理论上不会发生（main 装配）；保底防御
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE, detail="服务端未开启 AI 诊断，请配置 LLM_API_KEY 后重启"
        )
    return services.ai_service


@router.get("", response_model=AiDiagnosisStateOut, dependencies=[Depends(require_personal_api)], summary="读取 AI 诊断状态与当前报告（不消耗次数）")
async def get_ai_diagnosis(
    portfolio_id: uuid.UUID | None = Query(default=None, description="不传表示全部资产"),
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
    services: Services = Depends(get_services),
) -> AiDiagnosisStateOut:
    ai = _service(services)
    scope_key, name, raw = await _load_scope(session, services, user_id, portfolio_id)
    state = await ai.get_state(
        session,
        user_id,
        scope_key=scope_key,
        portfolio_id=portfolio_id,
        portfolio_name=name,
        summary=raw,
    )
    return AiDiagnosisStateOut(**state)


@router.post("", response_model=AiDiagnosisStateOut, dependencies=[Depends(require_personal_api)], summary="生成 AI 诊断（同结构缓存命中不扣次数）")
async def generate_ai_diagnosis(
    payload: AiDiagnosisGenerateIn,
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
    services: Services = Depends(get_services),
) -> AiDiagnosisStateOut:
    ai = _service(services)
    scope_key, name, raw = await _load_scope(session, services, user_id, payload.portfolio_id)
    try:
        state = await ai.generate(
            session,
            user_id,
            scope_key=scope_key,
            portfolio_id=payload.portfolio_id,
            portfolio_name=name,
            summary=raw,
            force=payload.force,
        )
    except AiDiagnosisError as e:
        raise HTTPException(status_code=_ERROR_STATUS.get(e.code, 502), detail=e.detail) from e
    return AiDiagnosisStateOut(**state)


@router.post(
    "/analyze",
    response_model=AiAnalyzeOut,
    summary="无状态 AI 诊断：只接收脱敏比例结构，不读写个人表、不落库",
)
async def analyze_ai_diagnosis(
    payload: AiAnalyzeIn,
    _: uuid.UUID = Depends(require_user),
    services: Services = Depends(get_services),
) -> AiAnalyzeOut:
    ai = _service(services)
    try:
        result = await ai.analyze_payload(payload.payload or {})
    except AiDiagnosisError as e:
        raise HTTPException(status_code=_ERROR_STATUS.get(e.code, 502), detail=e.detail) from e
    return AiAnalyzeOut(
        report=result["report"],
        generated_at=now_utc(),
        model=result["model"],
        prompt_version=result["prompt_version"],
        tokens_in=result["tokens_in"],
        tokens_out=result["tokens_out"],
    )