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

PARSER_ADD_KT = """data class DayListEntry(
    val date: LocalDate,
    val weekLabel: String,
    val shifts: List<CalendarDisplayShift>,
    val absences: List<CalendarDisplayAbsence>,
    val comments: List<String>,
    val otherDepartmentTitle: String,
    val otherRequests: List<OtherEmployeeRequestCount>
)"""

PARSER_RANGE_METHODS_KT = """    fun parseDayListRangeHtml(listHtml: String): List<DayListEntry> {
        val doc = Jsoup.parse(listHtml)
        val entries = mutableListOf<DayListEntry>()
        var currentWeekLabel = ""

        for (el in doc.select(".schedule-week-separator, div.schedule-day-container[date]")) {
            if (el.hasClass("schedule-week-separator")) {
                currentWeekLabel = el.selectFirst(".schedule-week-separator-text")
                    ?.text()
                    ?.replace(WHITESPACE_REGEX, " ")
                    ?.trim()
                    .orEmpty()
                continue
            }

            val dateAttr = el.attr("date").trim()
            val dateParts = dateAttr.split("-")
            if (dateParts.size != 3) continue
            val month = dateParts[0].toIntOrNull() ?: continue
            val day = dateParts[1].toIntOrNull() ?: continue
            val year = dateParts[2].toIntOrNull() ?: continue
            val date = try {
                LocalDate.of(year, month, day)
            } catch (_: Exception) {
                continue
            }

            val shifts = mutableListOf<CalendarDisplayShift>()
            el.select(".schedule-item-container.schedule-item-work").forEach { wItem ->
                val timesText = wItem.selectFirst(".schedule-item-times")?.text()?.trim().orEmpty()
                val parsedTimes = parseShiftTimeRange(timesText)
                val rawHeading = wItem.selectFirst(".schedule-item-description-heading")
                    ?.text()
                    ?.replace(WHITESPACE_REGEX, " ")
                    ?.trim()
                    .orEmpty()
                val subHeading = wItem.selectFirst(".schedule-item-description-subheading")
                    ?.text()
                    ?.replace(WHITESPACE_REGEX, " ")
                    ?.trim()
                    .orEmpty()
                val parsedText = parseShiftText(rawHeading)
                val combinedRole = listOf(parsedText.role, subHeading)
                    .filter { it.isNotBlank() }
                    .distinctBy { it.lowercase() }
                    .joinToString(" • ")

                val (sText, eText, sMin, eMin) = if (parsedTimes != null) {
                    val (st, et) = parsedTimes
                    listOf(
                        String.format(Locale.US, "%d:%02d", st.hour, st.minute),
                        String.format(Locale.US, "%d:%02d", et.hour, et.minute),
                        st.hour * 60 + st.minute,
                        et.hour * 60 + et.minute
                    )
                } else {
                    listOf(timesText, "", 0, 0)
                }
                shifts.add(
                    CalendarDisplayShift(
                        startText = sText as String,
                        endText = eText as String,
                        startMinutes = sMin as Int,
                        endMinutes = eMin as Int,
                        location = parsedText.location,
                        shiftName = parsedText.shiftName,
                        role = combinedRole,
                        rawTitle = rawHeading
                    )
                )
            }

            val absences = mutableListOf<CalendarDisplayAbsence>()
            el.select(".schedule-item-container.schedule-item-absence").forEach { aItem ->
                val rawTitle = aItem.selectFirst(".schedule-item-description-heading")
                    ?.text()
                    ?.replace(LEADING_DIGITS_REGEX, "")
                    ?.replace(WHITESPACE_REGEX, " ")
                    ?.trim()
                    .orEmpty()
                if (rawTitle.isNotEmpty() && !isDisplayIgnoredAbsence(rawTitle)) {
                    val kind = classifyDisplayAbsence(rawTitle)
                    if (absences.none { it.title.equals(rawTitle, ignoreCase = true) }) {
                        absences.add(CalendarDisplayAbsence(rawTitle, kind, 1))
                    }
                }
            }

            val comments = mutableListOf<String>()
            el.select(".schedule-item-container.schedule-item-work .schedule-item-comment").forEach { cEl ->
                val cTxt = cEl.text().replace(WHITESPACE_REGEX, " ").trim()
                if (cTxt.isNotEmpty() && cTxt !in comments) {
                    comments.add(cTxt)
                }
            }

            var otherDeptTitle = ""
            val otherList = mutableListOf<OtherEmployeeRequestCount>()
            val summaryEl = el.selectFirst(".schedule-requests-summary")
            if (summaryEl != null) {
                val rawTitle = summaryEl.selectFirst(".requests-summary-title-text")
                    ?.text()
                    ?.replace(WHITESPACE_REGEX, " ")
                    ?.trim()
                    .orEmpty()
                otherDeptTitle = rawTitle.replace(DEPT_CODE_CLEAN_REGEX, "$1 ").trim()

                summaryEl.select(".request-summary-reqtype-container").forEach { rowEl ->
                    val typeName = rowEl.selectFirst(".request-summary-reqtype")
                        ?.text()
                        ?.replace(WHITESPACE_REGEX, " ")
                        ?.trim()
                        .orEmpty()
                    val countStr = rowEl.selectFirst(".request-summary-reqcount")
                        ?.text()
                        ?.replace(WHITESPACE_REGEX, "")
                        ?.trim()
                        .orEmpty()
                    val count = countStr.toIntOrNull() ?: 0
                    if (typeName.isNotEmpty() && count > 0) {
                        val btnOnclick = rowEl.selectFirst("button, a")?.attr("onclick").orEmpty()
                        val typeId = REQ_TYPE_ID_PARAM_REGEX.find(btnOnclick)?.groupValues?.getOrNull(1)?.toIntOrNull()
                        otherList.add(
                            OtherEmployeeRequestCount(
                                typeName = typeName,
                                count = count,
                                requestTypeId = typeId
                            )
                        )
                    }
                }
            }

            entries.add(
                DayListEntry(
                    date = date,
                    weekLabel = currentWeekLabel,
                    shifts = shifts,
                    absences = absences,
                    comments = comments,
                    otherDepartmentTitle = otherDeptTitle,
                    otherRequests = otherList
                )
            )
        }

        return entries.sortedBy { it.date }
    }

    fun fetchDayListRange(baseUrl: String, cookieHeader: String?, anchorDate: LocalDate): List<DayListEntry> {
        if (baseUrl.isBlank()) return emptyList()
        val sampleDates = listOf(
            anchorDate.minusWeeks(1),
            anchorDate,
            anchorDate.plusWeeks(1)
        )
        val tasks = sampleDates.map { d ->
            Callable {
                val html = fetchHtmlWithCookies(buildListUrl(baseUrl, d), cookieHeader)
                if (html != null) parseDayListRangeHtml(html) else emptyList()
            }
        }
        val byDate = LinkedHashMap<LocalDate, DayListEntry>()
        for (future in commentFetchPool.invokeAll(tasks)) {
            try {
                for (item in future.get()) {
                    byDate[item.date] = item
                }
            } catch (_: Exception) {
            }
        }
        return byDate.values.sortedBy { it.date }
    }"""

API_DAY_LIST_KT = """    suspend fun fetchDayListEntries(
        context: Context,
        anchorDate: LocalDate
    ): List<DayListEntry> = withContext(Dispatchers.IO) {
        val byDate = LinkedHashMap<LocalDate, DayListEntry>()

        // Täytetään ensin olemassa olevasta kuukausi-/vuorovälimuistista, jotta kaikki päivät näkyvät heti
        val monthsToCheck = listOf(
            YearMonth.from(anchorDate.minusWeeks(1)),
            YearMonth.from(anchorDate),
            YearMonth.from(anchorDate.plusWeeks(1))
        ).distinct()

        for (ym in monthsToCheck) {
            val monthData = loadMonthDisplayCache(context, ym.year, ym.monthValue)
                ?: CalendarSyncHelper.loadCachedShifts(context)?.let {
                    buildMonthDisplayFromCachedShifts(it, ym.year, ym.monthValue)
                }
            if (monthData != null) {
                for ((d, day) in monthData.days) {
                    if (!d.isBefore(anchorDate.minusDays(7)) && !d.isAfter(anchorDate.plusDays(14))) {
                        byDate[d] = DayListEntry(
                            date = d,
                            weekLabel = "",
                            shifts = day.shifts,
                            absences = day.absences,
                            comments = emptyList(),
                            otherDepartmentTitle = "",
                            otherRequests = emptyList()
                        )
                    }
                }
            }
        }

        if (!DemoModeHelper.isDemoEnabled(context)) {
            val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
            if (baseUrl.isNotBlank() && !BackgroundAuthHelper.isCredentialBlocked(context)) {
                var cookies = SessionCookieStore.getCookieHeader(context, baseUrl)
                var liveEntries = NumeronParser.fetchDayListRange(baseUrl, cookies, anchorDate)
                if (liveEntries.isEmpty() && BackgroundAuthHelper.ensureAuthenticatedSession(context, forceRefresh = true)) {
                    cookies = SessionCookieStore.getCookieHeader(context, baseUrl)
                    liveEntries = NumeronParser.fetchDayListRange(baseUrl, cookies, anchorDate)
                }
                for (entry in liveEntries) {
                    val prev = byDate[entry.date]
                    byDate[entry.date] = DayListEntry(
                        date = entry.date,
                        weekLabel = entry.weekLabel,
                        shifts = entry.shifts.ifEmpty { prev?.shifts.orEmpty() },
                        absences = entry.absences.ifEmpty { prev?.absences.orEmpty() },
                        comments = entry.comments,
                        otherDepartmentTitle = entry.otherDepartmentTitle,
                        otherRequests = entry.otherRequests
                    )
                }
            }
        }

        val startRange = anchorDate.minusDays(3)
        val endRange = anchorDate.plusDays(10)
        val result = ArrayList<DayListEntry>()
        var cur = startRange
        while (!cur.isAfter(endRange)) {
            result.add(
                byDate[cur] ?: DayListEntry(
                    date = cur,
                    weekLabel = "",
                    shifts = emptyList(),
                    absences = emptyList(),
                    comments = emptyList(),
                    otherDepartmentTitle = "",
                    otherRequests = emptyList()
                )
            )
            cur = cur.plusDays(1)
        }
        result
    }"""

SHIFTS_LIST_SHEET_KT = """    private fun showSurroundingDaysListSheet(initialDate: LocalDate) {
        val en = DemoModeHelper.isEnglish(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = Color.parseColor(accentHex)
        val cardHex = UiStyleHelper.cardHex(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val btnBg = UiStyleHelper.headerCellHex(context)
        val primaryColor = Color.parseColor(UiStyleHelper.textPrimaryHex(context))
        val softColor = Color.parseColor(UiStyleHelper.textSoftHex(context))
        val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(context))
        val holidayColor = Color.parseColor(UiStyleHelper.holidayTextHex(context))
        val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
        val morningRgb = prefs.getInt("color_morning_rgb", SettingsDialogHelper.DEFAULT_MORNING_RGB)
        val eveningRgb = prefs.getInt("color_evening_rgb", SettingsDialogHelper.DEFAULT_EVENING_RGB)
        val nightRgb = prefs.getInt("color_night_rgb", SettingsDialogHelper.DEFAULT_NIGHT_RGB)
        val showHolidays = prefs.getBoolean("show_finnish_holidays", true)

        val screenH = resources.displayMetrics.heightPixels
        val listMaxH = (screenH * 0.66f).toInt().coerceAtLeast(dp(340))

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(18), dp(2), dp(18), dp(6))
        }

        root.addView(
            TextView(context).apply {
                text = if (en) "SCHEDULE LIST" else "PÄIVÄLUETTELO"
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.06f
            }
        )
        val headerTitleTv = TextView(context).apply {
            text = "${initialDate.format(FMT_DATE_PADDED)} • ${if (en) "Surrounding days" else "Ympäröivät päivät"}"
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(2), 0, dp(10))
            UiStyleHelper.applyTabularNums(this)
        }
        root.addView(headerTitleTv)

        val rangeNavRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val btnEarlier = Button(context).apply {
            text = if (en) "← Earlier days" else "← Aikaisemmat"
            isAllCaps = false
            setTextColor(softColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            minHeight = 0
            minimumHeight = dp(36)
        }
        val btnLater = Button(context).apply {
            text = if (en) "Later days →" else "Seuraavat →"
            isAllCaps = false
            setTextColor(softColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            minHeight = 0
            minimumHeight = dp(36)
        }
        rangeNavRow.addView(btnEarlier, LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(8) })
        rangeNavRow.addView(btnLater, LayoutParams(0, dp(36), 1f))
        root.addView(
            rangeNavRow,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) }
        )

        val listScroll = ScrollView(context).apply {
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        val itemsHost = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        listScroll.addView(
            itemsHost,
            FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )
        root.addView(listScroll, LayoutParams(LayoutParams.MATCH_PARENT, listMaxH))

        val dialog = UiStyleHelper.createBottomSheetDialog(
            context = context,
            contentView = root,
            accentHex = accentHex,
            wrapInScrollView = false,
            dragHeaderExtraPx = dp(64),
            canChildScrollUp = { listScroll.scrollY > 0 }
        )

        root.addView(
            createDialogCloseButton(en) { dialog.dismiss() },
            LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) }
        )
        dialog.show()

        var activeAnchor = initialDate
        var activeJob: Job? = null

        fun renderEntries(entries: List<DayListEntry>, scrollToDate: LocalDate?) {
            itemsHost.removeAllViews()
            var targetView: View? = null
            var lastWeek = ""
            val weekFields = java.time.temporal.WeekFields.ISO

            for (entry in entries) {
                val wkStr = entry.weekLabel.ifEmpty {
                    val wn = entry.date.get(weekFields.weekOfWeekBasedYear())
                    if (en) "Week $wn" else "Viikko $wn"
                }
                if (wkStr != lastWeek) {
                    lastWeek = wkStr
                    itemsHost.addView(
                        TextView(context).apply {
                            text = wkStr.uppercase()
                            setTextColor(accentColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            setTypeface(null, Typeface.BOLD)
                            letterSpacing = 0.05f
                            setPadding(dp(2), dp(6), dp(2), dp(4))
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                }

                val isSelectedDay = entry.date == scrollToDate
                val dayCard = LinearLayout(context).apply {
                    orientation = VERTICAL
                    background = if (isSelectedDay) {
                        UiStyleHelper.cardCornerAccentBg(
                            context = context,
                            fillHex = cardHex,
                            radiusDp = 14f,
                            accentHex = accentHex,
                            strong = true
                        )
                    } else {
                        UiStyleHelper.hairlineBg(context, altBg, 14f)
                    }
                    setPadding(dp(13), dp(11), dp(13), dp(11))
                }
                if (entry.date == scrollToDate) {
                    targetView = dayCard
                }

                val dow = (if (en) EN_WEEKDAYS else FI_WEEKDAYS)[entry.date.dayOfWeek.value - 1]
                val holiday = if (showHolidays) FinnishHolidays.getHolidayName(entry.date, en) else null

                val dayHeaderRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                dayHeaderRow.addView(
                    TextView(context).apply {
                        text = "$dow ${entry.date.format(FMT_SHORT_DATE)}"
                        setTextColor(if (isSelectedDay) accentColor else primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setTypeface(null, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                if (holiday != null) {
                    dayHeaderRow.addView(
                        TextView(context).apply {
                            text = holiday
                            setTextColor(holidayColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setTypeface(null, Typeface.BOLD)
                            setPadding(dp(8), 0, 0, 0)
                        },
                        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                    )
                }
                dayCard.addView(dayHeaderRow)

                var dayHasContent = false
                for (sh in entry.shifts) {
                    dayHasContent = true
                    val bgRgb = pickShiftRgb(sh, morningRgb, eveningRgb, nightRgb)
                    val fgCol = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)
                    val locClean = sh.location.replace(Regex("^\\\\d+\\\\s*"), "").trim()
                    val detailLine = listOf(
                        "${sh.startText}–${sh.endText}",
                        locClean,
                        listOf(sh.shiftName, sh.role).filter { it.isNotBlank() }.joinToString(" • ")
                    ).filter { it.isNotBlank() }.joinToString(" • ")

                    dayCard.addView(
                        TextView(context).apply {
                            text = detailLine
                            setTextColor(fgCol)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setTypeface(null, Typeface.BOLD)
                            background = UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 8f)
                            setPadding(dp(10), dp(6), dp(10), dp(6))
                            UiStyleHelper.applyTabularNums(this)
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                    )
                }

                for (absItem in entry.absences) {
                    dayHasContent = true
                    val (abBg, abBd, abFg) = when (absItem.kind) {
                        "sick" -> UiStyleHelper.negativeColors(context)
                        "vacation" -> UiStyleHelper.positiveColors(context)
                        else -> UiStyleHelper.infoColors(context)
                    }
                    dayCard.addView(
                        TextView(context).apply {
                            text = absItem.title
                            setTextColor(Color.parseColor(abFg))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setTypeface(null, Typeface.BOLD)
                            background = UiStyleHelper.hairlineBg(context, abBg, 8f, abBd)
                            setPadding(dp(10), dp(6), dp(10), dp(6))
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                    )
                }

                if (entry.comments.isNotEmpty()) {
                    dayHasContent = true
                    val (cBg, cBd, cFg) = UiStyleHelper.commentColors(context)
                    dayCard.addView(
                        TextView(context).apply {
                            text = (if (en) "Note: " else "Huomio: ") + entry.comments.joinToString("; ")
                            setTextColor(Color.parseColor(cFg))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            background = UiStyleHelper.hairlineBg(context, cBg, 8f, cBd)
                            setPadding(dp(10), dp(6), dp(10), dp(6))
                        },
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                    )
                }

                if (entry.otherRequests.isNotEmpty()) {
                    dayHasContent = true
                    val (rBg, rBd, rFg) = UiStyleHelper.requestColors(context)
                    val reqSub = LinearLayout(context).apply {
                        orientation = VERTICAL
                        setPadding(0, dp(6), 0, 0)
                    }
                    if (entry.otherDepartmentTitle.isNotEmpty()) {
                        reqSub.addView(
                            TextView(context).apply {
                                text = entry.otherDepartmentTitle
                                setTextColor(mutedColor)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                                setTypeface(null, Typeface.BOLD)
                                setPadding(0, 0, 0, dp(4))
                            }
                        )
                    }
                    for (oReq in entry.otherRequests) {
                        val rRow = LinearLayout(context).apply {
                            orientation = HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            background = UiStyleHelper.rippleHairlineBg(context, rBg, 8f, strokeHex = rBd)
                            setPadding(dp(10), dp(6), dp(10), dp(6))
                            setOnClickListener {
                                UiStyleHelper.performTickHaptic(it)
                                dialog.dismiss()
                                onOpenRequestSheet(entry.date, oReq.requestTypeId, oReq.typeName)
                            }
                        }
                        rRow.addView(
                            TextView(context).apply {
                                text = oReq.typeName
                                setTextColor(Color.parseColor(rFg))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                                setTypeface(null, Typeface.BOLD)
                            },
                            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                        )
                        rRow.addView(
                            TextView(context).apply {
                                text = oReq.count.toString()
                                setTextColor(Color.parseColor(rFg))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                                setTypeface(null, Typeface.BOLD)
                                UiStyleHelper.applyTabularNums(this)
                            }
                        )
                        reqSub.addView(
                            rRow,
                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) }
                        )
                    }
                    dayCard.addView(reqSub)
                }

                if (!dayHasContent) {
                    dayCard.addView(
                        TextView(context).apply {
                            text = if (en) "No scheduled shifts" else "Ei merkittyjä vuoroja"
                            setTextColor(mutedColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setPadding(0, dp(4), 0, 0)
                        }
                    )
                }

                itemsHost.addView(
                    dayCard,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }
                )
            }

            if (targetView != null) {
                listScroll.post {
                    if (dialog.isShowing) {
                        val yPos = (targetView.top - dp(8)).coerceAtLeast(0)
                        listScroll.smoothScrollTo(0, yPos)
                    }
                }
            }
        }

        fun loadRange(targetAnchor: LocalDate) {
            activeAnchor = targetAnchor
            headerTitleTv.text = "${targetAnchor.format(FMT_DATE_PADDED)} • ${if (en) "Surrounding days" else "Ympäröivät päivät"}"
            itemsHost.removeAllViews()
            itemsHost.addView(
                ProgressBar(context).apply {
                    isIndeterminate = true
                    indeterminateTintList = ColorStateList.valueOf(accentColor)
                    setPadding(0, dp(24), 0, dp(24))
                },
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
            )
            activeJob?.cancel()
            activeJob = scope.launch {
                val list = NumeronApiClient.fetchDayListEntries(context, targetAnchor)
                if (dialog.isShowing && activeAnchor == targetAnchor) {
                    renderEntries(list, targetAnchor)
                }
            }
        }

        btnEarlier.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            loadRange(activeAnchor.minusWeeks(2))
        }
        btnLater.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            loadRange(activeAnchor.plusWeeks(2))
        }

        loadRange(initialDate)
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
    text = replace_once(text, old_fetch_comments, old_fetch_comments + "\n\n" + PARSER_RANGE_METHODS_KT, "NumeronParser: parseDayListRangeHtml & fetchDayListRange")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_numeron_api_client(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_marker = """    suspend fun fetchMonthCalendarHtml(context: Context, year: Int, month: Int): String? ="""
    if "suspend fun fetchDayListEntries(" not in text:
        text = replace_once(text, old_marker, API_DAY_LIST_KT + "\n\n" + old_marker, "NumeronApiClient: fetchDayListEntries()")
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
