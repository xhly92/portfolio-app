"""把内部计算结果整理成 API 响应结构的小工具。"""
from __future__ import annotations

from datetime import datetime, timezone

from .services.scoring import MARKET_LABELS


def market_status_list(status: dict[str, bool]) -> list[dict]:
    return [
        {"market": m, "label": MARKET_LABELS[m], "is_open": bool(status.get(m, False))}
        for m in ("CN", "US")
    ]


def present_summary(raw: dict) -> dict:
    return {
        "portfolio": raw["portfolio"],
        "display_currency": raw["display_currency"],
        "fx": raw["fx"],
        "market_status": market_status_list(raw["market_status"]),
        "total_value": raw["total_value"],
        "total_cost": raw["total_cost"],
        "total_pnl": raw["total_pnl"],
        "total_pnl_pct": raw["total_pnl_pct"],
        "realized_pnl": raw.get("realized_pnl", 0),
        "prev_value_display": raw["prev_value_display"],
        "today_pnl": raw["today_pnl"],
        "health": raw["health"],
        "allocation": raw["allocation"],
        "holdings": raw["holdings"],
        "generated_at": datetime.now(timezone.utc),
    }


def present_overview(raw: dict) -> dict:
    return {
        "display_currency": raw["display_currency"],
        "fx": raw["fx"],
        "market_status": market_status_list(raw["market_status"]),
        "total_value": raw["total_value"],
        "total_cost": raw["total_cost"],
        "total_pnl": raw["total_pnl"],
        "total_pnl_pct": raw["total_pnl_pct"],
        "realized_pnl": raw.get("realized_pnl", 0),
        "prev_value_display": raw["prev_value_display"],
        "today_pnl": raw["today_pnl"],
        "health": raw["health"],
        "allocation": raw["allocation"],
        "holdings": raw["holdings"],
        "portfolios": raw["portfolios"],
        "generated_at": datetime.now(timezone.utc),
    }