#!/usr/bin/env python3
# Numeron Vuorovahti - Korjaa sumArrow-näkyvyys NativeShiftsView.kt:ssä (patch.py)
#
# - Muuttaa NativeShiftsView.kt:n kentän `private val sumArrow: ImageView`
#   näkyvyyden `internal val sumArrow: ImageView`, jotta NativeShiftsGridRenderer.kt
#   pääsee muuttamaan sen näkyvyyttä kuukausikoostekortissa.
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


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_line = "    private val sumArrow: ImageView"
    new_line = "    internal val sumArrow: ImageView"

    if old_line in text:
        text = text.replace(old_line, new_line, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt: sumArrow -> internal")
        return True
    print("  [OK - jo sovellettu] NativeShiftsView.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    p = root / "app/src/main/java/fi/numeron/vuorovahti/NativeShiftsView.kt"
    if not p.exists():
        print("[VIRHE] Tiedostoa ei löytynyt: NativeShiftsView.kt")
        return 1

    changed = 1 if patch_native_shifts_view(p) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
