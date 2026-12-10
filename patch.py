#!/usr/bin/env python3
# Numeron Vuorovahti - Kalenterin ensikäynti-info & alkuperäinen suunniteltu vuoro viikkolistaan (patch.py)
#
# 1. PeriodBalanceManager.kt:
#    - Tallentaa alkamattomien jaksojen alkuperäisen vuorosuunnitelman (recordMonthSnapshot)
#      taustalla aina (pois lukien demotila), vaikka saldoseuranta ei olisi päällä.
#    - Lisää getPlannedDayBaseline(context, periodStart, date) -funktion, jolla viikkolista
#      saa alkuperäisen suunnitellun vuoron myös silloin, kun saldoseuranta on pois päältä.
# 2. NativeShiftsWeekListSheet.kt:
#    - Näyttää jokaisen menneen toteutuneen päivän kohdalla alkuperäisen suunnitellun vuoron,
#      jos toteutunut aika eroaa suunnitelmasta.
#    - Jos saldoseuranta on päällä (tai demotilassa), näyttää lisäksi +/- erotuksen
#      suunnitelmaan. Jos saldoseuranta on pois päältä, näyttää vain alkuperäisen
#      suunnitellun vuoron ilman saldoerotusta.
# 3. NativeShiftsView.kt:
#    - Näyttää kirjautuneelle käyttäjälle ensimmäisellä kalenterikäynnillä kertaluonteisen
#      infokortin siitä, että toteutuneet työvuoroajat näkyvät esihenkilön hyväksymässä
#      muodossa ja mahdollinen alkuperäinen suunnitelma näkyy päivän tiedoissa.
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


def patch_period_balance_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Record planned snapshot even when balance tracking toggle is off (only skip demo)
    old_guard = """    fun recordMonthSnapshot(context: Context, monthData: MonthDisplayData) {
        if (!isEnabled(context) || DemoModeHelper.isDemoEnabled(context)) return"""
    new_guard = """    fun recordMonthSnapshot(context: Context, monthData: MonthDisplayData) {
        if (DemoModeHelper.isDemoEnabled(context)) return"""
    if old_guard in text:
        text = text.replace(old_guard, new_guard, 1)

    # 2. Add getPlannedDayBaseline helper right after getBaseline
    old_get_base = """    fun getBaseline(context: Context, periodStart: LocalDate): PeriodBaseline? {
        synchronized(lock) {
            ensureLoadedLocked(context)
            return baselinesCache[periodStart.toString()]
        }
    }"""
    new_get_base = old_get_base + """

    fun getPlannedDayBaseline(context: Context, periodStart: LocalDate, date: LocalDate): PlannedDayBaseline? {
        return getBaseline(context, periodStart)?.plannedDays?.get(date)
    }"""
    if "fun getPlannedDayBaseline(" not in text and old_get_base in text:
        text = text.replace(old_get_base, new_get_base, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] PeriodBalanceManager.kt")
        return True
    print("  [OK - jo sovellettu] PeriodBalanceManager.kt")
    return False


def patch_week_list_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # Show original planned shift even when balanceEnabled == false, without +/- diff
    old_after_cmp = """                dayCard.addView(
                    cmpBox,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            }"""

    new_after_cmp = """                dayCard.addView(
                    cmpBox,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            } else if (!balanceEnabled && !DemoModeHelper.isDemoEnabled(context) &&
                entry.date.isBefore(LocalDate.now()) && entry.shifts.isNotEmpty()
            ) {
                val plannedOnly = PeriodBalanceManager.getPlannedDayBaseline(context, entryPeriod.start, entry.date)
                if (plannedOnly != null && plannedOnly.minutes > 0 &&
                    plannedOnly.startText.isNotBlank() && plannedOnly.endText.isNotBlank()
                ) {
                    val actualStart = entry.shifts.first().startText
                    val actualEnd = entry.shifts.last().endText
                    val actualMins = entry.shifts.sumOf { sh ->
                        ShiftDomainUtils.computeShiftDurationMinutes(entry.date, sh.startText, sh.endText)
                    }
                    val startDiff = normalizeShiftCompareTime(actualStart) != normalizeShiftCompareTime(plannedOnly.startText)
                    val endDiff = normalizeShiftCompareTime(actualEnd) != normalizeShiftCompareTime(plannedOnly.endText)
                    if (startDiff || endDiff || actualMins != plannedOnly.minutes) {
                        dayHasContent = true
                        val plannedDur = formatShiftDurationExact(context, plannedOnly.minutes)
                        val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)
                        dayCard.addView(
                            TextView(context).apply {
                                text = DemoModeHelper.str(context, R.string.week_planned_line, plannedOnly.startText, plannedOnly.endText, plannedDur)
                                setTextColor(UiStyleHelper.parseColorCached(iFg))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                                setTypeface(typeface, Typeface.BOLD)
                                background = UiStyleHelper.hairlineBg(context, iBg, 8f, iBd)
                                setPadding(dp(10), dp(6), dp(10), dp(6))
                                UiStyleHelper.applyTabularNums(this)
                            },
                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                        )
                    }
                }
            }"""

    if "PeriodBalanceManager.getPlannedDayBaseline(" not in text and old_after_cmp in text:
        text = text.replace(old_after_cmp, new_after_cmp, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsWeekListSheet.kt")
        return True
    print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")
    return False


def patch_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_on_show = """    fun onShow(forceNetwork: Boolean = false) {
        applyThemeColors(reRenderGrid = false)
        loadMonth(forceNetwork = forceNetwork, fromSwipe = false)
    }"""

    new_on_show = """    fun onShow(forceNetwork: Boolean = false) {
        applyThemeColors(reRenderGrid = false)
        loadMonth(forceNetwork = forceNetwork, fromSwipe = false)
        maybeShowFirstCalendarInfoDialog()
    }

    private fun maybeShowFirstCalendarInfoDialog() {
        if (DemoModeHelper.isDemoEnabled(context)) return
        if (UrlNormalizer.getSavedBaseUrl(context).isBlank()) return
        val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
        if (prefs.getBoolean("cal_actual_times_info_shown", false)) return
        prefs.edit().putBoolean("cal_actual_times_info_shown", true).apply()

        val en = DemoModeHelper.isEnglish(context)
        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(6), dp(20), dp(10))
        }
        root.addView(
            TextView(context).apply {
                text = if (en) "SHIFT TIMES IN CALENDAR" else "TYÖVUOROJEN AJAT KALENTERISSA"
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.06f
            }
        )
        root.addView(
            TextView(context).apply {
                text = if (en) {
                    "Completed shifts are shown with the actual times approved by your supervisor in Numeron."
                } else {
                    "Toteutuneiden työvuorojen kellonajat näkyvät kalenterissa siinä muodossa kuin esihenkilö on ne Numeronissa hyväksynyt."
                }
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                setLineSpacing(0f, 1.25f)
                setPadding(0, dp(10), 0, dp(8))
            }
        )
        root.addView(
            TextView(context).apply {
                text = if (en) {
                    "If the actual times differ from the original schedule, the original planned shift is shown in the day's details (and the +/- difference when period balance tracking is enabled)."
                } else {
                    "Jos toteutunut aika eroaa alkuperäisestä listasta, alkuperäinen suunniteltu vuoro näkyy päivän tiedoissa viikkolistassa (ja saldoseurannan ollessa päällä myös +/- erotus)."
                }
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setLineSpacing(0f, 1.25f)
                setPadding(0, 0, 0, dp(16))
            }
        )
        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)
        val btnOk = Button(context).apply {
            text = if (en) "Got it" else "Selvä"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                dialog.dismiss()
            }
        }
        root.addView(btnOk, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)))
        post { dialog.show() }
    }"""

    if "private fun maybeShowFirstCalendarInfoDialog()" not in text and old_on_show in text:
        text = text.replace(old_on_show, new_on_show, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt")
        return True
    print("  [OK - jo sovellettu] NativeShiftsView.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0
    for fname, fn in [
        ("PeriodBalanceManager.kt", patch_period_balance_manager),
        ("NativeShiftsWeekListSheet.kt", patch_week_list_sheet),
        ("NativeShiftsView.kt", patch_shifts_view),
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
