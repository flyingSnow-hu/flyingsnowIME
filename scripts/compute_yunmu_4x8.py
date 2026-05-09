import re
from pathlib import Path

ROOT = Path(r"x:/Files/Works/Input")
DRAFT = ROOT / "reports" / "yunmu_4x9_exact.txt"
OUT = ROOT / "reports" / "yunmu_4x8_exact.txt"

ANCHORS = {
    "a": (2, 1),
    "e": (1, 3),
    "i": (1, 5),
    "u": (1, 7),
    "o": (2, 8),
    "ü": (4, 4),
    "BACKSPACE": (1, 8),
}

VOWELS = {"a", "e", "i", "o", "u", "ü"}


def manhattan(a, b):
    return abs(a[0] - b[0]) + abs(a[1] - b[1])


def slot_rc(slot: str) -> tuple[int, int]:
    m = re.match(r"^R(\d+)C(\d+)$", slot)
    if not m:
        raise ValueError(slot)
    return int(m.group(1)), int(m.group(2))


def parse_draft(path: Path):
    slots = []
    for line in path.read_text(encoding="utf-8").splitlines():
        m = re.match(r"^(R\d+C\d+):\s*(.+)$", line.strip())
        if not m:
            continue
        slots.append((m.group(1), m.group(2).strip()))
    return slots


def split_unit(value: str) -> list[str]:
    value = value.strip()
    if value in {"BACKSPACE", "EMPTY"}:
        return [value]
    return [part.strip() for part in value.split("|") if part.strip()]


def yunmu_anchor(y: str) -> str:
    y = y.strip()
    if not y or y == "BACKSPACE" or y == "EMPTY":
        return y
    if y.startswith("ü"):
        return "ü"
    return y[0] if y[0] in VOWELS else y[0]


def unit_cost(unit: list[str], rc: tuple[int, int]) -> float:
    return sum(manhattan(rc, ANCHORS[yunmu_anchor(y)]) for y in unit if yunmu_anchor(y) in ANCHORS)


def hungarian(cost_matrix: list[list[float]]) -> list[int]:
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


def merge_units(units: list[list[str]], left: str, right: str) -> list[list[str]]:
    merged = []
    used = set()
    for unit in units:
        if len(unit) == 1 and unit[0] in {left, right}:
            if unit[0] in used:
                continue
            used.add(unit[0])
            continue
        merged.append(unit)
    merged.append([left, right])
    return merged


def main():
    slot_order = parse_draft(DRAFT)
    units = []
    for _, value in slot_order:
        unit = split_unit(value)
        if unit and unit != ["EMPTY"]:
            for y in unit:
                if y != "BACKSPACE" and [y] not in units:
                    units.append([y])

    # Merge three disjoint, non-pinned pairs to fit 31 yunmu groups.
    for left, right in [("en", "ia"), ("iang", "ui"), ("iao", "uai")]:
        units = merge_units(units, left, right)

    pinned = {
        "R1C3": ["e"],
        "R1C5": ["i"],
        "R1C7": ["u"],
        "R1C8": ["BACKSPACE"],
        "R2C1": ["a"],
        "R2C8": ["o"],
        "R4C4": ["ü"],
    }

    all_slots = [f"R{r}C{c}" for r in range(1, 5) for c in range(1, 9)]
    candidate_slots = [s for s in all_slots if s not in pinned]

    movable_units = [list(u) for u in units]
    for fixed in pinned.values():
        if fixed == ["BACKSPACE"]:
            continue
        removed = False
        for idx, unit in enumerate(movable_units):
            if unit == fixed:
                movable_units.pop(idx)
                removed = True
                break
        if not removed:
            raise RuntimeError(f"Pinned unit not found: {fixed}")

    if len(candidate_slots) != len(movable_units):
        raise RuntimeError(
            f"Candidate slot count ({len(candidate_slots)}) must match movable unit count ({len(movable_units)})"
        )

    cost_matrix = [[unit_cost(unit, slot_rc(slot)) for slot in candidate_slots] for unit in movable_units]
    assignment = hungarian(cost_matrix)

    assigned = {slot: unit for slot, unit in pinned.items()}
    for row_index, col_index in enumerate(assignment):
        assigned[candidate_slots[col_index]] = movable_units[row_index]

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

    out_lines = [
        "# 4x8 Yunmu Calc Draft",
        "# Singles are assigned exactly by min-cost matching from requested anchor positions.",
        "# Layout uses 31 yunmu groups + 1 backspace.",
        "",
    ]
    for r in range(1, 5):
        out_lines.append(f"# Row {r}")
        for c in range(1, 9):
            slot = f"R{r}C{c}"
            value = assigned.get(slot)
            if value is None:
                continue
            out_lines.append(f"{slot}: {' | '.join(value)}")
    out_lines.append("")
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