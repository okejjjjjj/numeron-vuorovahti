#!/usr/bin/env python3
# Numeron Vuorovahti - Kielenhuoltopatch (patch.py)
#
# 1. values-fi/strings.xml:
#    - req_deadline_by_short: "Toiveet %1$s asti" -> "Toiveet %1$s mennessä"
#    - Live-ilmoitusten termistön yhtenäistäminen ("lähtölaskentapilleri" -> "Live-ilmoitus")
#    - notif_cal_more_changes: "..." -> "…"
# 2. values/strings.xml:
#    - notif_cal_more_changes: "..." -> "…"
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path


def find_repo_root() -> Path | None:
    for c in [Path("."), Path("numeron-vuorovahti-2-with-light-theme")]:
        if (c / "app/src/main/res/values-fi/strings.xml").is_file():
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


def replace_string_value(text: str, key: str, new_value: str) -> str:
    return re.sub(
        rf'(<string name="{re.escape(key)}">)[^<]*(</string>)',
        lambda m: f"{m.group(1)}{new_value}{m.group(2)}",
        text,
        count=1,
    )


def patch_strings_fi(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    updates = {
        "req_deadline_by_short": "Toiveet %1$s mennessä",
        "ui_d9e98247": "Yläpalkin Live-ilmoitus",
        "ui_1c5018c7": "Käytössä (Live-ilmoitus)",
        "ui_f1cf2c53": "Näyttää vuoron lähtölaskennan yläpalkin Live-ilmoituksena",
        "notif_channel_live_pill": "Työvuoron Live-ilmoitus",
        "notif_cal_more_changes": "…ja %1$d muuta muutosta",
    }
    for k, v in updates.items():
        text = replace_string_value(text, k, v)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] values-fi/strings.xml: Live-ilmoitukset, mennessä & …")
        return True
    print("  [OK - jo sovellettu] values-fi/strings.xml")
    return False


def patch_strings_en(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = replace_string_value(text, "notif_cal_more_changes", "…and %1$d more changes")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] values/strings.xml: …")
        return True
    print("  [OK - jo sovellettu] values/strings.xml")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    changed = 0
    fi_p = root / "app/src/main/res/values-fi/strings.xml"
    en_p = root / "app/src/main/res/values/strings.xml"

    for p, fn in [(fi_p, patch_strings_fi), (en_p, patch_strings_en)]:
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {p}")
            return 1
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
