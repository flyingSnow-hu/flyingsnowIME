import json
from collections import defaultdict

CFG = 'configs/shengmu_valid_yunmu_map.json'

with open(CFG, 'r', encoding='utf-8') as f:
    data = json.load(f)

# yunmu -> set(shengmu)
y2s = defaultdict(set)
for row in data['shengmuMap']:
    sm = row['shengmuId']
    for y in row['validYunmuIds']:
        y2s[y].add(sm)

vertices = sorted(y2s.keys())
n = len(vertices)
idx = {v: i for i, v in enumerate(vertices)}

# conflict graph: edge if two yunmu share any shengmu
neighbors = [set() for _ in range(n)]
for i in range(n):
    for j in range(i + 1, n):
        if y2s[vertices[i]] & y2s[vertices[j]]:
            neighbors[i].add(j)
            neighbors[j].add(i)

# Build a good upper bound using DSATUR greedy.
def greedy_coloring_order():
    uncolored = set(range(n))
    color = [-1] * n
    sat = [0] * n
    adj_colors = [set() for _ in range(n)]
    degrees = [len(neighbors[i]) for i in range(n)]

    while uncolored:
        v = max(uncolored, key=lambda x: (sat[x], degrees[x]))
        used = {color[u] for u in neighbors[v] if color[u] != -1}
        c = 0
        while c in used:
            c += 1
        color[v] = c
        uncolored.remove(v)
        for u in neighbors[v]:
            if u in uncolored and c not in adj_colors[u]:
                adj_colors[u].add(c)
                sat[u] = len(adj_colors[u])
    return color, (max(color) + 1 if color else 0)

init_color, best_k = greedy_coloring_order()
best_solution = init_color[:]

# Exact branch-and-bound DSATUR
color = [-1] * n
adj_colors = [set() for _ in range(n)]
uncolored = set(range(n))
degrees = [len(neighbors[i]) for i in range(n)]

def select_vertex():
    return max(uncolored, key=lambda x: (len(adj_colors[x]), degrees[x]))

def dfs(used_colors):
    global best_k, best_solution
    if not uncolored:
        if used_colors < best_k:
            best_k = used_colors
            best_solution = color[:]
        return

    # Prune by current used colors
    if used_colors >= best_k:
        return

    v = select_vertex()
    forbidden = {color[u] for u in neighbors[v] if color[u] != -1}

    # Try existing colors first
    for c in range(used_colors):
        if c in forbidden:
            continue
        # assign
        color[v] = c
        uncolored.remove(v)
        changed = []
        for u in neighbors[v]:
            if u in uncolored and c not in adj_colors[u]:
                adj_colors[u].add(c)
                changed.append(u)
        dfs(used_colors)
        # rollback
        for u in changed:
            adj_colors[u].remove(c)
        uncolored.add(v)
        color[v] = -1

    # Try a new color
    c = used_colors
    if c < best_k:
        color[v] = c
        uncolored.remove(v)
        changed = []
        for u in neighbors[v]:
            if u in uncolored and c not in adj_colors[u]:
                adj_colors[u].add(c)
                changed.append(u)
        dfs(used_colors + 1)
        for u in changed:
            adj_colors[u].remove(c)
        uncolored.add(v)
        color[v] = -1

# Seed order with greedy solution can help pruning
dfs(0)

# Build groups by color
groups = defaultdict(list)
for i, c in enumerate(best_solution):
    groups[c].append(vertices[i])

print(f'yunmu_count={n}')
print(f'min_key_slots={best_k}')
print('groups:')
for c in sorted(groups):
    g = sorted(groups[c])
    print(f'K{c+1}: ' + ','.join(g))

# Sanity check: each group must be pairwise disjoint in shengmu sets
for c, g in groups.items():
    for i in range(len(g)):
        for j in range(i + 1, len(g)):
            a, b = g[i], g[j]
            if y2s[a] & y2s[b]:
                raise RuntimeError(f'Conflict in group {c+1}: {a} vs {b}')
