import csv
import json
from collections import defaultdict
from itertools import combinations
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CFG = ROOT / "configs" / "shengmu_valid_yunmu_map.json"
OUT_DIR = ROOT / "reports"
OUT_DIR.mkdir(parents=True, exist_ok=True)
PAIR_CSV = OUT_DIR / "disjoint_yunmu_pairs.csv"
GROUP_TXT = OUT_DIR / "disjoint_yunmu_grouped.txt"

with CFG.open("r", encoding="utf-8") as f:
    data = json.load(f)

yunmu_to_shengmu = defaultdict(set)
for row in data["shengmuMap"]:
    sm = row["shengmuId"]
    for y in row.get("validYunmuIds", []):
        yunmu_to_shengmu[y].add(sm)

pairs = []
for a, b in combinations(sorted(yunmu_to_shengmu.keys()), 2):
    if yunmu_to_shengmu[a].isdisjoint(yunmu_to_shengmu[b]):
        pairs.append((a, b))

with PAIR_CSV.open("w", encoding="utf-8-sig", newline="") as f:
    writer = csv.writer(f)
    writer.writerow(["yunmu_a", "yunmu_b"])
    writer.writerows(pairs)

partner_map = defaultdict(list)
for a, b in pairs:
    partner_map[a].append(b)
    partner_map[b].append(a)

all_yunmu = sorted(yunmu_to_shengmu.keys())
no_partner = [y for y in all_yunmu if y not in partner_map]

with GROUP_TXT.open("w", encoding="utf-8") as f:
    f.write(f"yunmu_count={len(all_yunmu)}\n")
    f.write(f"disjoint_pair_count={len(pairs)}\n")
    f.write(f"with_partner_count={len(partner_map)}\n")
    f.write(f"no_partner={','.join(no_partner)}\n\n")
    f.write("# grouped partners\n")
    for y in sorted(partner_map.keys()):
        f.write(f"{y}: {','.join(sorted(partner_map[y]))}\n")

print(f"Exported: {PAIR_CSV}")
print(f"Exported: {GROUP_TXT}")
print(f"Pairs: {len(pairs)}")
print(f"No partner: {no_partner}")
