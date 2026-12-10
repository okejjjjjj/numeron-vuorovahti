#!/usr/bin/env python3
# Numeron Vuorovahti - Korjaa käännösvirhe (ShiftDomainUtils.shiftDurationMinutes) (patch.py)
#
# Korvaa virheelliset kutsut ShiftDomainUtils.computeShiftDurationMinutes(..., sh.startText, sh.endText)
# oikealla funktiolla ShiftDomainUtils.shiftDurationMinutes(..., sh) tiedostoissa:
# - DemoModeHelper.kt
# - NativeShiftsWeekListSheet.kt
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import sys
from pathlib import Path


def find_repo_root() -> Path | None:
    for c in [Path("."), Path("numeron-vuorovahti-2-with-light-theme")]:
        if (c / "app/src/main/java/fi/numeron/vuorovahti").is_dir():
            return c
    for p in Path(".").rglob("MainActivity.kt"):
        if ".git" not in p.parts and "build" not in p.parts:
            for parent in p.parents:
                if (parent / "app/src/main/AndroidManifest.xml").exists():
                    return parent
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


def patch_file(path: Path, replacements: list[tuple[str, str]]) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    for old, new in replacements:
        if old in text:
            text = text.replace(old, new)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.name}")
        return True
    print(f"  [OK - jo sovellettu] {path.name}")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    targets = [
        (
            "DemoModeHelper.kt",
            [
                (
                    "ShiftDomainUtils.computeShiftDurationMinutes(date, sh.startText, sh.endText)",
                    "ShiftDomainUtils.shiftDurationMinutes(date, sh)",
                ),
            ],
        ),
        (
            "NativeShiftsWeekListSheet.kt",
            [
                (
                    "ShiftDomainUtils.computeShiftDurationMinutes(entry.date, sh.startText, sh.endText)",
                    "ShiftDomainUtils.shiftDurationMinutes(entry.date, sh)",
                ),
            ],
        ),
    ]

    for fname, reps in targets:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if patch_file(p, reps):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
