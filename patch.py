#!/usr/bin/env python3
# Numeron Vuorovahti - Päiväkortin (showDayDetailsDialog) korvaus viikkolistalla & siivous (patch.py)
#
# 1. NativeShiftsGridRenderer.kt: päiväsolun & poissaolopalkin klikkaus -> showSurroundingDaysListSheet(date)
# 2. NativeShiftsSearchSheet.kt: jumpToDate(targetDate) -> showSurroundingDaysListSheet(targetDate)
# 3. NativeShiftsView.kt: openTargetFromRequest() -> aina showSurroundingDaysListSheet(reqStart, onDismissReturn)
# 4. NativeShiftsWeekListSheet.kt:
#    - Lisää lyhyen lepoajan varoituksen & hyvitetyn sairausloman näytön päiväkorttiin
#    - Korjaa returnedToParent = true ennen dialog.dismiss()-kutsua toivenapautuksissa + activeJob?.cancel()
# 5. NativeShiftsDialogs.kt & NumeronParser.kt & strings.xml:
#    - Poistaa kuolleen showDayDetailsDialog()-funktion, DayListDetails/fetchDayDetails()-apufunktiot
#      ja 9 yksinomaan päiväkortin käyttämää strings.xml-avainta
#
# Yhteensopiva leimauslomakkeen nopeutuspatchin kanssa (ei yhteisiä muokattavia tiedostoja).
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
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


def remove_unused_imports(text: str, candidates: list[str]) -> str:
    body = "\n".join(
        l for l in text.splitlines()
        if not l.strip().startswith("import ") and not l.strip().startswith("package ")
    )
    for imp in candidates:
        sym = imp.split(".")[-1].strip()
        if not re.search(r"\b" + re.escape(sym) + r"\b", body):
            text = re.sub(r"^" + re.escape(imp) + r"\s*\n", "", text, flags=re.MULTILINE)
    return text


# 1. NativeShiftsGridRenderer.kt
def patch_grid_renderer(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_click = "val clickAction: () -> Unit = { showDayDetailsDialog(date, dayData, holidayName, shortRestMins, dayBalance) }"
    new_click = "val clickAction: () -> Unit = { showSurroundingDaysListSheet(date) }"
    if old_click in text:
        text = text.replace(old_click, new_click, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsGridRenderer.kt: päiväklikkaus -> showSurroundingDaysListSheet(date)")
        return True
    print("  [OK - jo sovellettu] NativeShiftsGridRenderer.kt")
    return False


# 2. NativeShiftsSearchSheet.kt
def patch_search_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_jump = """    fun jumpToDate(targetDate: LocalDate) {
        dialog.dismiss()
        val targetYm = YearMonth.from(targetDate)
        if (displayedMonth != targetYm) {
            displayedMonth = targetYm
            loadMonth(forceNetwork = false, fromSwipe = false)
        }
        val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
        val dayData = loadedDaysMap[targetDate]
        val holiday = if (prefs.getBoolean("show_finnish_holidays", true)) {
            FinnishHolidays.getHolidayName(targetDate, en)
        } else null
        val shortRestMins = if (prefs.getBoolean("show_short_rest_warning", true)) {
            computeShortRestMinutes(targetDate, loadedDaysMap)
        } else null
        val dayBalance = if (PeriodBalanceManager.isEnabled(context) && !DemoModeHelper.isDemoEnabled(context)) {
            val period = resolvePeriodRange(targetDate, ShiftDomainUtils.resolvePeriodAnchorMonday(context))
            val available = loadedYearMonths.mapTo(LinkedHashSet()) { it.toString() }
            PeriodBalanceManager.computePeriodBalance(
                context = context,
                periodStart = period.start,
                periodEnd = period.end,
                combinedDayMap = loadedDaysMap,
                availableMonths = available
            )?.dayDetails?.get(targetDate)
        } else null
        postDelayed({
            if (isAttachedToWindow) {
                showDayDetailsDialog(targetDate, dayData, holiday, shortRestMins, dayBalance)
            }
        }, 140L)
    }"""

    new_jump = """    fun jumpToDate(targetDate: LocalDate) {
        dialog.dismiss()
        val targetYm = YearMonth.from(targetDate)
        if (displayedMonth != targetYm) {
            displayedMonth = targetYm
            loadMonth(forceNetwork = false, fromSwipe = false)
        }
        postDelayed({
            if (isAttachedToWindow) {
                showSurroundingDaysListSheet(targetDate)
            }
        }, 140L)
    }"""

    if old_jump in text:
        text = text.replace(old_jump, new_jump, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsSearchSheet.kt: jumpToDate() -> showSurroundingDaysListSheet(targetDate)")
        return True
    print("  [OK - jo sovellettu] NativeShiftsSearchSheet.kt")
    return False


# 3. NativeShiftsView.kt
def patch_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_open = """    internal fun openTargetFromRequest(
        reqStart: LocalDate,
        reqEnd: LocalDate?,
        combinedMap: Map<LocalDate, CalendarDisplayDay>,
        onReturnToParent: () -> Unit
    ) {
        val isMultiDay = reqEnd != null && reqEnd.isAfter(reqStart)
        val hasWeekendSpan = if (reqEnd != null) {
            var cursor = reqStart
            var foundWeekend = false
            while (!cursor.isAfter(reqEnd)) {
                if (cursor.dayOfWeek.value >= 6) {
                    foundWeekend = true
                    break
                }
                cursor = cursor.plusDays(1)
            }
            foundWeekend
        } else {
            reqStart.dayOfWeek.value >= 6
        }
        if (isMultiDay || hasWeekendSpan) {
            showSurroundingDaysListSheet(reqStart, onDismissReturn = onReturnToParent)
            return
        }
        val targetYm = YearMonth.from(reqStart)
        if (targetYm != displayedMonth) {
            displayedMonth = targetYm
            loadMonth(forceNetwork = false, fromSwipe = false)
        }
        val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
        val holidayName = if (prefs.getBoolean("show_finnish_holidays", true)) {
            FinnishHolidays.getHolidayName(reqStart, DemoModeHelper.isEnglish(context))
        } else {
            null
        }
        val showShortRest = prefs.getBoolean("show_short_rest_warning", true)
        fun resolveDetailsMeta(dayMap: Map<LocalDate, CalendarDisplayDay>): Pair<Long?, DayBalanceInfo?> {
            val restMins = if (showShortRest) computeShortRestMinutes(reqStart, dayMap) else null
            val balInfo = if (PeriodBalanceManager.isEnabled(context) && !DemoModeHelper.isDemoEnabled(context)) {
                val period = resolvePeriodRange(reqStart, ShiftDomainUtils.resolvePeriodAnchorMonday(context))
                val availMonths = dayMap.keys.mapTo(LinkedHashSet()) { YearMonth.from(it).toString() }
                PeriodBalanceManager.computePeriodBalance(
                    context = context,
                    periodStart = period.start,
                    periodEnd = period.end,
                    combinedDayMap = dayMap,
                    availableMonths = availMonths
                )?.dayDetails?.get(reqStart)
            } else {
                null
            }
            return restMins to balInfo
        }
        val inMemoryDay = combinedMap[reqStart] ?: getMemoryMonth(targetYm)?.first?.days?.get(reqStart)
        if (inMemoryDay != null) {
            val (restMins, balInfo) = resolveDetailsMeta(combinedMap)
            showDayDetailsDialog(
                date = reqStart,
                dayData = inMemoryDay,
                holidayName = holidayName,
                shortRestMins = restMins,
                dayBalance = balInfo,
                onDismissReturn = onReturnToParent
            )
            return
        }
        scope.launch {
            val (loadedDay, restMins, balInfo) = withContext(Dispatchers.IO) {
                val loaded = NumeronCacheStore.loadMonthDisplayCache(context, targetYm.year, targetYm.monthValue)?.also { m ->
                    val savedAt = NumeronCacheStore.getMonthCacheSavedAtMs(context, targetYm.year, targetYm.monthValue)
                    storeMemoryMonth(targetYm, m, savedAt)
                }
                val freshCombined = buildCombinedDayMap()
                val (rMins, bInfo) = resolveDetailsMeta(freshCombined)
                Triple(loaded?.days?.get(reqStart) ?: freshCombined[reqStart], rMins, bInfo)
            }
            val hostAct = context as? Activity
            if (!isAttachedToWindow || (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed))) {
                return@launch
            }
            showDayDetailsDialog(
                date = reqStart,
                dayData = loadedDay,
                holidayName = holidayName,
                shortRestMins = restMins,
                dayBalance = balInfo,
                onDismissReturn = onReturnToParent
            )
        }
    }"""

    new_open = """    internal fun openTargetFromRequest(
        reqStart: LocalDate,
        @Suppress("UNUSED_PARAMETER") reqEnd: LocalDate?,
        @Suppress("UNUSED_PARAMETER") combinedMap: Map<LocalDate, CalendarDisplayDay>,
        onReturnToParent: () -> Unit
    ) {
        val targetYm = YearMonth.from(reqStart)
        if (targetYm != displayedMonth) {
            displayedMonth = targetYm
            loadMonth(forceNetwork = false, fromSwipe = false)
        }
        showSurroundingDaysListSheet(reqStart, onDismissReturn = onReturnToParent)
    }"""

    if old_open in text:
        text = text.replace(old_open, new_open, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt: openTargetFromRequest() -> showSurroundingDaysListSheet()")
        return True
    print("  [OK - jo sovellettu] NativeShiftsView.kt")
    return False


# 4. NativeShiftsWeekListSheet.kt (lyhyt lepoaika, hyvitetty sairausloma, returnedToParent & activeJob cancel)
def patch_week_list_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_prefs = """    val showHolidays = prefs.getBoolean("show_finnish_holidays", true)
    val highlightOther = prefs.getBoolean("highlight_other_location_shifts", true)
    val homeUnit = prefs.getString("home_unit_name", "").orEmpty()"""

    new_prefs = """    val showHolidays = prefs.getBoolean("show_finnish_holidays", true)
    val showShortRest = prefs.getBoolean("show_short_rest_warning", true)
    val highlightOther = prefs.getBoolean("highlight_other_location_shifts", true)
    val homeUnit = prefs.getString("home_unit_name", "").orEmpty()"""

    if "val showShortRest =" not in text and old_prefs in text:
        text = text.replace(old_prefs, new_prefs, 1)

    old_dismiss = """    var returnedToParent = false
    dialog.setOnDismissListener {
        if (!returnedToParent && onDismissReturn != null) {
            returnedToParent = true
            onDismissReturn.invoke()
        }
    }

    root.addView(
        createDialogCloseButton(en) {
            dialog.dismiss()
        },
        LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) }
    )
    dialog.show()

    var activeAnchor = initialDate
    var activeJob: Job? = null"""

    new_dismiss = """    var activeAnchor = initialDate
    var activeJob: Job? = null
    var returnedToParent = false
    dialog.setOnDismissListener {
        activeJob?.cancel()
        activeJob = null
        if (!returnedToParent && onDismissReturn != null) {
            returnedToParent = true
            onDismissReturn.invoke()
        }
    }

    root.addView(
        createDialogCloseButton(en) {
            dialog.dismiss()
        },
        LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) }
    )
    dialog.show()"""

    if "activeJob?.cancel()" not in text and old_dismiss in text:
        text = text.replace(old_dismiss, new_dismiss, 1)

    # Set returnedToParent = true before dismissing to open request form
    old_quick_click = """                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        dialog.dismiss()
                        onOpenRequestSheet("""
    new_quick_click = """                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        returnedToParent = true
                        dialog.dismiss()
                        onOpenRequestSheet("""
    if old_quick_click in text:
        text = text.replace(old_quick_click, new_quick_click, 1)

    old_other_click = """                            UiStyleHelper.performTickHaptic(it)
                            dialog.dismiss()
                            onOpenRequestSheet(entry.date, oReq.requestTypeId, oReq.typeName)"""
    new_other_click = """                            UiStyleHelper.performTickHaptic(it)
                            returnedToParent = true
                            dialog.dismiss()
                            onOpenRequestSheet(entry.date, oReq.requestTypeId, oReq.typeName)"""
    if old_other_click in text:
        text = text.replace(old_other_click, new_other_click, 1)

    # Add short rest warning + credited sick leave banner inside dayCard
    old_after_bal = """            var dayHasContent = false"""
    new_after_bal = """            var dayHasContent = false
            val entryShortRestMins = if (showShortRest) computeShortRestMinutes(entry.date, combinedMap) else null
            if (entryShortRestMins != null) {
                dayHasContent = true
                val rh = entryShortRestMins / 60L
                val rm = entryShortRestMins % 60L
                val durStr = if (en) {
                    if (rm > 0L) "${rh}h ${rm}m" else "${rh}h"
                } else {
                    if (rm > 0L) "$rh h $rm min" else "$rh h"
                }
                val (wBg, wBd, wFg) = UiStyleHelper.warningColors(context)
                dayCard.addView(
                    TextView(context).apply {
                        text = if (en) {
                            "Short rest: $durStr since previous shift"
                        } else {
                            "Lyhyt lepoaika: $durStr edellisestä vuorosta"
                        }
                        setTextColor(UiStyleHelper.parseColorCached(wFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setTypeface(null, Typeface.BOLD)
                        compoundDrawablePadding = dp(6)
                        setCompoundDrawables(
                            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_warning, UiStyleHelper.warningIconHex(context), 14),
                            null,
                            null,
                            null
                        )
                        background = UiStyleHelper.hairlineBg(context, wBg, 8f, wBd)
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            }
            if (entryDayBalance != null && entryDayBalance.isCreditedSick) {
                dayHasContent = true
                val credMin = (entryDayBalance.plannedMinutes - entryDayBalance.actualMinutes).coerceAtLeast(0)
                val credH = PeriodBalanceManager.formatHoursDecimal(credMin, en)
                val timesPart = if (entryDayBalance.plannedStartText.isNotEmpty()) {
                    " ${entryDayBalance.plannedStartText}–${entryDayBalance.plannedEndText}"
                } else {
                    ""
                }
                val (nBg, nBd, nFg) = UiStyleHelper.negativeColors(context)
                dayCard.addView(
                    TextView(context).apply {
                        text = if (en) {
                            "Credited sick leave:$timesPart ($credH h) — no negative balance"
                        } else {
                            "Hyvitetty sairausloma:$timesPart ($credH h) — ei kerrytä miinussaldoa"
                        }
                        setTextColor(UiStyleHelper.parseColorCached(nFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(null, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, nBg, 8f, nBd)
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            }"""

    if "val entryShortRestMins =" not in text and old_after_bal in text:
        text = text.replace(old_after_bal, new_after_bal, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsWeekListSheet.kt: lyhyt lepoaika, sairauslomahyvitys & dismiss-korjaukset")
        return True
    print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")
    return False


# 5. NativeShiftsDialogs.kt (poista kuollut showDayDetailsDialog)
def patch_shifts_dialogs(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    start_m = "internal fun NativeShiftsView.showDayDetailsDialog("
    end_m = "internal fun NativeShiftsView.showMonthJumpDialog() {"
    if start_m in text and end_m in text:
        s_idx = text.index(start_m)
        e_idx = text.index(end_m)
        text = text[:s_idx] + text[e_idx:]

    text = remove_unused_imports(
        text,
        [
            "import android.content.Context",
            "import android.widget.Toast",
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_DATE_PADDED",
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_TIME",
            "import kotlinx.coroutines.Dispatchers",
            "import kotlinx.coroutines.launch",
            "import kotlinx.coroutines.withContext",
            "import java.time.Instant",
            "import java.time.ZoneId",
            "import java.time.ZoneOffset",
            "import java.time.temporal.ChronoUnit",
        ],
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsDialogs.kt: poistettu turha showDayDetailsDialog() & käyttämättömät importit")
        return True
    print("  [OK - jo sovellettu] NativeShiftsDialogs.kt")
    return False


# 6. NumeronParser.kt (poista käyttämättömät DayListDetails, parseDayListDetailsHtml & fetchDayDetails)
def patch_numeron_parser(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_dc = """data class DayListDetails(
    val comments: List<String>,
    val otherDepartmentTitle: String,
    val otherRequests: List<OtherEmployeeRequestCount>
)

"""
    if old_dc in text:
        text = text.replace(old_dc, "", 1)

    start_m = "    fun parseDayListDetailsHtml(listHtml: String, targetDate: LocalDate): DayListDetails {"
    end_m = "    fun parseDayListRangeHtml(listHtml: String): List<DayListEntry> {"
    if start_m in text and end_m in text:
        s_idx = text.index(start_m)
        e_idx = text.index(end_m)
        text = text[:s_idx] + text[e_idx:]

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronParser.kt: poistettu käyttämättömät DayListDetails & fetchDayDetails()")
        return True
    print("  [OK - jo sovellettu] NumeronParser.kt")
    return False


# 7. Siivoa 9 vain showDayDetailsDialogissa käytettyä strings.xml-avainta
def patch_strings_cleanup(root: Path) -> int:
    dead_keys = [
        "ui_4e72f06d",
        "ui_5839f697",
        "ui_6ad37e21",
        "ui_758c8939",
        "ui_7f2f9a62",
        "ui_8dfd2c86",
        "ui_9f482053",
        "ui_cbac4341",
        "ui_f549e162",
    ]
    changed = 0
    for rel in ["app/src/main/res/values/strings.xml", "app/src/main/res/values-fi/strings.xml"]:
        p = root / rel
        if not p.exists():
            continue
        text, nl = read_text_keep_nl(p)
        orig = text
        for k in dead_keys:
            text = re.sub(rf'^\s*<string\s+name="{k}"[^>]*>.*?</string>\s*\n', "", text, flags=re.MULTILINE | re.DOTALL)
        if text != orig:
            write_text_keep_nl(p, text, nl)
            print(f"  [PÄIVITETTY] {rel}: poistettu käyttämättömät päiväkorttiavaimet")
            changed += 1
        else:
            print(f"  [OK - jo sovellettu] {rel}")
    return changed


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, fn in [
        ("NativeShiftsGridRenderer.kt", patch_grid_renderer),
        ("NativeShiftsSearchSheet.kt", patch_search_sheet),
        ("NativeShiftsView.kt", patch_shifts_view),
        ("NativeShiftsWeekListSheet.kt", patch_week_list_sheet),
        ("NativeShiftsDialogs.kt", patch_shifts_dialogs),
        ("NumeronParser.kt", patch_numeron_parser),
    ]:
        p = pkg / fname
        if p.exists():
            print(f"Käsitellään: {p.relative_to(root)}")
            if fn(p):
                changed += 1
        else:
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1

    changed += patch_strings_cleanup(root)

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
