#!/usr/bin/env python3
# Numeron Vuorovahti - Idempotentti päivitys toiveiden varasääntöön (patch.py)
# - ShiftDomainUtils.kt:
#   * Muuttaa oletus-/varasäännön (kun jaksolle ei ole tiedotteen takarajaa) estämään
#     kaksi seuraavaa 3 viikon listaa (currentIdx + 1 ja currentIdx + 2).
#   * Tiedotteesta luettu avoin jättöaika (tänään <= takaraja) ohittaa yhä varasäännön,
#     ja päättynyt takaraja (tänään > takaraja) estää tarkan päivämääräviestin kanssa.
# - Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa sen.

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


def patch_shift_domain_utils(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_fallback_with_bulletin = """        return if (targetIdx == currentIdx + 1L) {
            if (en) {
                "You cannot submit requests for the next list"
            } else {
                "Et voi esittää toiveita seuraavalle listalle"
            }
        } else {
            null
        }"""

    new_fallback_with_bulletin = """        return when (targetIdx) {
            currentIdx + 1L -> if (en) {
                "You cannot submit requests for the next list"
            } else {
                "Et voi esittää toiveita seuraavalle listalle"
            }
            currentIdx + 2L -> if (en) {
                "You cannot submit requests for the next two lists"
            } else {
                "Et voi esittää toiveita kahdelle seuraavalle listalle"
            }
            else -> null
        }"""

    old_fallback_legacy = """            targetIdx == currentIdx + 1L -> if (en) {
                "You cannot submit requests for the next list"
            } else {
                "Et voi esittää toiveita seuraavalle listalle"
            }
            else -> null"""

    new_fallback_legacy = """            targetIdx == currentIdx + 1L -> if (en) {
                "You cannot submit requests for the next list"
            } else {
                "Et voi esittää toiveita seuraavalle listalle"
            }
            targetIdx == currentIdx + 2L -> if (en) {
                "You cannot submit requests for the next two lists"
            } else {
                "Et voi esittää toiveita kahdelle seuraavalle listalle"
            }
            else -> null"""

    if "currentIdx + 2L" not in text or "return targetIdx < currentIdx + 2L" in text:
        if old_fallback_with_bulletin in text:
            text = text.replace(old_fallback_with_bulletin, new_fallback_with_bulletin, 1)
        elif old_fallback_legacy in text:
            text = text.replace(old_fallback_legacy, new_fallback_legacy, 1)
            text = text.replace("return targetIdx < currentIdx + 2L", "return targetIdx < currentIdx + 3L", 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftDomainUtils.kt: varasääntö estää nyt kaksi seuraavaa listaa (currentIdx + 1 ja + 2)")
        return True
    print("  [OK - jo sovellettu] ShiftDomainUtils.kt")
    return False


def main() -> int:
    p = find_file("ShiftDomainUtils.kt")
    if p is None:
        print("[VIRHE] ShiftDomainUtils.kt ei löytynyt.")
        return 1
    print(f"Käsitellään: {p}")
    changed = 1 if patch_shift_domain_utils(p) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
