#!/usr/bin/env python3
# Numeron Vuorovahti - Idempotentti patch.py
# - Yhdenmukaistaa demotilan viikkoluettelon ja toivemerkinnät (✦ kalenterissa, Oma toive -kortit)
#   pääkalenterin ja Toiveet-välilehden kanssa tiedostossa NativeShiftsView.kt
# - Korottaa versionCode +1 ja versionName +1 tiedostossa app/build.gradle.kts vain, jos muutoksia syntyi

import re
import sys
from pathlib import Path

HELPER_ANCHOR = '    private fun isNewRequestBlockedForPeriod(targetDate: LocalDate): Boolean {'
DEMO_HELPERS_KT = '    private fun getDemoUserRequestsForDate(targetDate: LocalDate, en: Boolean): List<Pair<String, PersonRequestItem?>> {\n        if (!DemoModeHelper.isDemoEnabled(context)) return emptyList()\n        val today = LocalDate.now()\n        val d1 = today.plusDays(10)\n        val d2 = today.plusDays(14)\n        val out = mutableListOf<Pair<String, PersonRequestItem?>>()\n        if (targetDate == d1) {\n            val title = if (en) "Day off" else "Vapaapäivä"\n            out.add(\n                title to PersonRequestItem(\n                    id = -101L,\n                    typeName = title,\n                    statusCode = 50,\n                    statusText = if (en) "Approved" else "Hyväksytty",\n                    dateFrom = d1,\n                    dateTo = d1,\n                    timeFrom = null,\n                    timeTo = null,\n                    comment = if (en) "Family celebration" else "Perhejuhla",\n                    canEdit = false,\n                    canDelete = false\n                )\n            )\n        }\n        if (targetDate == d2) {\n            val title = if (en) "Morning shift" else "Aamuvuoro"\n            out.add(\n                title to PersonRequestItem(\n                    id = -102L,\n                    typeName = title,\n                    statusCode = 40,\n                    statusText = if (en) "Pending" else "Odottaa käsittelyä",\n                    dateFrom = d2,\n                    dateTo = d2,\n                    timeFrom = null,\n                    timeTo = null,\n                    comment = "",\n                    canEdit = true,\n                    canDelete = true\n                )\n            )\n        }\n        return out\n    }\n\n    private fun buildDemoWeekEntries(wkMon: LocalDate): List<DayListEntry> {\n        val en = DemoModeHelper.isEnglish(context)\n        val demoShifts = DemoModeHelper.generateDemoWorkShifts(context)\n        val weekLabel = "${wkMon.format(FMT_SHORT_DATE)}–${wkMon.plusDays(6).format(FMT_DATE_SINGLE)}"\n        val entries = ArrayList<DayListEntry>(7)\n        for (off in 0L..6L) {\n            val d = wkMon.plusDays(off)\n            val monthData = NumeronApiClient.buildMonthDisplayFromCachedShifts(demoShifts, d.year, d.monthValue)\n            val dayData = monthData?.days?.get(d)\n            val comments = if (d == LocalDate.now()) {\n                listOf(if (en) "Demo shift synced across views" else "Demovuoro synkronoitu eri näkymiin")\n            } else {\n                emptyList()\n            }\n            entries.add(\n                DayListEntry(\n                    date = d,\n                    weekLabel = weekLabel,\n                    shifts = dayData?.shifts.orEmpty(),\n                    absences = dayData?.absences.orEmpty(),\n                    comments = comments,\n                    otherDepartmentTitle = "",\n                    otherRequests = emptyList()\n                )\n            )\n        }\n        return entries\n    }\n\n'

GRID_REQ_OLD = '                val mergedReqBadges = ShiftRequestsHelper.mergeRequestsForDate(\n                    date = date,\n                    displayRequests = dayData?.requests.orEmpty(),\n                    cachedRequests = cachedUserRequests\n                )'
GRID_REQ_NEW = '                val mergedReqBadges = (\n                    ShiftRequestsHelper.mergeRequestsForDate(\n                        date = date,\n                        displayRequests = dayData?.requests.orEmpty(),\n                        cachedRequests = cachedUserRequests\n                    ) + getDemoUserRequestsForDate(date, en)\n                ).distinctBy { it.first.lowercase() }'

DAY_REQ_OLD = '        val mergedDayRequests = ShiftRequestsHelper.mergeRequestsForDate(\n            date = date,\n            displayRequests = dayData?.requests.orEmpty(),\n            cachedRequests = ShiftRequestsHelper.loadDistinctUserRequests(context)\n        )'
DAY_REQ_NEW = '        val mergedDayRequests = (\n            ShiftRequestsHelper.mergeRequestsForDate(\n                date = date,\n                displayRequests = dayData?.requests.orEmpty(),\n                cachedRequests = ShiftRequestsHelper.loadDistinctUserRequests(context)\n            ) + getDemoUserRequestsForDate(date, en)\n        ).distinctBy { it.first.lowercase() }'

WEEK_REQ_OLD = '                val mergedDayRequests = ShiftRequestsHelper.mergeRequestsForDate(\n                    date = entry.date,\n                    displayRequests = dayDisplayRequests,\n                    cachedRequests = cachedUserRequests\n                )'
WEEK_REQ_NEW = '                val mergedDayRequests = (\n                    ShiftRequestsHelper.mergeRequestsForDate(\n                        date = entry.date,\n                        displayRequests = dayDisplayRequests,\n                        cachedRequests = cachedUserRequests\n                    ) + getDemoUserRequestsForDate(entry.date, en)\n                ).distinctBy { it.first.lowercase() }'

LOAD_WEEK_OLD = '            activeJob?.cancel()\n            activeJob = scope.launch {\n                val list = NumeronApiClient.fetchDayListEntries(context, targetAnchor)\n                if (dialog.isShowing && activeAnchor == targetAnchor) {\n                    renderEntries(list, scrollToDate)\n                }\n            }'
LOAD_WEEK_NEW = '            activeJob?.cancel()\n            activeJob = scope.launch {\n                val list = if (DemoModeHelper.isDemoEnabled(context)) {\n                    buildDemoWeekEntries(wkMon)\n                } else {\n                    NumeronApiClient.fetchDayListEntries(context, targetAnchor)\n                }\n                if (dialog.isShowing && activeAnchor == targetAnchor) {\n                    renderEntries(list, scrollToDate)\n                }\n            }'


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

    if "private fun buildDemoWeekEntries(" not in text and HELPER_ANCHOR in text:
        text = text.replace(HELPER_ANCHOR, DEMO_HELPERS_KT + HELPER_ANCHOR, 1)
        print("  [PÄIVITETTY] NativeShiftsView: lisätty buildDemoWeekEntries ja getDemoUserRequestsForDate")

    if GRID_REQ_OLD in text:
        text = text.replace(GRID_REQ_OLD, GRID_REQ_NEW, 1)
        print("  [PÄIVITETTY] NativeShiftsView: liitetty demotoiveet pääkalenterin ruudukkoon")

    if DAY_REQ_OLD in text:
        text = text.replace(DAY_REQ_OLD, DAY_REQ_NEW, 1)
        print("  [PÄIVITETTY] NativeShiftsView: liitetty demotoiveet päivän tietokorttiin")

    if WEEK_REQ_OLD in text:
        text = text.replace(WEEK_REQ_OLD, WEEK_REQ_NEW, 1)
        print("  [PÄIVITETTY] NativeShiftsView: liitetty demotoiveet viikkoluetteloon")

    if LOAD_WEEK_OLD in text:
        text = text.replace(LOAD_WEEK_OLD, LOAD_WEEK_NEW, 1)
        print("  [PÄIVITETTY] NativeShiftsView: yhdistetty demovuorot viikkoluettelon lataukseen")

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
