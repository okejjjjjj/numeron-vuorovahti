#!/usr/bin/env python3
# Numeron Vuorovahti - Korjaa sunnuntain puolikkaan yövuoropalkin rivittyminen (21:0 / 0 -> 21:00 / →) (patch.py)
#
# NativeShiftsGridRenderer.kt:
# - Puolikkaassa yövuorosegmentissä (`isHalfSegment`, esim. su `21:00\n→` ja ma `→\n7:00`)
#   pienennetään fonttikoko `8.5f` -> `7.5f`, tiivistetään kirjainväliä (`letterSpacing = -0.04f`)
#   ja poistetaan vaakapadding (`0`), jotta 5-merkkinen kellonaika (esim. `21:00`) mahtuu aina
#   yhdelle riville eikä katkea (`21:0` / `0`).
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


def patch_grid_renderer(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "if (isHalfSegment) 7.5f else 10f" in text:
        print("  [OK - jo sovellettu] NativeShiftsGridRenderer.kt")
        return False

    old_block = """                    UiStyleHelper.applyCappedTextSize(this, if (isHalfSegment) 8.5f else 10f)
                    setTypeface(typeface, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    maxLines = 2
                    setLineSpacing(dp(1).toFloat(), 1f)
                    includeFontPadding = false
                    UiStyleHelper.applyTabularNums(this)
                    background = if (nSpan.isOtherLoc) wrapOtherLocationDrawable(context, baseBg, 6f) else baseBg
                    setPadding(if (isHalfSegment) dp(1) else dp(2), dp(3), if (isHalfSegment) dp(1) else dp(2), dp(3))"""

    new_block = """                    UiStyleHelper.applyCappedTextSize(this, if (isHalfSegment) 7.5f else 10f)
                    setTypeface(typeface, Typeface.BOLD)
                    if (isHalfSegment) letterSpacing = -0.04f
                    gravity = Gravity.CENTER
                    maxLines = 2
                    setLineSpacing(dp(1).toFloat(), 1f)
                    includeFontPadding = false
                    UiStyleHelper.applyTabularNums(this)
                    background = if (nSpan.isOtherLoc) wrapOtherLocationDrawable(context, baseBg, 6f) else baseBg
                    setPadding(if (isHalfSegment) 0 else dp(2), dp(3), if (isHalfSegment) 0 else dp(2), dp(3))"""

    if old_block not in text:
        print("  [VIRHE] isHalfSegment-lohkoa ei löytynyt: NativeShiftsGridRenderer.kt")
        return False

    text = text.replace(old_block, new_block, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsGridRenderer.kt")
        return True
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    target = root / "app/src/main/java/fi/numeron/vuorovahti/NativeShiftsGridRenderer.kt"
    if not target.exists():
        print("[VIRHE] Tiedostoa ei löytynyt: NativeShiftsGridRenderer.kt")
        return 1

    changed = 1 if patch_grid_renderer(target) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
