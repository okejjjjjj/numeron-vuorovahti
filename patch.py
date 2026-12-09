#!/usr/bin/env python3
# Numeron Vuorovahti - Reunaviivojen ja erottimien näkyvyyden parannus kauttaaltaan (patch.py)
#
# Syy tummien teemojen "näkymättömiin" viivoihin:
# 1. borderHex (Dark #1E2C3E, AMOLED #182230) oli lähes samanvärinen kuin korttien ja
#    hero-kortin tausta (#141E2C / #19283D), joten esim. kellonajan pystyerotin katosi.
# 2. hairlineHex (Dark #18FFFFFF, AMOLED #16FFFFFF) oli vain ~9 % valkoista ja piirrettiin
#    1 fyysisen pikselin (1 px ≈ 0,33 dp) paksuudella hairlineBg()- ja gradientRoundedBg()-
#    funktioissa.
#
# Korjaus (UiStyleHelper.kt):
# - Nostaa borderHex-kontrastia tummassa (#334763) ja AMOLED-teemassa (#2B3B52).
# - Nostaa hairlineHex- (#28FFFFFF / #26FFFFFF) ja gridDividerHex- (#1EFFFFFF / #1CFFFFFF)
#   kontrastia tummilla teemoilla sekä hieman vaaleassa teemassa.
# - Vaihtaa hairlineBg() ja gradientRoundedBg() -reunaviivan paksuudeksi 1 dp
#   (dp(context, 1).coerceAtLeast(1)) fyysisen 1 px:n sijaan, jolloin kaikki kortit,
#   syöttökentät ja painikkeet piirtyvät ryhdikkäästi kaikilla näytön tarkkuuksilla.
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
            'fun borderHex(context: Context): String = pickSurface(context, "#B8C7D9", "#182230", "#1E2C3E")',
            'fun borderHex(context: Context): String = pickSurface(context, "#B8C7D9", "#2B3B52", "#334763")',
        ),
        (
            'fun hairlineHex(context: Context): String = pickSurface(context, "#240F172A", "#16FFFFFF", "#18FFFFFF")',
            'fun hairlineHex(context: Context): String = pickSurface(context, "#280F172A", "#26FFFFFF", "#28FFFFFF")',
        ),
        (
            'fun gridDividerHex(context: Context): String = pickSurface(context, "#140F172A", "#12FFFFFF", "#14FFFFFF")',
            'fun gridDividerHex(context: Context): String = pickSurface(context, "#1A0F172A", "#1CFFFFFF", "#1EFFFFFF")',
        ),
    ]
    for old, new in replacements:
        if old in text:
            text = text.replace(old, new, 1)

    old_stroke = """            if (!strokeHex.isNullOrEmpty()) {
                setStroke(1, parseColorCached(strokeHex))
            }"""
    new_stroke = """            if (!strokeHex.isNullOrEmpty()) {
                setStroke(dp(context, 1).coerceAtLeast(1), parseColorCached(strokeHex))
            }"""
    if old_stroke in text:
        text = text.replace(old_stroke, new_stroke)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] UiStyleHelper.kt")
        return True
    print("  [OK - jo sovellettu] UiStyleHelper.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    target = root / "app/src/main/java/fi/numeron/vuorovahti/UiStyleHelper.kt"
    if not target.exists():
        print("[VIRHE] Tiedostoa ei löytynyt: UiStyleHelper.kt")
        return 1

    changed = 1 if patch_ui_style_helper(target) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
