#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2-with-light-theme) – Saldoseurannan tekstien selkeytys (Vaihtoehto 1):
- NativeShiftsView.kt:
  * Korvaa epäselvät "alkamattomasta listasta" / "pohja" / "pohjasuunnitelma" -ilmaisut
    selkeillä vertailutunti- ja seurantateksteillä (FI & EN)
- SettingsDialogHelper.kt:
  * Yhtenäistää asetusten tuntisaldokuvauksen ja jakson alkamismaanantain vaihdon
    vahvistusikkunan samalle selkeälle sanastolle (FI & EN)
- app/build.gradle.kts:
  * Nostaa versionCode +1 ja versionName +1 vain tiedostojen muuttuessa (idempotentti)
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
    if old in content:
        print(f"  [PÄIVITETTY] {label}")
        return content.replace(old, new, 1)
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return content


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    replacements = [
        (
            'text = if (en) "Set current as plan" else "Aseta nykyinen pohjaksi"',
            'text = if (en) "Update comparison hours" else "Päivitä vertailutunnit"',
            "NativeShiftsView: Päivitä vertailutunnit -painike",
        ),
        (
            'if (en) "Period baseline updated" else "Jakson pohjasuunnitelma päivitetty",',
            'if (en) "Comparison hours updated" else "Vertailutunnit päivitetty",',
            "NativeShiftsView: Vertailutunnit päivitetty -ilmoitus",
        ),
        (
            'text = if (en) "Clear" else "Poista pohja"',
            'text = if (en) "Remove tracking" else "Poista seuranta"',
            "NativeShiftsView: Poista seuranta -painike",
        ),
        (
            'if (en) "Baseline will be saved automatically once all shifts of this period are loaded."\n                            else "Pohjasuunnitelma tallentuu automaattisesti, kun listan vuorot on ladattu."',
            'if (en) "Comparison hours will be saved automatically once the period\'s shifts are loaded."\n                            else "Vertailutunnit tallentuvat automaattisesti, kun listan vuorot on ladattu."',
            "NativeShiftsView: tulevan jakson teksti",
        ),
        (
            'if (en) "Automatic balance tracking starts from the next not-yet-started shift period."\n                            else "Automaattinen saldoseuranta alkaa seuraavasta vielä alkamattomasta listasta."',
            'if (en) "No original comparison hours are saved for this period. Tracking starts automatically from the next new schedule."\n                            else "Tälle jaksolle ei ole tallennettu alkuperäisiä vertailutunteja. Seuranta alkaa automaattisesti seuraavasta uudesta listasta."',
            "NativeShiftsView: puuttuvien vertailutuntien teksti (Vaihtoehto 1)",
        ),
        (
            'text = if (en) "Track this period from current shifts" else "Aseta nykyinen lista pohjaksi"',
            'text = if (en) "Start tracking with these shifts" else "Aloita seuranta näillä vuoroilla"',
            "NativeShiftsView: Aloita seuranta näillä vuoroilla -painike",
        ),
        (
            'if (en) "Baseline saved for this period" else "Pohjasuunnitelma tallennettu tälle jaksolle",',
            'if (en) "Comparison hours saved for this period" else "Vertailutunnit tallennettu tälle jaksolle",',
            "NativeShiftsView: Vertailutunnit tallennettu -ilmoitus",
        ),
    ]

    for old, new, label in replacements:
        text = replace_once(text, old, new, label)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    replacements = [
        (
            '"Compares worked hours against the published schedule (sick leaves are credited). Automatic tracking starts from the next not-yet-started period."',
            '"Compares worked hours against the published schedule (sick leaves are credited). Automatic tracking starts from the next new schedule."',
            "SettingsDialogHelper: tuntisaldokuvaus (EN)",
        ),
        (
            '"Vertaa toteutuneita tunteja julkaistuun listaan (sairauslomat hyvitetään). Laskenta alkaa vasta seuraavasta vielä alkamattomasta listasta."',
            '"Vertaa toteutuneita tunteja julkaistuun listaan (sairauslomat hyvitetään). Automaattinen seuranta alkaa seuraavasta uudesta listasta."',
            "SettingsDialogHelper: tuntisaldokuvaus (FI)",
        ),
        (
            '"Previously saved period hour balance baselines do not match the new 3-week boundaries. Clear old baselines so tracking starts cleanly from the next upcoming period?"',
            '"Previously saved comparison hours no longer match the new 3-week boundaries. Reset old comparison hours so tracking starts cleanly from the next new schedule?"',
            "SettingsDialogHelper: jaksorajavahvistus (EN)",
        ),
        (
            '"Aiemmin tallennetut työvuorolistojen saldopohjat eivät enää osu uusiin 3 viikon jaksorajoihin. Nollataanko vanhat saldopohjat, jotta seuranta alkaa puhtaasti seuraavasta alkamattomasta listasta?"',
            '"Aiemmin tallennetut vertailutunnit eivät enää osu uusiin 3 viikon jaksorajoihin. Nollataanko vanhat vertailutunnit, jotta seuranta alkaa puhtaasti seuraavasta uudesta listasta?"',
            "SettingsDialogHelper: jaksorajavahvistus (FI)",
        ),
        (
            'positiveLabel = if (en) "Clear old baselines" else "Nollaa vanhat pohjat",',
            'positiveLabel = if (en) "Reset old hours" else "Nollaa vanhat",',
            "SettingsDialogHelper: Nollaa vanhat -painike",
        ),
    ]

    for old, new, label in replacements:
        text = replace_once(text, old, new, label)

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
    missing = 0

    for filename, fn in [
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
    ]:
        fpath = find_file(filename)
        if fpath is None:
            print(f"[VIRHE] {filename} ei löytynyt!")
            missing += 1
            continue
        print(f"Käsitellään: {fpath}")
        if fn(fpath):
            changed += 1

    total_changed = changed
    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=(changed > 0)):
            total_changed += 1
    else:
        print("[EI LÖYTYNYT] build.gradle.kts")

    print(f"\nValmis! Muokattuja tiedostoja: {total_changed}.")
    return 1 if missing > 0 else 0


if __name__ == "__main__":
    sys.exit(main())
