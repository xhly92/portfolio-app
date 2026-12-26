"""阶段 6 第 2 步：删掉服务端残留的个人数据表（破坏性，**先跑 archive_personal_data.py**）。

用法（在服务器 backend 目录下）：
    python scripts/drop_personal_tables.py            # 会先要求输入 DROP 确认
    python scripts/drop_personal_tables.py --yes      # 非交互（脚本化）

删除前会自动做一份整库备份到同目录 `portfolio-before-phase6-<时间戳>.db`。
删完需要重启服务（`systemctl restart portfolio`），并把 `.env` 里的 `ENABLE_PERSONAL_API` 设为 0，
否则启动时 `create_all` 又会把空表建回来。
"""
from __future__ import annotations

import argparse
import shutil
import sqlite3
from datetime import datetime
from pathlib import Path

PERSONAL_TABLES = [
    "daily_snapshots",
    "holdings",
    "portfolios",
    "family_asset_snapshots",
    "family_asset_items",
    "family_net_worth_daily",
    "ai_reports",
]


def drop(db: Path, assume_yes: bool) -> None:
    if not db.exists():
        raise SystemExit(f"数据库不存在：{db}")

    backup = db.with_name(f"portfolio-before-phase6-{datetime.now():%Y%m%d-%H%M%S}.db")
    shutil.copy2(db, backup)
    print(f"已备份整库：{backup}")

    conn = sqlite3.connect(db)
    try:
        existing = {
            r[0] for r in conn.execute("SELECT name FROM sqlite_master WHERE type='table'").fetchall()
        }
        targets = [t for t in PERSONAL_TABLES if t in existing]
        print("将删除：" + (", ".join(targets) if targets else "（没有可删的表）"))
        if not targets:
            return
        if not assume_yes:
            answer = input("确认删除这些个人数据表？输入 DROP 继续：").strip()
            if answer != "DROP":
                raise SystemExit("已取消，未做任何改动")

        for name in targets:
            count = conn.execute(f"SELECT COUNT(*) FROM {name}").fetchone()[0]
            conn.execute(f"DROP TABLE IF EXISTS {name}")
            print(f"已删除 {name}（{count} 行）")
        conn.commit()
        conn.execute("VACUUM")
    finally:
        conn.close()
    print("完成。请确认 .env 里 ENABLE_PERSONAL_API=0，然后 systemctl restart portfolio")


def main() -> None:
    parser = argparse.ArgumentParser(description="删除服务端个人数据表（破坏性）")
    parser.add_argument("--db", default="data/portfolio.db")
    parser.add_argument("--yes", action="store_true", help="跳过交互确认")
    args = parser.parse_args()
    drop(Path(args.db), args.yes)


if __name__ == "__main__":
    main()