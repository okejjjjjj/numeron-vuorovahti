#!/usr/bin/env python3
"""
Numeron Vuorovahti – Korjaus-patch.py (NativeShiftsView.kt):
- Yhdistää kuukausihaun työvuorot olemassa oleviin välimuistivuoroihin kuukausikohtaisesti
  sen sijaan että ylikirjoittaisi koko välimuistin vain yhden selatun kuukauden vuoroilla
  (estää muiden kuukausien vuorojen virheellisen merkitsemisen "poistetuksi")
- Nostaa versionCode +1 ja versionName +1 vain tiedostojen muuttuessa (idempotentti)
"""

import re
import sys
from pathlib import Path

OLD_BLOCK = '                                val parsedWorkShifts = NumeronParser.parseCalendarDoc(doc)\n                                if (parsedWorkShifts != null) {\n                                    val cookies = SessionCookieStore.getCookieHeader(context, baseUrlForSync)\n                                    val circleDates = mutableSetOf<LocalDate>().apply {\n                                        parsed.days.values.forEach { day ->\n                                            if (day.hasCommentCircle) add(day.date)\n                                        }\n                                    }\n                                    val enriched = NumeronParser.enrichShiftsWithListCommentsFromCircleDates(\n                                        baseUrl = baseUrlForSync,\n                                        cookieHeader = cookies,\n                                        circleDates = circleDates,\n                                        shifts = parsedWorkShifts\n                                    )\n                                    val allShifts = NumeronParser.mergeConsecutiveLeaves(enriched)\n                                    CalendarSyncHelper.saveCachedShifts(context, allShifts)\n                                    val calId = CalendarSyncHelper.getTargetCalendarId(context)\n                                    val detected = if (calId != null) {\n                                        CalendarSyncHelper.syncShiftsToCalendar(context, calId, allShifts)\n                                    } else {\n                                        emptyList()\n                                    }'
NEW_BLOCK = '                                val parsedWorkShifts = NumeronParser.parseCalendarDoc(doc)\n                                if (parsedWorkShifts != null) {\n                                    val cookies = SessionCookieStore.getCookieHeader(context, baseUrlForSync)\n                                    val circleDates = mutableSetOf<LocalDate>().apply {\n                                        parsed.days.values.forEach { day ->\n                                            if (day.hasCommentCircle) add(day.date)\n                                        }\n                                    }\n                                    val enriched = NumeronParser.enrichShiftsWithListCommentsFromCircleDates(\n                                        baseUrl = baseUrlForSync,\n                                        cookieHeader = cookies,\n                                        circleDates = circleDates,\n                                        shifts = parsedWorkShifts\n                                    )\n                                    val monthYearMonth = YearMonth.of(ym.year, ym.monthValue)\n                                    val existingCached = CalendarSyncHelper.loadCachedShifts(context).orEmpty()\n                                    val mergedMonths = existingCached.filterNot { sh ->\n                                        YearMonth.from(sh.start) == monthYearMonth ||\n                                            (!sh.isAllDayLeave && YearMonth.from(sh.end) == monthYearMonth)\n                                    } + enriched\n                                    val allShifts = NumeronParser.mergeConsecutiveLeaves(mergedMonths)\n                                    CalendarSyncHelper.saveCachedShifts(context, allShifts)\n                                    val calId = CalendarSyncHelper.getTargetCalendarId(context)\n                                    val detected = if (calId != null) {\n                                        CalendarSyncHelper.syncShiftsToCalendar(context, calId, allShifts)\n                                    } else {\n                                        emptyList()\n                                    }'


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


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    if NEW_BLOCK in text:
        print("  [OK - jo sovellettu] NativeShiftsView: kuukausikohtainen välimuistin yhdistäminen")
        return False
    if OLD_BLOCK not in text:
        print("  [VAROITUS - kohdetta ei löytynyt] NativeShiftsView: kuukausikohtainen välimuistin yhdistäminen")
        return False
    updated = text.replace(OLD_BLOCK, NEW_BLOCK, 1)
    write_text_keep_nl(path, updated, nl)
    print("  [PÄIVITETTY] NativeShiftsView: kuukausikohtainen välimuistin yhdistäminen")
    return True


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
