"""阶段 6 第 1 步：把服务端还残留的个人数据整表导出成 JSON 留档（**只读，不改库**）。

用法（在服务器 backend 目录下）：
    python scripts/archive_personal_data.py                      # 默认读 data/portfolio.db
    python scripts/archive_personal_data.py --db /path/portfolio.db --out /opt/portfolio/archive
    python scripts/archive_personal_data.py --db ... --include-users

输出：`<out>/personal-data-YYYYmmdd-HHMMSS.json`，同时打印每张表的行数。
导出完成、确认文件存在且行数与线上一致之后，才能跑 `drop_personal_tables.py`。
"""
from __future__ import annotations

import argparse
import json
import sqlite3
from datetime import datetime
from pathlib import Path

PERSONAL_TABLES = [
    "portfolios",
    "holdings",
    "daily_snapshots",
    "family_asset_items",
    "family_asset_snapshots",
    "family_net_worth_daily",
    "ai_reports",
]


def dump(db: Path, out: Path, include_users: bool) -> Path:
    if not db.exists():
        raise SystemExit(f"数据库不存在：{db}")
    out.mkdir(parents=True, exist_ok=True)
    target = out / f"personal-data-{datetime.now():%Y%m%d-%H%M%S}.json"

    conn = sqlite3.connect(f"file:{db}?mode=ro", uri=True)
    conn.row_factory = sqlite3.Row
    try:
        existing = {
            r[0] for r in conn.execute("SELECT name FROM sqlite_master WHERE type='table'").fetchall()
        }
        tables = [t for t in PERSONAL_TABLES if t in existing]
        if include_users and "users" in existing:
            tables.append("users")

        payload: dict[str, object] = {
            "archived_at": datetime.now().isoformat(timespec="seconds"),
            "database": str(db),
            "tables": {},
        }
        for name in tables:
            rows = [dict(r) for r in conn.execute(f"SELECT * FROM {name}").fetchall()]
            payload["tables"][name] = rows
            print(f"{name}: {len(rows)} 行")
        missing = [t for t in PERSONAL_TABLES if t not in existing]
        if missing:
            print(f"（库里本来就没有这些表：{', '.join(missing)}）")
    finally:
        conn.close()

    target.write_text(json.dumps(payload, ensure_ascii=False, indent=2, default=str), encoding="utf-8")
    print(f"已导出：{target}")
    return target


def main() -> None:
    parser = argparse.ArgumentParser(description="导出服务端残留的个人数据（只读）")
    parser.add_argument("--db", default="data/portfolio.db", help="SQLite 路径，默认 data/portfolio.db")
    parser.add_argument("--out", default="/opt/portfolio/archive", help="导出目录")
    parser.add_argument("--include-users", action="store_true", help="连 users 表一起导出")
    args = parser.parse_args()
    dump(Path(args.db), Path(args.out), args.include_users)


if __name__ == "__main__":
    main()