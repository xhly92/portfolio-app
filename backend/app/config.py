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

    # 可选：Finnhub API Key（美股行情兜底 + 美股新闻/评级/财报日）
    finnhub_api_key: str | None = None

    # ===== 资讯 / 评级 / 分红（可选，不配则对应区块在客户端隐藏） =====
    content_enabled: bool = True
    content_news_ttl_seconds: int = 900  # 新闻 15 分钟
    content_rating_ttl_seconds: int = 43200  # 评级 12 小时
    content_dividend_ttl_seconds: int = 86400  # 分红 24 小时
    content_earnings_ttl_seconds: int = 86400  # 财报日 24 小时
    content_max_symbols_per_feed: int = 12  # 单次组合动态最多覆盖前 N 大重仓
    content_max_news_per_symbol: int = 10  # 单只标的最新新闻条数
    content_news_max_age_days: int = 14  # 新闻时效：超过 14 天的丢掉，避免把老稿顶上来
    # 社区讨论（雪球 / StockTwits / Hacker News / 东方财富股吧）：单独开关，不影响新闻/评级/分红
    content_community_enabled: bool = True
    content_community_ttl_seconds: int = 1800  # 社区帖 30 分钟（更新快、上游接口不稳定）
    content_community_max_age_days: int = 60  # 社区时效：超过 60 天的帖不再进动态流（实测 30 天 12 条、60 天 18 条、180 天 35 条）
    content_max_community_posts_per_symbol: int = 60  # 单只标的社区帖缓存上限（「社区」筛选至少能翻 50 条）
    content_max_community_feed_items: int = 120  # 首页动态流里社区帖总上限
    # StockTwits（美股散户讨论 + Bullish/Bearish 情绪）默认关闭：其站点走 Cloudflare，
    # 大陆 IP 403、脚本 HTTP 客户端（httpx）即便换出口也 404，实测无法稳定取数。
    # 若部署在能正常访问的出口（如美西机房）可置 1 打开。
    content_stocktwits_enabled: bool = False
    # 免 key 的额外新闻源（美股：Yahoo Finance RSS + Seeking Alpha 免费快讯；A 股：东财个股新闻搜索）
    content_extra_news_enabled: bool = True
    content_negative_ttl_seconds: int = 300  # 失败/无权限负缓存 5 分钟
    # 英文新闻 / 评级自动翻译成中文（免 key：Google Translate 公共端点为主，MyMemory 兜底；失败保留原文）
    content_translate_enabled: bool = True
    content_translate_ttl_seconds: int = 604800  # 译文缓存 7 天

    # 盘中轮询间隔（秒）与行情缓存 TTL（秒，需大于轮询间隔以形成缓冲）
    quote_poll_seconds: int = 60
    quote_cache_ttl_seconds: int = 75

    # 每日任务时间（北京时间）
    snapshot_hour: int = 5
    snapshot_minute: int = 35
    # 家庭净资产日快照（每天 06:00，北京时间）
    family_snapshot_hour: int = 6
    family_snapshot_minute: int = 0
    fx_refresh_hour: int = 6
    fx_refresh_minute: int = 5

    # 本地演示/测试时可关闭定时任务
    enable_scheduler: bool = True
    http_timeout_seconds: float = 10.0

    # ===== 阶段 6：个人数据本地化后，服务端是否还提供「有状态」个人数据接口 =====
    # 1（默认）＝ 兼容旧客户端，个人表照旧；0 ＝ 服务端只做行情/资讯/AI 网关，
    # 个人表不再建、不再挂载 /portfolios /holdings /family-assets /backup 等旧接口，
    # 每日快照与家庭净资产定时任务也一并停掉。
    enable_personal_api: bool = True

    # ===== AI 诊断（默认接智谱 GLM-4.7-Flash 免费模型，OpenAI 兼容接口） =====
    ai_enabled: bool = True
    llm_base_url: str = "https://open.bigmodel.cn/api/paas/v4"
    llm_api_key: str = ""
    llm_model: str = "glm-4.5-flash"
    llm_fallback_models: str = "glm-4-flash,glm-4.7-flash"  # 主模型 429/5xx 时按序兜底（同为智谱免费模型）
    llm_timeout_seconds: float = 90.0
    llm_max_output_tokens: int = 4000
    # 智谱混合思考模型默认关闭思考以保证延迟与成本；换其他厂商时置空（不发送该字段）
    llm_thinking: str = "disabled"
    ai_daily_limit: int = 0  # 每用户每日生成次数；0=不限次数，>0 时按北京时间 0 点重置；缓存命中/失败不扣
    ai_cache_days: int = 3  # 同结构报告复用天数
    ai_max_holdings: int = 15  # 发给模型的持仓上限，其余合并为 __OTHER__