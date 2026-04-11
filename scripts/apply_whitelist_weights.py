import re
import sqlite3
import sys
from pathlib import Path

# Usage:
#   python scripts/apply_whitelist_weights.py <whitelist_text_file> [db_path]
#
# Rule:
# - Extract CJK characters from whitelist text.
# - For single-character rows in dict table, if word not in whitelist -> set freq=10000.
# - Characters in whitelist keep their original freq.


def extract_cjk_chars(text: str) -> set[str]:
    chars = set()
    for ch in text:
        cp = ord(ch)
        # CJK Unified Ideographs + Extension A
        if (0x3400 <= cp <= 0x4DBF) or (0x4E00 <= cp <= 0x9FFF):
            chars.add(ch)
    return chars


def main() -> int:
    if len(sys.argv) < 2:
        print("Usage: python scripts/apply_whitelist_weights.py <whitelist_text_file> [db_path]")
        return 1

    whitelist_path = Path(sys.argv[1])
    db_path = Path(sys.argv[2]) if len(sys.argv) >= 3 else Path("app/src/main/assets/pinyin_dict.db")

    if not whitelist_path.exists():
        print(f"Whitelist file not found: {whitelist_path}")
        return 2
    if not db_path.exists():
        print(f"DB file not found: {db_path}")
        return 3

    text = whitelist_path.read_text(encoding="utf-8")
    whitelist = extract_cjk_chars(text)

    conn = sqlite3.connect(str(db_path))
    cur = conn.cursor()

    cur.execute("SELECT rowid, word, freq FROM dict WHERE LENGTH(word)=1")
    rows = cur.fetchall()

    updates = []
    sample_updated = []
    sample_kept = []

    for rowid, word, freq in rows:
        if word not in whitelist:
            if freq != 10000:
                updates.append((10000, rowid))
                if len(sample_updated) < 10:
                    sample_updated.append((word, freq, 10000))
        else:
            if len(sample_kept) < 10:
                sample_kept.append((word, freq))

    if updates:
        cur.executemany("UPDATE dict SET freq=? WHERE rowid=?", updates)
        conn.commit()

    print(f"whitelist_cjk_count={len(whitelist)}")
    print(f"single_char_rows={len(rows)}")
    print(f"updated_to_10000={len(updates)}")
    print("sample_updated(before->after)=", sample_updated)
    print("sample_kept(whitelist)=", sample_kept)

    conn.close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
