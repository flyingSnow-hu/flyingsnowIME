#!/usr/bin/env python3
"""
scripts/build_dict_v2.py

Builds a comprehensive pinyin→character SQLite dictionary from two sources:

  1. CC-CEDICT (mdbg.net, gzip ~4MB)
     Human-curated dictionary with BOTH traditional and simplified Chinese.
     Each single-character entry gives us: traditional form, simplified form,
     all Mandarin readings (tone numbers stripped to plain pinyin).

  2. makemeahanzi/dictionary.txt (optional)
      Supplementary readings for characters missing in CC-CEDICT.

Frequency tiers (lower value = higher IME candidate priority):
    1 ... N      simplified Chinese corpus frequency rank (hermitdave/FrequencyWords zh)
 10 001 ...    traditional Chinese corpus frequency rank (zh_tw)
  50 000       basic CJK (U+4E00–U+9FFF) not in any list
  80 000       CJK Extension A (U+3400–U+4DBF)
  90 000       CJK Compatibility (U+F900–U+FAFF)
 100 000       Extension B+ and everything else

Secondary readings get base + 50 per index so the primary reading always wins.
ü is stored as v (standard Chinese IME keyboard convention).
"""

import sys
import re
import gzip
import json
import shutil
import unicodedata
import sqlite3
import urllib.request
from pathlib import Path

# ── paths ──────────────────────────────────────────────────────────────────
SCRIPT_DIR  = Path(__file__).parent
ROOT        = SCRIPT_DIR.parent

DB_OUT      = ROOT / 'app/src/main/assets/pinyin_dict.db'
DB_BACKUP   = ROOT / 'app/src/main/assets/pinyin_dict_luna.db'
CEDICT_FILE = SCRIPT_DIR / 'cedict.txt.gz'
MAKEME_FILE = SCRIPT_DIR / 'makeme_dict.txt'
FREQ_ZH_FILE   = SCRIPT_DIR / 'freq_zh.txt'
FREQ_ZHTW_FILE = SCRIPT_DIR / 'freq_zhtw.txt'

CEDICT_URL  = 'https://www.mdbg.net/chinese/export/cedict/cedict_1_0_ts_utf-8_mdbg.txt.gz'
MAKEME_URL  = 'https://raw.githubusercontent.com/skishore/makemeahanzi/master/dictionary.txt'
FREQ_ZH_URL   = 'https://cdn.jsdelivr.net/gh/hermitdave/FrequencyWords@master/content/2016/zh/zh_50k.txt'
FREQ_ZHTW_URL = 'https://cdn.jsdelivr.net/gh/hermitdave/FrequencyWords@master/content/2016/zh_tw/zh_tw_50k.txt'


# ── helpers ────────────────────────────────────────────────────────────────

def download(url: str, dest: Path, label: str) -> bool:
    try:
        print(f'  Downloading {label} ...')
        req = urllib.request.Request(url, headers={'User-Agent': 'Mozilla/5.0'})
        with urllib.request.urlopen(req, timeout=90) as r:
            data = r.read()
        dest.write_bytes(data)
        print(f'    -> {dest.name}  ({len(data) // 1024} KB)')
        return True
    except Exception as e:
        print(f'    -> FAILED: {e}')
        return False


def cedict_pinyin_to_plain(pinyin_token: str) -> str:
    """
    Convert a single CC-CEDICT pinyin token to tone-less IME pinyin.
    Examples:  'long2' → 'long',  'lu:4' → 'lv',  'r5' → 'r',  'a1' → 'a'
    """
    p = pinyin_token.lower()
    p = p.replace('u:', 'v')        # ü notation in CC-CEDICT
    p = re.sub(r'[1-5]+$', '', p)   # strip trailing tone digit(s)
    return p.strip()


def makeme_pinyin_to_plain(pinyin_with_tone: str) -> str:
    """
    Strip diacritics from makemeahanzi pinyin (tone-mark style).
    Examples: 'nǐ' → 'ni',  'lǜ' → 'lv'
    """
    nfd = unicodedata.normalize('NFD', pinyin_with_tone)
    nfd = nfd.replace('u\u0308', 'v')   # u + combining diaeresis → v (ü→v)
    return ''.join(c for c in nfd
                   if unicodedata.category(c) != 'Mn').lower()


def load_freq_list(path: Path, base_rank: int = 1) -> dict:
    """
    Parse a 'word count' frequency file (hermitdave/FrequencyWords format).
    Extracts single-character entries, sorts by frequency descending,
    and returns {char: rank} where rank starts at base_rank.
    """
    if not path.exists():
        print(f'  WARNING: {path.name} not found, skipping')
        return {}
    entries = []
    for line in path.read_text(encoding='utf-8', errors='ignore').splitlines():
        parts = line.strip().split()
        if len(parts) >= 2 and len(parts[0]) == 1:
            try:
                entries.append((int(parts[1]), parts[0]))
            except ValueError:
                pass
    entries.sort(key=lambda x: -x[0])   # most frequent → lowest rank number
    rank = {char: base_rank + i for i, (_, char) in enumerate(entries)}
    print(f'  {path.name}: {len(rank)} single-char entries')
    return rank


def load_multi_word_freq(path: Path) -> dict:
    """
    Parse a 'word count' frequency file and extract multi-char words (2-4 chars).
    Returns {word: rank} sorted by frequency descending, rank starting at 1.
    """
    if not path.exists():
        print(f'  WARNING: {path.name} not found, skipping multi-word freq')
        return {}
    entries = []
    for line in path.read_text(encoding='utf-8', errors='ignore').splitlines():
        parts = line.strip().split()
        if len(parts) >= 2 and 2 <= len(parts[0]) <= 4:
            try:
                entries.append((int(parts[1]), parts[0]))
            except ValueError:
                pass
    entries.sort(key=lambda x: -x[0])
    rank = {word: i + 1 for i, (_, word) in enumerate(entries)}
    print(f'  {path.name}: {len(rank)} multi-char word entries (2-4 chars)')
    return rank


def parse_cedict_words(gz_path: Path, word_freq: dict) -> list:
    """
    Parse CC-CEDICT multi-char entries (simplified only, 2-4 chars).
    Only includes words present in word_freq to keep DB size manageable.
    Returns list of (word, space_separated_pinyin, freq) tuples.
    e.g. ('你好', 'ni hao', 450)
    """
    LINE_RE = re.compile(r'^(\S+)\s+(\S+)\s+\[([^\]]+)\]')
    seen: set = set()
    result = []

    with gzip.open(gz_path, 'rt', encoding='utf-8', errors='ignore') as fh:
        for line in fh:
            line = line.strip()
            if not line or line.startswith('#'):
                continue
            m = LINE_RE.match(line)
            if not m:
                continue
            _trad, simp, pinyin_raw = m.group(1), m.group(2), m.group(3)

            if not (2 <= len(simp) <= 4):
                continue
            if simp in seen:
                continue
            if simp not in word_freq:
                continue

            tokens = [cedict_pinyin_to_plain(t) for t in pinyin_raw.split()]
            pinyins = [t for t in tokens if t.isalpha()]
            if len(pinyins) != len(simp):
                continue  # syllable count mismatch, skip

            seen.add(simp)
            result.append((simp, ' '.join(pinyins), word_freq[simp]))

    print(f'  CC-CEDICT multi-char words: {len(result)}')
    return result


def parse_cedict(gz_path: Path) -> dict:
    """
    Parse CC-CEDICT gzip file.
    Returns {char: [pinyin, ...]} collecting BOTH the traditional and
    simplified form of every single-character headword.
    Duplicate pinyins for the same char are deduplicated; primary reading first.
    """
    result: dict = {}   # char → ordered list of plain pinyins

    # CC-CEDICT line format:  Traditional Simplified [pin1 yin1 ...] /def/
    LINE_RE = re.compile(
        r'^(\S+)\s+(\S+)\s+\[([^\]]+)\]'
    )

    with gzip.open(gz_path, 'rt', encoding='utf-8', errors='ignore') as fh:
        for line in fh:
            line = line.strip()
            if not line or line.startswith('#'):
                continue
            m = LINE_RE.match(line)
            if not m:
                continue
            trad, simp, pinyin_raw = m.group(1), m.group(2), m.group(3)

            # Only single-character headwords
            if len(trad) != 1 or len(simp) != 1:
                continue

            pinyins = [cedict_pinyin_to_plain(tok)
                       for tok in pinyin_raw.split()
                       if cedict_pinyin_to_plain(tok).isalpha()]

            # Add to both traditional and simplified forms
            for char in {trad, simp}:
                existing = result.setdefault(char, [])
                seen = set(existing)
                for p in pinyins:
                    if p and p not in seen:
                        existing.append(p)
                        seen.add(p)

    print(f'  CC-CEDICT: {len(result)} single-char entries')
    return result


def parse_makeme(txt_path: Path) -> dict:
    """
    Parse makemeahanzi/dictionary.txt (JSON lines).
        Returns readings: {char: [pinyin, ...]} for supplementary coverage only.
    """
    readings: dict = {}

    if not txt_path.exists():
        return readings

    for line_no, raw in enumerate(
            txt_path.read_text(encoding='utf-8', errors='ignore').splitlines(), 1):
        raw = raw.strip()
        if not raw:
            continue
        try:
            obj = json.loads(raw)
        except json.JSONDecodeError:
            continue

        char = obj.get('character', '')
        if len(char) != 1:
            continue

        pinyin_list = obj.get('pinyin', [])
        plain = []
        seen  = set()
        for p in pinyin_list:
            pp = makeme_pinyin_to_plain(str(p))
            if pp and pp.isalpha() and pp not in seen:
                seen.add(pp)
                plain.append(pp)
        if plain:
            readings[char] = plain

    print(f'  makemeahanzi: {len(readings)} chars (supplement)')
    return readings


def assign_freq(char: str, idx: int,
                simp_rank: dict,
                trad_rank: dict) -> int:
    """Lower value = higher IME candidate priority."""
    if char in simp_rank:
        base = simp_rank[char]
    elif char in trad_rank:
        base = trad_rank[char]
    else:
        cp = ord(char)
        if   0x4E00 <= cp <= 0x9FFF:  base = 50_000
        elif 0x3400 <= cp <= 0x4DBF:  base = 80_000
        elif 0xF900 <= cp <= 0xFAFF:  base = 90_000
        else:                          base = 100_000
    return base + idx * 50


# ── main ────────────────────────────────────────────────────────────────────

def main() -> None:
    print('=== build_dict_v2 (CC-CEDICT + makemeahanzi) ===\n')

    # Back up original DB (only once)
    if DB_OUT.exists() and not DB_BACKUP.exists():
        shutil.copy2(DB_OUT, DB_BACKUP)
        print(f'Backed up original DB → {DB_BACKUP.name}\n')

    # ── download frequency lists ──
    if not FREQ_ZH_FILE.exists():
        download(FREQ_ZH_URL, FREQ_ZH_FILE, 'zh frequency list')
    else:
        print(f'Cached {FREQ_ZH_FILE.name}  ({FREQ_ZH_FILE.stat().st_size // 1024} KB)')
    if not FREQ_ZHTW_FILE.exists():
        download(FREQ_ZHTW_URL, FREQ_ZHTW_FILE, 'zh_tw frequency list')
    else:
        print(f'Cached {FREQ_ZHTW_FILE.name}  ({FREQ_ZHTW_FILE.stat().st_size // 1024} KB)')

    print('\nLoading frequency ranks ...')
    simp_rank = load_freq_list(FREQ_ZH_FILE, base_rank=1)
    trad_rank_raw = load_freq_list(FREQ_ZHTW_FILE, base_rank=10_001)
    trad_rank = {c: r for c, r in trad_rank_raw.items() if c not in simp_rank}
    print(f'Frequency ranks  simp={len(simp_rank)}  trad={len(trad_rank)}\n')

    # ── download sources ──
    if not CEDICT_FILE.exists():
        if not download(CEDICT_URL, CEDICT_FILE, 'CC-CEDICT'):
            sys.exit('ERROR: CC-CEDICT is required')
    else:
        print(f'Cached {CEDICT_FILE.name}  ({CEDICT_FILE.stat().st_size // 1024} KB)')

    if not MAKEME_FILE.exists():
        if not download(MAKEME_URL, MAKEME_FILE, 'makemeahanzi/dictionary.txt'):
            print('  makemeahanzi not available; continuing without it')
    else:
        print(f'Cached {MAKEME_FILE.name}  ({MAKEME_FILE.stat().st_size // 1024} KB)')

    # ── parse ──
    print('\nLoading multi-char word frequencies ...')
    multi_word_freq = load_multi_word_freq(FREQ_ZH_FILE)

    print('\nParsing CC-CEDICT ...')
    cedict_readings = parse_cedict(CEDICT_FILE)

    print('Parsing makemeahanzi ...')
    if MAKEME_FILE.exists() and MAKEME_FILE.stat().st_size >= 1_000_000:
        makeme_readings = parse_makeme(MAKEME_FILE)
    else:
        makeme_readings = {}
        print('  makemeahanzi file missing or incomplete; skipped')

    # Merge: CC-CEDICT is primary; makemeahanzi fills gaps
    char_readings = dict(cedict_readings)
    added = 0
    for char, pinyins in makeme_readings.items():
        if char not in char_readings:
            char_readings[char] = pinyins
            added += 1
        # (do NOT overwrite CC-CEDICT data — it is more carefully curated)
    print(f'  Merged: {len(char_readings)} total chars  '
          f'(+{added} from makemeahanzi only)\n')

    # ── build rows ──
    rows = [
        (char, pinyin,
         assign_freq(char, idx, simp_rank, trad_rank))
        for char, pinyins in char_readings.items()
        for idx, pinyin in enumerate(pinyins)
    ]
    print(f'Single-char entries: {len(rows)}')

    print('Parsing CC-CEDICT multi-char words ...')
    word_rows = parse_cedict_words(CEDICT_FILE, multi_word_freq)
    rows.extend(word_rows)
    print(f'Total entries (single + multi-char): {len(rows)}')

    # ── write DB ──
    if DB_OUT.exists():
        DB_OUT.unlink()
    conn = sqlite3.connect(str(DB_OUT))
    conn.execute('PRAGMA page_size=4096')
    conn.execute('PRAGMA synchronous=OFF')
    conn.execute('PRAGMA temp_store=MEMORY')
    conn.execute(
        'CREATE TABLE dict '
        '(word TEXT NOT NULL, pinyin TEXT NOT NULL, freq INTEGER NOT NULL DEFAULT 0)'
    )
    conn.execute('BEGIN')
    conn.executemany('INSERT INTO dict VALUES (?,?,?)', rows)
    conn.execute('COMMIT')
    conn.execute('CREATE INDEX idx_pinyin ON dict (pinyin)')
    conn.execute('PRAGMA optimize')
    conn.close()

    kb = DB_OUT.stat().st_size // 1024
    print(f'Written: {DB_OUT}  ({kb} KB)\n')

    # ── spot-check ──
    conn = sqlite3.connect(str(DB_OUT))
    cur  = conn.cursor()
    print('Spot-check (word, pinyin → freq):')
    tests = [
        ('你', 'ni'), ('我', 'wo'), ('的', 'de'), ('龙', 'long'),
        ('龍', 'long'), ('愛', 'ai'), ('爱', 'ai'), ('了', 'le'),
        ('了', 'liao'), ('绿', 'lv'), ('綠', 'lv'), ('中', 'zhong'),
    ]
    for char, py in tests:
        cur.execute('SELECT freq FROM dict WHERE word=? AND pinyin=?',
                    (char, py))
        r = cur.fetchone()
        print(f'  {char} ({py}): {"freq="+str(r[0]) if r else "NOT FOUND"}')

    print('\nFreq-tier breakdown:')
    cur.execute(
        "SELECT "
        "  SUM(CASE WHEN freq<10000 THEN 1 ELSE 0 END),"
        "  SUM(CASE WHEN freq>=10000 AND freq<20000 THEN 1 ELSE 0 END),"
        "  SUM(CASE WHEN freq>=20000 AND freq<50000 THEN 1 ELSE 0 END),"
        "  SUM(CASE WHEN freq>=50000 THEN 1 ELSE 0 END) FROM dict"
    )
    r = cur.fetchone()
    print(f'  simplified list-ranked (<10000): {r[0]}')
    print(f'  traditional list-ranked (10000-19999): {r[1]}')
    print(f'  other list-ranked (20000-49999): {r[2]}')
    print(f'  extended/rare (50000+): {r[3]}')
    conn.close()

    print('\nAll done.')


if __name__ == '__main__':
    main()
