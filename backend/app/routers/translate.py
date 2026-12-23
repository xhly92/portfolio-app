"""文章页整页翻译：客户端 WebView 采集英文文本节点后批量调用本接口，由后端统一走 Translator（带缓存）。"""
from __future__ import annotations

import uuid

from fastapi import APIRouter, Depends, Request
from pydantic import BaseModel, Field

from ..deps import require_user

router = APIRouter(prefix="/api/v1", tags=["translate"])

MAX_TEXTS = 200
MAX_CHARS_PER_TEXT = 2000


class TranslateRequest(BaseModel):
    texts: list[str] = Field(default_factory=list, max_length=MAX_TEXTS)


class TranslateResponse(BaseModel):
    translations: list[str]


@router.post("/translate", response_model=TranslateResponse, summary="英文文本批量翻译为中文（文章页整页翻译）")
async def translate_texts(
    payload: TranslateRequest,
    request: Request,
    _: uuid.UUID = Depends(require_user),
) -> TranslateResponse:
    texts = [(t or "")[:MAX_CHARS_PER_TEXT] for t in payload.texts][:MAX_TEXTS]
    translator = getattr(request.app.state, "translator", None)
    if translator is None or not texts:
        return TranslateResponse(translations=texts)
    out = await translator.translate_texts(texts)
    translations = [o if isinstance(o, str) and o else texts[i] for i, o in enumerate(out)]
    return TranslateResponse(translations=translations)