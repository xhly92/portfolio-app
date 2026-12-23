"""OpenAI 兼容的 LLM 客户端（默认：智谱 GLM-4.7-Flash 免费模型）。

只依赖 /chat/completions，不绑定厂商 SDK：换模型只改 .env 的
LLM_BASE_URL / LLM_API_KEY / LLM_MODEL（以及必要时 LLM_THINKING）。
"""
from __future__ import annotations

import logging
from dataclasses import dataclass
from typing import Protocol

import httpx

from ...config import Settings

logger = logging.getLogger("app.llm")


class LLMError(Exception):
    """模型调用失败（网络、HTTP 非 2xx、响应格式异常）。不包含 Key 等敏感信息。"""


@dataclass(slots=True)
class LLMResult:
    text: str
    tokens_in: int = 0
    tokens_out: int = 0


class LLMClient(Protocol):
    enabled: bool
    model: str

    async def complete_json(self, system: str, user: str) -> LLMResult: ...


class OpenAICompatibleLLM:
    """POST {base_url}/chat/completions。"""

    def __init__(self, http: httpx.AsyncClient, settings: Settings) -> None:
        self._http = http
        self._base_url = (settings.llm_base_url or "").rstrip("/")
        self._api_key = settings.llm_api_key or ""
        self.model = settings.llm_model
        fallbacks = [m.strip() for m in (settings.llm_fallback_models or "").split(",") if m.strip()]
        self._models = [self.model] + [m for m in fallbacks if m != self.model]
        self._timeout = settings.llm_timeout_seconds
        self._max_tokens = settings.llm_max_output_tokens
        self._thinking = (settings.llm_thinking or "").strip().lower()
        self.enabled = bool(settings.ai_enabled and self._base_url and self._api_key)

    async def complete_json(self, system: str, user: str) -> LLMResult:
        if not self.enabled:
            raise LLMError("LLM 未配置")
        url = f"{self._base_url}/chat/completions"
        headers = {"Authorization": f"Bearer {self._api_key}"}
        last_error = "LLM 调用失败"
        for model in self._models:
            payload: dict = {
                "model": model,
                "messages": [
                    {"role": "system", "content": system},
                    {"role": "user", "content": user},
                ],
                "temperature": 0.4,
                "max_tokens": self._max_tokens,
                "stream": False,
            }
            # 智谱混合思考模型：默认关闭思考，避免 reasoning 拉高延迟/消耗且 content 为空
            if self._thinking in ("disabled", "enabled"):
                payload["thinking"] = {"type": self._thinking}
            try:
                resp = await self._http.post(url, json=payload, headers=headers, timeout=self._timeout)
            except httpx.TimeoutException as e:
                raise LLMError("LLM 请求超时") from e
            except httpx.HTTPError as e:
                raise LLMError(f"LLM 网络错误: {type(e).__name__}") from e
            if resp.status_code >= 400:
                # 只记录状态码与截断后的响应体，绝不打印 Authorization
                logger.warning("LLM HTTP %s (%s): %s", resp.status_code, model, resp.text[:300])
                last_error = f"LLM HTTP {resp.status_code}"
                if resp.status_code in (429, 500, 502, 503, 504):
                    continue  # 换下一个免费模型兜底
                raise LLMError(last_error)
            try:
                data = resp.json()
                message = data["choices"][0]["message"]
                text = message.get("content") or ""
                if not text.strip():
                    last_error = "LLM 返回空内容"
                    continue
                usage = data.get("usage") or {}
                return LLMResult(
                    text=text,
                    tokens_in=int(usage.get("prompt_tokens") or 0),
                    tokens_out=int(usage.get("completion_tokens") or 0),
                )
            except LLMError:
                raise
            except (KeyError, IndexError, TypeError, ValueError) as e:
                raise LLMError("LLM 响应格式异常") from e
        raise LLMError(last_error)