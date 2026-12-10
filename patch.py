#!/usr/bin/env python3
# Numeron Vuorovahti - Demotilan leimausten & kalenterin synkronointi, alkuperäinen suunniteltu vuoro sekä lisätoiveet (patch.py)
#
# 1. DemoModeHelper.kt:
#    - Lisää menneitä työvuoroja (-10 pv, -9 pv) ja rakentaa defaultDemoStampHistory()-listan
#      kaikista menneistä demovuoroista (vähintään 8–10 leimausriviä), jotta kalenteri ja
#      leimaushistoria täsmäävät keskenään.
#    - Erottaa alkuperäisen suunnitelman (generateBaseDemoWorkShifts) ja toteutuneiden
#      leimausten synkronoinnin (applyDemoStampOverridesToShifts): kun demoleimausta
#      muokataan, kyseisen päivän työvuoro päivittyy kalenteriin välittömästi.
#    - Lisää getDemoPlannedDayBalance()-funktion, joka vertaa toteutunutta vuoroa aina
#      muuttumattomaan alkuperäiseen suunniteltuun vuoroon — useampikaan muokkaus ei
#      kadota alkuperäistä vuorotietoa.
#    - Lisää 3 uutta eri tyyppistä mennyttä toivetta (Aamuvuoro hyväksytty, Yövuoro hylätty,
#      Koulutus hyväksytty).
# 2. NativeShiftsWeekListSheet.kt:
#    - Näyttää demotilassa päivän merkinnöissä "Suunniteltu / Toteutunut" -vertailulaatikon,
#      kun vuoron leimauksia on muokattu alkuperäisestä suunnitelmasta.
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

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


def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Split generateDemoWorkShifts into generateBaseDemoWorkShifts + applyDemoStampOverridesToShifts
    old_gen_sig = "    fun generateDemoWorkShifts(context: Context): List<WorkShift> {"
    new_gen_sig = """    fun generateDemoWorkShifts(context: Context): List<WorkShift> {
        val base = generateBaseDemoWorkShifts(context)
        return applyDemoStampOverridesToShifts(context, base)
    }

    private fun generateBaseDemoWorkShifts(context: Context): List<WorkShift> {"""
    if "private fun generateBaseDemoWorkShifts(" not in text and old_gen_sig in text:
        text = text.replace(old_gen_sig, new_gen_sig, 1)

    # 2. Add a couple more past shifts so stamp history has more entries
    old_v0_past = """            listOf(
                demoShift(-7, 7, -7, 15, morningDesc),"""
    new_v0_past = """            listOf(
                demoShift(-10, 13, -10, 21, eveningDesc),
                demoShift(-9, 7, -9, 15, morningDesc),
                demoShift(-7, 7, -7, 15, morningDesc),"""
    if "demoShift(-10, 13, -10, 21, eveningDesc)" not in text and old_v0_past in text:
        text = text.replace(old_v0_past, new_v0_past, 1)

    old_v1_past = """            listOf(
                demoShift(-7, 13, -7, 21, eveningDesc),"""
    new_v1_past = """            listOf(
                demoShift(-10, 7, -10, 15, morningDesc),
                demoShift(-9, 13, -9, 21, eveningDesc),
                demoShift(-7, 13, -7, 21, eveningDesc),"""
    if "demoShift(-10, 7, -10, 15, morningDesc)" not in text and old_v1_past in text:
        text = text.replace(old_v1_past, new_v1_past, 1)

    # 3. Build defaultDemoStampHistory from ALL past base work shifts + add stamp sync & planned balance helpers
    old_default_hist = """    fun defaultDemoStampHistory(context: Context): String {
        val today = LocalDate.now()
        val pastWork = generateDemoWorkShifts(context)
            .filter { !it.isAllDayLeave && it.start.toLocalDate().isBefore(today) }
            .maxByOrNull { it.start }
        return if (pastWork != null) {
            val dStr = pastWork.start.toLocalDate().format(FMT_FULL_DATE)
            val sStr = pastWork.start.toLocalTime().format(FMT_TIME)
            val eStr = pastWork.end.toLocalTime().format(FMT_TIME)
            "$dStr | $eStr | OUT\\n$dStr | $sStr | IN"
        } else {
            val prev = today.minusDays(2).format(FMT_FULL_DATE)
            "$prev | 15:00 | OUT\\n$prev | 07:00 | IN"
        }
    }"""

    new_default_hist = """    fun defaultDemoStampHistory(context: Context): String {
        val today = LocalDate.now()
        val pastWorks = generateBaseDemoWorkShifts(context)
            .filter { !it.isAllDayLeave && it.start.toLocalDate().isBefore(today) }
            .sortedByDescending { it.start }
        if (pastWorks.isEmpty()) {
            val prev = today.minusDays(2).format(FMT_FULL_DATE)
            return "$prev | 15:00 | OUT\\n$prev | 07:00 | IN"
        }
        val rows = ArrayList<String>(pastWorks.size * 2)
        for (ws in pastWorks) {
            val dStr = ws.start.toLocalDate().format(FMT_FULL_DATE)
            val sStr = ws.start.toLocalTime().format(FMT_TIME)
            val eStr = ws.end.toLocalTime().format(FMT_TIME)
            rows.add("$dStr | $eStr | OUT")
            rows.add("$dStr | $sStr | IN")
        }
        return rows.take(MAX_DEMO_HISTORY_ROWS).joinToString("\\n")
    }

    private fun applyDemoStampOverridesToShifts(
        context: Context,
        baseShifts: List<WorkShift>
    ): List<WorkShift> {
        val entries = readDemoStampEntries(context)
        if (entries.isEmpty()) return baseShifts

        val stampsByDate = entries.groupBy { it.first }
        return baseShifts.map { ws ->
            if (ws.isAllDayLeave) return@map ws
            val d = ws.start.toLocalDate()
            val dayStamps = stampsByDate[d] ?: return@map ws
            val inTime = dayStamps.filter { it.third }.minOfOrNull { it.second } ?: return@map ws
            val outTime = dayStamps.filter { !it.third }.maxOfOrNull { it.second } ?: return@map ws
            val newStart = LocalDateTime.of(d, inTime)
            val endDate = if (!outTime.isAfter(inTime)) d.plusDays(1) else d
            val newEnd = LocalDateTime.of(endDate, outTime)
            ws.copy(start = newStart, end = newEnd)
        }
    }

    fun getDemoPlannedDayBalance(
        context: Context,
        date: LocalDate,
        actualShifts: List<CalendarDisplayShift>
    ): DayBalanceInfo? {
        if (!isDemoEnabled(context) || actualShifts.isEmpty() || date.isAfter(LocalDate.now())) return null
        val planned = generateBaseDemoWorkShifts(context)
            .firstOrNull { !it.isAllDayLeave && it.start.toLocalDate() == date }
            ?: return null

        val plannedStartText = planned.start.toLocalTime().format(FMT_TIME)
        val plannedEndText = planned.end.toLocalTime().format(FMT_TIME)
        val plannedMinutes = java.time.temporal.ChronoUnit.MINUTES
            .between(planned.start, planned.end)
            .toInt()
            .coerceAtLeast(0)

        val actualStartText = actualShifts.first().startText
        val actualEndText = actualShifts.last().endText
        val actualMinutes = actualShifts.sumOf { sh ->
            ShiftDomainUtils.computeShiftDurationMinutes(date, sh.startText, sh.endText)
        }

        val startChanged = normalizeShiftCompareTime(actualStartText) != normalizeShiftCompareTime(plannedStartText)
        val endChanged = normalizeShiftCompareTime(actualEndText) != normalizeShiftCompareTime(plannedEndText)
        if (!startChanged && !endChanged && actualMinutes == plannedMinutes) return null

        return DayBalanceInfo(
            date = date,
            plannedMinutes = plannedMinutes,
            plannedStartText = plannedStartText,
            plannedEndText = plannedEndText,
            actualMinutes = actualMinutes,
            effectiveMinutes = actualMinutes,
            diffMinutes = actualMinutes - plannedMinutes,
            isCreditedSick = false,
            isCreditedOtherAbsence = false,
            changeKind = DayShiftChangeKind.CHANGED,
            actualStartText = actualStartText,
            actualEndText = actualEndText
        )
    }"""

    if "private fun applyDemoStampOverridesToShifts(" not in text and old_default_hist in text:
        text = text.replace(old_default_hist, new_default_hist, 1)

    # 4. Add more varied past requests in generateDemoRequests
    old_req_end = """                approvedBy = "esimies@organisaatio.fi",
                approvedDateMs = nowMs - 86_400_000L * 21
            )
        ).filter { it.id !in deletedIds && it.id !in customIds }"""

    new_req_end = """                approvedBy = "esimies@organisaatio.fi",
                approvedDateMs = nowMs - 86_400_000L * 21
            ),
            PersonRequestItem(
                id = 5,
                type = str(context, R.string.notif_default_subtitle),
                dateFrom = today.minusDays(22),
                dateTo = today.minusDays(22),
                timeFromText = "",
                timeToText = "",
                info = "",
                statusCode = 50,
                statusDescription = str(context, R.string.req_status_approved),
                belongsToSeries = false,
                approvedBy = "esimies@organisaatio.fi",
                approvedDateMs = nowMs - 86_400_000L * 28
            ),
            PersonRequestItem(
                id = 6,
                type = str(context, R.string.demo_req_type_night),
                dateFrom = today.minusDays(29),
                dateTo = today.minusDays(29),
                timeFromText = "",
                timeToText = "",
                info = "",
                statusCode = 80,
                statusDescription = str(context, R.string.req_status_rejected),
                belongsToSeries = false,
                approvedBy = "esimies@organisaatio.fi",
                approvedDateMs = nowMs - 86_400_000L * 35
            ),
            PersonRequestItem(
                id = 7,
                type = ShiftRequestsHelper.translateRequestTypeLabel(context, "Koulutus"),
                dateFrom = today.minusDays(36),
                dateTo = today.minusDays(36),
                timeFromText = "08:00",
                timeToText = "16:00",
                info = "",
                statusCode = 50,
                statusDescription = str(context, R.string.req_status_approved),
                belongsToSeries = false,
                approvedBy = "esimies@organisaatio.fi",
                approvedDateMs = nowMs - 86_400_000L * 42
            )
        ).filter { it.id !in deletedIds && it.id !in customIds }"""

    if "dateFrom = today.minusDays(22)" not in text and old_req_end in text:
        text = text.replace(old_req_end, new_req_end, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt")
        return True
    print("  [OK - jo sovellettu] DemoModeHelper.kt")
    return False


def patch_week_list_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_bal = """            val entryDayBalance = if (balanceEnabled) {
                periodBalanceCache.getOrPut(entryPeriod.start) {
                    PeriodBalanceManager.computePeriodBalance(
                        context = context,
                        periodStart = entryPeriod.start,
                        periodEnd = entryPeriod.end,
                        combinedDayMap = combinedMap,
                        availableMonths = availableMonths
                    )
                }?.dayDetails?.get(entry.date)
            } else {
                null
            }"""

    new_bal = """            val isDemoMode = DemoModeHelper.isDemoEnabled(context)
            val entryDayBalance = if (balanceEnabled) {
                periodBalanceCache.getOrPut(entryPeriod.start) {
                    PeriodBalanceManager.computePeriodBalance(
                        context = context,
                        periodStart = entryPeriod.start,
                        periodEnd = entryPeriod.end,
                        combinedDayMap = combinedMap,
                        availableMonths = availableMonths
                    )
                }?.dayDetails?.get(entry.date)
            } else if (isDemoMode) {
                DemoModeHelper.getDemoPlannedDayBalance(context, entry.date, entry.shifts)
            } else {
                null
            }"""

    if "DemoModeHelper.getDemoPlannedDayBalance(" not in text and old_bal in text:
        text = text.replace(old_bal, new_bal, 1)

    old_show_cmp = """            val showPastWeekComparison = balanceEnabled &&
                hasPastPlannedVsActualDiff(entry.date, entry.shifts, entryDayBalance)"""

    new_show_cmp = """            val showPastWeekComparison = (balanceEnabled &&
                hasPastPlannedVsActualDiff(entry.date, entry.shifts, entryDayBalance)) ||
                (isDemoMode && entryDayBalance != null && entry.shifts.isNotEmpty() && !entry.date.isAfter(LocalDate.now()))"""

    if "(isDemoMode && entryDayBalance != null" not in text and old_show_cmp in text:
        text = text.replace(old_show_cmp, new_show_cmp, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsWeekListSheet.kt")
        return True
    print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0
    for fname, fn in [
        ("DemoModeHelper.kt", patch_demo_mode_helper),
        ("NativeShiftsWeekListSheet.kt", patch_week_list_sheet),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
