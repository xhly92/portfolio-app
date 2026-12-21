"""演示脚本：对着运行中的后端走一遍完整用户流程（真实行情）并打印关键结果。

用法:
    python scripts/demo_flow.py --base-url http://127.0.0.1:8000 --token demo-token
"""
from __future__ import annotations

import argparse
import json
import sys

import httpx

DEMO_PORTFOLIOS = [
    ("美股长持", "USD", [
        ("US:NVDA", "150", "90"),
        ("US:QQQ", "38", "580"),
        ("US:TLT", "60", "95"),
    ]),
    ("A股红利", "CNY", [
        ("CN:600519", "100", "1500"),
        ("CN:510300", "5000", "3.9"),
    ]),
    ("股债平衡", "CNY", [
        ("CN:511260", "100", "135"),
        ("US:TLT", "30", "92"),
    ]),
]


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--base-url", default="http://127.0.0.1:8000")
    parser.add_argument("--token", default="demo-token")
    parser.add_argument("--sample-out", default="")
    args = parser.parse_args()

    client = httpx.Client(base_url=args.base_url, headers={"Authorization": f"Bearer {args.token}"}, timeout=30)

    r = client.get("/healthz")
    r.raise_for_status()

    print("== 搜索测试（代码 / 中文名 / 拼音首字母）")
    for q in ("688", "茅台", "gzmt", "nvda", "qqq", "国债"):
        r = client.get("/api/v1/assets/search", params={"q": q, "limit": 5})
        r.raise_for_status()
        items = r.json()["items"]
        print(f"  q={q!r}: " + ", ".join(f"{i['symbol_key']}({i['name']},{i['asset_type']},{i['last_price']})" for i in items[:4]))

    existing = client.get("/api/v1/portfolios").json()["items"]
    existing_by_name = {p["name"]: p["id"] for p in existing}

    portfolio_ids: dict[str, str] = {}
    for name, currency, holdings in DEMO_PORTFOLIOS:
        pid = existing_by_name.get(name)
        if pid is None:
            r = client.post("/api/v1/portfolios", json={"name": name, "base_currency": currency})
            r.raise_for_status()
            pid = r.json()["id"]
        portfolio_ids[name] = pid
        for symbol_key, qty, cost in holdings:
            r = client.post(f"/api/v1/portfolios/{pid}/holdings", json={"symbol_key": symbol_key, "quantity": qty, "avg_cost": cost})
            if r.status_code != 200:
                print(f"  !! 添加 {symbol_key} 失败: {r.status_code} {r.text}")
                continue
            body = r.json()
            print(f"  {name} += {symbol_key} x{qty} @ {cost}  merged={body['merged']}")

    print("\n== 全部资产概览 (USD)")
    r = client.get("/api/v1/portfolios/overview", params={"currency": "USD"})
    r.raise_for_status()
    ov = r.json()
    print(f"  FX USD/CNY = {ov['fx']['usd_cny']} ({ov['fx']['date']})")
    print(f"  总资产 = ${ov['total_value']}  累计收益 = {ov['total_pnl']} ({ov['total_pnl_pct']}%)")
    for row in ov["today_pnl"]:
        print(f"  今日盈亏 [{row['label']}] {row['amount']} {row['currency']} ({row['pct']}%)")
    print(f"  健康分 = {ov['health']['score']} ({ov['health']['grade']} {ov['health']['grade_label']})")
    for w in ov["health"]["warnings"]:
        print(f"    [{w['level']}] {w['title']}: {w['message']} (-{w['deducted']})")
    for h in ov["holdings"]:
        print(f"    {h['symbol_key']:<10} {h['name'][:10]:<12} 占比 {h['weight']:>6}%  市值 ${h['market_value_display']:>10}  盈亏 {h['pnl_pct']:>7}%  现价 {h['last_price']} ({h['currency']})")

    print("\n== 单组合：美股长持 (USD)")
    r = client.get(f"/api/v1/portfolios/{portfolio_ids['美股长持']}/summary", params={"currency": "USD"})
    r.raise_for_status()
    s = r.json()
    print(f"  总资产 = ${s['total_value']}  成本 = ${s['total_cost']}  累计收益 = {s['total_pnl']} ({s['total_pnl_pct']}%)")
    print(f"  市场状态: " + ", ".join(f"{m['label']}={'盘中' if m['is_open'] else '休市'}" for m in s["market_status"]))
    print(f"  配置 by_market: " + ", ".join(f"{i['label']} {i['weight']}%" for i in s["allocation"]["by_market"]))
    print(f"  配置 by_sector: " + ", ".join(f"{i['label']} {i['weight']}%" for i in s["allocation"]["by_sector"]))
    print(f"  健康分 = {s['health']['score']} ({s['health']['grade']})")

    print("\n== 每日快照")
    r = client.post(f"/api/v1/portfolios/{portfolio_ids['美股长持']}/snapshots")
    r.raise_for_status()
    print("  snapshot:", r.json())
    r = client.get(f"/api/v1/portfolios/{portfolio_ids['美股长持']}/snapshots", params={"days": 30, "currency": "USD"})
    print("  curve points:", len(r.json()["points"]))

    print("\n== 行情状态 / 下拉刷新")
    r = client.get("/api/v1/market/status")
    print("  status:", json.dumps(r.json(), ensure_ascii=False))
    r = client.post("/api/v1/market/refresh", json={})
    r.raise_for_status()
    body = r.json()
    print(f"  refresh: updated={body['updated']} failed={body['failed']} fx_updated={body['fx_updated']}")

    if args.sample_out:
        with open(args.sample_out, "w", encoding="utf-8") as f:
            json.dump(ov, f, ensure_ascii=False, indent=2)
        print(f"\n样例概览 JSON 已写入 {args.sample_out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())