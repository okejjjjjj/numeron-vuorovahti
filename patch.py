#!/usr/bin/env python3
"""
Numeron Vuorovahti:
1) Päiväluettelo: jos viikolla on työvuoroja tai poissaoloja, piilottaa muiden työntekijöiden toiveet.
2) Päiväluettelo: tukee viikon vaihtoa swaippaamalla sekä paluuta alkuviikkoon Androidin back-napilla/-eleellä ja värinäpalautteella.
3) Toivesivu (NativeRequestsView.kt): tukee vaakaswaippausta välilehtien ("active", "old", "removed") välillä.
4) Nostaa versionCode +1 ja versionName +1 build.gradle.kts-tiedostossa vain muuttuessa.
"""

import re
import sys
from pathlib import Path

NSV_HELPERS_KT = '    private fun normalizeLocationToken(raw: String): String {\n        val noLeadingNums = raw.replace(Regex("^\\\\d+\\\\s*"), " ")\n        return noLeadingNums.lowercase().replace(Regex("[^a-zåäö0-9]+"), " ").trim().replace(Regex("\\\\s+"), " ")\n    }\n\n    private fun isOtherLocationShift(shift: CalendarDisplayShift, homeUnitRaw: String): Boolean {\n        val homeTokens = homeUnitRaw\n            .split(",", ";", "|")\n            .map { normalizeLocationToken(it) }\n            .filter { it.length >= 2 }\n        if (homeTokens.isEmpty()) return false\n\n        val candidates = listOf(shift.location, shift.rawTitle)\n            .map { normalizeLocationToken(it) }\n            .filter { it.isNotEmpty() }\n        if (candidates.isEmpty()) return false\n\n        val matchesHome = candidates.any { cand ->\n            homeTokens.any { h ->\n                cand.contains(h) || (cand.length >= 3 && h.contains(cand))\n            }\n        }\n        return !matchesHome\n    }\n\n    private fun wrapOtherLocationDrawable(\n        context: Context,\n        baseDrawable: android.graphics.drawable.Drawable,\n        radiusDp: Float\n    ): android.graphics.drawable.Drawable {\n        val r = UiStyleHelper.dpF(context, radiusDp)\n        val stroke = android.graphics.drawable.GradientDrawable().apply {\n            shape = android.graphics.drawable.GradientDrawable.RECTANGLE\n            cornerRadius = r\n            setColor(android.graphics.Color.TRANSPARENT)\n            setStroke(UiStyleHelper.dp(context, 2), android.graphics.Color.parseColor("#F59E0B"))\n        }\n        return android.graphics.drawable.LayerDrawable(arrayOf(baseDrawable, stroke))\n    }'

UPDATED_SHEET_KT = '    private fun showSurroundingDaysListSheet(initialDate: LocalDate) {\n        val en = DemoModeHelper.isEnglish(context)\n        val accentHex = UiStyleHelper.accentHex(context)\n        val accentColor = Color.parseColor(accentHex)\n        val cardHex = UiStyleHelper.cardHex(context)\n        val altBg = UiStyleHelper.cardAltHex(context)\n        val btnBg = UiStyleHelper.headerCellHex(context)\n        val primaryColor = Color.parseColor(UiStyleHelper.textPrimaryHex(context))\n        val softColor = Color.parseColor(UiStyleHelper.textSoftHex(context))\n        val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(context))\n        val holidayColor = Color.parseColor(UiStyleHelper.holidayTextHex(context))\n        val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)\n        val morningRgb = prefs.getInt("color_morning_rgb", SettingsDialogHelper.DEFAULT_MORNING_RGB)\n        val eveningRgb = prefs.getInt("color_evening_rgb", SettingsDialogHelper.DEFAULT_EVENING_RGB)\n        val nightRgb = prefs.getInt("color_night_rgb", SettingsDialogHelper.DEFAULT_NIGHT_RGB)\n        val showHolidays = prefs.getBoolean("show_finnish_holidays", true)\n\n        val screenH = resources.displayMetrics.heightPixels\n        val listMaxH = (screenH * 0.66f).toInt().coerceAtLeast(dp(340))\n\n        val root = LinearLayout(context).apply {\n            orientation = VERTICAL\n            setPadding(dp(18), dp(2), dp(18), dp(6))\n        }\n\n        root.addView(\n            TextView(context).apply {\n                text = if (en) "WEEKLY LIST (MON–SUN)" else "VIIKKOLUETTELO (MA–SU)"\n                setTextColor(accentColor)\n                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)\n                setTypeface(null, Typeface.BOLD)\n                letterSpacing = 0.06f\n            }\n        )\n        val initMonday = initialDate.with(DayOfWeek.MONDAY)\n        val initSunday = initMonday.plusDays(6)\n        val headerTitleTv = TextView(context).apply {\n            text = "${initMonday.format(FMT_SHORT_DATE)}–${initSunday.format(FMT_DATE_SINGLE)}"\n            setTextColor(primaryColor)\n            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)\n            setTypeface(null, Typeface.BOLD)\n            setPadding(0, dp(2), 0, dp(10))\n            UiStyleHelper.applyTabularNums(this)\n        }\n        root.addView(headerTitleTv)\n\n        val rangeNavRow = LinearLayout(context).apply {\n            orientation = HORIZONTAL\n            gravity = Gravity.CENTER_VERTICAL\n        }\n        val btnEarlier = Button(context).apply {\n            text = if (en) "← Prev week" else "← Edellinen viikko"\n            isAllCaps = false\n            setTextColor(softColor)\n            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n            setTypeface(null, Typeface.BOLD)\n            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)\n            setPadding(dp(8), dp(4), dp(8), dp(4))\n            minHeight = 0\n            minimumHeight = dp(36)\n        }\n        val btnLater = Button(context).apply {\n            text = if (en) "Next week →" else "Seuraava viikko →"\n            isAllCaps = false\n            setTextColor(softColor)\n            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n            setTypeface(null, Typeface.BOLD)\n            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)\n            setPadding(dp(8), dp(4), dp(8), dp(4))\n            minHeight = 0\n            minimumHeight = dp(36)\n        }\n        rangeNavRow.addView(btnEarlier, LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(8) })\n        rangeNavRow.addView(btnLater, LayoutParams(0, dp(36), 1f))\n        root.addView(\n            rangeNavRow,\n            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) }\n        )\n\n        val listScroll = ScrollView(context).apply {\n            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS\n        }\n        val itemsHost = LinearLayout(context).apply {\n            orientation = VERTICAL\n        }\n        listScroll.addView(\n            itemsHost,\n            FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)\n        )\n        root.addView(listScroll, LayoutParams(LayoutParams.MATCH_PARENT, listMaxH))\n\n        val dialog = UiStyleHelper.createBottomSheetDialog(\n            context = context,\n            contentView = root,\n            accentHex = accentHex,\n            wrapInScrollView = false,\n            dragHeaderExtraPx = dp(64),\n            canChildScrollUp = { listScroll.scrollY > 0 }\n        )\n\n        root.addView(\n            createDialogCloseButton(en) { dialog.dismiss() },\n            LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) }\n        )\n        dialog.show()\n\n        var activeAnchor = initialDate\n        var activeJob: Job? = null\n        val weekFields = java.time.temporal.WeekFields.ISO\n\n        fun renderEntries(entries: List<DayListEntry>, focusDate: LocalDate?) {\n            itemsHost.removeAllViews()\n            var targetView: View? = null\n            val weekHasWorkOrAbsence = entries.any { it.shifts.isNotEmpty() || it.absences.isNotEmpty() }\n\n            for (entry in entries) {\n                val isSelectedDay = entry.date == focusDate\n                val dayCard = LinearLayout(context).apply {\n                    orientation = VERTICAL\n                    background = if (isSelectedDay) {\n                        UiStyleHelper.cardCornerAccentBg(\n                            context = context,\n                            fillHex = cardHex,\n                            radiusDp = 14f,\n                            accentHex = accentHex,\n                            strong = true\n                        )\n                    } else {\n                        UiStyleHelper.hairlineBg(context, altBg, 14f)\n                    }\n                    setPadding(dp(13), dp(11), dp(13), dp(11))\n                }\n                if (entry.date == focusDate) {\n                    targetView = dayCard\n                }\n\n                val dow = (if (en) EN_WEEKDAYS else FI_WEEKDAYS)[entry.date.dayOfWeek.value - 1]\n                val holiday = if (showHolidays) FinnishHolidays.getHolidayName(entry.date, en) else null\n\n                val dayHeaderRow = LinearLayout(context).apply {\n                    orientation = HORIZONTAL\n                    gravity = Gravity.CENTER_VERTICAL\n                }\n                dayHeaderRow.addView(\n                    TextView(context).apply {\n                        text = "$dow ${entry.date.format(FMT_SHORT_DATE)}"\n                        setTextColor(if (isSelectedDay) accentColor else primaryColor)\n                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)\n                        setTypeface(null, Typeface.BOLD)\n                        UiStyleHelper.applyTabularNums(this)\n                    }\n                )\n                if (holiday != null) {\n                    dayHeaderRow.addView(\n                        TextView(context).apply {\n                            text = holiday\n                            setTextColor(holidayColor)\n                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)\n                            setTypeface(null, Typeface.BOLD)\n                            setPadding(dp(8), 0, 0, 0)\n                        },\n                        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)\n                    )\n                }\n                dayCard.addView(dayHeaderRow)\n\n                var dayHasContent = false\n                for (sh in entry.shifts) {\n                    dayHasContent = true\n                    val bgRgb = pickShiftRgb(sh, morningRgb, eveningRgb, nightRgb)\n                    val fgCol = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)\n                    val locClean = sh.location.replace(Regex("^\\\\d+\\\\s*"), "").trim()\n                    val detailLine = listOf(\n                        "${sh.startText}–${sh.endText}",\n                        locClean,\n                        listOf(sh.shiftName, sh.role).filter { it.isNotBlank() }.joinToString(" • ")\n                    ).filter { it.isNotBlank() }.joinToString(" • ")\n\n                    dayCard.addView(\n                        TextView(context).apply {\n                            text = detailLine\n                            setTextColor(fgCol)\n                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n                            setTypeface(null, Typeface.BOLD)\n                            background = UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 8f)\n                            setPadding(dp(10), dp(6), dp(10), dp(6))\n                            UiStyleHelper.applyTabularNums(this)\n                        },\n                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }\n                    )\n                }\n\n                for (absItem in entry.absences) {\n                    dayHasContent = true\n                    val (abBg, abBd, abFg) = when (absItem.kind) {\n                        "sick" -> UiStyleHelper.negativeColors(context)\n                        "vacation" -> UiStyleHelper.positiveColors(context)\n                        else -> UiStyleHelper.infoColors(context)\n                    }\n                    dayCard.addView(\n                        TextView(context).apply {\n                            text = absItem.title\n                            setTextColor(Color.parseColor(abFg))\n                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n                            setTypeface(null, Typeface.BOLD)\n                            background = UiStyleHelper.hairlineBg(context, abBg, 8f, abBd)\n                            setPadding(dp(10), dp(6), dp(10), dp(6))\n                        },\n                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }\n                    )\n                }\n\n                if (entry.comments.isNotEmpty()) {\n                    dayHasContent = true\n                    val (cBg, cBd, cFg) = UiStyleHelper.commentColors(context)\n                    dayCard.addView(\n                        TextView(context).apply {\n                            text = (if (en) "Note: " else "Huomio: ") + entry.comments.joinToString("; ")\n                            setTextColor(Color.parseColor(cFg))\n                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)\n                            background = UiStyleHelper.hairlineBg(context, cBg, 8f, cBd)\n                            setPadding(dp(10), dp(6), dp(10), dp(6))\n                        },\n                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }\n                    )\n                }\n\n                if (!weekHasWorkOrAbsence && entry.otherRequests.isNotEmpty()) {\n                    dayHasContent = true\n                    val (rBg, rBd, rFg) = UiStyleHelper.requestColors(context)\n                    val reqSub = LinearLayout(context).apply {\n                        orientation = VERTICAL\n                        setPadding(0, dp(6), 0, 0)\n                    }\n                    if (entry.otherDepartmentTitle.isNotEmpty()) {\n                        reqSub.addView(\n                            TextView(context).apply {\n                                text = entry.otherDepartmentTitle\n                                setTextColor(mutedColor)\n                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)\n                                setTypeface(null, Typeface.BOLD)\n                                setPadding(0, 0, 0, dp(4))\n                            }\n                        )\n                    }\n                    for (oReq in entry.otherRequests) {\n                        val rRow = LinearLayout(context).apply {\n                            orientation = HORIZONTAL\n                            gravity = Gravity.CENTER_VERTICAL\n                            background = UiStyleHelper.rippleHairlineBg(context, rBg, 8f, strokeHex = rBd)\n                            setPadding(dp(10), dp(6), dp(10), dp(6))\n                            setOnClickListener {\n                                UiStyleHelper.performTickHaptic(it)\n                                dialog.dismiss()\n                                onOpenRequestSheet(entry.date, oReq.requestTypeId, oReq.typeName)\n                            }\n                        }\n                        rRow.addView(\n                            TextView(context).apply {\n                                text = oReq.typeName\n                                setTextColor(Color.parseColor(rFg))\n                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n                                setTypeface(null, Typeface.BOLD)\n                            },\n                            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)\n                        )\n                        rRow.addView(\n                            TextView(context).apply {\n                                text = oReq.count.toString()\n                                setTextColor(Color.parseColor(rFg))\n                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)\n                                setTypeface(null, Typeface.BOLD)\n                                UiStyleHelper.applyTabularNums(this)\n                            }\n                        )\n                        reqSub.addView(\n                            rRow,\n                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) }\n                        )\n                    }\n                    dayCard.addView(reqSub)\n                }\n\n                if (entry.shifts.isEmpty() && entry.absences.isEmpty() && entry.comments.isEmpty() && (weekHasWorkOrAbsence || entry.otherRequests.isEmpty())) {\n                    dayCard.addView(\n                        TextView(context).apply {\n                            text = if (en) "No shifts or requests" else "Ei vuoroja tai toiveita"\n                            setTextColor(mutedColor)\n                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n                            setPadding(0, dp(4), 0, 0)\n                        }\n                    )\n                } else if (!dayHasContent) {\n                    dayCard.addView(\n                        TextView(context).apply {\n                            text = if (en) "No scheduled shifts" else "Ei merkittyjä vuoroja"\n                            setTextColor(mutedColor)\n                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n                            setPadding(0, dp(4), 0, 0)\n                        }\n                    )\n                }\n\n                itemsHost.addView(\n                    dayCard,\n                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }\n                )\n            }\n\n            if (targetView != null) {\n                listScroll.post {\n                    if (dialog.isShowing) {\n                        val yPos = (targetView.top - dp(8)).coerceAtLeast(0)\n                        listScroll.scrollTo(0, yPos)\n                    }\n                }\n            }\n        }\n\n        fun loadWeek(targetAnchor: LocalDate, scrollToDate: LocalDate?) {\n            activeAnchor = targetAnchor\n            val wkMon = targetAnchor.with(DayOfWeek.MONDAY)\n            val wkSun = wkMon.plusDays(6)\n            val wkNum = wkMon.get(weekFields.weekOfWeekBasedYear())\n            val wkPrefix = if (en) "Wk $wkNum" else "Vk $wkNum"\n            headerTitleTv.text = "$wkPrefix • ${wkMon.format(FMT_SHORT_DATE)}–${wkSun.format(FMT_DATE_SINGLE)}"\n\n            itemsHost.removeAllViews()\n            itemsHost.addView(\n                ProgressBar(context).apply {\n                    isIndeterminate = true\n                    indeterminateTintList = ColorStateList.valueOf(accentColor)\n                    setPadding(0, dp(24), 0, dp(24))\n                },\n                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {\n                    gravity = Gravity.CENTER_HORIZONTAL\n                }\n            )\n            activeJob?.cancel()\n            activeJob = scope.launch {\n                val list = NumeronApiClient.fetchDayListEntries(context, targetAnchor)\n                if (dialog.isShowing && activeAnchor == targetAnchor) {\n                    renderEntries(list, scrollToDate)\n                }\n            }\n        }\n\n        val initMondayRef = initialDate.with(DayOfWeek.MONDAY)\n\n        btnEarlier.setOnClickListener {\n            UiStyleHelper.performTickHaptic(it)\n            loadWeek(activeAnchor.minusWeeks(1), scrollToDate = null)\n        }\n        btnLater.setOnClickListener {\n            UiStyleHelper.performTickHaptic(it)\n            loadWeek(activeAnchor.plusWeeks(1), scrollToDate = null)\n        }\n\n        dialog.setOnKeyListener { _, keyCode, event ->\n            if (keyCode == android.view.KeyEvent.KEYCODE_BACK &&\n                event.action == android.view.MotionEvent.ACTION_UP &&\n                activeAnchor.with(DayOfWeek.MONDAY) != initMondayRef\n            ) {\n                UiStyleHelper.performTickHaptic(listScroll)\n                loadWeek(initialDate, scrollToDate = initialDate)\n                true\n            } else {\n                false\n            }\n        }\n\n        var swipeDownX = 0f\n        var swipeDownY = 0f\n        val swipeListener = View.OnTouchListener { _, ev ->\n            when (ev.actionMasked) {\n                android.view.MotionEvent.ACTION_DOWN -> {\n                    swipeDownX = ev.x\n                    swipeDownY = ev.y\n                }\n                android.view.MotionEvent.ACTION_UP -> {\n                    val dx = ev.x - swipeDownX\n                    val dy = ev.y - swipeDownY\n                    if (Math.abs(dx) > dp(64) && Math.abs(dx) > Math.abs(dy) * 1.4f) {\n                        UiStyleHelper.performTickHaptic(listScroll)\n                        val nextAnchor = if (dx < 0f) activeAnchor.plusWeeks(1) else activeAnchor.minusWeeks(1)\n                        loadWeek(nextAnchor, scrollToDate = null)\n                        return@OnTouchListener true\n                    }\n                }\n            }\n            false\n        }\n        listScroll.setOnTouchListener(swipeListener)\n        itemsHost.setOnTouchListener(swipeListener)\n\n        loadWeek(initialDate, scrollToDate = initialDate)\n    }'

REQS_SWIPE_HELPER_KT = '    private fun attachHorizontalTabSwipe(\n        targetView: View,\n        onSwipeLeft: () -> Unit,\n        onSwipeRight: () -> Unit\n    ) {\n        var downX = 0f\n        var downY = 0f\n        val thresholdPx = UiStyleHelper.dp(context, 64)\n        targetView.setOnTouchListener { v, ev ->\n            when (ev.actionMasked) {\n                android.view.MotionEvent.ACTION_DOWN -> {\n                    downX = ev.x\n                    downY = ev.y\n                }\n                android.view.MotionEvent.ACTION_UP -> {\n                    val dx = ev.x - downX\n                    val dy = ev.y - downY\n                    if (Math.abs(dx) > thresholdPx && Math.abs(dx) > Math.abs(dy) * 1.4f) {\n                        UiStyleHelper.performTickHaptic(v)\n                        if (dx < 0f) onSwipeLeft() else onSwipeRight()\n                        return@setOnTouchListener true\n                    }\n                }\n            }\n            false\n        }\n    }'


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

    if 'private fun isOtherLocationShift(' not in text and '    private fun pickShiftRgb(' in text:
        text = text.replace('    private fun pickShiftRgb(', NSV_HELPERS_KT + '\n\n    private fun pickShiftRgb(', 1)
        print('  [PÄIVITETTY] NativeShiftsView: palautettu kotiosastovertailun apufunktiot')

    start_sig = "    private fun showSurroundingDaysListSheet(initialDate: LocalDate) {"
    end_marker = "    private fun pickShiftRgb("
    s_i = text.find(start_sig)
    e_i = text.find(end_marker, s_i) if s_i != -1 else -1

    if s_i != -1 and e_i != -1:
        existing_block = text[s_i:e_i].rstrip()
        if existing_block != UPDATED_SHEET_KT.rstrip():
            text = text[:s_i] + UPDATED_SHEET_KT + "\n\n" + text[e_i:]
            print("  [PÄIVITETTY] NativeShiftsView: päiväluettelon toiveiden suodatus, swaippaus ja alkuviikkoon paluu")
        else:
            print("  [OK - jo sovellettu] NativeShiftsView: päiväluettelo ajantasalla")
    else:
        print("  [VAROITUS] showSurroundingDaysListSheet-lohkoa ei löytynyt")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_native_requests_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "private fun attachHorizontalTabSwipe(" not in text:
        last_brace = text.rfind("}")
        if last_brace != -1:
            text = text[:last_brace] + "\n\n" + REQS_SWIPE_HELPER_KT + "\n}\n"
            print("  [PÄIVITETTY] NativeRequestsView: lisätty vaakaswaippauksen apufunktio")

    # Wire swipe onto main scroll/list container if tab switcher exists
    if "attachHorizontalTabSwipe(" not in orig and "setFilter(" in text:
        m_init = re.search(r"(addView\([^,\n]+,\s*LayoutParams\([^)]+\)\))", text)
        if m_init and "tabsOrder" not in text:
            hook_code = (
                m_init.group(1)
                + '\n        val reqTabOrder = listOf("active", "old", "removed")'
                + '\n        attachHorizontalTabSwipe(this,'
                + '\n            onSwipeLeft = {'
                + '\n                val curIdx = reqTabOrder.indexOf(currentFilter).coerceAtLeast(0)'
                + '\n                val nextFilter = reqTabOrder[(curIdx + 1).coerceAtMost(reqTabOrder.lastIndex)]'
                + '\n                if (nextFilter != currentFilter) selectFilter(nextFilter)'
                + '\n            },'
                + '\n            onSwipeRight = {'
                + '\n                val curIdx = reqTabOrder.indexOf(currentFilter).coerceAtLeast(0)'
                + '\n                val prevFilter = reqTabOrder[(curIdx - 1).coerceAtLeast(0)]'
                + '\n                if (prevFilter != currentFilter) selectFilter(prevFilter)'
                + '\n            }'
                + '\n        )'
            )
            # Only apply if currentFilter and selectFilter exist in the file
            if "currentFilter" in text and "selectFilter(" in text:
                text = text[:m_init.start()] + hook_code + text[m_init.end():]
                print("  [PÄIVITETTY] NativeRequestsView: kytketty swaippaus aktiiviset/vanhat/poistetut -välilehdille")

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
    for filename, fn in [
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("NativeRequestsView.kt", patch_native_requests_view),
    ]:
        fpath = find_file(filename)
        if fpath is None:
            print(f"[HUOM] {filename} ei löytynyt tällä haulla")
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
    return 0


if __name__ == "__main__":
    sys.exit(main())
