#!/usr/bin/env python3
# Numeron Vuorovahti - Lomalaskurin aikaikkunan rajaus 21 päivään (patch.py)
#
# Muuttaa etusivun Tänään-kortin lomalaskurin näyttörajan 120 päivästä 21 päivään
# (`NativeStampShiftLogic.kt` -> `findUpcomingVacationCountdown`).
# Huom: app/build.gradle.kts-versiota ei muuteta, koska build.yml hoitaa versionkorotuksen.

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


def patch_vacation_countdown_window(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "lenDays >= 3L && daysUntil in 1L..21L" in text:
        print("  [OK - jo sovellettu] NativeStampShiftLogic.kt")
        return False

    old_comment = "    // Etsitään seuraava vähintään 3 pv mittainen tuleva lomajakso seuraavan 120 pv sisällä"
    new_comment = "    // Etsitään seuraava vähintään 3 pv mittainen tuleva lomajakso seuraavan 21 pv sisällä"
    if old_comment in text:
        text = text.replace(old_comment, new_comment, 1)

    old_cond = "            lenDays >= 3L && daysUntil in 1L..120L"
    new_cond = "            lenDays >= 3L && daysUntil in 1L..21L"
    if old_cond not in text:
        print("  [VIRHE] Lomalaskurin 120 pv ankkuri puuttuu: NativeStampShiftLogic.kt")
        return False
    text = text.replace(old_cond, new_cond, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampShiftLogic.kt")
        return True
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    target = root / "app/src/main/java/fi/numeron/vuorovahti/NativeStampShiftLogic.kt"
    if not target.exists():
        print("[VIRHE] NativeStampShiftLogic.kt ei löytynyt.")
        return 1

    changed = 1 if patch_vacation_countdown_window(target) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
