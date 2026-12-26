"""无状态动态流：客户端只上传前 N 大重仓的 symbol_key，服务端聚合新闻 / 社区 / 评级 / 分红。

本地化后「体检预警 + 本地提醒」由手机端自己生成，服务端不再需要任何持仓金额数据。
"""
from __future__ import annotations

import uuid
from datetime import datetime, timezone

from fastapi import APIRouter, Depends

from ..container import Services
from ..deps import get_services, require_user
from ..schemas import ContentFeedIn, ContentFeedOut, FeedItemOut

router = APIRouter(prefix="/api/v1/content", tags=["content"])

MAX_SYMBOLS = 12  # 与 content_max_symbols_per_feed 同量级：只覆盖前 N 大重仓


@router.post("/feed", response_model=ContentFeedOut, summary="按 symbol_key 列表聚合动态流（零个人数据）")
async def content_feed(
    payload: ContentFeedIn,
    services: Services = Depends(get_services),
    _: uuid.UUID = Depends(require_user),
) -> ContentFeedOut:
    symbols = [
        {
            "symbol_key": key,
            "market": key.split(":", 1)[0],
            "symbol": key.split(":", 1)[1],
        }
        for key in payload.symbol_keys[:MAX_SYMBOLS]
    ]
    raw = await services.content_service.build_symbol_feed(
        symbols, limit=payload.limit, offset=payload.offset
    )
    return ContentFeedOut(
        scope=str(raw.get("scope") or "symbols"),
        as_of=raw.get("as_of") or datetime.now(timezone.utc),
        items=[FeedItemOut.model_validate(it) for it in (raw.get("items") or [])],
        has_more=bool(raw.get("has_more")),
    )