"""个人数据备份导出（迁移到手机本地的唯一通道）。

`GET /api/v1/backup/export` 是**只读**接口：把现网容器里属于本人的 8 类个人数据打包成
`pfapp-backup` / `schema_version = 1` 的 JSON（与 Android 端备份文件格式完全一致），
下载后直接用 App「导入恢复」即可零手工录入地迁入手机。

导出完成后即可执行 docs/15 §5 的清理：清空个人表、下线定时快照任务，服务端退化为无状态网关。
"""
from __future__ import annotations

import json
import uuid
from datetime import datetime, timezone

from fastapi import APIRouter, Depends, Response
from sqlalchemy.ext.asyncio import AsyncSession

from ..deps import get_session, require_user
from ..services.backup_service import build_backup_file

router = APIRouter(prefix="/api/v1/backup", tags=["backup"])

# 后端自身版本号：写进备份文件的 app_version 字段，方便排查「哪版服务导出的备份」
BACKEND_VERSION = "2.8.0"
MIGRATION_FILENAME = "portfolio-backup-migration.json"


@router.get(
    "/export",
    summary="导出全部个人数据为备份 JSON（Schema v1，含 sha256 校验）",
    response_class=Response,
    responses={200: {"content": {"application/json": {}}}},
)
async def export_backup(
    user_id: uuid.UUID = Depends(require_user),
    session: AsyncSession = Depends(get_session),
) -> Response:
    payload = await build_backup_file(
        session,
        user_id,
        app_version=BACKEND_VERSION,
        exported_at=datetime.now(timezone.utc),
    )
    body = json.dumps(payload, ensure_ascii=False, separators=(",", ":"))
    return Response(
        content=body,
        media_type="application/json",
        headers={
            "Content-Disposition": f'attachment; filename="{MIGRATION_FILENAME}"',
            "Cache-Control": "no-store",
        },
    )