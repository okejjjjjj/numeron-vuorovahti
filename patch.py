#!/usr/bin/env python3
"""
Numeron Vuorovahti – Idempotentti patch.py (NativeShiftsView.kt):
- Näyttää muiden esittämät toiveet päivänäkymässä vain tuleville päiville (!date.isBefore(LocalDate.now()))
  sellaisilla viikoilla (ma–su), joilla käyttäjällä ei ole omia merkintöjä (työvuoroja,
  poissaoloja tai omia toiveita). Vapaapäivillä/-viikoilla ilman omia merkintöjä muiden toiveet
  näkyvät normaalisti.
- Nostaa versionCode +1 ja versionName +1 vain tiedostojen muuttuessa
"""

import re
import sys
from pathlib import Path

OLD_OTHER_REQ_CHECK = '                        if (details.otherRequests.isNotEmpty()) {'
NEW_OTHER_REQ_CHECK = '                        val showOtherRequests = !date.isBefore(LocalDate.now()) && !hasAnyEntryInWeek(date)\n                        if (showOtherRequests && details.otherRequests.isNotEmpty()) {'

HELPER_ANCHOR = '    private fun dp(value: Int): Int = UiStyleHelper.dp(context, value)'
HELPER_NEW = '    private fun hasAnyEntryInWeek(date: LocalDate): Boolean {\n        val monday = date.with(DayOfWeek.MONDAY)\n        val combined = buildCombinedDayMap()\n        for (off in 0..6) {\n            val d = monday.plusDays(off.toLong())\n            val day = combined[d]\n            if (day != null && (day.shifts.isNotEmpty() || day.absences.isNotEmpty() || day.requests.isNotEmpty())) {\n                return true\n            }\n        }\n        return false\n    }\n\n    private fun dp(value: Int): Int = UiStyleHelper.dp(context, value)'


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
    nl = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), nl


def write_text_keep_nl(path: Path, content: str, nl: str) -> None:
    out = content.replace("\r\n", "\n")
    if nl == "\r\n":
        out = out.replace("\n", "\r\n")
    path.write_bytes(out.encode("utf-8"))


def replace_once(text: str, old: str, new: str, label: str) -> str:
    if old and new and old in new:
        if new in text:
            print(f"  [OK - jo sovellettu] {label}")
            return text
        if old in text:
            print(f"  [PÄIVITETTY] {label}")
            return text.replace(old, new, 1)
    else:
        if old in text:
            print(f"  [PÄIVITETTY] {label}")
            return text.replace(old, new, 1)
        if new and new in text:
            print(f"  [OK - jo sovellettu] {label}")
            return text
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return text


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = replace_once(text, HELPER_ANCHOR, HELPER_NEW, "NativeShiftsView: lisätty hasAnyEntryInWeek-apumetodi")
    text = replace_once(text, OLD_OTHER_REQ_CHECK, NEW_OTHER_REQ_CHECK, "NativeShiftsView: muiden toiveet näytetään vain jos viikolla ei ole omia merkintöjä")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_build_gradle(path: Path, should_bump: bool) -> bool:
    if not should_bump:
        print("  [OK] Ei muutoksia, versiota ei koroteta")
        return False
    text, nl = read_text_keep_nl(path)
    orig = text

    m_code = re.search(r"versionCode\s*=\s*(\d+)", text)
    if m_code:
        old_v = int(m_code.group(1))
        text = text[:m_code.start()] + f"versionCode = {old_v + 1}" + text[m_code.end():]
        print(f"  [PÄIVITETTY] versionCode {old_v} -> {old_v + 1}")

    m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
    if m_name:
        maj, minor, patch_n = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
        text = text[:m_name.start()] + f'versionName = "{maj}.{minor}.{patch_n + 1}"' + text[m_name.end():]
        print(f'  [PÄIVITETTY] versionName "{maj}.{minor}.{patch_n}" -> "{maj}.{minor}.{patch_n + 1}"')

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0
    nsv_path = find_file("NativeShiftsView.kt")
    if nsv_path is None:
        print("[VIRHE] NativeShiftsView.kt ei löytynyt")
        return 1
    print(f"Käsitellään: {nsv_path}")
    if patch_native_shifts_view(nsv_path):
        changed += 1

    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=(changed > 0)):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
