#!/usr/bin/env python3
# Numeron Vuorovahti - Korjaus SettingsDialogHelper.kt:n btnCalendarPicker-viittaukseen (patch.py)
# - Korjaa Kotlin-käännösvirheen, jossa paikalliseen val btnCalendarPicker -muuttujaan viitattiin
#   sen oman Button(context).apply { ... } -alustuslohkon sisältä.
# - Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa sen.

import sys
from pathlib import Path


def find_file(filename: str) -> Path | None:
    for c in [
        Path("app/src/main/java/fi/numeron/vuorovahti") / filename,
        Path("src/main/java/fi/numeron/vuorovahti") / filename,
        Path(filename),
    ]:
        if c.exists():
            return c
    for p in Path(".").rglob(filename):
        if ".git" not in p.parts and "build" not in p.parts:
            return p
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


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_head = """        val btnCalendarPicker = Button(context).apply {
            text = if (en) "Loading calendars…" else "Haetaan kalentereita…\""""
    new_head = """        val btnCalendarPicker = Button(context).apply {
            val pickerBtn = this
            text = if (en) "Loading calendars…" else "Haetaan kalentereita…\""""

    if "val pickerBtn = this" not in text and old_head in text:
        text = text.replace(old_head, new_head, 1)

    old_inner = """                            selectedCalendarOption = opt
                            btnCalendarPicker.text = opt.toString()
                            btnCalendarPicker.setTextColor(primaryTextColor)
                            calSheet.dismiss()"""
    new_inner = """                            selectedCalendarOption = opt
                            pickerBtn.text = opt.toString()
                            pickerBtn.setTextColor(primaryTextColor)
                            calSheet.dismiss()"""

    if old_inner in text:
        text = text.replace(old_inner, new_inner, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: korjattu btnCalendarPicker -> pickerBtn")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


def main() -> int:
    p = find_file("SettingsDialogHelper.kt")
    if p is None:
        print("[VIRHE] SettingsDialogHelper.kt ei löytynyt.")
        return 1
    print(f"Käsitellään: {p}")
    changed = 1 if patch_settings_dialog_helper(p) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
