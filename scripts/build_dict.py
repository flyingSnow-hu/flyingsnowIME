#!/usr/bin/env python3
"""
Convert luna_pinyin.dict.yaml → assets/pinyin_dict.db (SQLite)

Schema:
  CREATE TABLE dict (
      word    TEXT NOT NULL,
      pinyin  TEXT NOT NULL,   -- full pinyin string, e.g. "zhong guo"
      freq    INTEGER NOT NULL DEFAULT 0
  );
  CREATE INDEX idx_pinyin ON dict(pinyin);

Entry format in yaml (after the "..." separator):
  word<TAB>pinyin[<TAB>freq%]
  e.g.  中国    zhong guo    100%
        中      zhong
"""

import re
import sqlite3
import sys
from pathlib import Path

YAML_PATH  = Path(__file__).parent / "luna_pinyin.dict.yaml"
DB_OUT     = Path(__file__).parent.parent / "app/src/main/assets/pinyin_dict.db"

def parse_freq(s: str) -> int:
    """Convert '99.93%' or '100%' or '0%' to integer 0-10000 (basis points)."""
    s = s.strip().rstrip('%')
    try:
        return round(float(s) * 100)  # 100% → 10000, 0.01% → 1
    except ValueError:
        return 0

def main():
    DB_OUT.parent.mkdir(parents=True, exist_ok=True)
    if DB_OUT.exists():
        DB_OUT.unlink()

    conn = sqlite3.connect(str(DB_OUT))
    cur  = conn.cursor()
    cur.execute("""
        CREATE TABLE dict (
            word   TEXT NOT NULL,
            pinyin TEXT NOT NULL,
            freq   INTEGER NOT NULL DEFAULT 0
        )
    """)
    cur.execute("CREATE INDEX idx_pinyin ON dict(pinyin)")

    in_data = False
    inserted = 0
    skipped  = 0

    with open(YAML_PATH, encoding="utf-8") as f:
        for raw in f:
            line = raw.rstrip("\n")

            # The data block starts after the "..." YAML terminator
            if not in_data:
                if line == "...":
                    in_data = True
                continue

            # Skip blank lines and comments
            if not line or line.startswith("#"):
                continue

            parts = line.split("\t")
            if len(parts) < 2:
                skipped += 1
                continue

            word   = parts[0].strip()
            pinyin = parts[1].strip()
            freq   = parse_freq(parts[2]) if len(parts) >= 3 else 0

            # Skip entries that are not Han characters or useful symbols
            if not word or not pinyin:
                skipped += 1
                continue

            cur.execute("INSERT INTO dict VALUES (?,?,?)", (word, pinyin, freq))
            inserted += 1

            if inserted % 50000 == 0:
                conn.commit()
                print(f"  {inserted} rows...", flush=True)

    conn.commit()
    conn.close()

    size_kb = DB_OUT.stat().st_size // 1024
    print(f"Done: {inserted} rows inserted, {skipped} skipped. DB size: {size_kb} KB → {DB_OUT}")

if __name__ == "__main__":
    main()
