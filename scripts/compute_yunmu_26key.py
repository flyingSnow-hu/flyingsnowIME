import collections
import json
import re
from pathlib import Path

ROOT = Path(r"x:/Files/Works/Input")
CFG = ROOT / "configs" / "shengmu_valid_yunmu_map.json"
DRAFT = ROOT / "reports" / "yunmu_26key_exact.txt"
OUT = ROOT / "reports" / "yunmu_26key_exact27.txt"

ANCHORS = {
    "a": (2, 1),
    "e": (1, 3),
    "i": (1, 5),
    "o": (2, 9),
    "u": (1, 8),
    "ü": (3, 4),
    "BACKSPACE": (1, 9),
}

VOWELS = {"a", "e", "i", "o", "u", "ü"}


def load_json(path: Path):
    return json.loads(path.read_text(encoding="utf-8"))


def manhattan(a, b):
    return abs(a[0] - b[0]) + abs(a[1] - b[1])


def yunmu_anchor(y: str) -> str:
    y = y.strip()
    if not y or y == "EMPTY" or y == "BACKSPACE":
        return y
    if y.startswith("ü"):
        return "ü"
    first = y[0]
    return first if first in VOWELS else first


def unit_cost(unit: list[str], slot_rc: tuple[int, int]) -> float:
    cost = 0.0
    for y in unit:
        anchor = yunmu_anchor(y)
        if anchor in ANCHORS:
            cost += manhattan(slot_rc, ANCHORS[anchor])
    return cost


def parse_draft(path: Path):
    slot_order = []
    for line in path.read_text(encoding="utf-8").splitlines():
        m = re.match(r"^(R\d+C\d+):\s*(.+)$", line.strip())
        if not m:
            continue
        slot = m.group(1)
        value = m.group(2).strip()
        slot_order.append((slot, value))
    return slot_order


def slot_rc(slot: str) -> tuple[int, int]:
    m = re.match(r"^R(\d+)C(\d+)$", slot)
    if not m:
        raise ValueError(slot)
    return int(m.group(1)), int(m.group(2))


def split_unit(value: str) -> list[str]:
    value = value.strip()
    if value in {"BACKSPACE"}:
        return [value]
    return [part.strip() for part in value.split("|") if part.strip()]


def build_unit_catalog() -> list[list[str]]:
    """Turn the current draft into a catalog of yunmu units.

    The requested target is 26 letter keys plus backspace, so we split one
    existing composite group (preferably a|iong) to create the extra unit.
    """
    units = []
    for _, value in parse_draft(DRAFT):
        unit = split_unit(value)
        if unit:
            units.append(unit)

    if ["a", "iong"] in units:
        idx = units.index(["a", "iong"])
        units[idx:idx + 1] = [["a"], ["iong"]]
    else:
        # Fallback: split the first 2-part composite unit we can find.
        for idx, unit in enumerate(units):
            if len(unit) == 2:
                units[idx:idx + 1] = [[unit[0]], [unit[1]]]
                break
    return units


def hungarian(cost_matrix: list[list[float]]) -> list[int]:
    """Return assignment such that assignment[i] = chosen column for row i."""
    n = len(cost_matrix)
    u = [0.0] * (n + 1)
    v = [0.0] * (n + 1)
    p = [0] * (n + 1)
    way = [0] * (n + 1)

    for i in range(1, n + 1):
        p[0] = i
        minv = [float("inf")] * (n + 1)
        used = [False] * (n + 1)
        j0 = 0
        while True:
            used[j0] = True
            i0 = p[j0]
            delta = float("inf")
            j1 = 0
            for j in range(1, n + 1):
                if used[j]:
                    continue
                cur = cost_matrix[i0 - 1][j - 1] - u[i0] - v[j]
                if cur < minv[j]:
                    minv[j] = cur
                    way[j] = j0
                if minv[j] < delta:
                    delta = minv[j]
                    j1 = j
            for j in range(0, n + 1):
                if used[j]:
                    u[p[j]] += delta
                    v[j] -= delta
                else:
                    minv[j] -= delta
            j0 = j1
            if p[j0] == 0:
                break
        while True:
            j1 = way[j0]
            p[j0] = p[j1]
            j0 = j1
            if j0 == 0:
                break

    assignment = [-1] * n
    for j in range(1, n + 1):
        if p[j] != 0:
            assignment[p[j] - 1] = j - 1
    return assignment


def main():
    _ = load_json(CFG)  # keep parity with current config-driven workflow
    slot_order = parse_draft(DRAFT)
    units = build_unit_catalog()

    # Build a full 27-slot grid: 9 keys per row.
    all_slots = [f"R{r}C{c}" for r in range(1, 4) for c in range(1, 10)]
    candidate_slots = all_slots[:]

    # Lock single-vowel anchors to their standard positions.
    pinned = {
        "R1C3": ["e"],
        "R1C5": ["i"],
        "R1C8": ["u"],
        "R1C9": ["BACKSPACE"],
        "R2C1": ["a"],
        "R2C9": ["o", "uan"],
        "R3C4": ["ü"],
    }
    for slot in pinned:
        if slot in candidate_slots:
            candidate_slots.remove(slot)

    # Rebuild movable units by removing one occurrence of each pinned unit.
    movable_units = [list(u) for u in units]
    for p in pinned.values():
        removed = False
        for idx, u in enumerate(movable_units):
            if u == p:
                movable_units.pop(idx)
                removed = True
                break
        if not removed:
            raise RuntimeError(f"Pinned unit not found in catalog: {p}")

    if len(candidate_slots) != len(movable_units):
        raise RuntimeError(
            f"Movable unit count ({len(movable_units)}) must match candidate slot count ({len(candidate_slots)})"
        )

    cost_matrix = []
    for unit in movable_units:
        row = [unit_cost(unit, slot_rc(slot)) for slot in candidate_slots]
        cost_matrix.append(row)

    assignment = hungarian(cost_matrix)

    assigned = {slot: unit for slot, unit in pinned.items()}
    for row_index, col_index in enumerate(assignment):
        assigned[candidate_slots[col_index]] = movable_units[row_index]

    # Build output text.
    out_lines = []
    out_lines.append("# 26-key Yunmu Calc Draft")
    out_lines.append("# Fixed: single vowels stay near QWERTY anchors; BACKSPACE stays at row 1 tail.")
    out_lines.append("# Movable merged yunmu keys are assigned exactly by min-cost matching.")
    out_lines.append("")
    for r in range(1, 4):
        out_lines.append(f"# Row {r}")
        for c in range(1, 10):
            slot = f"R{r}C{c}"
            value = assigned.get(slot)
            if value is None:
                continue
            text = " | ".join(value)
            out_lines.append(f"{slot}: {text}")
    out_lines.append("")

    # Score the current draft and the generated draft.
    def total_cost(mapping):
        total = 0.0
        for slot, unit in mapping.items():
            if unit == ["EMPTY"]:
                continue
            total += unit_cost(unit, slot_rc(slot))
        return total

    current_map = {slot: split_unit(value) for slot, value in slot_order}
    current_score = total_cost(current_map)
    new_score = total_cost(assigned)

    out_lines.append("# Score summary")
    out_lines.append(f"# current_cost={current_score:.2f}")
    out_lines.append(f"# generated_cost={new_score:.2f}")
    out_lines.append(f"# delta={current_score - new_score:.2f}")

    OUT.write_text("\n".join(out_lines) + "\n", encoding="utf-8")
    print(f"wrote {OUT}")
    print(f"current_cost={current_score:.2f}")
    print(f"generated_cost={new_score:.2f}")
    print(f"delta={current_score - new_score:.2f}")


if __name__ == "__main__":
    main()
