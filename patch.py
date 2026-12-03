#!/usr/bin/env python3
# Numeron Vuorovahti - Idempotentti patch.py
# - Varmistaa NativeShiftsView.kt:n demotilan viikkoluettelon ja toivemerkintöjen ehjän rakenteen
# - Korottaa versionCode +1 ja versionName +1 tiedostossa app/build.gradle.kts vain, jos muutoksia syntyi

import re
import sys
from pathlib import Path

DEMO_HELPERS_BLOCK = """    private fun getDemoUserRequestsForDate(targetDate: LocalDate, en: Boolean): List<Pair<String, PersonRequestItem?>> {
        if (!DemoModeHelper.isDemoEnabled(context)) return emptyList()
        val today = LocalDate.now()
        val d1 = today.plusDays(10)
        val d2 = today.plusDays(14)
        val out = mutableListOf<Pair<String, PersonRequestItem?>>()
        if (targetDate == d1) {
            val title = if (en) "Day off" else "Vapaapäivä"
            out.add(
                title to PersonRequestItem(
                    id = -101L,
                    typeName = title,
                    statusCode = 50,
                    statusText = if (en) "Approved" else "Hyväksytty",
                    dateFrom = d1,
                    dateTo = d1,
                    timeFrom = null,
                    timeTo = null,
                    comment = if (en) "Family celebration" else "Perhejuhla",
                    canEdit = false,
                    canDelete = false
                )
            )
        }
        if (targetDate == d2) {
            val title = if (en) "Morning shift" else "Aamuvuoro"
            out.add(
                title to PersonRequestItem(
                    id = -102L,
                    typeName = title,
                    statusCode = 40,
                    statusText = if (en) "Pending" else "Odottaa käsittelyä",
                    dateFrom = d2,
                    dateTo = d2,
                    timeFrom = null,
                    timeTo = null,
                    comment = "",
                    canEdit = true,
                    canDelete = true
                )
            )
        }
        return out
    }

    private fun buildDemoWeekEntries(wkMon: LocalDate): List<DayListEntry> {
        val en = DemoModeHelper.isEnglish(context)
        val demoShifts = DemoModeHelper.generateDemoWorkShifts(context)
        val weekLabel = "${wkMon.format(FMT_SHORT_DATE)}–${wkMon.plusDays(6).format(FMT_DATE_SINGLE)}"
        val entries = ArrayList<DayListEntry>(7)
        for (off in 0L..6L) {
            val d = wkMon.plusDays(off)
            val monthData = NumeronApiClient.buildMonthDisplayFromCachedShifts(demoShifts, d.year, d.monthValue)
            val dayData = monthData?.days?.get(d)
            val comments = if (d == LocalDate.now()) {
                listOf(if (en) "Demo shift synced across views" else "Demovuoro synkronoitu eri näkymiin")
            } else {
                emptyList()
            }
            entries.add(
                DayListEntry(
                    date = d,
                    weekLabel = weekLabel,
                    shifts = dayData?.shifts.orEmpty(),
                    absences = dayData?.absences.orEmpty(),
                    comments = comments,
                    otherDepartmentTitle = "",
                    otherRequests = emptyList()
                )
            )
        }
        return entries
    }"""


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
    orig = text

    # Ensure balanced helper block before `private fun isNewRequestBlockedForPeriod(`
    helper_block_re = re.compile(
        r"    private fun getDemoUserRequestsForDate\([\s\S]*?    private fun isNewRequestBlockedForPeriod\("
    )
    if helper_block_re.search(text):
        current_match = helper_block_re.search(text)
        expected_snippet = DEMO_HELPERS_BLOCK + "\n\n    private fun isNewRequestBlockedForPeriod("
        if current_match and current_match.group(0) != expected_snippet:
            text = text[: current_match.start()] + expected_snippet + text[current_match.end() :]
            print("  [PÄIVITETTY] NativeShiftsView: korjattu demotilan apufunktiot")
    elif "    private fun isNewRequestBlockedForPeriod(" in text:
        text = text.replace(
            "    private fun isNewRequestBlockedForPeriod(",
            DEMO_HELPERS_BLOCK + "\n\n    private fun isNewRequestBlockedForPeriod(",
            1,
        )
        print("  [PÄIVITETTY] NativeShiftsView: lisätty demotilan apufunktiot")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    print("  [OK - jo sovellettu] NativeShiftsView")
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
    if ns_p is None:
        print("[VIRHE] NativeShiftsView.kt ei löytynyt")
        return 1
    print(f"Käsitellään: {ns_p}")
    if patch_native_shifts_view(ns_p):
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
