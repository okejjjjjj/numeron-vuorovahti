#!/usr/bin/env python3
# Numeron Vuorovahti - Korjaa Kotlin smart-cast -virhe NativeStampView.kt:ssä (patch.py)
#
# - Siirtää `prevColors != null` -tarkistuksen suoraan `if`-ehtoon, jotta Kotlinin
#   smart-cast toimii `prevColors.first` ja `prevColors.second` -viittauksissa.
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


def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_block = """        val colorsDiffer = prevColors != null && (prevColors.first != startColor || prevColors.second != endColor)
        if (prevMode != null && prevMode != mode && colorsDiffer && isAttachedToWindow) {"""

    new_block = """        if (prevMode != null && prevMode != mode && prevColors != null && (prevColors.first != startColor || prevColors.second != endColor) && isAttachedToWindow) {"""

    if old_block in text:
        text = text.replace(old_block, new_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt: prevColors smart-cast korjattu")
        return True
    print("  [OK - jo sovellettu] NativeStampView.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    p = root / "app/src/main/java/fi/numeron/vuorovahti/NativeStampView.kt"
    if not p.exists():
        print("[VIRHE] Tiedostoa ei löytynyt: NativeStampView.kt")
        return 1

    changed = 1 if patch_native_stamp_view(p) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
