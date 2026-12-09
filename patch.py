#!/usr/bin/env python3
# Numeron Vuorovahti - Inter-fontin upotus koko sovellukseen (patch.py)
#
# 1. Lataa viralliset Inter-fonttitiedostot (Regular, Medium, SemiBold, Bold) GitHubin
#    rsms/inter v4.0 -julkaisusta kansioon app/src/main/res/font/ (vain jos eivät jo ole siellä)
#    ja luo fonttiperheen app/src/main/res/font/inter.xml
# 2. app/src/main/res/values/themes.xml:
#    - Lisää Theme.Vuorovahti.Light ja Theme.Vuorovahti.Dark -teemat Inter-fontilla
#    - Lisää Inter-fontin myös Theme.Vuorovahti.Translucent -teemaan (pikaleimaus)
# 3. MainActivity.kt:
#    - Vaihtaa setTheme(...) käyttämään Theme_Vuorovahti_Light / Theme_Vuorovahti_Dark -teemoja
# 4. Kaikki .kt-tiedostot:
#    - Korvaa setTypeface(null, ...) -> setTypeface(typeface, ...) ja
#      <view>.setTypeface(null, ...) -> <view>.setTypeface(<view>.typeface, ...),
#      jotta lihavoidut tekstit säilyttävät Inter-fontin eivätkä palaudu järjestelmäfonttiin
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import io
import re
import sys
import urllib.request
import zipfile
from pathlib import Path

INTER_ZIP_URL = "https://github.com/rsms/inter/releases/download/v4.0/Inter-4.0.zip"

FONT_TARGETS = {
    "inter_regular.ttf": "Inter-Regular.ttf",
    "inter_medium.ttf": "Inter-Medium.ttf",
    "inter_semibold.ttf": "Inter-SemiBold.ttf",
    "inter_bold.ttf": "Inter-Bold.ttf",
}

INTER_FAMILY_XML = """<?xml version="1.0" encoding="utf-8"?>
<font-family xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:app="http://schemas.android.com/apk/res-auto">
    <font
        android:fontStyle="normal"
        android:fontWeight="400"
        android:font="@font/inter_regular"
        app:fontStyle="normal"
        app:fontWeight="400"
        app:font="@font/inter_regular" />
    <font
        android:fontStyle="normal"
        android:fontWeight="500"
        android:font="@font/inter_medium"
        app:fontStyle="normal"
        app:fontWeight="500"
        app:font="@font/inter_medium" />
    <font
        android:fontStyle="normal"
        android:fontWeight="600"
        android:font="@font/inter_semibold"
        app:fontStyle="normal"
        app:fontWeight="600"
        app:font="@font/inter_semibold" />
    <font
        android:fontStyle="normal"
        android:fontWeight="700"
        android:font="@font/inter_bold"
        app:fontStyle="normal"
        app:fontWeight="700"
        app:font="@font/inter_bold" />
</font-family>
"""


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


def install_inter_fonts(font_dir: Path) -> bool:
    font_dir.mkdir(parents=True, exist_ok=True)
    changed = False

    missing = [dst for dst in FONT_TARGETS if not (font_dir / dst).exists() or (font_dir / dst).stat().st_size < 10_000]
    if missing:
        print(f"  Ladataan Inter-fontit: {INTER_ZIP_URL} ...")
        req = urllib.request.Request(INTER_ZIP_URL, headers={"User-Agent": "NumeronVuorovahti-Patch/1.0"})
        with urllib.request.urlopen(req, timeout=60) as resp:
            zip_bytes = resp.read()
        with zipfile.ZipFile(io.BytesIO(zip_bytes), "r") as zf:
            names = zf.namelist()
            for dst_name, target_basename in FONT_TARGETS.items():
                dst_path = font_dir / dst_name
                if dst_path.exists() and dst_path.stat().st_size >= 10_000:
                    continue
                candidates = [
                    n for n in names
                    if n.lower().endswith("/" + target_basename.lower()) or n.lower() == target_basename.lower()
                ]
                # Prefer extras/ttf/ over other folders if multiple exist
                candidates.sort(key=lambda n: (0 if "extras/ttf/" in n.lower() else 1, len(n)))
                if not candidates:
                    raise RuntimeError(f"Fonttia {target_basename} ei löytynyt Inter-zipistä.")
                dst_path.write_bytes(zf.read(candidates[0]))
                print(f"  [LADATTU] res/font/{dst_name} ({dst_path.stat().st_size} tavua)")
                changed = True

    xml_path = font_dir / "inter.xml"
    if not xml_path.exists() or xml_path.read_text(encoding="utf-8").strip() != INTER_FAMILY_XML.strip():
        xml_path.write_text(INTER_FAMILY_XML, encoding="utf-8", newline="\n")
        print("  [PÄIVITETTY] res/font/inter.xml")
        changed = True
    else:
        print("  [OK - jo sovellettu] res/font/inter.xml")

    return changed


def patch_themes_xml(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "Theme.Vuorovahti.Light" not in text:
        new_themes = """    <style name="Theme.Vuorovahti.Light" parent="Theme.AppCompat.Light.NoActionBar">
        <item name="android:fontFamily">@font/inter</item>
        <item name="fontFamily">@font/inter</item>
    </style>

    <style name="Theme.Vuorovahti.Dark" parent="Theme.AppCompat.NoActionBar">
        <item name="android:fontFamily">@font/inter</item>
        <item name="fontFamily">@font/inter</item>
    </style>

    <style name="Theme.Vuorovahti.Translucent\""""
        text = text.replace('    <style name="Theme.Vuorovahti.Translucent"', new_themes, 1)

    old_translucent = '    <style name="Theme.Vuorovahti.Translucent" parent="Theme.AppCompat.NoActionBar">\n        <item name="android:windowIsTranslucent">true</item>'
    new_translucent = (
        '    <style name="Theme.Vuorovahti.Translucent" parent="Theme.AppCompat.NoActionBar">\n'
        '        <item name="android:fontFamily">@font/inter</item>\n'
        '        <item name="fontFamily">@font/inter</item>\n'
        '        <item name="android:windowIsTranslucent">true</item>'
    )
    if old_translucent in text:
        text = text.replace(old_translucent, new_translucent, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] values/themes.xml")
        return True
    print("  [OK - jo sovellettu] values/themes.xml")
    return False


def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_theme_call = """        setTheme(
            if (appliedLightTheme) androidx.appcompat.R.style.Theme_AppCompat_Light_NoActionBar
            else androidx.appcompat.R.style.Theme_AppCompat_NoActionBar
        )"""

    new_theme_call = """        setTheme(
            if (appliedLightTheme) R.style.Theme_Vuorovahti_Light
            else R.style.Theme_Vuorovahti_Dark
        )"""

    if old_theme_call in text:
        text = text.replace(old_theme_call, new_theme_call, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


def patch_typeface_calls(pkg_dir: Path) -> int:
    changed_files = 0
    re_qualified = re.compile(r"(\b[A-Za-z_]\w*)\.setTypeface\(null,")
    re_unqualified = re.compile(r"(?<!\.)\bsetTypeface\(null,")

    for kt_file in sorted(pkg_dir.glob("*.kt")):
        text, nl = read_text_keep_nl(kt_file)
        if "setTypeface(null," not in text:
            continue
        updated = re_qualified.sub(r"\1.setTypeface(\1.typeface,", text)
        updated = re_unqualified.sub("setTypeface(typeface,", updated)
        if updated != text:
            write_text_keep_nl(kt_file, updated, nl)
            print(f"  [PÄIVITETTY] {kt_file.name}: setTypeface säilyttää Inter-fontin")
            changed_files += 1
    return changed_files


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    font_dir = root / "app/src/main/res/font"
    themes_xml = root / "app/src/main/res/values/themes.xml"
    main_act = pkg / "MainActivity.kt"

    changed = 0
    if install_inter_fonts(font_dir):
        changed += 1
    if patch_themes_xml(themes_xml):
        changed += 1
    if patch_main_activity(main_act):
        changed += 1
    changed += patch_typeface_calls(pkg)

    print(f"\nValmis! Muokattuja kohteita: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
