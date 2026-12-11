#!/usr/bin/env python3
# Numeron Vuorovahti - Korjaa "Hae menneet merkinnät" -kortin nappirivin asettelu (patch.py)
#
# Syy: `ui.styleButton(btnRunPastFetch, ...)` asettaa `layoutParams = MATCH_PARENT`, jolloin
# sen kutsuminen `applyPastFetchUiState`-funktiossa rutisti viereisen `Alkaen:`-napin 0 px
# leveäksi ja venytti rivin korkeutta.
# Korjaus: päivitetään `applyPastFetchUiState`-funktiossa vain napin `background` ja `textColor`
# koskematta `layoutParams`-arvoihin.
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


def patch_connection_tab(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "fun styleRunPastFetchColors(" in text:
        print("  [OK - jo sovellettu] SettingsConnectionTabBuilder.kt")
        return False

    anchor = "        fun applyPastFetchUiState(state: ShiftSyncCoordinator.PastFetchUiState) {"
    if anchor not in text:
        print("  [VIRHE] applyPastFetchUiState-ankkuria ei löytynyt: SettingsConnectionTabBuilder.kt")
        return False

    helper_fn = """        fun styleRunPastFetchColors(bgHex: String, strokeHex: String, textHex: String) {
            btnRunPastFetch.background = UiStyleHelper.rippleHairlineBg(context, bgHex, 12f, strokeHex = strokeHex)
            btnRunPastFetch.setTextColor(UiStyleHelper.parseColorCached(textHex))
        }

        fun applyPastFetchUiState(state: ShiftSyncCoordinator.PastFetchUiState) {"""

    text = text.replace(anchor, helper_fn, 1)
    text = text.replace(
        "ui.styleButton(btnRunPastFetch, themeInfoBg, themeInfoBd, themeInfoFg)",
        "styleRunPastFetchColors(themeInfoBg, themeInfoBd, themeInfoFg)",
    )
    text = text.replace(
        "ui.styleButton(btnRunPastFetch, themeNegBg, themeNegBd, themeNegFg)",
        "styleRunPastFetchColors(themeNegBg, themeNegBd, themeNegFg)",
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsConnectionTabBuilder.kt")
        return True
    print("  [OK - jo sovellettu] SettingsConnectionTabBuilder.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    target = root / "app/src/main/java/fi/numeron/vuorovahti/SettingsConnectionTabBuilder.kt"
    if not target.exists():
        print("[VIRHE] Tiedostoa ei löytynyt: SettingsConnectionTabBuilder.kt")
        return 1

    changed = 1 if patch_connection_tab(target) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
