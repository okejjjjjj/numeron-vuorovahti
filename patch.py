#!/usr/bin/env python3
# Numeron Vuorovahti – Idempotentti patch.py:
# - Siirtää navigatingToChild- ja setOnDismissListener-määrittelyn ennen periodReqBoxia
# - Korjaa FinnishHolidays.getHolidayName-kutsun openTargetFromRequest-funktiossa
# - Korottaa versionCode +1 ja versionName +1 app/build.gradle.kts-tiedostossa vain muutosten yhteydessä

import re
import sys
from pathlib import Path

OLD_REQ_BOX = (
    "        val periodReqBox = buildRequestsSummaryCardView(\n"
    "            rangeStart = periodStart,\n"
    "            rangeEnd = periodEnd,\n"
    "            combinedMap = combinedMap,\n"
    "            en = en,\n"
    "            onRequestClick = { reqStart, reqEnd ->\n"
    "                navigatingToChild = true\n"
    "                dialog.dismiss()\n"
    "                openTargetFromRequest(reqStart, reqEnd, combinedMap) {\n"
    "                    showPeriodSummaryDialog(periodStart, periodEnd, stats, periodBalance, combinedMap, onDismissReturn)\n"
    "                }\n"
    "            }\n"
    "        )"
)
NEW_REQ_BOX = (
    "        var navigatingToChild = false\n"
    "        var returnedToParent = false\n"
    "        fun returnOnce() {\n"
    "            if (!returnedToParent && onDismissReturn != null) {\n"
    "                returnedToParent = true\n"
    "                onDismissReturn.invoke()\n"
    "            }\n"
    "        }\n"
    "        dialog.setOnDismissListener {\n"
    "            if (!navigatingToChild) {\n"
    "                returnOnce()\n"
    "            }\n"
    "        }\n\n"
    "        val periodReqBox = buildRequestsSummaryCardView(\n"
    "            rangeStart = periodStart,\n"
    "            rangeEnd = periodEnd,\n"
    "            combinedMap = combinedMap,\n"
    "            en = en,\n"
    "            onRequestClick = { reqStart, reqEnd ->\n"
    "                navigatingToChild = true\n"
    "                dialog.dismiss()\n"
    "                openTargetFromRequest(reqStart, reqEnd, combinedMap) {\n"
    "                    showPeriodSummaryDialog(periodStart, periodEnd, stats, periodBalance, combinedMap, onDismissReturn)\n"
    "                }\n"
    "            }\n"
    "        )"
)

OLD_DISMISS_BLOCK = (
    "        var navigatingToChild = false\n"
    "        var returnedToParent = false\n"
    "        fun returnOnce() {\n"
    "            if (!returnedToParent && onDismissReturn != null) {\n"
    "                returnedToParent = true\n"
    "                onDismissReturn.invoke()\n"
    "            }\n"
    "        }\n"
    "        dialog.setOnDismissListener {\n"
    "            if (!navigatingToChild) {\n"
    "                returnOnce()\n"
    "            }\n"
    "        }\n\n"
    "        root.addView("
)
NEW_DISMISS_BLOCK = "        root.addView("

OLD_HOLIDAY = (
    '        val holidayName = if (context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE).getBoolean("show_finnish_holidays", true)) {\n'
    "            FinnishHolidays.holidayName(reqStart, DemoModeHelper.isEnglish(context))\n"
    "        } else {\n"
    "            null\n"
    "        }"
)
NEW_HOLIDAY = (
    '        val holidayName = if (context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE).getBoolean("show_finnish_holidays", true)) {\n'
    "            FinnishHolidays.getHolidayName(reqStart, DemoModeHelper.isEnglish(context))\n"
    "        } else {\n"
    "            null\n"
    "        }"
)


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


def replace_once(text: str, old: str, new: str, label: str) -> tuple[str, bool]:
    if old in text:
        print(f"  [PÄIVITETTY] {label}")
        return text.replace(old, new, 1), True
    if new in text:
        print(f"  [OK - jo sovellettu] {label}")
        return text, False
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return text, False


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    text, _ = replace_once(text, OLD_REQ_BOX, NEW_REQ_BOX, "NativeShiftsView: navigatingToChild ennen periodReqBoxia")
    text, _ = replace_once(text, OLD_DISMISS_BLOCK, NEW_DISMISS_BLOCK, "NativeShiftsView: siirretty dismiss-lohko ylös")
    text, _ = replace_once(text, OLD_HOLIDAY, NEW_HOLIDAY, "NativeShiftsView: FinnishHolidays.getHolidayName")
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
    nsv_p = find_file("NativeShiftsView.kt")
    if nsv_p is None:
        print("[VIRHE] NativeShiftsView.kt ei löytynyt")
        return 1
    print(f"Käsitellään: {nsv_p}")
    if patch_native_shifts_view(nsv_p):
        changed += 1

    gr_p = find_file("build.gradle.kts")
    if gr_p is not None:
        print(f"Käsitellään: {gr_p}")
        if patch_build_gradle(gr_p, should_bump=(changed > 0)):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
