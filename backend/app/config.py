"""应用配置。所有配置项均可通过环境变量或 backend/.env 覆盖。"""
from __future__ import annotations

from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=".env", env_file_encoding="utf-8", extra="ignore")

    app_name: str = "Portfolio API"
    # 单用户自用模式的设备 Token（客户端以 Authorization: Bearer <token> 携带）
    api_token: str = "dev-token-change-me"
    # 单用户模式下所有数据归属的用户 ID
    default_user_id: str = "00000000-0000-0000-0000-000000000001"

    # 数据库：生产用 postgresql+asyncpg://user:pass@host:5432/portfolio，本地/测试默认 SQLite
    database_url: str = "sqlite+aiosqlite:///./data/portfolio.db"
    # Redis：不配置时自动退化为进程内 TTL 缓存（单实例自用足够）
    redis_url: str | None = None

    # 可选：Finnhub API Key（仅作为美股行情兜底源）
    finnhub_api_key: str | None = None

    # 盘中轮询间隔（秒）与行情缓存 TTL（秒，需大于轮询间隔以形成缓冲）
    quote_poll_seconds: int = 60
    quote_cache_ttl_seconds: int = 75

    # 每日任务时间（北京时间）
    snapshot_hour: int = 5
    snapshot_minute: int = 35
    fx_refresh_hour: int = 6
    fx_refresh_minute: int = 5

    # 本地演示/测试时可关闭定时任务
    enable_scheduler: bool = True
    http_timeout_seconds: float = 10.0