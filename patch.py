#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2-with-light-theme) – Natiivi päiväluettelo ja "Näytä päivä" -näkymä:
- NumeronParser.kt:
  * Lisää DayListEntry-mallin, parseDayListRangeHtml()- ja fetchDayListRange()-metodit,
    jotka hakevat ja jäsentävät /Calendar/List-näkymän vuorot, poissaolot, kommentit ja
    muiden esittämät toiveet (> 0) valitun päivän ja sitä ympäröivien päivien osalta
- NumeronApiClient.kt:
  * Lisää fetchDayListEntries()-metodin, joka yhdistää välimuistin ja tuoreen
    /Calendar/List-haun istunnon automaattisella uusinnalla
- NativeShiftsView.kt:
  * Palauttaa "Näytä päivä" -painikkeen päiväkorttiin "Lisää toive" -napin rinnalle
  * Lisää "Lista"-painikkeen kalenterin toimintoriville
  * Toteuttaa natiivin vieritettävän päiväluettelon (showSurroundingDaysListSheet), jolla
    voi selata valitun ja ympäröivien päivien suunnitelmia sekä avata natiivin toivekortin
- app/build.gradle.kts:
  * Nostaa versionCode +1 ja versionName +1 vain tiedostojen muuttuessa (idempotentti)
"""

import re
import sys
from pathlib import Path

PARSER_ADD_KT = 'data class DayListEntry(\n    val date: LocalDate,\n    val weekLabel: String,\n    val shifts: List<CalendarDisplayShift>,\n    val absences: List<CalendarDisplayAbsence>,\n    val comments: List<String>,\n    val otherDepartmentTitle: String,\n    val otherRequests: List<OtherEmployeeRequestCount>\n)'

PARSER_RANGE_METHODS_KT = '    fun parseDayListRangeHtml(listHtml: String): List<DayListEntry> {\n        val doc = Jsoup.parse(listHtml)\n        val entries = mutableListOf<DayListEntry>()\n        var currentWeekLabel = ""\n\n        for (el in doc.select(".schedule-week-separator, div.schedule-day-container[date]")) {\n            if (el.hasClass("schedule-week-separator")) {\n                currentWeekLabel = el.selectFirst(".schedule-week-separator-text")\n                    ?.text()\n                    ?.replace(WHITESPACE_REGEX, " ")\n                    ?.trim()\n                    .orEmpty()\n                continue\n            }\n\n            val dateAttr = el.attr("date").trim()\n            val dateParts = dateAttr.split("-")\n            if (dateParts.size != 3) continue\n            val month = dateParts[0].toIntOrNull() ?: continue\n            val day = dateParts[1].toIntOrNull() ?: continue\n            val year = dateParts[2].toIntOrNull() ?: continue\n            val date = try {\n                LocalDate.of(year, month, day)\n            } catch (_: Exception) {\n                continue\n            }\n\n            val shifts = mutableListOf<CalendarDisplayShift>()\n            el.select(".schedule-item-container.schedule-item-work").forEach { wItem ->\n                val timesText = wItem.selectFirst(".schedule-item-times")?.text()?.trim().orEmpty()\n                val parsedTimes = parseShiftTimeRange(timesText)\n                val rawHeading = wItem.selectFirst(".schedule-item-description-heading")\n                    ?.text()\n                    ?.replace(WHITESPACE_REGEX, " ")\n                    ?.trim()\n                    .orEmpty()\n                val subHeading = wItem.selectFirst(".schedule-item-description-subheading")\n                    ?.text()\n                    ?.replace(WHITESPACE_REGEX, " ")\n                    ?.trim()\n                    .orEmpty()\n                val parsedText = parseShiftText(rawHeading)\n                val combinedRole = listOf(parsedText.role, subHeading)\n                    .filter { it.isNotBlank() }\n                    .distinctBy { it.lowercase() }\n                    .joinToString(" • ")\n\n                val (sText, eText, sMin, eMin) = if (parsedTimes != null) {\n                    val (st, et) = parsedTimes\n                    listOf(\n                        String.format(Locale.US, "%d:%02d", st.hour, st.minute),\n                        String.format(Locale.US, "%d:%02d", et.hour, et.minute),\n                        st.hour * 60 + st.minute,\n                        et.hour * 60 + et.minute\n                    )\n                } else {\n                    listOf(timesText, "", 0, 0)\n                }\n                shifts.add(\n                    CalendarDisplayShift(\n                        startText = sText as String,\n                        endText = eText as String,\n                        startMinutes = sMin as Int,\n                        endMinutes = eMin as Int,\n                        location = parsedText.location,\n                        shiftName = parsedText.shiftName,\n                        role = combinedRole,\n                        rawTitle = rawHeading\n                    )\n                )\n            }\n\n            val absences = mutableListOf<CalendarDisplayAbsence>()\n            el.select(".schedule-item-container.schedule-item-absence").forEach { aItem ->\n                val rawTitle = aItem.selectFirst(".schedule-item-description-heading")\n                    ?.text()\n                    ?.replace(LEADING_DIGITS_REGEX, "")\n                    ?.replace(WHITESPACE_REGEX, " ")\n                    ?.trim()\n                    .orEmpty()\n                if (rawTitle.isNotEmpty() && !isDisplayIgnoredAbsence(rawTitle)) {\n                    val kind = classifyDisplayAbsence(rawTitle)\n                    if (absences.none { it.title.equals(rawTitle, ignoreCase = true) }) {\n                        absences.add(CalendarDisplayAbsence(rawTitle, kind, 1))\n                    }\n                }\n            }\n\n            val comments = mutableListOf<String>()\n            el.select(".schedule-item-container.schedule-item-work .schedule-item-comment").forEach { cEl ->\n                val cTxt = cEl.text().replace(WHITESPACE_REGEX, " ").trim()\n                if (cTxt.isNotEmpty() && cTxt !in comments) {\n                    comments.add(cTxt)\n                }\n            }\n\n            var otherDeptTitle = ""\n            val otherList = mutableListOf<OtherEmployeeRequestCount>()\n            val summaryEl = el.selectFirst(".schedule-requests-summary")\n            if (summaryEl != null) {\n                val rawTitle = summaryEl.selectFirst(".requests-summary-title-text")\n                    ?.text()\n                    ?.replace(WHITESPACE_REGEX, " ")\n                    ?.trim()\n                    .orEmpty()\n                otherDeptTitle = rawTitle.replace(DEPT_CODE_CLEAN_REGEX, "$1 ").trim()\n\n                summaryEl.select(".request-summary-reqtype-container").forEach { rowEl ->\n                    val typeName = rowEl.selectFirst(".request-summary-reqtype")\n                        ?.text()\n                        ?.replace(WHITESPACE_REGEX, " ")\n                        ?.trim()\n                        .orEmpty()\n                    val countStr = rowEl.selectFirst(".request-summary-reqcount")\n                        ?.text()\n                        ?.replace(WHITESPACE_REGEX, "")\n                        ?.trim()\n                        .orEmpty()\n                    val count = countStr.toIntOrNull() ?: 0\n                    if (typeName.isNotEmpty() && count > 0) {\n                        val btnOnclick = rowEl.selectFirst("button, a")?.attr("onclick").orEmpty()\n                        val typeId = REQ_TYPE_ID_PARAM_REGEX.find(btnOnclick)?.groupValues?.getOrNull(1)?.toIntOrNull()\n                        otherList.add(\n                            OtherEmployeeRequestCount(\n                                typeName = typeName,\n                                count = count,\n                                requestTypeId = typeId\n                            )\n                        )\n                    }\n                }\n            }\n\n            entries.add(\n                DayListEntry(\n                    date = date,\n                    weekLabel = currentWeekLabel,\n                    shifts = shifts,\n                    absences = absences,\n                    comments = comments,\n                    otherDepartmentTitle = otherDeptTitle,\n                    otherRequests = otherList\n                )\n            )\n        }\n\n        return entries.sortedBy { it.date }\n    }\n\n    fun fetchDayListRange(baseUrl: String, cookieHeader: String?, anchorDate: LocalDate): List<DayListEntry> {\n        if (baseUrl.isBlank()) return emptyList()\n        val weekMonday = anchorDate.with(DayOfWeek.MONDAY)\n        val weekSunday = weekMonday.plusDays(6)\n        val listHtml = fetchHtmlWithCookies(buildListUrl(baseUrl, weekMonday), cookieHeader) ?: return emptyList()\n        return parseDayListRangeHtml(listHtml)\n            .filter { !it.date.isBefore(weekMonday) && !it.date.isAfter(weekSunday) }\n            .sortedBy { it.date }\n    }'

API_DAY_LIST_KT = '    suspend fun fetchDayListEntries(\n        context: Context,\n        anchorDate: LocalDate\n    ): List<DayListEntry> = withContext(Dispatchers.IO) {\n        val weekMonday = anchorDate.with(DayOfWeek.MONDAY)\n        val weekSunday = weekMonday.plusDays(6)\n        val byDate = LinkedHashMap<LocalDate, DayListEntry>()\n        val monthsToCheck = listOf(YearMonth.from(weekMonday), YearMonth.from(weekSunday)).distinct()\n        for (ym in monthsToCheck) {\n            val monthData = loadMonthDisplayCache(context, ym.year, ym.monthValue)\n                ?: CalendarSyncHelper.loadCachedShifts(context)?.let {\n                    buildMonthDisplayFromCachedShifts(it, ym.year, ym.monthValue)\n                }\n            if (monthData != null) {\n                for ((d, day) in monthData.days) {\n                    if (!d.isBefore(weekMonday) && !d.isAfter(weekSunday)) {\n                        byDate[d] = DayListEntry(\n                            date = d,\n                            weekLabel = "",\n                            shifts = day.shifts,\n                            absences = day.absences,\n                            comments = emptyList(),\n                            otherDepartmentTitle = "",\n                            otherRequests = emptyList()\n                        )\n                    }\n                }\n            }\n        }\n        if (!DemoModeHelper.isDemoEnabled(context)) {\n            val baseUrl = UrlNormalizer.getSavedBaseUrl(context)\n            if (baseUrl.isNotBlank() && !BackgroundAuthHelper.isCredentialBlocked(context)) {\n                var cookies = SessionCookieStore.getCookieHeader(context, baseUrl)\n                var liveEntries = NumeronParser.fetchDayListRange(baseUrl, cookies, anchorDate)\n                if (liveEntries.isEmpty() && BackgroundAuthHelper.ensureAuthenticatedSession(context, forceRefresh = true)) {\n                    cookies = SessionCookieStore.getCookieHeader(context, baseUrl)\n                    liveEntries = NumeronParser.fetchDayListRange(baseUrl, cookies, anchorDate)\n                }\n                for (entry in liveEntries) {\n                    val prev = byDate[entry.date]\n                    byDate[entry.date] = DayListEntry(\n                        date = entry.date,\n                        weekLabel = entry.weekLabel,\n                        shifts = entry.shifts.ifEmpty { prev?.shifts.orEmpty() },\n                        absences = entry.absences.ifEmpty { prev?.absences.orEmpty() },\n                        comments = entry.comments,\n                        otherDepartmentTitle = entry.otherDepartmentTitle,\n                        otherRequests = entry.otherRequests\n                    )\n                }\n            }\n        }\n        val result = ArrayList<DayListEntry>(7)\n        var cur = weekMonday\n        while (!cur.isAfter(weekSunday)) {\n            result.add(\n                byDate[cur] ?: DayListEntry(\n                    date = cur,\n                    weekLabel = "",\n                    shifts = emptyList(),\n                    absences = emptyList(),\n                    comments = emptyList(),\n                    otherDepartmentTitle = "",\n                    otherRequests = emptyList()\n                )\n            )\n            cur = cur.plusDays(1)\n        }\n        result\n    }'

SHIFTS_LIST_SHEET_KT = '    private fun showSurroundingDaysListSheet(initialDate: LocalDate) {\n        val en = DemoModeHelper.isEnglish(context)\n        val accentHex = UiStyleHelper.accentHex(context)\n        val accentColor = Color.parseColor(accentHex)\n        val cardHex = UiStyleHelper.cardHex(context)\n        val altBg = UiStyleHelper.cardAltHex(context)\n        val btnBg = UiStyleHelper.headerCellHex(context)\n        val primaryColor = Color.parseColor(UiStyleHelper.textPrimaryHex(context))\n        val softColor = Color.parseColor(UiStyleHelper.textSoftHex(context))\n        val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(context))\n        val holidayColor = Color.parseColor(UiStyleHelper.holidayTextHex(context))\n        val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)\n        val morningRgb = prefs.getInt("color_morning_rgb", SettingsDialogHelper.DEFAULT_MORNING_RGB)\n        val eveningRgb = prefs.getInt("color_evening_rgb", SettingsDialogHelper.DEFAULT_EVENING_RGB)\n        val nightRgb = prefs.getInt("color_night_rgb", SettingsDialogHelper.DEFAULT_NIGHT_RGB)\n        val showHolidays = prefs.getBoolean("show_finnish_holidays", true)\n\n        val screenH = resources.displayMetrics.heightPixels\n        val listMaxH = (screenH * 0.66f).toInt().coerceAtLeast(dp(340))\n\n        val root = LinearLayout(context).apply {\n            orientation = VERTICAL\n            setPadding(dp(18), dp(2), dp(18), dp(6))\n        }\n\n        root.addView(\n            TextView(context).apply {\n                text = if (en) "WEEKLY LIST (MON–SUN)" else "VIIKKOLUETTELO (MA–SU)"\n                setTextColor(accentColor)\n                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)\n                setTypeface(null, Typeface.BOLD)\n                letterSpacing = 0.06f\n            }\n        )\n        val initMonday = initialDate.with(DayOfWeek.MONDAY)\n        val initSunday = initMonday.plusDays(6)\n        val headerTitleTv = TextView(context).apply {\n            text = "${initMonday.format(FMT_SHORT_DATE)}–${initSunday.format(FMT_DATE_SINGLE)}"\n            setTextColor(primaryColor)\n            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)\n            setTypeface(null, Typeface.BOLD)\n            setPadding(0, dp(2), 0, dp(10))\n            UiStyleHelper.applyTabularNums(this)\n        }\n        root.addView(headerTitleTv)\n\n        val rangeNavRow = LinearLayout(context).apply {\n            orientation = HORIZONTAL\n            gravity = Gravity.CENTER_VERTICAL\n        }\n        val btnEarlier = Button(context).apply {\n            text = if (en) "← Prev week" else "← Edellinen viikko"\n            isAllCaps = false\n            setTextColor(softColor)\n            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n            setTypeface(null, Typeface.BOLD)\n            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)\n            setPadding(dp(8), dp(4), dp(8), dp(4))\n            minHeight = 0\n            minimumHeight = dp(36)\n        }\n        val btnLater = Button(context).apply {\n            text = if (en) "Next week →" else "Seuraava viikko →"\n            isAllCaps = false\n            setTextColor(softColor)\n            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n            setTypeface(null, Typeface.BOLD)\n            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)\n            setPadding(dp(8), dp(4), dp(8), dp(4))\n            minHeight = 0\n            minimumHeight = dp(36)\n        }\n        rangeNavRow.addView(btnEarlier, LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(8) })\n        rangeNavRow.addView(btnLater, LayoutParams(0, dp(36), 1f))\n        root.addView(\n            rangeNavRow,\n            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) }\n        )\n\n        val listScroll = ScrollView(context).apply {\n            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS\n        }\n        val itemsHost = LinearLayout(context).apply {\n            orientation = VERTICAL\n        }\n        listScroll.addView(\n            itemsHost,\n            FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)\n        )\n        root.addView(listScroll, LayoutParams(LayoutParams.MATCH_PARENT, listMaxH))\n\n        val dialog = UiStyleHelper.createBottomSheetDialog(\n            context = context,\n            contentView = root,\n            accentHex = accentHex,\n            wrapInScrollView = false,\n            dragHeaderExtraPx = dp(64),\n            canChildScrollUp = { listScroll.scrollY > 0 }\n        )\n\n        root.addView(\n            createDialogCloseButton(en) { dialog.dismiss() },\n            LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) }\n        )\n        dialog.show()\n\n        var activeAnchor = initialDate\n        var activeJob: Job? = null\n        val weekFields = java.time.temporal.WeekFields.ISO\n\n        fun renderEntries(entries: List<DayListEntry>, focusDate: LocalDate?) {\n            itemsHost.removeAllViews()\n            var targetView: View? = null\n\n            for (entry in entries) {\n                val isSelectedDay = entry.date == focusDate\n                val dayCard = LinearLayout(context).apply {\n                    orientation = VERTICAL\n                    background = if (isSelectedDay) {\n                        UiStyleHelper.cardCornerAccentBg(\n                            context = context,\n                            fillHex = cardHex,\n                            radiusDp = 14f,\n                            accentHex = accentHex,\n                            strong = true\n                        )\n                    } else {\n                        UiStyleHelper.hairlineBg(context, altBg, 14f)\n                    }\n                    setPadding(dp(13), dp(11), dp(13), dp(11))\n                }\n                if (entry.date == focusDate) {\n                    targetView = dayCard\n                }\n\n                val dow = (if (en) EN_WEEKDAYS else FI_WEEKDAYS)[entry.date.dayOfWeek.value - 1]\n                val holiday = if (showHolidays) FinnishHolidays.getHolidayName(entry.date, en) else null\n\n                val dayHeaderRow = LinearLayout(context).apply {\n                    orientation = HORIZONTAL\n                    gravity = Gravity.CENTER_VERTICAL\n                }\n                dayHeaderRow.addView(\n                    TextView(context).apply {\n                        text = "$dow ${entry.date.format(FMT_SHORT_DATE)}"\n                        setTextColor(if (isSelectedDay) accentColor else primaryColor)\n                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)\n                        setTypeface(null, Typeface.BOLD)\n                        UiStyleHelper.applyTabularNums(this)\n                    }\n                )\n                if (holiday != null) {\n                    dayHeaderRow.addView(\n                        TextView(context).apply {\n                            text = holiday\n                            setTextColor(holidayColor)\n                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)\n                            setTypeface(null, Typeface.BOLD)\n                            setPadding(dp(8), 0, 0, 0)\n                        },\n                        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)\n                    )\n                }\n                dayCard.addView(dayHeaderRow)\n\n                var dayHasContent = false\n                for (sh in entry.shifts) {\n                    dayHasContent = true\n                    val bgRgb = pickShiftRgb(sh, morningRgb, eveningRgb, nightRgb)\n                    val fgCol = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)\n                    val locClean = sh.location.replace(Regex("^\\\\d+\\\\s*"), "").trim()\n                    val detailLine = listOf(\n                        "${sh.startText}–${sh.endText}",\n                        locClean,\n                        listOf(sh.shiftName, sh.role).filter { it.isNotBlank() }.joinToString(" • ")\n                    ).filter { it.isNotBlank() }.joinToString(" • ")\n\n                    dayCard.addView(\n                        TextView(context).apply {\n                            text = detailLine\n                            setTextColor(fgCol)\n                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n                            setTypeface(null, Typeface.BOLD)\n                            background = UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 8f)\n                            setPadding(dp(10), dp(6), dp(10), dp(6))\n                            UiStyleHelper.applyTabularNums(this)\n                        },\n                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }\n                    )\n                }\n\n                for (absItem in entry.absences) {\n                    dayHasContent = true\n                    val (abBg, abBd, abFg) = when (absItem.kind) {\n                        "sick" -> UiStyleHelper.negativeColors(context)\n                        "vacation" -> UiStyleHelper.positiveColors(context)\n                        else -> UiStyleHelper.infoColors(context)\n                    }\n                    dayCard.addView(\n                        TextView(context).apply {\n                            text = absItem.title\n                            setTextColor(Color.parseColor(abFg))\n                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n                            setTypeface(null, Typeface.BOLD)\n                            background = UiStyleHelper.hairlineBg(context, abBg, 8f, abBd)\n                            setPadding(dp(10), dp(6), dp(10), dp(6))\n                        },\n                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }\n                    )\n                }\n\n                if (entry.comments.isNotEmpty()) {\n                    dayHasContent = true\n                    val (cBg, cBd, cFg) = UiStyleHelper.commentColors(context)\n                    dayCard.addView(\n                        TextView(context).apply {\n                            text = (if (en) "Note: " else "Huomio: ") + entry.comments.joinToString("; ")\n                            setTextColor(Color.parseColor(cFg))\n                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)\n                            background = UiStyleHelper.hairlineBg(context, cBg, 8f, cBd)\n                            setPadding(dp(10), dp(6), dp(10), dp(6))\n                        },\n                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }\n                    )\n                }\n\n                if (entry.otherRequests.isNotEmpty()) {\n                    dayHasContent = true\n                    val (rBg, rBd, rFg) = UiStyleHelper.requestColors(context)\n                    val reqSub = LinearLayout(context).apply {\n                        orientation = VERTICAL\n                        setPadding(0, dp(6), 0, 0)\n                    }\n                    if (entry.otherDepartmentTitle.isNotEmpty()) {\n                        reqSub.addView(\n                            TextView(context).apply {\n                                text = entry.otherDepartmentTitle\n                                setTextColor(mutedColor)\n                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)\n                                setTypeface(null, Typeface.BOLD)\n                                setPadding(0, 0, 0, dp(4))\n                            }\n                        )\n                    }\n                    for (oReq in entry.otherRequests) {\n                        val rRow = LinearLayout(context).apply {\n                            orientation = HORIZONTAL\n                            gravity = Gravity.CENTER_VERTICAL\n                            background = UiStyleHelper.rippleHairlineBg(context, rBg, 8f, strokeHex = rBd)\n                            setPadding(dp(10), dp(6), dp(10), dp(6))\n                            setOnClickListener {\n                                UiStyleHelper.performTickHaptic(it)\n                                dialog.dismiss()\n                                onOpenRequestSheet(entry.date, oReq.requestTypeId, oReq.typeName)\n                            }\n                        }\n                        rRow.addView(\n                            TextView(context).apply {\n                                text = oReq.typeName\n                                setTextColor(Color.parseColor(rFg))\n                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n                                setTypeface(null, Typeface.BOLD)\n                            },\n                            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)\n                        )\n                        rRow.addView(\n                            TextView(context).apply {\n                                text = oReq.count.toString()\n                                setTextColor(Color.parseColor(rFg))\n                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)\n                                setTypeface(null, Typeface.BOLD)\n                                UiStyleHelper.applyTabularNums(this)\n                            }\n                        )\n                        reqSub.addView(\n                            rRow,\n                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) }\n                        )\n                    }\n                    dayCard.addView(reqSub)\n                }\n\n                if (entry.shifts.isEmpty() && entry.otherRequests.isEmpty()) {\n                    dayCard.addView(\n                        TextView(context).apply {\n                            text = if (en) "No shifts or requests" else "Ei vuoroja tai toiveita"\n                            setTextColor(mutedColor)\n                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n                            setPadding(0, dp(4), 0, 0)\n                        }\n                    )\n                } else if (!dayHasContent) {\n                    dayCard.addView(\n                        TextView(context).apply {\n                            text = if (en) "No scheduled shifts" else "Ei merkittyjä vuoroja"\n                            setTextColor(mutedColor)\n                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n                            setPadding(0, dp(4), 0, 0)\n                        }\n                    )\n                }\n\n                itemsHost.addView(\n                    dayCard,\n                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }\n                )\n            }\n\n            if (targetView != null) {\n                listScroll.post {\n                    if (dialog.isShowing) {\n                        val yPos = (targetView.top - dp(8)).coerceAtLeast(0)\n                        listScroll.scrollTo(0, yPos)\n                    }\n                }\n            }\n        }\n\n        fun loadWeek(targetAnchor: LocalDate, scrollToDate: LocalDate?) {\n            activeAnchor = targetAnchor\n            val wkMon = targetAnchor.with(DayOfWeek.MONDAY)\n            val wkSun = wkMon.plusDays(6)\n            val wkNum = wkMon.get(weekFields.weekOfWeekBasedYear())\n            val wkPrefix = if (en) "Wk $wkNum" else "Vk $wkNum"\n            headerTitleTv.text = "$wkPrefix • ${wkMon.format(FMT_SHORT_DATE)}–${wkSun.format(FMT_DATE_SINGLE)}"\n\n            itemsHost.removeAllViews()\n            itemsHost.addView(\n                ProgressBar(context).apply {\n                    isIndeterminate = true\n                    indeterminateTintList = ColorStateList.valueOf(accentColor)\n                    setPadding(0, dp(24), 0, dp(24))\n                },\n                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {\n                    gravity = Gravity.CENTER_HORIZONTAL\n                }\n            )\n            activeJob?.cancel()\n            activeJob = scope.launch {\n                val list = NumeronApiClient.fetchDayListEntries(context, targetAnchor)\n                if (dialog.isShowing && activeAnchor == targetAnchor) {\n                    renderEntries(list, scrollToDate)\n                }\n            }\n        }\n\n        btnEarlier.setOnClickListener {\n            UiStyleHelper.performTickHaptic(it)\n            loadWeek(activeAnchor.minusWeeks(1), scrollToDate = null)\n        }\n        btnLater.setOnClickListener {\n            UiStyleHelper.performTickHaptic(it)\n            loadWeek(activeAnchor.plusWeeks(1), scrollToDate = null)\n        }\n\n        loadWeek(initialDate, scrollToDate = initialDate)\n    }'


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
    newline = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), newline


def write_text_keep_nl(path: Path, content: str, newline: str) -> None:
    normalized = content.replace("\r\n", "\n")
    if newline == "\r\n":
        normalized = normalized.replace("\n", "\r\n")
    path.write_bytes(normalized.encode("utf-8"))


def replace_once(content: str, old: str, new: str, label: str) -> str:
    if new and new in content:
        print(f"  [OK - jo sovellettu] {label}")
        return content
    if old in content:
        print(f"  [PÄIVITETTY] {label}")
        return content.replace(old, new, 1)
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return content


def patch_numeron_parser(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_day_details = """data class DayListDetails(
    val comments: List<String>,
    val otherDepartmentTitle: String,
    val otherRequests: List<OtherEmployeeRequestCount>
)"""
    text = replace_once(text, old_day_details, old_day_details + "\n\n" + PARSER_ADD_KT, "NumeronParser: DayListEntry-malli")

    old_fetch_comments = """    fun fetchDayComments(baseUrl: String, cookieHeader: String?, date: LocalDate): String? {
        val details = fetchDayDetails(baseUrl, cookieHeader, date) ?: return null
        return if (details.comments.isEmpty()) null else details.comments.joinToString("\\n")
    }"""
    if "fun parseDayListRangeHtml(" in text and PARSER_RANGE_METHODS_KT not in text:
        s_i = text.find("    fun parseDayListRangeHtml(")
        e_i = text.find("    fun formatShiftBannerLines(", s_i)
        if s_i != -1 and e_i != -1:
            text = text[:s_i] + PARSER_RANGE_METHODS_KT + "\n\n" + text[e_i:]
            print("  [PÄIVITETTY] NumeronParser: päivitetty parseDayListRangeHtml & fetchDayListRange (ma-su)")
    else:
        text = replace_once(text, old_fetch_comments, old_fetch_comments + "\n\n" + PARSER_RANGE_METHODS_KT, "NumeronParser: parseDayListRangeHtml & fetchDayListRange")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_numeron_api_client(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "import java.time.DayOfWeek\n" not in text:
        text = replace_once(
            text,
            "import java.time.LocalDate\n",
            "import java.time.DayOfWeek\nimport java.time.LocalDate\n",
            "NumeronApiClient: DayOfWeek-import",
        )
    else:
        print("  [OK - jo sovellettu] NumeronApiClient: DayOfWeek-import")

    old_marker = """    suspend fun fetchMonthCalendarHtml(context: Context, year: Int, month: Int): String? ="""
    if "suspend fun fetchDayListEntries(" not in text:
        text = replace_once(text, old_marker, API_DAY_LIST_KT + "\n\n" + old_marker, "NumeronApiClient: fetchDayListEntries()")
    elif API_DAY_LIST_KT not in text:
        s_i = text.find("    suspend fun fetchDayListEntries(")
        e_i = text.find(old_marker, s_i)
        if s_i != -1 and e_i != -1:
            text = text[:s_i] + API_DAY_LIST_KT + "\n\n" + text[e_i:]
            print("  [PÄIVITETTY] NumeronApiClient: päivitetty fetchDayListEntries (ma-su)")
    else:
        print("  [OK - jo sovellettu] NumeronApiClient: fetchDayListEntries()")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_btn_field = """    private val btnShare: Button
    private val btnSearch: ImageButton"""
    new_btn_field = """    private val btnShare: Button
    private val btnList: Button
    private val btnSearch: ImageButton"""
    text = replace_once(text, old_btn_field, new_btn_field, "NativeShiftsView: btnList-kenttä")

    old_share_add = """        actionRow.addView(
            btnShare,
            LayoutParams(LayoutParams.WRAP_CONTENT, dp(32)).apply {
                marginStart = dp(6)
            }
        )"""
    new_share_add = old_share_add + """

        btnList = Button(context).apply {
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(10), dp(2), dp(12), dp(2))
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = dp(32)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val anchor = if (YearMonth.now() == displayedMonth) LocalDate.now() else displayedMonth.atDay(1)
                showSurroundingDaysListSheet(anchor)
            }
        }
        actionRow.addView(
            btnList,
            LayoutParams(LayoutParams.WRAP_CONTENT, dp(32)).apply {
                marginStart = dp(6)
            }
        )"""
    text = replace_once(text, old_share_add, new_share_add, "NativeShiftsView: btnList toimintoriville")

    old_theme_share = """        btnShare.background = UiStyleHelper.rippleHairlineBg(context, chipBg, 99f, strokeHex = null)"""
    new_theme_share = old_theme_share + """
        btnList.setTextColor(softColor)
        btnList.background = UiStyleHelper.rippleHairlineBg(context, chipBg, 99f, strokeHex = null)"""
    text = replace_once(text, old_theme_share, new_theme_share, "NativeShiftsView: btnList teemavärit")

    old_loc_labels = """        txtSummaryHint.text = if (en) "Allowances" else "Lisät" """.rstrip()
    new_loc_labels = old_loc_labels + "\n        btnList.text = if (en) \"List\" else \"Lista\""
    text = replace_once(text, old_loc_labels, new_loc_labels, "NativeShiftsView: btnList kieliteksti")

    old_add_req_call = """        root.addView(btnAddReq, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)))"""
    new_add_req_call = """        val btnShowDay = Button(context).apply {
            text = if (en) "Show day" else "Näytä päivä"
            isAllCaps = false
            setTextColor(Color.parseColor(UiStyleHelper.textSoftHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                dialog.dismiss()
                showSurroundingDaysListSheet(date)
            }
        }
        val dayActionRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
        }
        dayActionRow.addView(btnAddReq, LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
        dayActionRow.addView(btnShowDay, LayoutParams(0, dp(44), 1f))
        root.addView(dayActionRow, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)))"""
    text = replace_once(text, old_add_req_call, new_add_req_call, "NativeShiftsView: Näytä päivä -nappi päiväkorttiin")

    old_pick_fn = """    private fun pickShiftRgb("""
    if "private fun showSurroundingDaysListSheet(" not in text:
        text = replace_once(text, old_pick_fn, SHIFTS_LIST_SHEET_KT + "\n\n" + old_pick_fn, "NativeShiftsView: showSurroundingDaysListSheet()")
    elif SHIFTS_LIST_SHEET_KT not in text:
        s_i = text.find("    private fun showSurroundingDaysListSheet(")
        e_i = text.find(old_pick_fn, s_i)
        if s_i != -1 and e_i != -1:
            text = text[:s_i] + SHIFTS_LIST_SHEET_KT + "\n\n" + text[e_i:]
            print("  [PÄIVITETTY] NativeShiftsView: päivitetty showSurroundingDaysListSheet (ma-su)")
    else:
        print("  [OK - jo sovellettu] NativeShiftsView: showSurroundingDaysListSheet()")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_build_gradle(path: Path, should_bump: bool) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if should_bump:
        m_code = re.search(r"versionCode\s*=\s*(\d+)", text)
        if m_code:
            old_code = int(m_code.group(1))
            new_code = old_code + 1
            text = text[:m_code.start()] + f"versionCode = {new_code}" + text[m_code.end():]
            print(f"  [PÄIVITETTY] versionCode {old_code} -> {new_code}")

        m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
        if m_name:
            maj, minor, patch_num = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
            old_name = f"{maj}.{minor}.{patch_num}"
            new_name = f"{maj}.{minor}.{patch_num + 1}"
            text = text[:m_name.start()] + f'versionName = "{new_name}"' + text[m_name.end():]
            print(f'  [PÄIVITETTY] versionName "{old_name}" -> "{new_name}"')
    else:
        print("  [OK - jo sovellettu] versiota ei koroteta toistuvassa ajossa")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0
    missing = 0

    for filename, fn in [
        ("NumeronParser.kt", patch_numeron_parser),
        ("NumeronApiClient.kt", patch_numeron_api_client),
        ("NativeShiftsView.kt", patch_native_shifts_view),
    ]:
        fpath = find_file(filename)
        if fpath is None:
            print(f"[VIRHE] {filename} ei löytynyt!")
            missing += 1
            continue
        print(f"Käsitellään: {fpath}")
        if fn(fpath):
            changed += 1

    total_changed = changed
    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=(changed > 0)):
            total_changed += 1
    else:
        print("[EI LÖYTYNYT] build.gradle.kts")

    print(f"\nValmis! Muokattuja tiedostoja: {total_changed}.")
    return 1 if missing > 0 else 0


if __name__ == "__main__":
    sys.exit(main())
