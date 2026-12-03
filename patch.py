#!/usr/bin/env python3
# Numeron Vuorovahti – Idempotentti patch.py:
# - Estää monipäiväisten/kuukausirajan ylittävien lomien turhan uudelleenlisäyksen ja poiston kuukausia selatessa
# - Korottaa versionCode +1 ja versionName +1 tiedostossa app/build.gradle.kts vain, jos muutoksia syntyi

import re
import sys
from pathlib import Path

NS_TARGET = '                                    val monthYearMonth = YearMonth.of(ym.year, ym.monthValue)\n                                    val existingCached = CalendarSyncHelper.loadCachedShifts(context).orEmpty()\n                                    val mergedMonths = existingCached.filterNot {\n                                        YearMonth.from(sh.start) == monthYearMonth ||\n                                            (!sh.isAllDayLeave && YearMonth.from(sh.end) == monthYearMonth)\n                                    } + enriched\n                                    val allShifts = NumeronParser.mergeConsecutiveLeaves(mergedMonths)'
NS_REPLACEMENT = '                                    val monthYearMonth = YearMonth.of(ym.year, ym.monthValue)\n                                    val existingCached = CalendarSyncHelper.loadCachedShifts(context).orEmpty()\n                                    val mergedMonths = existingCached.filterNot {\n                                        if (sh.isAllDayLeave) {\n                                            val sYm = YearMonth.from(sh.start)\n                                            val eYm = YearMonth.from(sh.end)\n                                            sYm == monthYearMonth && eYm == monthYearMonth\n                                        } else {\n                                            YearMonth.from(sh.start) == monthYearMonth ||\n                                                YearMonth.from(sh.end) == monthYearMonth\n                                        }\n                                    } + enriched\n                                    val allShifts = NumeronParser.mergeConsecutiveLeaves(mergedMonths)'
CSH_MATCH_TARGET = '            val sameDayOwned = unmatchedOwned\n                .filter {\n                    ex.isAllDay == shift.isAllDayLeave &&\n                        isSameCalendarDay(ex.startMs, newStartMs, shift.isAllDayLeave, systemZone) &&\n                        (!shift.isAllDayLeave || ex.title.equals(desiredTitle, ignoreCase = true) || ex.startMs == newStartMs)\n                }\n                .minByOrNull { abs(it.startMs - newStartMs) }'
CSH_MATCH_REPLACEMENT = '            val sameDayOwned = unmatchedOwned\n                .filter {\n                    ex.isAllDay == shift.isAllDayLeave &&\n                        (\n                            isSameCalendarDay(ex.startMs, newStartMs, shift.isAllDayLeave, systemZone) ||\n                                (shift.isAllDayLeave && ex.title.equals(desiredTitle, ignoreCase = true) && ex.startMs < newEndMs && ex.endMs > newStartMs)\n                        ) &&\n                        (!shift.isAllDayLeave || ex.title.equals(desiredTitle, ignoreCase = true) || ex.startMs == newStartMs)\n                }\n                .minByOrNull { abs(it.startMs - newStartMs) }'


def find_file(filename: str) -> Path | None:
    candidates = [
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
    orig = text

    if "val sYm = YearMonth.from(sh.start)" in text:
        print("  [OK - jo sovellettu] NativeShiftsView: kokopäivälomien kuukausirajansuodatus")
    elif NS_TARGET in text:
        text = text.replace(NS_TARGET, NS_REPLACEMENT, 1)
        print("  [PÄIVITETTY] NativeShiftsView: rajattu kokopäivälomien poisto kuukauden sisäisiin lomiin")
    else:
        print("  [VAROITUS - kohdetta ei löytynyt] NativeShiftsView")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_calendar_sync_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "ex.startMs < newEndMs && ex.endMs > newStartMs" in text:
        print("  [OK - jo sovellettu] CalendarSyncHelper: limittäisten kokopäivälomien täsmäytys")
    elif CSH_MATCH_TARGET in text:
        text = text.replace(CSH_MATCH_TARGET, CSH_MATCH_REPLACEMENT, 1)
        print("  [PÄIVITETTY] CalendarSyncHelper: parannettu kokopäivälomien täsmäytystä")
    else:
        print("  [VAROITUS - kohdetta ei löytynyt] CalendarSyncHelper")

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
        next_v = old_v + 1
        text = text[:m_code.start()] + f"versionCode = {next_v}" + text[m_code.end():]
        print(f"  [PÄIVITETTY] versionCode {old_v} -> {next_v}")
    m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
    if m_name:
        maj, minor, patch_n = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
        next_p = patch_n + 1
        text = text[:m_name.start()] + f'versionName = "{maj}.{minor}.{next_p}"' + text[m_name.end():]
        print(f'  [PÄIVITETTY] versionName "{maj}.{minor}.{patch_n}" -> "{maj}.{minor}.{next_p}"')
    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0

    ns_p = find_file("NativeShiftsView.kt")
    if ns_p is not None:
        print(f"Käsitellään: {ns_p}")
        if patch_native_shifts_view(ns_p):
            changed += 1

    csh_p = find_file("CalendarSyncHelper.kt")
    if csh_p is not None:
        print(f"Käsitellään: {csh_p}")
        if patch_calendar_sync_helper(csh_p):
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
