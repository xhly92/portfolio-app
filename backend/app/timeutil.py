"""跨时区交易时段判断。"""
from __future__ import annotations

from datetime import datetime, time, timedelta, timezone
from zoneinfo import ZoneInfo

TZ_SH = ZoneInfo("Asia/Shanghai")
TZ_NY = ZoneInfo("America/New_York")

# A 股：北京时间 09:30-11:30, 13:00-15:00
_CN_MORNING = (time(9, 30), time(11, 30))
_CN_AFTERNOON = (time(13, 0), time(15, 0))
# 美股：纽约时间 09:30-16:00（夏令时/冬令时由时区库自动处理）
_US_SESSION = (time(9, 30), time(16, 0))


def now_sh() -> datetime:
    return datetime.now(TZ_SH)


def now_utc() -> datetime:
    return datetime.now(timezone.utc)


def _in_window(t: time, window: tuple[time, time]) -> bool:
    return window[0] <= t <= window[1]


def market_in_session(market: str, at_utc: datetime | None = None) -> bool:
    """是否处于交易时段（仅按工作日 + 时段判断，未接入节假日日历，见 README 已知限制）。"""
    at = (at_utc or now_utc()).astimezone(timezone.utc)
    if market == "CN":
        local = at.astimezone(TZ_SH)
        if local.weekday() >= 5:
            return False
        t = local.time()
        return _in_window(t, _CN_MORNING) or _in_window(t, _CN_AFTERNOON)
    if market == "US":
        local = at.astimezone(TZ_NY)
        if local.weekday() >= 5:
            return False
        return _in_window(local.time(), _US_SESSION)
    return False


def any_market_open(at_utc: datetime | None = None) -> bool:
    return any(market_in_session(m, at_utc) for m in ("CN", "US"))


def today_sh_date() -> "date":  # type: ignore[name-defined]
    return now_sh().date()


def next_run_time_sh(hour: int, minute: int, at_utc: datetime | None = None) -> datetime:
    """返回下一个北京时间 hour:minute 对应的 UTC 时刻。"""
    now = (at_utc or now_utc()).astimezone(TZ_SH)
    candidate = now.replace(hour=hour, minute=minute, second=0, microsecond=0)
    if candidate <= now:
        candidate += timedelta(days=1)
    return candidate.astimezone(timezone.utc)