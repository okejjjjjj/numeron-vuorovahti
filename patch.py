#!/usr/bin/env python3
# Numeron Vuorovahti - Asetusten yhtenäinen käyttö kaikkialla sovelluksessa (patch.py)
#
# 1. SettingsDialogHelper.kt:
#    - Tyhjä muistutus- tai vahtiajan kenttä putoaa tallennettaessa aiemmin tallennettuun arvoon
#      (initialReminderMins / initialGuardMinutes) kovan oletuksen (30 / 15) sijaan
#    - Poistaa tyhjän periodDetailsContainer-säiliön ja sen turhan animaation switchShowShiftPeriods-kytkimestä
# 2. ShiftReminderScheduler.kt & ShiftReminderReceiver.kt:
#    - Välitetään SHIFT_START_MS & SHIFT_END_MS unohtuneen leimauksen vahtihälytykseen (ACTION_FORGOTTEN_STAMP_CHECK)
#    - Vastaanotin tarkistaa forgotten_stamp_guard_minutes-asetuksen ennen ilmoituksen näyttämistä
#      (hylkää ennenaikaiset vanhat hälytykset ja ajastaa uudelleen)
#    - Live Update -pillerin aikakatkaisu tukee koko reminder_minutes-aluetta (enintään 270 min aiemman 90 min sijaan)
# 3. NativeShiftsSearchSheet.kt:
#    - Hakutulosten väripallot käyttävät käyttäjän valitsemia vuorovärejä (color_morning/evening/night_rgb)
#    - Huomioi highlight_other_location_shifts & home_unit_name -asetukset (↗-etuliite)
# 4. ScheduleShareHelper.kt:
#    - Huomioi show_shift_periods-asetuksen jakovalikossa (3 vko jakson jakopainikkeet vain kun jaksot päällä)
#    - Huomioi highlight_other_location_shifts & home_unit_name teksti- ja PNG-jaossa (↗ + meripihkareunus)
# 5. NativeShiftsDialogs.kt:
#    - Päiväkortin vuorokortit korostavat muun toimipisteen vuoron (highlight_other_location_shifts / home_unit_name)
# 6. QuickStampGreetingHelper.kt:
#    - Tarkistaa show_finnish_holidays-asetuksen ennen arkipyhätervehdyksen muodostamista
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path


def find_pkg_dir() -> Path | None:
    for c in [
        Path("app/src/main/java/fi/numeron/vuorovahti"),
        Path("src/main/java/fi/numeron/vuorovahti"),
    ]:
        if c.exists() and c.is_dir():
            return c
    for p in Path(".").rglob("MainActivity.kt"):
        if ".git" not in p.parts and "build" not in p.parts:
            return p.parent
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


# 1. SettingsDialogHelper.kt
def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_period_block = """        val initialShowShiftPeriods = prefs.getBoolean("show_shift_periods", true)
        val periodDetailsContainer = ui.createCollapsibleContainer(initialShowShiftPeriods)

        val switchShowShiftPeriods = ui.createToggleRow(
            parent = displayCard,
            title = DemoModeHelper.str(context, R.string.ui_e0b683d4),
            subtitle = DemoModeHelper.str(context, R.string.ui_cdaa07cb),
            initialChecked = initialShowShiftPeriods
        ) { enabled ->
            ui.animateCollapsibleSection(periodDetailsContainer, enabled)
        }

        displayCard.addView(periodDetailsContainer)"""

    new_period_block = """        val initialShowShiftPeriods = prefs.getBoolean("show_shift_periods", true)
        val switchShowShiftPeriods = ui.createToggleRow(
            parent = displayCard,
            title = DemoModeHelper.str(context, R.string.ui_e0b683d4),
            subtitle = DemoModeHelper.str(context, R.string.ui_cdaa07cb),
            initialChecked = initialShowShiftPeriods
        )"""

    if "periodDetailsContainer" in text and old_period_block in text:
        text = text.replace(old_period_block, new_period_block, 1)

    old_rem = "val reminderMins = (editReminder.text.toString().toIntOrNull() ?: 30).coerceIn(1, 240)"
    new_rem = "val reminderMins = (editReminder.text.toString().toIntOrNull() ?: initialReminderMins).coerceIn(1, 240)"
    if old_rem in text:
        text = text.replace(old_rem, new_rem, 1)

    old_guard = "val guardMins = (editGuardMinutes.text.toString().toIntOrNull() ?: 15).coerceIn(5, 60)"
    new_guard = "val guardMins = (editGuardMinutes.text.toString().toIntOrNull() ?: initialGuardMinutes).coerceIn(5, 60)"
    if old_guard in text:
        text = text.replace(old_guard, new_guard, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: tyhjän kentän varaoletus & turha periodDetailsContainer pois")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


# 2. ShiftReminderScheduler.kt
def patch_shift_reminder_scheduler(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_start_call = """                        val gCode = setForgottenGuardAlarmSafe(
                            context,
                            alarmManager,
                            guardStartTrigger,
                            current.displayTitle,
                            startStr,
                            isEnding = false
                        )"""
    new_start_call = """                        val gCode = setForgottenGuardAlarmSafe(
                            context,
                            alarmManager,
                            guardStartTrigger,
                            current.displayTitle,
                            startStr,
                            isEnding = false,
                            shiftStartMs = current.startMs,
                            shiftEndMs = current.endMs
                        )"""
    if old_start_call in text:
        text = text.replace(old_start_call, new_start_call, 1)

    old_end_call = """                        val gCode = setForgottenGuardAlarmSafe(
                            context,
                            alarmManager,
                            guardEndTrigger,
                            current.displayTitle,
                            endStr,
                            isEnding = true
                        )"""
    new_end_call = """                        val gCode = setForgottenGuardAlarmSafe(
                            context,
                            alarmManager,
                            guardEndTrigger,
                            current.displayTitle,
                            endStr,
                            isEnding = true,
                            shiftStartMs = current.startMs,
                            shiftEndMs = current.endMs
                        )"""
    if old_end_call in text:
        text = text.replace(old_end_call, new_end_call, 1)

    old_guard_fn = """    private fun setForgottenGuardAlarmSafe(
        context: Context,
        alarmManager: AlarmManager,
        triggerMs: Long,
        title: String,
        timeStr: String,
        isEnding: Boolean
    ): Int {
        val reqCode = 500_000 + (((triggerMs / 60_000L).toInt() and 0x3FFFF) * 2) + (if (isEnding) 1 else 0)
        val intent = Intent(context, ShiftReminderReceiver.InternalReceiver::class.java).apply {
            action = ShiftReminderReceiver.ACTION_FORGOTTEN_STAMP_CHECK
            putExtra("SHIFT_TITLE", title)
            putExtra("SHIFT_TIME", timeStr)
            putExtra("IS_ENDING", isEnding)
        }
        scheduleAlarmBroadcast(context, alarmManager, reqCode, intent, triggerMs)
        return reqCode
    }"""

    new_guard_fn = """    private fun setForgottenGuardAlarmSafe(
        context: Context,
        alarmManager: AlarmManager,
        triggerMs: Long,
        title: String,
        timeStr: String,
        isEnding: Boolean,
        shiftStartMs: Long = 0L,
        shiftEndMs: Long = 0L
    ): Int {
        val reqCode = 500_000 + (((triggerMs / 60_000L).toInt() and 0x3FFFF) * 2) + (if (isEnding) 1 else 0)
        val intent = Intent(context, ShiftReminderReceiver.InternalReceiver::class.java).apply {
            action = ShiftReminderReceiver.ACTION_FORGOTTEN_STAMP_CHECK
            putExtra("SHIFT_TITLE", title)
            putExtra("SHIFT_TIME", timeStr)
            putExtra("IS_ENDING", isEnding)
            if (shiftStartMs > 0L) {
                putExtra("SHIFT_START_MS", shiftStartMs)
            }
            if (shiftEndMs > 0L) {
                putExtra("SHIFT_END_MS", shiftEndMs)
            }
        }
        scheduleAlarmBroadcast(context, alarmManager, reqCode, intent, triggerMs)
        return reqCode
    }"""

    if old_guard_fn in text:
        text = text.replace(old_guard_fn, new_guard_fn, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderScheduler.kt: SHIFT_START_MS/SHIFT_END_MS vahtihälytykseen")
        return True
    print("  [OK - jo sovellettu] ShiftReminderScheduler.kt")
    return False


# 3. ShiftReminderReceiver.kt
def patch_shift_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_guard_block = """                val title = intent.getStringExtra("SHIFT_TITLE") ?: if (DemoModeHelper.isEnglish(appCtx)) "Work Shift" else "Työvuoro"
                val timeStr = intent.getStringExtra("SHIFT_TIME") ?: ""
                val isEnding = intent.getBooleanExtra("IS_ENDING", false)

                val pendingResult = goAsync()"""

    new_guard_block = """                val title = intent.getStringExtra("SHIFT_TITLE") ?: if (DemoModeHelper.isEnglish(appCtx)) "Work Shift" else "Työvuoro"
                val timeStr = intent.getStringExtra("SHIFT_TIME") ?: ""
                val isEnding = intent.getBooleanExtra("IS_ENDING", false)
                val shiftStartMs = intent.getLongExtra("SHIFT_START_MS", 0L)
                val shiftEndMs = intent.getLongExtra("SHIFT_END_MS", 0L)
                val guardTargetMs = if (isEnding) shiftEndMs else shiftStartMs
                val currentGuardMins = prefs.getInt("forgotten_stamp_guard_minutes", 15).coerceIn(5, 60)
                val minAllowedGuardMs = (currentGuardMins - 2L).coerceAtLeast(1L) * 60_000L
                if (guardTargetMs > 0L && (System.currentTimeMillis() - guardTargetMs) < minAllowedGuardMs) {
                    val pendingResult = goAsync()
                    AppCoroutines.launchIo {
                        try {
                            try {
                                CalendarSyncHelper.scheduleShiftReminders(appCtx)
                            } catch (_: Exception) {
                            }
                        } finally {
                            pendingResult.finish()
                        }
                    }
                    return
                }

                val pendingResult = goAsync()"""

    if "val minAllowedGuardMs =" not in text and old_guard_block in text:
        text = text.replace(old_guard_block, new_guard_block, 1)

    old_timeout = "hasFutureCountdown -> ((targetTimeMs + 30L * 60_000L) - nowMs).coerceIn(30L * 60_000L, 90L * 60_000L)"
    new_timeout = "hasFutureCountdown -> ((targetTimeMs + 30L * 60_000L) - nowMs).coerceIn(30L * 60_000L, 270L * 60_000L)"
    if old_timeout in text:
        text = text.replace(old_timeout, new_timeout, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt: vahtiviiveen validointi & 270 min Live Pill -aikakatkaisu")
        return True
    print("  [OK - jo sovellettu] ShiftReminderReceiver.kt")
    return False


# 4. NativeShiftsSearchSheet.kt
def patch_native_shifts_search_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_search_branch = """        } else {
            val sortedDates = loadedDaysMap.keys.filter { !it.isBefore(today) }.sorted()
            for (d in sortedDates) {
                if (rows.size >= 14) break
                val day = loadedDaysMap[d] ?: continue
                val dow = (if (en) EN_WEEKDAYS else FI_WEEKDAYS)[d.dayOfWeek.value - 1]
                for (s in day.shifts) {
                    val kind = classifyShift(s)
                    if (kind.name == selectedFilter) {
                        val col = when (kind) {
                            ShiftKind.NIGHT -> "#A855F7"
                            ShiftKind.EVENING -> "#F59E0B"
                            ShiftKind.MORNING -> "#22C55E"
                        }
                        val loc = s.location.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
                        rows.add(SearchRow(d, "$dow ${d.format(FMT_DATE_SINGLE)}", "${s.startText}–${s.endText}$loc", col))
                    }
                }
            }
        }"""

    new_search_branch = """        } else {
            val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
            val morningRgb = prefs.getInt("color_morning_rgb", SettingsDialogHelper.DEFAULT_MORNING_RGB)
            val eveningRgb = prefs.getInt("color_evening_rgb", SettingsDialogHelper.DEFAULT_EVENING_RGB)
            val nightRgb = prefs.getInt("color_night_rgb", SettingsDialogHelper.DEFAULT_NIGHT_RGB)
            val highlightOther = prefs.getBoolean("highlight_other_location_shifts", true)
            val homeUnit = prefs.getString("home_unit_name", "").orEmpty()
            val sortedDates = loadedDaysMap.keys.filter { !it.isBefore(today) }.sorted()
            for (d in sortedDates) {
                if (rows.size >= 14) break
                val day = loadedDaysMap[d] ?: continue
                val dow = (if (en) EN_WEEKDAYS else FI_WEEKDAYS)[d.dayOfWeek.value - 1]
                for (s in day.shifts) {
                    val kind = classifyShift(s)
                    if (kind.name == selectedFilter) {
                        val rgb = pickShiftRgb(s, morningRgb, eveningRgb, nightRgb)
                        val col = String.format(java.util.Locale.US, "#%06X", 0xFFFFFF and rgb)
                        val isOtherLoc = highlightOther && isOtherLocationShift(s, homeUnit)
                        val otherPrefix = if (isOtherLoc) "↗ " else ""
                        val loc = s.location.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
                        rows.add(SearchRow(d, "$dow ${d.format(FMT_DATE_SINGLE)}", "$otherPrefix${s.startText}–${s.endText}$loc", col))
                    }
                }
            }
        }"""

    if 'val morningRgb = prefs.getInt("color_morning_rgb"' not in text and old_search_branch in text:
        text = text.replace(old_search_branch, new_search_branch, 1)

    text = remove_unused_imports(text, ["import fi.numeron.vuorovahti.NativeShiftsView.ShiftKind"])

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsSearchSheet.kt: käyttäjän vuorovärit & muun toimipisteen korostus")
        return True
    print("  [OK - jo sovellettu] NativeShiftsSearchSheet.kt")
    return False


# 5. NativeShiftsDialogs.kt
def patch_native_shifts_dialogs(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_shift_cards = """    var hasAny = false
    dayData?.shifts?.forEach { shift ->
        hasAny = true
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = altBg,
                radiusDp = 14f,
                accentHex = UiStyleHelper.accentHex(context),
                strong = true
            )
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        card.addView(
            TextView(context).apply {
                text = "${shift.startText} – ${shift.endText}"
                setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                setTypeface(null, Typeface.BOLD)
                UiStyleHelper.applyTabularNums(this)
            }
        )
        val cleanLoc = shift.location.replace(NativeShiftsView.LEADING_NUMS_REGEX, "").trim()
        if (cleanLoc.isNotEmpty()) {
            card.addView(
                TextView(context).apply {
                    text = cleanLoc
                    setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    setTypeface(null, Typeface.BOLD)
                    setPadding(0, dp(3), 0, 0)
                }
            )
        }"""

    new_shift_cards = """    val dialogPrefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
    val highlightOther = dialogPrefs.getBoolean("highlight_other_location_shifts", true)
    val homeUnit = dialogPrefs.getString("home_unit_name", "").orEmpty()

    var hasAny = false
    dayData?.shifts?.forEach { shift ->
        hasAny = true
        val isOtherLoc = highlightOther && isOtherLocationShift(shift, homeUnit)
        val cardAccentHex = if (isOtherLoc) UiStyleHelper.accentAltHex(context) else UiStyleHelper.accentHex(context)
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            background = UiStyleHelper.cardCornerAccentBg(
                context = context,
                fillHex = altBg,
                radiusDp = 14f,
                accentHex = cardAccentHex,
                strong = true
            )
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        card.addView(
            TextView(context).apply {
                text = if (isOtherLoc) "↗ ${shift.startText} – ${shift.endText}" else "${shift.startText} – ${shift.endText}"
                setTextColor(Color.parseColor(cardAccentHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                setTypeface(null, Typeface.BOLD)
                UiStyleHelper.applyTabularNums(this)
            }
        )
        val cleanLoc = shift.location.replace(NativeShiftsView.LEADING_NUMS_REGEX, "").trim()
        if (cleanLoc.isNotEmpty()) {
            card.addView(
                TextView(context).apply {
                    text = cleanLoc
                    setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    setTypeface(null, Typeface.BOLD)
                    setPadding(0, dp(3), 0, 0)
                }
            )
        }"""

    if "val dialogPrefs = context.getSharedPreferences(" not in text and old_shift_cards in text:
        text = text.replace(old_shift_cards, new_shift_cards, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsDialogs.kt: muun toimipisteen korostus päiväkortissa")
        return True
    print("  [OK - jo sovellettu] NativeShiftsDialogs.kt")
    return False


# 6. ScheduleShareHelper.kt
def patch_schedule_share_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_share_opts = """        addOptionButton(
            if (en) "Share 3-week period as image ($periodLabel)" else "Jaa 3 vko työvuorolista kuvana ($periodLabel)",
            primary = true
        ) {
            shareAsPng(context, periodTitle, periodStart, periodEnd, allDayMap)
        }

        addOptionButton(
            if (en) "Share 3-week period as text ($periodLabel)" else "Jaa 3 vko työvuorolista tekstinä ($periodLabel)",
            primary = false
        ) {
            shareAsText(context, periodTitle, periodStart, periodEnd, allDayMap)
        }

        addOptionButton(
            if (en) "Share month as image ($monthTitle)" else "Jaa kuukausi kuvana ($monthTitle)",
            primary = false
        ) {
            shareAsPng(context, monthTitle, monthStart, monthEnd, allDayMap)
        }"""

    new_share_opts = """        val showShiftPeriods = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean("show_shift_periods", true)

        if (showShiftPeriods) {
            addOptionButton(
                if (en) "Share 3-week period as image ($periodLabel)" else "Jaa 3 vko työvuorolista kuvana ($periodLabel)",
                primary = true
            ) {
                shareAsPng(context, periodTitle, periodStart, periodEnd, allDayMap)
            }

            addOptionButton(
                if (en) "Share 3-week period as text ($periodLabel)" else "Jaa 3 vko työvuorolista tekstinä ($periodLabel)",
                primary = false
            ) {
                shareAsText(context, periodTitle, periodStart, periodEnd, allDayMap)
            }
        }

        addOptionButton(
            if (en) "Share month as image ($monthTitle)" else "Jaa kuukausi kuvana ($monthTitle)",
            primary = !showShiftPeriods
        ) {
            shareAsPng(context, monthTitle, monthStart, monthEnd, allDayMap)
        }"""

    if "val showShiftPeriods =" not in text and old_share_opts in text:
        text = text.replace(old_share_opts, new_share_opts, 1)

    old_text_prefs = """        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val showHolidays = prefs.getBoolean("show_finnish_holidays", true)
        val dows = if (en) ShiftDomainUtils.EN_WEEKDAYS else ShiftDomainUtils.FI_WEEKDAYS"""

    new_text_prefs = """        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val showHolidays = prefs.getBoolean("show_finnish_holidays", true)
        val highlightOther = prefs.getBoolean("highlight_other_location_shifts", true)
        val homeUnit = prefs.getString("home_unit_name", "").orEmpty()
        val dows = if (en) ShiftDomainUtils.EN_WEEKDAYS else ShiftDomainUtils.FI_WEEKDAYS"""

    if old_text_prefs in text:
        text = text.replace(old_text_prefs, new_text_prefs, 1)

    old_text_shift = """                day?.shifts?.forEach { s ->
                    shiftCount++
                    totalMin += shiftDurationMinutes(d, s)
                    val loc = s.location.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                    items.add("${s.startText}–${s.endText}$loc")
                }"""

    new_text_shift = """                day?.shifts?.forEach { s ->
                    shiftCount++
                    totalMin += shiftDurationMinutes(d, s)
                    val isOtherLoc = highlightOther && s.location.isNotBlank() &&
                        ShiftDomainUtils.isOtherLocation(homeUnit, s.location, s.rawTitle)
                    val prefix = if (isOtherLoc) "↗ " else ""
                    val loc = s.location.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                    items.add("$prefix${s.startText}–${s.endText}$loc")
                }"""

    if old_text_shift in text:
        text = text.replace(old_text_shift, new_text_shift, 1)

    old_png_prefs = """        val showHolidays = prefs.getBoolean("show_finnish_holidays", true)
        val tintedShifts = UiStyleHelper.isTintedShifts(context)"""

    new_png_prefs = """        val showHolidays = prefs.getBoolean("show_finnish_holidays", true)
        val highlightOther = prefs.getBoolean("highlight_other_location_shifts", true)
        val homeUnit = prefs.getString("home_unit_name", "").orEmpty()
        val otherLocStrokeColor = Color.parseColor("#F59E0B")
        val tintedShifts = UiStyleHelper.isTintedShifts(context)"""

    if "val otherLocStrokeColor =" not in text and old_png_prefs in text:
        text = text.replace(old_png_prefs, new_png_prefs, 1)

    old_png_draw = """                        badgeTextPaint.color = fg
                        canvas.drawText(shift.startText, x + colW / 2f, itemY + 23f, badgeTextPaint)
                        canvas.drawText(shift.endText, x + colW / 2f, itemY + 46f, badgeTextPaint)"""

    new_png_draw = """                        val isOtherLoc = highlightOther && shift.location.isNotBlank() &&
                            ShiftDomainUtils.isOtherLocation(homeUnit, shift.location, shift.rawTitle)
                        if (isOtherLoc) {
                            val prevStrokeW = strokePaint.strokeWidth
                            strokePaint.strokeWidth = 3f
                            strokePaint.color = otherLocStrokeColor
                            canvas.drawRoundRect(badgeRect, 10f, 10f, strokePaint)
                            strokePaint.strokeWidth = prevStrokeW
                            strokePaint.color = borderColor
                        }
                        badgeTextPaint.color = fg
                        val startLine = if (isOtherLoc) "↗ ${shift.startText}" else shift.startText
                        canvas.drawText(startLine, x + colW / 2f, itemY + 23f, badgeTextPaint)
                        canvas.drawText(shift.endText, x + colW / 2f, itemY + 46f, badgeTextPaint)"""

    if "val startLine = if (isOtherLoc)" not in text and old_png_draw in text:
        text = text.replace(old_png_draw, new_png_draw, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ScheduleShareHelper.kt: show_shift_periods & muun toimipisteen korostus jaossa")
        return True
    print("  [OK - jo sovellettu] ScheduleShareHelper.kt")
    return False


# 7. QuickStampGreetingHelper.kt
def patch_quick_stamp_greeting_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_hol = """                // 4. Arkipyhävapaa tänään (aatto) tai huomenna
                val todayHoliday = FinnishHolidays.getHolidayName(today, en)
                val tomorrowHoliday = FinnishHolidays.getHolidayName(tomorrow, en)"""

    new_hol = """                // 4. Arkipyhävapaa tänään (aatto) tai huomenna
                val showHolidays = context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)
                    .getBoolean("show_finnish_holidays", true)
                val todayHoliday = if (showHolidays) FinnishHolidays.getHolidayName(today, en) else null
                val tomorrowHoliday = if (showHolidays) FinnishHolidays.getHolidayName(tomorrow, en) else null"""

    if "val showHolidays = context.getSharedPreferences(" not in text and old_hol in text:
        text = text.replace(old_hol, new_hol, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] QuickStampGreetingHelper.kt: show_finnish_holidays-asetuksen tarkistus")
        return True
    print("  [OK - jo sovellettu] QuickStampGreetingHelper.kt")
    return False


def main() -> int:
    pkg = find_pkg_dir()
    if pkg is None:
        print("[VIRHE] Paketinhakemistoa fi/numeron/vuorovahti ei löytynyt.")
        return 1

    changed = 0
    tasks = [
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
        ("ShiftReminderScheduler.kt", patch_shift_reminder_scheduler),
        ("ShiftReminderReceiver.kt", patch_shift_reminder_receiver),
        ("NativeShiftsSearchSheet.kt", patch_native_shifts_search_sheet),
        ("NativeShiftsDialogs.kt", patch_native_shifts_dialogs),
        ("ScheduleShareHelper.kt", patch_schedule_share_helper),
        ("QuickStampGreetingHelper.kt", patch_quick_stamp_greeting_helper),
    ]

    for fname, fn in tasks:
        p = pkg / fname
        if p.exists():
            print(f"Käsitellään: {p}")
            if fn(p):
                changed += 1
        else:
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
