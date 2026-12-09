#!/usr/bin/env python3
# Numeron Vuorovahti - Vaalean teeman taustavärin, korttien sävytyksen ja Tänään-kortin erottuvuuden parannus (patch.py)
#
# 1. UiStyleHelper.kt:
#    - bgHex (vaalea teema): #F4F6FA -> #E8EEF5 (hieman tummempi, viileä tausta jolta kortit erottuvat)
#    - borderHex (vaalea teema): #CBD5E1 -> #B8C7D9 ja hairlineHex: #1A0F172A -> #240F172A
#    - heroStartHex / heroEndHex (vaalea teema): #E6F4FE -> #ECFDF5 (raikas vaalea sini-minttu liukuväri
#      Tänään-kortille, jotta se erottuu selvästi muista korteista)
#    - cardCornerAccentBg: vaaleassa teemassa valkoisille korteille hienoinen ylhäältä alas -sävytys
#      (#FFFFFF -> #F7FAFD) ja selkeä reunaviiva
# 2. values/themes.xml:
#    - Päivittää Theme.Vuorovahti.Splash -taustan (#F4F6FA -> #E8EEF5) vastaamaan uutta taustaväriä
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


def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    replacements = [
        (
            'fun bgHex(context: Context): String = pickSurface(context, "#F4F6FA", "#000000", "#0B111A")',
            'fun bgHex(context: Context): String = pickSurface(context, "#E8EEF5", "#000000", "#0B111A")',
        ),
        (
            'fun borderHex(context: Context): String = pickSurface(context, "#CBD5E1", "#182230", "#1E2C3E")',
            'fun borderHex(context: Context): String = pickSurface(context, "#B8C7D9", "#182230", "#1E2C3E")',
        ),
        (
            'fun hairlineHex(context: Context): String = pickSurface(context, "#1A0F172A", "#16FFFFFF", "#18FFFFFF")',
            'fun hairlineHex(context: Context): String = pickSurface(context, "#240F172A", "#16FFFFFF", "#18FFFFFF")',
        ),
        (
            'fun heroStartHex(context: Context): String = pickSurface(context, "#FFFFFF", "#111824", "#19283D")',
            'fun heroStartHex(context: Context): String = pickSurface(context, "#E6F4FE", "#111824", "#19283D")',
        ),
        (
            'fun heroEndHex(context: Context): String = pickSurface(context, "#EFF6FF", "#090C12", "#121B28")',
            'fun heroEndHex(context: Context): String = pickSurface(context, "#ECFDF5", "#090C12", "#121B28")',
        ),
    ]

    for old, new in replacements:
        if old in text:
            text = text.replace(old, new, 1)

    old_card_base = """    fun cardCornerAccentBg(
        context: Context,
        fillHex: String,
        radiusDp: Float = 16f,
        accentHex: String = accentHex(context),
        strong: Boolean = false
    ): Drawable {
        val base = hairlineBg(context, fillHex, radiusDp)"""

    new_card_base = """    fun cardCornerAccentBg(
        context: Context,
        fillHex: String,
        radiusDp: Float = 16f,
        accentHex: String = accentHex(context),
        strong: Boolean = false
    ): Drawable {
        val base = if (isLight(context) && fillHex.equals("#FFFFFF", ignoreCase = true)) {
            gradientRoundedBg(
                context = context,
                startHex = "#FFFFFF",
                endHex = "#F7FAFD",
                radiusDp = radiusDp,
                orientation = GradientDrawable.Orientation.TOP_BOTTOM,
                strokeHex = hairlineHex(context)
            )
        } else {
            hairlineBg(context, fillHex, radiusDp)
        }"""

    if 'endHex = "#F7FAFD"' not in text and old_card_base in text:
        text = text.replace(old_card_base, new_card_base, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] UiStyleHelper.kt")
        return True
    print("  [OK - jo sovellettu] UiStyleHelper.kt")
    return False


def patch_themes_xml(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace(
        '<item name="android:windowBackground">#F4F6FA</item>',
        '<item name="android:windowBackground">#E8EEF5</item>',
    )
    text = text.replace(
        '<item name="android:statusBarColor">#F4F6FA</item>',
        '<item name="android:statusBarColor">#E8EEF5</item>',
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] values/themes.xml")
        return True
    print("  [OK - jo sovellettu] values/themes.xml")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    ui_path = root / "app/src/main/java/fi/numeron/vuorovahti/UiStyleHelper.kt"
    themes_path = root / "app/src/main/res/values/themes.xml"

    changed = 0
    if patch_ui_style_helper(ui_path):
        changed += 1
    if patch_themes_xml(themes_path):
        changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
