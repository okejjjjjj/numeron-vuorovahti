#!/usr/bin/env python3
# Numeron Vuorovahti - Idempotentti pikakorjaus (patch.py)
# - Korjaa PeriodBalanceManager.kt:n resolveAnchorMonday- ja getPeriodBoundsForDate-metodit
#   delegoimaan suoraan ShiftDomainUtilsiin (korjaa puuttuvan PERIOD_DAYS-viittauksen).
# - Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa sen.

import re
import sys
from pathlib import Path


def find_file(filename: str) -> Path | None:
    for c in [
        Path("app/src/main/java/fi/numeron/vuorovahti") / filename,
        Path("src/main/java/fi/numeron/vuorovahti") / filename,
        Path(filename),
    ]:
        if c.exists():
            return c
    for p in Path(".").rglob(filename):
        if ".git" not in p.parts and "build" not in p.parts:
            return p
    return None


def read_text_keep_nl(path: Path) -> tuple[str, str]:
    raw = path.read_bytes().decode("utf-8")
    nl = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), nl


def write_text_keep_nl(path: Path, content: str, nl: str) -> None:
    out = content.replace("\r\n", "\n")
    if nl == "\r\n":
        out = out.replace("\n", "\r\n")
    path.write_bytes(out.encode("utf-8"))


def prune_unused_imports(text: str) -> str:
    lines = text.splitlines()
    body = "\n".join(
        l for l in lines if not l.strip().startswith("import ") and not l.strip().startswith("package ")
    )
    kept = []
    for line in lines:
        m = re.match(r"^import\s+([A-Za-z0-9_.]+)(?:\s+as\s+([A-Za-z0-9_]+))?\s*$", line.strip())
        if m and not m.group(1).endswith(".*"):
            sym = m.group(2) or m.group(1).split(".")[-1]
            if not re.search(r"\b" + re.escape(sym) + r"\b", body):
                continue
        kept.append(line)
    res = "\n".join(kept)
    if text.endswith("\n") and not res.endswith("\n"):
        res += "\n"
    return res


def patch_period_balance_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_block_re = re.compile(
        r"    fun resolveAnchorMonday\(context: Context\): LocalDate \{[\s\S]*?"
        r"    fun getPeriodBoundsForDate\(context: Context, date: LocalDate\): Pair<LocalDate, LocalDate> \{[\s\S]*?"
        r"        return start to end\n    \}"
    )

    new_block = """    fun resolveAnchorMonday(context: Context): LocalDate =
        ShiftDomainUtils.resolvePeriodAnchorMonday(context)

    fun getPeriodBoundsForDate(context: Context, date: LocalDate): Pair<LocalDate, LocalDate> {
        val range = ShiftDomainUtils.resolvePeriodRange(context, date)
        return range.start to range.end
    }"""

    if "ShiftDomainUtils.resolvePeriodRange(context, date)" not in text and old_block_re.search(text):
        text = old_block_re.sub(new_block, text, count=1)

    text = prune_unused_imports(text)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] PeriodBalanceManager.kt: resolveAnchorMonday & getPeriodBoundsForDate -> ShiftDomainUtils")
        return True
    print("  [OK - jo korjattu] PeriodBalanceManager.kt")
    return False


def main() -> int:
    p = find_file("PeriodBalanceManager.kt")
    if p is None:
        print("[VIRHE] PeriodBalanceManager.kt ei löytynyt")
        return 1
    print(f"Käsitellään: {p}")
    changed = 1 if patch_period_balance_manager(p) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
