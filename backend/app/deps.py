"""FastAPI 依赖注入。"""
from __future__ import annotations

import secrets
import uuid
from collections.abc import AsyncIterator

from fastapi import Header, HTTPException, Request, status
from sqlalchemy.ext.asyncio import AsyncSession

from .config import Settings
from .container import Services


def get_settings(request: Request) -> Settings:
    return request.app.state.settings


def get_services(request: Request) -> Services:
    return request.app.state.services


async def get_session(request: Request) -> AsyncIterator[AsyncSession]:
    async with request.app.state.session_factory() as session:
        yield session


async def require_personal_api(request: Request) -> None:
    """阶段 6：个人数据只存手机本地。ENABLE_PERSONAL_API=0 时，这些「有状态」接口统一回 404，
    而不是去查已经删掉的个人表（那样只会 500，客户端也看不懂）。"""
    settings: Settings = request.app.state.settings
    if not settings.enable_personal_api:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="个人数据已改为只存手机本地，服务端不再提供该接口（请升级 App）",
        )


async def require_user(
    request: Request,
    authorization: str | None = Header(default=None),
    x_api_token: str | None = Header(default=None),
) -> uuid.UUID:
    """单用户自用模式的设备 Token 鉴权：Authorization: Bearer <API_TOKEN>。

    所有业务数据都归属该 Token 对应的用户，服务端不接受客户端传入 user_id。
    """
    settings: Settings = request.app.state.settings
    token = ""
    if authorization and authorization.lower().startswith("bearer "):
        token = authorization[7:].strip()
    elif x_api_token:
        token = x_api_token.strip()
    if not token or not secrets.compare_digest(token, settings.api_token):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="未授权：缺少或错误的 API Token",
            headers={"WWW-Authenticate": "Bearer"},
        )
    return uuid.UUID(settings.default_user_id)