#!/usr/bin/env python3
# Numeron Vuorovahti - Korjaus QuickStampGreetingHelper.kt:n Kotlin-merkkijonointerpolaatioon (patch.py)
# - Muuttaa closeRaw.contains("%1$s") -> closeRaw.contains("%1\$s"), jottei Kotlin tulkitse
#   $s-kohtaa muuttujaviittaukseksi ("Unresolved reference: s").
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


def patch_quick_stamp_greeting_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_expr = 'closeRaw.contains("%1$s")'
    new_expr = 'closeRaw.contains("%1\\$s")'
    if old_expr in text:
        text = text.replace(old_expr, new_expr)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] QuickStampGreetingHelper.kt: escapoitu %1\\$s")
        return True
    print("  [OK - jo sovellettu] QuickStampGreetingHelper.kt")
    return False


def main() -> int:
    p = find_file("QuickStampGreetingHelper.kt")
    if p is None:
        print("[VIRHE] QuickStampGreetingHelper.kt ei löytynyt.")
        return 1
    print(f"Käsitellään: {p}")
    changed = 1 if patch_quick_stamp_greeting_helper(p) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
