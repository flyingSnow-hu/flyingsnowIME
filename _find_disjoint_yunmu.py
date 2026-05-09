import json
from collections import defaultdict
from itertools import combinations

cfg = 'configs/shengmu_valid_yunmu_map.json'
with open(cfg, 'r', encoding='utf-8') as f:
    data = json.load(f)

# yunmu -> set(shengmu)
y_to_s = defaultdict(set)
for row in data.get('mappings', []):
    sm = row['shengmuId']
    for y in row.get('validYunmuIds', []):
        y_to_s[y].add(sm)

# Find disjoint pairs
disjoint_pairs = []
for a, b in combinations(sorted(y_to_s.keys()), 2):
    if y_to_s[a].isdisjoint(y_to_s[b]):
        disjoint_pairs.append((a, b))

print('yunmu_count=', len(y_to_s))
print('disjoint_pair_count=', len(disjoint_pairs))
print('\nDISJOINT PAIRS:')
for a, b in disjoint_pairs:
    print(f'{a} <-> {b}')

# Also list yunmu that have at least one disjoint partner
partner_map = defaultdict(list)
for a, b in disjoint_pairs:
    partner_map[a].append(b)
    partner_map[b].append(a)

print('\nYUNMU WITH DISJOINT PARTNERS:')
for y in sorted(partner_map):
    print(f'{y}: {", ".join(sorted(partner_map[y]))}')
