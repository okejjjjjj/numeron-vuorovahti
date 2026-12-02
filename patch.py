#!/usr/bin/env python3
"""
Numeron Vuorovahti – Idempotentti patch.py:
- NativeShiftsView.kt:
  * Käynnistää automaattisen Google-kalenterisynkronoinnin tuoreen kuukausihaun yhteydessä
    (kun synkronointi on käytössä eikä demotila ole päällä), ilman erillistä asetusta
  * Merkitsee ~-merkillä sekä muokatut (MODIFIED) että päivältä toiselle siirtyneet vuorot,
    kunnes muutokset on hyväksytty (CalendarChangeTracker)
  * Näyttää päivänäkymässä mitä on muutettu (kellonaika, sijainti/otsikko tai päivän siirtymä)
    sekä Hallitse muutoksia -painikkeen
- CalendarChangeTracker.kt:
  * Ohittaa alle 2 minuutin pelkät kellonaikavaihtelut diff-riveissä, jos otsikko ja sijainti eivät muuttuneet
- app/build.gradle.kts:
  * Nostaa versionCode +1 ja versionName +1 vain tiedostojen muuttuessa
"""

import re
import sys
from pathlib import Path

CCT_DIFF_TIME_OLD = '            if (!item.prevIsAllDay && !item.isAllDay) {\n                val zone = ZoneId.systemDefault()\n                val oldStartDt = Instant.ofEpochMilli(prevStart).atZone(zone).toLocalDateTime()\n                val oldEndDt = Instant.ofEpochMilli(prevEnd).atZone(zone).toLocalDateTime()\n                val newStartDt = Instant.ofEpochMilli(item.startMs).atZone(zone).toLocalDateTime()\n                val newEndDt = Instant.ofEpochMilli(item.endMs).atZone(zone).toLocalDateTime()\n\n                if (oldStartDt.toLocalDate() == newStartDt.toLocalDate() &&\n                    oldEndDt.toLocalDate() == newEndDt.toLocalDate()\n                ) {'
CCT_DIFF_TIME_NEW = '            if (!item.prevIsAllDay && !item.isAllDay) {\n                val zone = ZoneId.systemDefault()\n                val oldStartDt = Instant.ofEpochMilli(prevStart).atZone(zone).toLocalDateTime()\n                val oldEndDt = Instant.ofEpochMilli(prevEnd).atZone(zone).toLocalDateTime()\n                val newStartDt = Instant.ofEpochMilli(item.startMs).atZone(zone).toLocalDateTime()\n                val newEndDt = Instant.ofEpochMilli(item.endMs).atZone(zone).toLocalDateTime()\n\n                val startDeltaMins = kotlin.math.abs(java.time.Duration.between(oldStartDt, newStartDt).toMinutes())\n                val endDeltaMins = kotlin.math.abs(java.time.Duration.between(oldEndDt, newEndDt).toMinutes())\n                val titleChanged = !oldTitle.isNullOrEmpty() && oldTitle != item.title.trim()\n                val locChanged = item.prevLocation != null && item.prevLocation.trim() != item.location.trim()\n                if (startDeltaMins <= 2L && endDeltaMins <= 2L && !titleChanged && !locChanged) {\n                    return emptyList()\n                }\n\n                if (oldStartDt.toLocalDate() == newStartDt.toLocalDate() &&\n                    oldEndDt.toLocalDate() == newEndDt.toLocalDate()\n                ) {'

NSV_IMPORT_OLD = 'import java.time.temporal.WeekFields'
NSV_IMPORT_NEW = 'import java.time.temporal.WeekFields\nimport java.time.ZoneOffset\nimport java.time.Instant\nimport org.jsoup.Jsoup'

NSV_STATE_OLD = '    private var swipeDownX: Float = 0f\n    private var swipeDownY: Float = 0f\n    private var lastMonthAllowance: ShiftAllowanceSummary? = null'
NSV_STATE_NEW = '    private var swipeDownX: Float = 0f\n    private var swipeDownY: Float = 0f\n    private var lastMonthAllowance: ShiftAllowanceSummary? = null\n    private var isSyncingCalendarFromShifts: Boolean = false\n    private var lastShownChangesFingerprint: String = ""'

NSV_RENDER_KEY_OLD = '        val anchor = prefs.getString("shift_period_anchor_iso", "2026-12-28").orEmpty()\n        return "$displayedMonth|$en|$isDemo|$themeKey|$tinted|$morningRgb|$highlightOther|$homeUnit|$eveningRgb|$nightRgb|$showPeriods|$showHolidays|$showShortRest|$balanceEnabled|$balVer|$currentMonthLoaded|${adjacentLoadedMonths.size}|$anchor|${LocalDate.now()}"'
NSV_RENDER_KEY_NEW = '        val anchor = prefs.getString("shift_period_anchor_iso", "2026-12-28").orEmpty()\n        val openChangesKey = CalendarChangeTracker.getLastChanges(context)\n            .joinToString(";") { "${it.id}:${it.type.name}" }\n        return "$displayedMonth|$en|$isDemo|$themeKey|$tinted|$morningRgb|$highlightOther|$homeUnit|$eveningRgb|$nightRgb|$showPeriods|$showHolidays|$showShortRest|$balanceEnabled|$balVer|$currentMonthLoaded|${adjacentLoadedMonths.size}|$anchor|$openChangesKey|${LocalDate.now()}"'

NSV_FETCH_OLD = '            val html = NumeronApiClient.fetchMonthCalendarHtml(context, ym.year, ym.monthValue)\n            if (ym != displayedMonth) return@launch\n\n            swipeRefresh.isRefreshing = false\n            topLoadingBar.visibility = View.INVISIBLE\n            if (html != null) {\n                val parsed = withContext(Dispatchers.Default) {\n                    NumeronParser.parseMonthForDisplay(html)\n                }\n                if (parsed != null) {\n                    val fetchedAt = System.currentTimeMillis()\n                    withContext(Dispatchers.IO) {\n                        NumeronApiClient.saveMonthDisplayCache(context, parsed)\n                        PeriodBalanceManager.recordMonthSnapshot(context, parsed)\n                    }\n                    storeMemoryMonth(ym, parsed, fetchedAt)\n                    currentData = parsed\n                    currentMonthLoaded = true\n                    txtStatus.text = UiStyleHelper.formatUpdatedLabel(context, fetchedAt, isCache = false)\n                    renderCalendarGridIfChanged()\n                    scheduleNextMonthPrefetch(ym)\n                    return@launch\n                }\n            }'
NSV_FETCH_NEW = '            val html = NumeronApiClient.fetchMonthCalendarHtml(context, ym.year, ym.monthValue)\n            if (ym != displayedMonth) return@launch\n\n            swipeRefresh.isRefreshing = false\n            topLoadingBar.visibility = View.INVISIBLE\n            if (html != null) {\n                val doc = withContext(Dispatchers.Default) { Jsoup.parse(html) }\n                val parsed = withContext(Dispatchers.Default) {\n                    NumeronParser.parseMonthForDisplayDoc(doc)\n                }\n                if (parsed != null) {\n                    val fetchedAt = System.currentTimeMillis()\n                    withContext(Dispatchers.IO) {\n                        NumeronApiClient.saveMonthDisplayCache(context, parsed)\n                        PeriodBalanceManager.recordMonthSnapshot(context, parsed)\n                    }\n                    storeMemoryMonth(ym, parsed, fetchedAt)\n                    currentData = parsed\n                    currentMonthLoaded = true\n                    txtStatus.text = UiStyleHelper.formatUpdatedLabel(context, fetchedAt, isCache = false)\n                    renderCalendarGridIfChanged()\n                    scheduleNextMonthPrefetch(ym)\n\n                    val syncEnabled = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)\n                        .getBoolean("sync_calendar_enabled", true)\n                    val baseUrlForSync = UrlNormalizer.getSavedBaseUrl(context)\n                    if (!DemoModeHelper.isDemoEnabled(context) &&\n                        syncEnabled &&\n                        baseUrlForSync.isNotBlank() &&\n                        !isSyncingCalendarFromShifts\n                    ) {\n                        isSyncingCalendarFromShifts = true\n                        scope.launch(Dispatchers.IO) {\n                            try {\n                                val parsedWorkShifts = NumeronParser.parseCalendarDoc(doc)\n                                if (parsedWorkShifts != null) {\n                                    val cookies = SessionCookieStore.getCookieHeader(context, baseUrlForSync)\n                                    val circleDates = mutableSetOf<LocalDate>().apply {\n                                        parsed.days.values.forEach { day ->\n                                            if (day.hasCommentCircle) add(day.date)\n                                        }\n                                    }\n                                    val enriched = NumeronParser.enrichShiftsWithListCommentsFromCircleDates(\n                                        baseUrl = baseUrlForSync,\n                                        cookieHeader = cookies,\n                                        circleDates = circleDates,\n                                        shifts = parsedWorkShifts\n                                    )\n                                    val allShifts = NumeronParser.mergeConsecutiveLeaves(enriched)\n                                    CalendarSyncHelper.saveCachedShifts(context, allShifts)\n                                    val calId = CalendarSyncHelper.getTargetCalendarId(context)\n                                    val detected = if (calId != null) {\n                                        CalendarSyncHelper.syncShiftsToCalendar(context, calId, allShifts)\n                                    } else {\n                                        emptyList()\n                                    }\n                                    CalendarSyncHelper.scheduleShiftReminders(context, calId)\n                                    if (detected.isNotEmpty()) {\n                                        withContext(Dispatchers.Main) {\n                                            renderCalendarGridIfChanged(forceRender = true)\n                                            val fp = detected.joinToString("|") {\n                                                "${it.type.name}:${it.title}:${it.startMs}:${it.endMs}"\n                                            }\n                                            if (fp != lastShownChangesFingerprint) {\n                                                lastShownChangesFingerprint = fp\n                                                val sum = CalendarChangeTracker.formatSummary(detected, en)\n                                                Toast.makeText(\n                                                    context,\n                                                    if (en) "Calendar updated: $sum" else "Kalenteria päivitetty: $sum",\n                                                    Toast.LENGTH_SHORT\n                                                ).show()\n                                                CalendarChangeTracker.showManageChangesDialog(context) {\n                                                    renderCalendarGridIfChanged(forceRender = true)\n                                                }\n                                            }\n                                        }\n                                    }\n                                }\n                            } catch (_: Exception) {\n                            } finally {\n                                isSyncingCalendarFromShifts = false\n                            }\n                        }\n                    }\n                    return@launch\n                }\n            }'

NSV_GRID_SETUP_OLD = '        val balanceEnabled = PeriodBalanceManager.isEnabled(context) && !DemoModeHelper.isDemoEnabled(context)\n        val periodBalanceCache = HashMap<LocalDate, PeriodBalanceResult?>()'
NSV_GRID_SETUP_NEW = '        val balanceEnabled = PeriodBalanceManager.isEnabled(context) && !DemoModeHelper.isDemoEnabled(context)\n        val periodBalanceCache = HashMap<LocalDate, PeriodBalanceResult?>()\n\n        val systemZone = ZoneId.systemDefault()\n        val openCalendarChanges = if (!DemoModeHelper.isDemoEnabled(context)) {\n            CalendarChangeTracker.getLastChanges(context)\n        } else {\n            emptyList()\n        }\n        val movedOrModifiedDates = HashSet<LocalDate>()\n        for (ch in openCalendarChanges) {\n            val zone = if (ch.isAllDay) ZoneOffset.UTC else systemZone\n            if (ch.type == ChangeType.MODIFIED) {\n                val sDate = Instant.ofEpochMilli(ch.startMs).atZone(zone).toLocalDate()\n                val eDateRaw = Instant.ofEpochMilli(ch.endMs).atZone(zone).toLocalDate()\n                val eDate = if (ch.isAllDay && eDateRaw.isAfter(sDate)) eDateRaw.minusDays(1) else eDateRaw\n                var cur = sDate\n                while (!cur.isAfter(eDate)) {\n                    movedOrModifiedDates.add(cur)\n                    cur = cur.plusDays(1)\n                }\n            } else if (!ch.isAllDay) {\n                val sDate = Instant.ofEpochMilli(ch.startMs).atZone(zone).toLocalDate()\n                movedOrModifiedDates.add(sDate)\n                ch.prevStartMs?.let { pStart ->\n                    movedOrModifiedDates.add(Instant.ofEpochMilli(pStart).atZone(zone).toLocalDate())\n                }\n            }\n        }'

NSV_BADGE_OLD = '                    val isOtherLoc = highlightOther && isOtherLocationShift(shift, homeUnit)\n                    val label = if (isOtherLoc) "↗ ${shift.startText}\\n${shift.endText}" else "${shift.startText}\\n${shift.endText}"\n                    val baseBadgeBg = UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 6f)\n                    val badge = TextView(context).apply {\n                        text = label\n                        setTextColor(fgColor)\n                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)\n                        setTypeface(null, Typeface.BOLD)\n                        gravity = Gravity.CENTER\n                        maxLines = 2\n                        includeFontPadding = false\n                        setLineSpacing(dp(1).toFloat(), 1f)\n                        UiStyleHelper.applyTabularNums(this)\n                        background = if (isOtherLoc) wrapOtherLocationDrawable(context, baseBadgeBg, 6f) else baseBadgeBg\n                        setPadding(dp(2), dp(3), dp(2), dp(3))\n                        alpha = contentAlpha\n                    }'
NSV_BADGE_NEW = '                    val isOtherLoc = highlightOther && isOtherLocationShift(shift, homeUnit)\n                    val isChangedShift = date in movedOrModifiedDates\n                    val timeLines = "${shift.startText}\\n${shift.endText}"\n                    val label = when {\n                        isOtherLoc && isChangedShift -> "↗ ~ $timeLines"\n                        isOtherLoc -> "↗ $timeLines"\n                        isChangedShift -> "~ $timeLines"\n                        else -> timeLines\n                    }\n                    val baseBadgeBg = UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 6f)\n                    val badge = TextView(context).apply {\n                        text = label\n                        setTextColor(fgColor)\n                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)\n                        setTypeface(null, Typeface.BOLD)\n                        gravity = Gravity.CENTER\n                        maxLines = 2\n                        includeFontPadding = false\n                        setLineSpacing(dp(1).toFloat(), 1f)\n                        UiStyleHelper.applyTabularNums(this)\n                        background = if (isOtherLoc) wrapOtherLocationDrawable(context, baseBadgeBg, 6f) else baseBadgeBg\n                        setPadding(dp(2), dp(3), dp(2), dp(3))\n                        alpha = contentAlpha\n                    }'

NSV_DAY_DLG_OLD = '        root.addView(contentBox)\n\n        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)'
NSV_DAY_DLG_NEW = '        val dayChanges = if (!DemoModeHelper.isDemoEnabled(context)) {\n            val sysZone = ZoneId.systemDefault()\n            CalendarChangeTracker.getLastChanges(context).filter { ch ->\n                val zone = if (ch.isAllDay) ZoneOffset.UTC else sysZone\n                val sDate = Instant.ofEpochMilli(ch.startMs).atZone(zone).toLocalDate()\n                val eDateRaw = Instant.ofEpochMilli(ch.endMs).atZone(zone).toLocalDate()\n                val eDate = if (ch.isAllDay && eDateRaw.isAfter(sDate)) eDateRaw.minusDays(1) else eDateRaw\n                val onNewSpan = !date.isBefore(sDate) && !date.isAfter(eDate)\n                val onOldDate = ch.prevStartMs?.let { pStart ->\n                    date == Instant.ofEpochMilli(pStart).atZone(zone).toLocalDate()\n                } == true\n                onNewSpan || onOldDate\n            }\n        } else {\n            emptyList()\n        }\n\n        if (dayChanges.isNotEmpty()) {\n            val (iBg, iBd, iFgHex) = UiStyleHelper.infoColors(context)\n            val chCard = LinearLayout(context).apply {\n                orientation = VERTICAL\n                background = UiStyleHelper.hairlineBg(context, iBg, 12f, iBd)\n                setPadding(dp(12), dp(10), dp(12), dp(10))\n            }\n            chCard.addView(\n                TextView(context).apply {\n                    text = if (en) "CALENDAR SYNC CHANGES" else "KALENTERISYNKRONOINNIN MUUTOKSET"\n                    setTextColor(Color.parseColor(iFgHex))\n                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)\n                    setTypeface(null, Typeface.BOLD)\n                    letterSpacing = 0.05f\n                }\n            )\n            for (ch in dayChanges) {\n                val baseDisplay = CalendarChangeTracker.formatChangeDisplay(ch, en)\n                val extraMoveInfo = if (!ch.isAllDay && ch.prevStartMs != null && ch.prevEndMs != null) {\n                    val zone = ZoneId.systemDefault()\n                    val oldStart = Instant.ofEpochMilli(ch.prevStartMs).atZone(zone).toLocalDateTime()\n                    val oldEnd = Instant.ofEpochMilli(ch.prevEndMs).atZone(zone).toLocalDateTime()\n                    val newStart = Instant.ofEpochMilli(ch.startMs).atZone(zone).toLocalDateTime()\n                    val newEnd = Instant.ofEpochMilli(ch.endMs).atZone(zone).toLocalDateTime()\n                    if (oldStart.toLocalDate() != newStart.toLocalDate() || oldEnd.toLocalDate() != newEnd.toLocalDate()) {\n                        val oldStr = "${oldStart.format(FMT_DATE_PADDED)} ${oldStart.format(FMT_TIME)}–${oldEnd.format(FMT_TIME)}"\n                        val newStr = "${newStart.format(FMT_DATE_PADDED)} ${newStart.format(FMT_TIME)}–${newEnd.format(FMT_TIME)}"\n                        if (en) "Moved: $oldStr → $newStr" else "Siirtynyt: $oldStr → $newStr"\n                    } else {\n                        null\n                    }\n                } else {\n                    null\n                }\n                val fullDisplay = if (extraMoveInfo != null && extraMoveInfo !in baseDisplay) {\n                    "$baseDisplay\n$extraMoveInfo"\n                } else {\n                    baseDisplay\n                }\n                chCard.addView(\n                    TextView(context).apply {\n                        text = fullDisplay\n                        setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))\n                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n                        setPadding(0, dp(4), 0, 0)\n                        UiStyleHelper.applyTabularNums(this)\n                    }\n                )\n            }\n            contentBox.addView(\n                chCard,\n                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {\n                    bottomMargin = dp(8)\n                }\n            )\n        }\n\n        root.addView(contentBox)\n\n        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)\n\n        if (dayChanges.isNotEmpty()) {\n            val btnManageChanges = Button(context).apply {\n                text = if (en) "Manage changes" else "Hallitse muutoksia"\n                isAllCaps = false\n                setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))\n                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)\n                setTypeface(null, Typeface.BOLD)\n                background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)\n                setOnClickListener {\n                    UiStyleHelper.performTickHaptic(it)\n                    dialog.dismiss()\n                    CalendarChangeTracker.showManageChangesDialog(context) {\n                        renderCalendarGridIfChanged(forceRender = true)\n                    }\n                }\n            }\n            root.addView(\n                btnManageChanges,\n                LayoutParams(LayoutParams.MATCH_PARENT, dp(42)).apply {\n                    bottomMargin = dp(6)\n                }\n            )\n        }'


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


def patch_calendar_change_tracker(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    text = replace_once(text, CCT_DIFF_TIME_OLD, CCT_DIFF_TIME_NEW, "CalendarChangeTracker: suodattaa <=2 min kellonaikaerot")
    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = replace_once(text, NSV_IMPORT_OLD, NSV_IMPORT_NEW, "NativeShiftsView: Jsoup ja aikavyöhykeimportit")
    text = replace_once(text, NSV_STATE_OLD, NSV_STATE_NEW, "NativeShiftsView: synkronointilukko ja sormenjälki")
    text = replace_once(text, NSV_RENDER_KEY_OLD, NSV_RENDER_KEY_NEW, "NativeShiftsView: avoimet muutokset renderöintiavaimeen")
    text = replace_once(text, NSV_FETCH_OLD, NSV_FETCH_NEW, "NativeShiftsView: automaattinen kalenterisynkronointi tuoreen haun yhteydessä")
    text = replace_once(text, NSV_GRID_SETUP_OLD, NSV_GRID_SETUP_NEW, "NativeShiftsView: muuttuneiden ja siirtyneiden päivien kartoitus")
    text = replace_once(text, NSV_BADGE_OLD, NSV_BADGE_NEW, "NativeShiftsView: ~-merkki muuttuneelle ja siirtyneelle vuorolle")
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
    missing = 0

    for filename, fn in [
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("CalendarChangeTracker.kt", patch_calendar_change_tracker),
    ]:
        fpath = find_file(filename)
        if fpath is None:
            print(f"[VIRHE] {filename} ei löytynyt")
            missing += 1
            continue
        print(f"Käsitellään: {fpath}")
        if fn(fpath):
            changed += 1

    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=(changed > 0)):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 1 if missing > 0 else 0


if __name__ == "__main__":
    sys.exit(main())
