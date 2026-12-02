#!/usr/bin/env python3
"""
Numeron Vuorovahti – Idempotentti patch.py:
- NativeShiftsView.kt:
  * Käynnistää automaattisen Google-kalenterisynkronoinnin tuoreen kuukausihaun yhteydessä
    (kun synkronointi on käytössä eikä demotila ole päällä), ilman erillistä asetusta
  * Käyttää samaa parsittua Document-oliota sekä näyttödatalle että WorkShift-synkronoinnille
  * Merkitsee muuttuneet työvuorot (~) kalenterissa ja näyttää muutosten tiedot päivänäkymässä,
    kunnes muutokset on hyväksytty (CalendarChangeTracker)
  * Avaa sovelluksen sisäisen muutosten hallintadialogin ja Toast-ilmoituksen muutoksista
- app/build.gradle.kts:
  * Nostaa versionCode +1 ja versionName +1 vain tiedostojen muuttuessa
"""

import re
import sys
from pathlib import Path

NSV_IMPORT_OLD = 'import java.time.temporal.WeekFields'
NSV_IMPORT_NEW = 'import java.time.temporal.WeekFields\nimport java.time.ZoneOffset\nimport java.time.Instant\nimport org.jsoup.Jsoup'

NSV_STATE_OLD = '    private var swipeDownX: Float = 0f\n    private var swipeDownY: Float = 0f\n    private var lastMonthAllowance: ShiftAllowanceSummary? = null'
NSV_STATE_NEW = '    private var swipeDownX: Float = 0f\n    private var swipeDownY: Float = 0f\n    private var lastMonthAllowance: ShiftAllowanceSummary? = null\n    private var isSyncingCalendarFromShifts: Boolean = false\n    private var lastShownChangesFingerprint: String = ""'

NSV_RENDER_KEY_OLD = '        val anchor = prefs.getString("shift_period_anchor_iso", "2026-12-28").orEmpty()\n        return "$displayedMonth|$en|$isDemo|$themeKey|$tinted|$morningRgb|$highlightOther|$homeUnit|$eveningRgb|$nightRgb|$showPeriods|$showHolidays|$showShortRest|$balanceEnabled|$balVer|$currentMonthLoaded|${adjacentLoadedMonths.size}|$anchor|${LocalDate.now()}"'
NSV_RENDER_KEY_NEW = '        val anchor = prefs.getString("shift_period_anchor_iso", "2026-12-28").orEmpty()\n        val openChangesKey = CalendarChangeTracker.getLastChanges(context)\n            .joinToString(";") { "${it.id}:${it.type.name}" }\n        return "$displayedMonth|$en|$isDemo|$themeKey|$tinted|$morningRgb|$highlightOther|$homeUnit|$eveningRgb|$nightRgb|$showPeriods|$showHolidays|$showShortRest|$balanceEnabled|$balVer|$currentMonthLoaded|${adjacentLoadedMonths.size}|$anchor|$openChangesKey|${LocalDate.now()}"'

NSV_FETCH_OLD = '            val html = NumeronApiClient.fetchMonthCalendarHtml(context, ym.year, ym.monthValue)\n            if (ym != displayedMonth) return@launch\n\n            swipeRefresh.isRefreshing = false\n            topLoadingBar.visibility = View.INVISIBLE\n            if (html != null) {\n                val parsed = withContext(Dispatchers.Default) {\n                    NumeronParser.parseMonthForDisplay(html)\n                }\n                if (parsed != null) {\n                    val fetchedAt = System.currentTimeMillis()\n                    withContext(Dispatchers.IO) {\n                        NumeronApiClient.saveMonthDisplayCache(context, parsed)\n                        PeriodBalanceManager.recordMonthSnapshot(context, parsed)\n                    }\n                    storeMemoryMonth(ym, parsed, fetchedAt)\n                    currentData = parsed\n                    currentMonthLoaded = true\n                    txtStatus.text = UiStyleHelper.formatUpdatedLabel(context, fetchedAt, isCache = false)\n                    renderCalendarGridIfChanged()\n                    scheduleNextMonthPrefetch(ym)\n                    return@launch\n                }\n            }'
NSV_FETCH_NEW = '            val html = NumeronApiClient.fetchMonthCalendarHtml(context, ym.year, ym.monthValue)\n            if (ym != displayedMonth) return@launch\n\n            swipeRefresh.isRefreshing = false\n            topLoadingBar.visibility = View.INVISIBLE\n            if (html != null) {\n                val doc = withContext(Dispatchers.Default) { Jsoup.parse(html) }\n                val parsed = withContext(Dispatchers.Default) {\n                    NumeronParser.parseMonthForDisplayDoc(doc)\n                }\n                if (parsed != null) {\n                    val fetchedAt = System.currentTimeMillis()\n                    withContext(Dispatchers.IO) {\n                        NumeronApiClient.saveMonthDisplayCache(context, parsed)\n                        PeriodBalanceManager.recordMonthSnapshot(context, parsed)\n                    }\n                    storeMemoryMonth(ym, parsed, fetchedAt)\n                    currentData = parsed\n                    currentMonthLoaded = true\n                    txtStatus.text = UiStyleHelper.formatUpdatedLabel(context, fetchedAt, isCache = false)\n                    renderCalendarGridIfChanged()\n                    scheduleNextMonthPrefetch(ym)\n\n                    val syncEnabled = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)\n                        .getBoolean("sync_calendar_enabled", true)\n                    val baseUrlForSync = UrlNormalizer.getSavedBaseUrl(context)\n                    if (!DemoModeHelper.isDemoEnabled(context) &&\n                        syncEnabled &&\n                        baseUrlForSync.isNotBlank() &&\n                        !isSyncingCalendarFromShifts\n                    ) {\n                        isSyncingCalendarFromShifts = true\n                        scope.launch(Dispatchers.IO) {\n                            try {\n                                val parsedWorkShifts = NumeronParser.parseCalendarDoc(doc)\n                                if (parsedWorkShifts != null) {\n                                    val cookies = SessionCookieStore.getCookieHeader(context, baseUrlForSync)\n                                    val circleDates = mutableSetOf<LocalDate>().apply {\n                                        parsed.days.values.forEach { day ->\n                                            if (day.hasCommentCircle) add(day.date)\n                                        }\n                                    }\n                                    val enriched = NumeronParser.enrichShiftsWithListCommentsFromCircleDates(\n                                        baseUrl = baseUrlForSync,\n                                        cookieHeader = cookies,\n                                        circleDates = circleDates,\n                                        shifts = parsedWorkShifts\n                                    )\n                                    val allShifts = NumeronParser.mergeConsecutiveLeaves(enriched)\n                                    CalendarSyncHelper.saveCachedShifts(context, allShifts)\n                                    val calId = CalendarSyncHelper.getTargetCalendarId(context)\n                                    val detected = if (calId != null) {\n                                        CalendarSyncHelper.syncShiftsToCalendar(context, calId, allShifts)\n                                    } else {\n                                        emptyList()\n                                    }\n                                    CalendarSyncHelper.scheduleShiftReminders(context, calId)\n                                    if (detected.isNotEmpty()) {\n                                        withContext(Dispatchers.Main) {\n                                            renderCalendarGridIfChanged(forceRender = true)\n                                            val fp = detected.joinToString("|") {\n                                                "${it.type.name}:${it.title}:${it.startMs}:${it.endMs}"\n                                            }\n                                            if (fp != lastShownChangesFingerprint) {\n                                                lastShownChangesFingerprint = fp\n                                                val sum = CalendarChangeTracker.formatSummary(detected, en)\n                                                Toast.makeText(\n                                                    context,\n                                                    if (en) "Calendar updated: $sum" else "Kalenteria päivitetty: $sum",\n                                                    Toast.LENGTH_SHORT\n                                                ).show()\n                                                CalendarChangeTracker.showManageChangesDialog(context) {\n                                                    renderCalendarGridIfChanged(forceRender = true)\n                                                }\n                                            }\n                                        }\n                                    }\n                                }\n                            } catch (_: Exception) {\n                            } finally {\n                                isSyncingCalendarFromShifts = false\n                            }\n                        }\n                    }\n                    return@launch\n                }\n            }'

NSV_GRID_SETUP_OLD = '        val balanceEnabled = PeriodBalanceManager.isEnabled(context) && !DemoModeHelper.isDemoEnabled(context)\n        val periodBalanceCache = HashMap<LocalDate, PeriodBalanceResult?>()'
NSV_GRID_SETUP_NEW = '        val balanceEnabled = PeriodBalanceManager.isEnabled(context) && !DemoModeHelper.isDemoEnabled(context)\n        val periodBalanceCache = HashMap<LocalDate, PeriodBalanceResult?>()\n\n        val systemZone = ZoneId.systemDefault()\n        val openCalendarChanges = if (!DemoModeHelper.isDemoEnabled(context)) {\n            CalendarChangeTracker.getLastChanges(context)\n        } else {\n            emptyList()\n        }\n        val modifiedDates = HashSet<LocalDate>()\n        for (ch in openCalendarChanges) {\n            if (ch.type == ChangeType.MODIFIED) {\n                val zone = if (ch.isAllDay) ZoneOffset.UTC else systemZone\n                val sDate = Instant.ofEpochMilli(ch.startMs).atZone(zone).toLocalDate()\n                val eDateRaw = Instant.ofEpochMilli(ch.endMs).atZone(zone).toLocalDate()\n                val eDate = if (ch.isAllDay && eDateRaw.isAfter(sDate)) eDateRaw.minusDays(1) else eDateRaw\n                var cur = sDate\n                while (!cur.isAfter(eDate)) {\n                    modifiedDates.add(cur)\n                    cur = cur.plusDays(1)\n                }\n            }\n        }'

NSV_BADGE_OLD = '                    val isOtherLoc = highlightOther && isOtherLocationShift(shift, homeUnit)\n                    val label = if (isOtherLoc) "↗ ${shift.startText}\\n${shift.endText}" else "${shift.startText}\\n${shift.endText}"\n                    val baseBadgeBg = UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 6f)\n                    val badge = TextView(context).apply {\n                        text = label\n                        setTextColor(fgColor)\n                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)\n                        setTypeface(null, Typeface.BOLD)\n                        gravity = Gravity.CENTER\n                        maxLines = 2\n                        includeFontPadding = false\n                        setLineSpacing(dp(1).toFloat(), 1f)\n                        UiStyleHelper.applyTabularNums(this)\n                        background = if (isOtherLoc) wrapOtherLocationDrawable(context, baseBadgeBg, 6f) else baseBadgeBg\n                        setPadding(dp(2), dp(3), dp(2), dp(3))\n                        alpha = contentAlpha\n                    }'
NSV_BADGE_NEW = '                    val isOtherLoc = highlightOther && isOtherLocationShift(shift, homeUnit)\n                    val isModifiedShift = date in modifiedDates\n                    val timeLines = "${shift.startText}\\n${shift.endText}"\n                    val label = when {\n                        isOtherLoc && isModifiedShift -> "↗ ~ $timeLines"\n                        isOtherLoc -> "↗ $timeLines"\n                        isModifiedShift -> "~ $timeLines"\n                        else -> timeLines\n                    }\n                    val baseBadgeBg = UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 6f)\n                    val badge = TextView(context).apply {\n                        text = label\n                        setTextColor(fgColor)\n                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)\n                        setTypeface(null, Typeface.BOLD)\n                        gravity = Gravity.CENTER\n                        maxLines = 2\n                        includeFontPadding = false\n                        setLineSpacing(dp(1).toFloat(), 1f)\n                        UiStyleHelper.applyTabularNums(this)\n                        background = if (isOtherLoc) wrapOtherLocationDrawable(context, baseBadgeBg, 6f) else baseBadgeBg\n                        setPadding(dp(2), dp(3), dp(2), dp(3))\n                        alpha = contentAlpha\n                    }'

NSV_DAY_DLG_OLD = '        root.addView(contentBox)\n\n        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)'
NSV_DAY_DLG_NEW = '        val dayChanges = if (!DemoModeHelper.isDemoEnabled(context)) {\n            val sysZone = ZoneId.systemDefault()\n            CalendarChangeTracker.getLastChanges(context).filter { ch ->\n                val zone = if (ch.isAllDay) ZoneOffset.UTC else sysZone\n                val sDate = Instant.ofEpochMilli(ch.startMs).atZone(zone).toLocalDate()\n                val eDateRaw = Instant.ofEpochMilli(ch.endMs).atZone(zone).toLocalDate()\n                val eDate = if (ch.isAllDay && eDateRaw.isAfter(sDate)) eDateRaw.minusDays(1) else eDateRaw\n                !date.isBefore(sDate) && !date.isAfter(eDate)\n            }\n        } else {\n            emptyList()\n        }\n\n        if (dayChanges.isNotEmpty()) {\n            val (iBg, iBd, iFgHex) = UiStyleHelper.infoColors(context)\n            val chCard = LinearLayout(context).apply {\n                orientation = VERTICAL\n                background = UiStyleHelper.hairlineBg(context, iBg, 12f, iBd)\n                setPadding(dp(12), dp(10), dp(12), dp(10))\n            }\n            chCard.addView(\n                TextView(context).apply {\n                    text = if (en) "CALENDAR SYNC CHANGES" else "KALENTERISYNKRONOINNIN MUUTOKSET"\n                    setTextColor(Color.parseColor(iFgHex))\n                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)\n                    setTypeface(null, Typeface.BOLD)\n                    letterSpacing = 0.05f\n                }\n            )\n            for (ch in dayChanges) {\n                val line = CalendarChangeTracker.formatChangeDisplay(ch, en)\n                chCard.addView(\n                    TextView(context).apply {\n                        text = line\n                        setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))\n                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n                        setPadding(0, dp(4), 0, 0)\n                        UiStyleHelper.applyTabularNums(this)\n                    }\n                )\n            }\n            contentBox.addView(\n                chCard,\n                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                    bottomMargin = dp(8)\n                }\n            )\n        }\n\n        root.addView(contentBox)\n\n        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)\n\n        if (dayChanges.isNotEmpty()) {\n            val btnManageChanges = Button(context).apply {\n                text = if (en) "Manage changes" else "Hallitse muutoksia"\n                isAllCaps = false\n                setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))\n                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)\n                setTypeface(null, Typeface.BOLD)\n                background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)\n                setOnClickListener {\n                    UiStyleHelper.performTickHaptic(it)\n                    dialog.dismiss()\n                    CalendarChangeTracker.showManageChangesDialog(context) {\n                        renderCalendarGridIfChanged(forceRender = true)\n                    }\n                }\n            }\n            root.addView(\n                btnManageChanges,\n                LayoutParams(LayoutParams.MATCH_PARENT, dp(42)).apply {\n                    bottomMargin = dp(6)\n                }\n            )\n        }'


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

    text = replace_once(text, NSV_IMPORT_OLD, NSV_IMPORT_NEW, "NativeShiftsView: Jsoup ja aikavyöhykeimportit")
    text = replace_once(text, NSV_STATE_OLD, NSV_STATE_NEW, "NativeShiftsView: synkronointilukko ja sormenjälki")
    text = replace_once(text, NSV_RENDER_KEY_OLD, NSV_RENDER_KEY_NEW, "NativeShiftsView: avoimet muutokset renderöintiavaimeen")
    text = replace_once(text, NSV_FETCH_OLD, NSV_FETCH_NEW, "NativeShiftsView: automaattinen kalenterisynkronointi tuoreen haun yhteydessä")
    text = replace_once(text, NSV_GRID_SETUP_OLD, NSV_GRID_SETUP_NEW, "NativeShiftsView: muuttuneiden päivien kartoitus ruudukolle")
    text = replace_once(text, NSV_BADGE_OLD, NSV_BADGE_NEW, "NativeShiftsView: ~-merkki muuttuneelle työvuorolle")
    text = replace_once(text, NSV_DAY_DLG_OLD, NSV_DAY_DLG_NEW, "NativeShiftsView: muutosten tiedot ja hallintapainike päivänäkymässä")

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
