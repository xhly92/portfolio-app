"""英文资讯 / 评级 → 中文：后端统一翻译 + 长 TTL 缓存，客户端拿到的直接就是中文。

- 主源：Google Translate 免 key 端点 `clients5.google.com/translate_a/t`（支持一次提交多条 q 批量翻译）；
- 兜底：MyMemory `api.mymemory.translated.net/get`（匿名限额小，仅主源失败时逐条兜底）；
- 固定词表 GLOSSARY：常见评级术语（Overweight → 增持 等）、大行名与新闻来源的固定中文名，命中即不再调机器翻译；
- 所有失败一律回退原文，绝不抛异常、绝不阻塞资讯流；已是中文（含 CJK）或纯数字/代码的文本直接跳过。
"""
from __future__ import annotations

import hashlib
import re

import httpx

GOOGLE_URL = "https://clients5.google.com/translate_a/t"
MYMEMORY_URL = "https://api.mymemory.translated.net/get"
CJK_RE = re.compile(r"[\u4e00-\u9fff]")
LATIN_RE = re.compile(r"[A-Za-z]")

# 评级术语 / 常见机构 / 新闻来源固定译名（key 一律小写去空白后匹配）
GLOSSARY: dict[str, str] = {
    # ---- 评级档位 ----
    "strong buy": "强烈买入",
    "strong-buy": "强烈买入",
    "strong sell": "强烈卖出",
    "strong-sell": "强烈卖出",
    "buy": "买入",
    "sell": "卖出",
    "hold": "持有",
    "neutral": "中性",
    "equal-weight": "中性",
    "equal weight": "中性",
    "equalweight": "中性",
    "overweight": "增持",
    "underweight": "减持",
    "accumulate": "增持",
    "reduce": "减持",
    "outperform": "跑赢大盘",
    "underperform": "跑输大盘",
    "market outperform": "跑赢大盘",
    "market underperform": "跑输大盘",
    "market perform": "与大盘持平",
    "sector perform": "与行业持平",
    "peer perform": "与同业持平",
    "sector weight": "行业配置",
    "market weight": "市场配置",
    "sector outperform": "跑赢行业",
    "sector underperform": "跑输行业",
    "positive": "正面",
    "negative": "负面",
    "conviction buy": "坚定买入",
    "speculative buy": "投机性买入",
    "long-term buy": "长期买入",
    # ---- 常见机构 ----
    "goldman sachs": "高盛",
    "morgan stanley": "摩根士丹利",
    "jpmorgan": "摩根大通",
    "j.p. morgan": "摩根大通",
    "jp morgan": "摩根大通",
    "jpmorgan chase": "摩根大通",
    "bank of america": "美国银行",
    "bofa": "美国银行",
    "bofa securities": "美国银行证券",
    "citigroup": "花旗集团",
    "citi": "花旗",
    "wells fargo": "富国银行",
    "barclays": "巴克莱",
    "ubs": "瑞银",
    "deutsche bank": "德意志银行",
    "jefferies": "杰富瑞",
    "wedbush": "韦德布什",
    "raymond james": "雷蒙德·詹姆斯",
    "piper sandler": "派珀·桑德勒",
    "stifel": "斯提弗尔",
    "needham": "尼德汉",
    "bernstein": "伯恩斯坦",
    "hsbc": "汇丰",
    "nomura": "野村",
    "mizuho": "瑞穗",
    "baird": "贝尔德",
    "oppenheimer": "奥本海默",
    "cowen": "考恩",
    "susquehanna": "萨斯奎哈纳",
    "evercore isi": "Evercore ISI",
    # ---- 新闻来源（只做固定映射，未收录的来源保留英文品牌名） ----
    "reuters": "路透社",
    "bloomberg": "彭博社",
    "cnbc": "CNBC",
    "marketwatch": "MarketWatch",
    "seekingalpha": "Seeking Alpha",
    "seeking alpha": "Seeking Alpha",
    "yahoo": "雅虎财经",
    "yahoo finance": "雅虎财经",
    "benzinga": "Benzinga",
    "investing.com": "英为财情",
    "barron's": "巴伦周刊",
    "financial times": "金融时报",
    "the wall street journal": "华尔街日报",
    "wsj": "华尔街日报",
    "motley fool": "Motley Fool",
    "the motley fool": "Motley Fool",
    "zacks": "Zacks",
    "stocktwits": "Stocktwits",
    "prnewswire": "美通社",
    "business wire": "美国商业资讯",
    "globenewswire": "环球通讯社",
    "finnhub": "Finnhub",
}


def glossary_lookup(text: str | None) -> str | None:
    """命中固定词表返回中文，否则 None。"""
    if not text:
        return None
    return GLOSSARY.get(text.strip().lower())


def needs_translation(text: str | None) -> bool:
    """需要翻译：非空、含拉丁字母、且不含中文。"""
    if not text or not text.strip():
        return False
    return bool(LATIN_RE.search(text)) and not CJK_RE.search(text)


class Translator:
    def __init__(
        self,
        http: httpx.AsyncClient | None,
        cache=None,
        *,
        ttl_seconds: int = 7 * 86400,
        target: str = "zh-CN",
        timeout: float = 12.0,
        max_batch: int = 16,
        max_batch_chars: int = 1200,
    ) -> None:
        self.http = http
        self.cache = cache
        self.ttl_seconds = ttl_seconds
        self.target = target
        self.timeout = timeout
        self.max_batch = max_batch
        self.max_batch_chars = max_batch_chars

    # ------------------------------------------------------------ 缓存
    @staticmethod
    def _key(text: str) -> str:
        return "nw:tr:zh:" + hashlib.sha1(text.encode("utf-8")).hexdigest()

    async def _cache_get(self, text: str) -> str | None:
        if self.cache is None:
            return None
        try:
            val = await self.cache.get_json(self._key(text))
            return val if isinstance(val, str) and val.strip() else None
        except Exception:
            return None

    async def _cache_set(self, text: str, translated: str) -> None:
        if self.cache is None:
            return
        try:
            await self.cache.set_json(self._key(text), translated, self.ttl_seconds)
        except Exception:
            pass

    # ------------------------------------------------------------ 对外接口
    async def translate_text(self, text: str | None) -> str | None:
        res = await self.translate_texts([text])
        return res[0]

    async def translate_texts(self, texts: list[str | None]) -> list[str | None]:
        """按输入顺序返回中文译文；无需翻译/翻译失败时原样返回对应文本。"""
        if not texts:
            return []
        out: list[str | None] = list(texts)
        if self.http is None:
            # 无 HTTP 客户端时仍应用固定词表（单测/离线场景也能稳定翻译评级术语）
            for i, t in enumerate(texts):
                g = glossary_lookup(t)
                if g:
                    out[i] = g
            return out

        unique_todo: list[str] = []
        for i, t in enumerate(texts):
            if not needs_translation(t):
                continue
            g = glossary_lookup(t)
            if g:
                out[i] = g
                continue
            cached = await self._cache_get(t)  # type: ignore[arg-type]
            if cached:
                out[i] = cached
                continue
            assert t is not None
            if t not in unique_todo:
                unique_todo.append(t)

        if not unique_todo:
            return out

        translated_map = await self._translate_unique(unique_todo)
        for orig, zh in translated_map.items():
            await self._cache_set(orig, zh)
        for i, t in enumerate(texts):
            if t in translated_map:
                out[i] = translated_map[t]
        return out

    def localize_source(self, source: str | None) -> str | None:
        """新闻来源只做固定词表映射（未收录的品牌名保留英文），不走机器翻译避免把品牌名译怪。"""
        if not source:
            return source
        return glossary_lookup(source) or source

    # ------------------------------------------------------------ 内部实现
    def _chunks(self, texts: list[str]) -> list[list[str]]:
        chunks: list[list[str]] = []
        cur: list[str] = []
        cur_chars = 0
        for t in texts:
            if cur and (len(cur) >= self.max_batch or cur_chars + len(t) > self.max_batch_chars):
                chunks.append(cur)
                cur, cur_chars = [], 0
            cur.append(t)
            cur_chars += len(t)
        if cur:
            chunks.append(cur)
        return chunks

    async def _translate_unique(self, unique: list[str]) -> dict[str, str]:
        result: dict[str, str] = {}
        for chunk in self._chunks(unique):
            got = await self._google_batch(chunk)
            if got is None:
                # 批量失败：逐条重试 Google，再降级 MyMemory；都失败就跳过（保留原文）
                for t in chunk:
                    one = await self._google_batch([t])
                    zh = one[0] if one else await self._mymemory_one(t)
                    if zh:
                        result[t] = zh
                continue
            for orig, zh in zip(chunk, got):
                if zh:
                    result[orig] = zh
        return result

    async def _google_batch(self, texts: list[str]) -> list[str] | None:
        if self.http is None or not texts:
            return None
        params: list[tuple[str, str]] = [("client", "dict-chrome-ex"), ("sl", "en"), ("tl", self.target)]
        params += [("q", t) for t in texts]
        try:
            r = await self.http.get(GOOGLE_URL, params=params, timeout=self.timeout)
        except httpx.HTTPError:
            return None
        if r.status_code != 200:
            return None
        try:
            data = r.json()
        except ValueError:
            return None
        if isinstance(data, str):
            data = [data]
        if not isinstance(data, list) or len(data) != len(texts):
            return None
        out: list[str] = []
        for item in data:
            if isinstance(item, list):
                item = item[0] if item else ""
            if not isinstance(item, str) or not item.strip():
                return None
            out.append(item.strip())
        return out

    async def _mymemory_one(self, text: str) -> str | None:
        if self.http is None:
            return None
        try:
            r = await self.http.get(
                MYMEMORY_URL,
                params={"q": text, "langpair": f"en|{self.target}"},
                timeout=self.timeout,
            )
            if r.status_code != 200:
                return None
            payload = r.json()
        except (httpx.HTTPError, ValueError):
            return None
        if not isinstance(payload, dict):
            return None
        zh = ((payload.get("responseData") or {}).get("translatedText") or "").strip()
        if not zh or "MYMEMORY WARNING" in zh.upper() or "QUERY LENGTH LIMIT" in zh.upper():
            return None
        return zh