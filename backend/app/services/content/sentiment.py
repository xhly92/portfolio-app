"""新闻情绪自算（免 key、纯本地词表）。

为什么不用外部情绪接口：
- Alpha Vantage `NEWS_SENTIMENT` 已是**付费端点**（免费 key 直接返回
  `This is a premium endpoint`，2026-12-24 用真实 key 在服务器实测）；
- Finnhub `news-sentiment` / `stock/social-sentiment` 同样是付费档（免费 key 403）。
所以情绪在本地算：对英文标题 + 摘要做财经词表打分，输出「利多 / 中性 / 利空」+ 分值。
只用于给新闻挂一个粗略倾向标签，不代表预测，也不参与健康分计算。
"""
from __future__ import annotations

import re

# 词表命中即计一次；同一词在标题/摘要里重复只算一次，避免长文刷分
POSITIVE_TERMS = (
    "beat", "beats", "topped estimates", "tops estimates", "surge", "surges", "soar", "soars",
    "rally", "rallies", "jump", "jumps", "gain", "gains", "rise", "rises", "climb", "climbs",
    "record high", "all-time high", "upgrade", "upgraded", "outperform", "overweight", "buy rating",
    "raise", "raised", "raises guidance", "hikes dividend", "strong demand", "strong quarter",
    "profit", "profits", "growth", "expands", "expansion", "wins", "won", "approval", "approved",
    "breakthrough", "partnership", "buyback", "bullish", "accumulate", "upside", "blowout",
    "better than expected", "above expectations", "accelerates", "momentum", "record revenue",
)
NEGATIVE_TERMS = (
    "miss", "misses", "missed estimates", "plunge", "plunges", "slump", "slumps", "tumble", "tumbles",
    "sink", "sinks", "drop", "drops", "fall", "falls", "slide", "slides", "decline", "declines",
    "downgrade", "downgraded", "underperform", "underweight", "sell rating", "cut", "cuts",
    "cuts guidance", "lowers guidance", "weak demand", "weak quarter", "loss", "losses",
    "lawsuit", "sued", "probe", "investigation", "subpoena", "recall", "layoff", "layoffs",
    "warning", "warns", "bankruptcy", "fraud", "short seller", "halt", "halted", "delisting",
    "bearish", "sell-off", "selloff", "below expectations", "worse than expected", "slowdown",
    "resigns", "outage", "breach", "fine", "penalty", "antitrust", "tariff",
)

_POS_RE = re.compile("|".join(rf"\b{re.escape(t)}\b" for t in POSITIVE_TERMS), re.IGNORECASE)
_NEG_RE = re.compile("|".join(rf"\b{re.escape(t)}\b" for t in NEGATIVE_TERMS), re.IGNORECASE)

BULLISH_LABEL = "利多"
BEARISH_LABEL = "利空"
NEUTRAL_LABEL = "中性"
LABEL_THRESHOLD = 0.2  # |score| >= 0.2 才算有倾向


def score_text(*parts: str | None) -> float:
    """词表打分，返回 -1~1（正数偏多、负数偏空）。"""
    text = " ".join(p for p in parts if p)
    if not text.strip():
        return 0.0
    pos = len({m.group(0).lower() for m in _POS_RE.finditer(text)})
    neg = len({m.group(0).lower() for m in _NEG_RE.finditer(text)})
    if pos == 0 and neg == 0:
        return 0.0
    raw = pos - neg
    return round(raw / (abs(raw) + 2), 3)


def label_for(score: float) -> str:
    if score >= LABEL_THRESHOLD:
        return BULLISH_LABEL
    if score <= -LABEL_THRESHOLD:
        return BEARISH_LABEL
    return NEUTRAL_LABEL


def sentiment_for(title: str | None, summary: str | None = None) -> dict:
    """给一条新闻算情绪：{"label": "利多", "score": 0.33}。"""
    score = score_text(title, summary)
    return {"label": label_for(score), "score": score}