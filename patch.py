#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2) – Virransäästöasetusten suora linkitys (patch_battery_settings_link.py):
- SettingsDialogHelper.kt:
  * Muuttaa openBatteryOptimizationSettings() avaamaan suoraan sovelluksen omat
    Sovelluksen tiedot -asetukset (ACTION_APPLICATION_DETAILS_SETTINGS), josta esim. OnePlussalla
    (OxygenOS), Samsungilla ja Pixelillä pääsee suoraan kohtaan Akun käyttö -> Salli taustatoiminta / Ei rajoitettu.
  * Tarkentaa alatekstin ohjaamaan suoraan polkuun (Akun käyttö → Salli taustatoiminta / Ei rajoitettu).
- app/build.gradle.kts:
  * Nostaa versionCode +1 ja versionName +1 (idempotentti).
"""

import re
import sys
from pathlib import Path


def find_file(filename: str) -> Path | None:
    candidates = [
        Path("app/src/main/java/fi/numeron/vuorovahti") / filename,
        Path("src/main/java/fi/numeron/vuorovahti") / filename,
        Path("app") / filename,
        Path(filename),
    ]
    for c in candidates:
        if c.exists():
            return c
    for p in Path(".").rglob(filename):
        if ".git" not in p.parts and "build" not in p.parts:
            return p
    return None


def read_text_keep_nl(path: Path) -> tuple[str, str]:
    raw = path.read_bytes().decode("utf-8")
    newline = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), newline


def write_text_keep_nl(path: Path, content: str, newline: str) -> None:
    normalized = content.replace("\r\n", "\n")
    if newline == "\r\n":
        normalized = normalized.replace("\n", "\r\n")
    path.write_bytes(normalized.encode("utf-8"))


def replace_once(content: str, old: str, new: str, label: str) -> str:
    if new in content:
        print(f"  [OK - jo sovellettu] {label}")
        return content
    if old not in content:
        print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
        return content
    print(f"  [PÄIVITETTY] {label}")
    return content.replace(old, new, 1)


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_fn = """        fun openBatteryOptimizationSettings() {
            val pkgUri = android.net.Uri.parse("package:${context.packageName}")
            if (!launchSystemSettingsIntent(android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))) {
                launchSystemSettingsIntent(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
            }
        }"""

    new_fn = """        fun openBatteryOptimizationSettings() {
            val pkgUri = android.net.Uri.parse("package:${context.packageName}")
            if (!launchSystemSettingsIntent(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))) {
                launchSystemSettingsIntent(android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }"""

    text = replace_once(
        text,
        old_fn,
        new_fn,
        "SettingsDialogHelper: openBatteryOptimizationSettings -> suoraan Sovelluksen tiedot -näkymään"
    )

    old_sub_ok = '                batteryOptSubTv.text = if (en) "Tap to open battery settings" else "Napauta avataksesi virransäästöasetukset"'
    new_sub_ok = '                batteryOptSubTv.text = if (en) "App info → Battery usage" else "Sovelluksen tiedot → Akun käyttö"'
    text = replace_once(text, old_sub_ok, new_sub_ok, "SettingsDialogHelper: selkeä polkuohje (Ei rajoitettu)")

    old_sub_opt = '                batteryOptSubTv.text = if (en) "Ensures background sync works in sleep mode" else "Varmistaa tausta-ajojen toiminnan lepotilassa"'
    new_sub_opt = '                batteryOptSubTv.text = if (en) "Open App info → Battery usage → Allow background / Unrestricted" else "Avaa Sovelluksen tiedot → Akun käyttö → Salli taustatoiminta / Ei rajoitettu"'
    text = replace_once(text, old_sub_opt, new_sub_opt, "SettingsDialogHelper: selkeä polkuohje (Optimoitu)")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_build_gradle(path: Path, should_bump: bool) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if should_bump:
        m_code = re.search(r"versionCode\s*=\s*(\d+)", text)
        if m_code:
            old_code = int(m_code.group(1))
            new_code = old_code + 1
            text = text[:m_code.start()] + f"versionCode = {new_code}" + text[m_code.end():]
            print(f"  [PÄIVITETTY] versionCode {old_code} -> {new_code}")

        m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
        if m_name:
            maj, minor, patch_num = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
            old_name = f"{maj}.{minor}.{patch_num}"
            new_name = f"{maj}.{minor}.{patch_num + 1}"
            text = text[:m_name.start()] + f'versionName = "{new_name}"' + text[m_name.end():]
            print(f'  [PÄIVITETTY] versionName "{old_name}" -> "{new_name}"')
    else:
        print("  [OK - jo sovellettu] versiota ei koroteta toistuvassa ajossa")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0

    sdh_path = find_file("SettingsDialogHelper.kt")
    if sdh_path is None:
        print("[VIRHE] SettingsDialogHelper.kt ei löytynyt!")
        return 1

    print(f"Käsitellään: {sdh_path}")
    sdh_changed = patch_settings_dialog_helper(sdh_path)
    if sdh_changed:
        changed += 1

    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=sdh_changed):
            changed += 1
    else:
        print("[EI LÖYTYNYT] build.gradle.kts")

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
