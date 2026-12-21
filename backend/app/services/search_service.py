"""标的搜索：腾讯 SmartBox 实时联想 + 本地 assets 目录合并去重。

SmartBox 返回格式（示例）:
  v_hint="sh~600519~贵州茅台~gzmt~GP-A^sz~399300~沪深300~hs300~ZS"
字段: 市场~代码~名称~拼音首字母~类型；ZS 为指数，直接过滤。
"""
from __future__ import annotations

import inspect
import json
import re
from dataclasses import dataclass

import httpx
from sqlalchemy import or_, select
from sqlalchemy.ext.asyncio import AsyncSession

from ..models import Asset
from .sector import classify_sector, guess_asset_type

SMARTBOX_URL = "https://smartbox.gtimg.cn/s3/"
_US_TENCENT_SUFFIXES = {"oq", "n", "am", "a", "p", "d", "e", "k", "o"}
_CN_ALLOWED_TYPES = {"GP-A": "STOCK", "ETF": "ETF", "LOF": "ETF"}
_FULLWIDTH_TILDE = "\uff5e"


@dataclass(slots=True)
class SearchHit:
    symbol_key: str
    symbol: str
    market: str
    asset_type: str
    name: str
    pinyin: str | None
    currency: str
    source: str


def _decode_hint(raw_text: str) -> str:
    match = re.search(r'v_hint="(.*)"', raw_text, flags=re.S)
    if not match:
        return ""
    inner = match.group(1)
    try:
        return json.loads('"' + inner.replace('"', '\\"') + '"')
    except json.JSONDecodeError:
        return inner


def parse_smartbox_response(raw_text: str) -> list[SearchHit]:
    """纯函数，便于单测。"""
    decoded = _decode_hint(raw_text)
    if not decoded or decoded == "N":
        return []
    hits: list[SearchHit] = []
    seen: set[str] = set()
    for entry in decoded.split("^"):
        parts = entry.replace(_FULLWIDTH_TILDE, "~").split("~")
        if len(parts) < 5:
            continue
        market_raw, code, name, pinyin, type_raw = (p.strip() for p in parts[:5])
        name = name.strip()
        type_upper = type_raw.upper()
        if market_raw in ("sh", "sz"):
            asset_type = _CN_ALLOWED_TYPES.get(type_upper)
            if asset_type is None:
                continue  # 指数、债券、场外基金等不纳入 V1.0
            if len(code) != 6 or not code.isdigit():
                continue
            symbol_key = f"CN:{code}"
            symbol = code
            currency = "CNY"
        elif market_raw == "us":
            if type_upper != "GP":
                continue
            ticker = code
            if "." in code:
                head, _, suffix = code.rpartition(".")
                if suffix.lower() in _US_TENCENT_SUFFIXES:
                    ticker = head
            ticker = ticker.upper()
            if not re.fullmatch(r"[A-Z0-9.\-]{1,16}", ticker):
                continue
            asset_type = "ETF" if ("etf" in name.lower() or "基金" in name) else "STOCK"
            symbol_key = f"US:{ticker}"
            symbol = ticker
            currency = "USD"
        else:
            continue
        if symbol_key in seen:
            continue
        seen.add(symbol_key)
        hits.append(
            SearchHit(
                symbol_key=symbol_key,
                symbol=symbol,
                market=symbol_key.split(":", 1)[0],
                asset_type=asset_type,
                name=name,
                pinyin=(pinyin.lower() if pinyin and pinyin != "*" else None),
                currency=currency,
                source="tencent",
            )
        )
    return hits


class SearchService:
    def __init__(self, client: httpx.AsyncClient, remote_search=None) -> None:
        self._client = client
        self._remote_search = remote_search or self._smartbox_search

    async def _smartbox_search(self, query: str) -> list[SearchHit]:
        try:
            resp = await self._client.get(
                SMARTBOX_URL, params={"v": "2", "q": query, "t": "all", "c": "1"}, timeout=5.0
            )
            resp.raise_for_status()
        except httpx.HTTPError:
            return []
        return parse_smartbox_response(resp.content.decode("utf-8", errors="replace"))

    async def _local_search(self, session: AsyncSession, query: str, limit: int) -> list[SearchHit]:
        q = query.strip().lower()
        if not q:
            return []
        like = f"%{q}%"
        stmt = (
            select(Asset)
            .where(
                or_(
                    Asset.symbol_key.ilike(f"%:{q}%"),
                    Asset.name.ilike(f"%{query.strip()}%"),
                    Asset.name_en.ilike(like),
                    Asset.pinyin.ilike(f"%{q}%"),
                )
            )
            .limit(limit)
        )
        assets = (await session.execute(stmt)).scalars().all()
        return [
            SearchHit(
                symbol_key=a.symbol_key,
                symbol=a.symbol_key.split(":", 1)[1],
                market=a.market,
                asset_type=a.asset_type,
                name=a.name,
                pinyin=a.pinyin,
                currency=a.currency,
                source="local",
            )
            for a in assets
        ]

    @staticmethod
    def _rank(hit: SearchHit, q: str) -> int:
        sym = hit.symbol.lower()
        name = (hit.name or "").lower()
        py = (hit.pinyin or "").lower()
        if sym == q:
            return 0
        if sym.startswith(q):
            return 1
        if py == q or py.startswith(q):
            return 2
        if name.startswith(q):
            return 3
        return 4

    async def search(self, session: AsyncSession, query: str, limit: int = 20) -> list[SearchHit]:
        query = (query or "").strip()
        if not query:
            return []
        remote, local = [], []
        try:
            remote = self._remote_search(query)
            if inspect.isawaitable(remote):
                remote = await remote
        except Exception:  # 远程联想失败不影响本地目录搜索
            remote = []
        try:
            local = await self._local_search(session, query, limit)
        except Exception:
            local = []

        merged: dict[str, SearchHit] = {}
        for hit in local:
            merged[hit.symbol_key] = hit
        for hit in remote:
            # 远程结果更新鲜（带名称/类型），但若本地已有同名标的，用远程的
            merged[hit.symbol_key] = hit

        q = query.lower()
        ordered = sorted(merged.values(), key=lambda h: (self._rank(h, q), 0 if h.source == "local" else 1))
        return ordered[:limit]

    @staticmethod
    def to_asset_fields(hit: SearchHit) -> dict:
        """把搜索结果转换为 assets 表字段（新增持仓时若标的尚未入库则用它初始化）。"""
        asset_type = hit.asset_type or guess_asset_type(hit.symbol_key, hit.name)
        return {
            "asset_type": asset_type,
            "name": hit.name,
            "pinyin": hit.pinyin,
            "currency": hit.currency,
            "sector": classify_sector(hit.symbol_key, hit.name, asset_type),
        }