#!/usr/bin/env python3
# Numeron Vuorovahti – Idempotentti patch.py:
# - Värikoodaa jakson ja kuukauden koosteiden ("Esitetyt toiveet ja tila") toiverivit tilakoodin mukaan
# - Lisää toiverivin oikeaan reunaan ">"-merkin ja avaa toivetta klikkaamalla kyseisen päivän
#   tai viikon kortin niin, että takaisin-näppäimellä tai sulkemalla palataan lähtökorttiin
# - Korottaa versionCode +1 ja versionName +1 app/build.gradle.kts-tiedostossa vain muutosten yhteydessä

import re
import sys
from pathlib import Path

OLD_SSCH_SIG = (
    "    fun buildRequestsSummaryCardView(\n"
    "        context: Context,\n"
    "        rangeStart: LocalDate,\n"
    "        rangeEnd: LocalDate,\n"
    "        combinedMap: Map<LocalDate, CalendarDisplayDay>,\n"
    "        en: Boolean\n"
    "    ): LinearLayout? {"
)
NEW_SSCH_SIG = (
    "    fun buildRequestsSummaryCardView(\n"
    "        context: Context,\n"
    "        rangeStart: LocalDate,\n"
    "        rangeEnd: LocalDate,\n"
    "        combinedMap: Map<LocalDate, CalendarDisplayDay>,\n"
    "        en: Boolean,\n"
    "        onRequestClick: ((LocalDate, LocalDate?) -> Unit)? = null\n"
    "    ): LinearLayout? {"
)

OLD_SSCH_ENTRY = (
    "        data class RangeReqEntry(\n"
    "            val label: String,\n"
    "            val detail: String\n"
    "        )\n\n"
    "        val entries = mutableListOf<RangeReqEntry>()\n\n"
    "        for (item in overlappingCached) {\n"
    "            val fromD = item.dateFrom ?: continue\n"
    "            val toD = item.dateTo ?: fromD\n"
    "            val clampedStart = if (fromD.isBefore(rangeStart)) rangeStart else fromD\n"
    "            val clampedEnd = if (toD.isAfter(rangeEnd)) rangeEnd else toD\n"
    "            val dateRangeStr = if (clampedStart == clampedEnd) {\n"
    "                clampedStart.format(FMT_SHORT_DATE)\n"
    "            } else {\n"
    '                "${clampedStart.format(FMT_SHORT_DATE)}–${clampedEnd.format(FMT_SHORT_DATE)}"\n'
    "            }\n"
    "            val timeStr = ShiftRequestsHelper.formatTimeRange(item)\n"
    "            val statusStr = ShiftRequestsHelper.resolveStatusLabel(item, en)\n"
    "            val detailParts = mutableListOf<String>()\n"
    "            if (timeStr.isNotEmpty()) detailParts.add(timeStr.trim())\n"
    "            if (statusStr.isNotEmpty()) detailParts.add(statusStr)\n\n"
    "            entries.add(\n"
    "                RangeReqEntry(\n"
    '                    label = "$dateRangeStr • ${item.type.ifBlank { if (en) "Request" else "Toive" }}",\n'
    '                    detail = detailParts.joinToString(" • ")\n'
    "                )\n"
    "            )\n"
    "        }\n\n"
    "        var d = rangeStart\n"
    "        while (!d.isAfter(rangeEnd)) {\n"
    "            val day = combinedMap[d]\n"
    "            day?.requests?.forEach { req ->\n"
    "                val alreadyInCached = overlappingCached.any { item ->\n"
    "                    val f = item.dateFrom ?: return@any false\n"
    "                    val t = item.dateTo ?: f\n"
    "                    !d.isBefore(f) && !d.isAfter(t) &&\n"
    "                        (req.title.contains(item.type, ignoreCase = true) || item.type.contains(req.title, ignoreCase = true))\n"
    "                }\n"
    "                if (!alreadyInCached) {\n"
    "                    entries.add(\n"
    "                        RangeReqEntry(\n"
    '                            label = "${d.format(FMT_SHORT_DATE)} • ${req.title}",\n'
    '                            detail = ""\n'
    "                        )\n"
    "                    )\n"
    "                }\n"
    "            }\n"
    "            d = d.plusDays(1)\n"
    "        }"
)
NEW_SSCH_ENTRY = (
    "        data class RangeReqEntry(\n"
    "            val label: String,\n"
    "            val detail: String,\n"
    "            val statusCode: Int? = null,\n"
    "            val targetDate: LocalDate,\n"
    "            val endDate: LocalDate? = null\n"
    "        )\n\n"
    "        val entries = mutableListOf<RangeReqEntry>()\n\n"
    "        for (item in overlappingCached) {\n"
    "            val fromD = item.dateFrom ?: continue\n"
    "            val toD = item.dateTo ?: fromD\n"
    "            val clampedStart = if (fromD.isBefore(rangeStart)) rangeStart else fromD\n"
    "            val clampedEnd = if (toD.isAfter(rangeEnd)) rangeEnd else toD\n"
    "            val dateRangeStr = if (clampedStart == clampedEnd) {\n"
    "                clampedStart.format(FMT_SHORT_DATE)\n"
    "            } else {\n"
    '                "${clampedStart.format(FMT_SHORT_DATE)}–${clampedEnd.format(FMT_SHORT_DATE)}"\n'
    "            }\n"
    "            val timeStr = ShiftRequestsHelper.formatTimeRange(item)\n"
    "            val statusStr = ShiftRequestsHelper.resolveStatusLabel(item, en)\n"
    "            val detailParts = mutableListOf<String>()\n"
    "            if (timeStr.isNotEmpty()) detailParts.add(timeStr.trim())\n"
    "            if (statusStr.isNotEmpty()) detailParts.add(statusStr)\n\n"
    "            entries.add(\n"
    "                RangeReqEntry(\n"
    '                    label = "$dateRangeStr • ${item.type.ifBlank { if (en) "Request" else "Toive" }}",\n'
    '                    detail = detailParts.joinToString(" • "),\n'
    "                    statusCode = item.statusCode,\n"
    "                    targetDate = clampedStart,\n"
    "                    endDate = if (clampedEnd.isAfter(clampedStart)) clampedEnd else null\n"
    "                )\n"
    "            )\n"
    "        }\n\n"
    "        var d = rangeStart\n"
    "        while (!d.isAfter(rangeEnd)) {\n"
    "            val day = combinedMap[d]\n"
    "            day?.requests?.forEach { req ->\n"
    "                val alreadyInCached = overlappingCached.any { item ->\n"
    "                    val f = item.dateFrom ?: return@any false\n"
    "                    val t = item.dateTo ?: f\n"
    "                    !d.isBefore(f) && !d.isAfter(t) &&\n"
    "                        (req.title.contains(item.type, ignoreCase = true) || item.type.contains(req.title, ignoreCase = true))\n"
    "                }\n"
    "                if (!alreadyInCached) {\n"
    "                    entries.add(\n"
    "                        RangeReqEntry(\n"
    '                            label = "${d.format(FMT_SHORT_DATE)} • ${req.title}",\n'
    '                            detail = "",\n'
    "                            statusCode = null,\n"
    "                            targetDate = d,\n"
    "                            endDate = null\n"
    "                        )\n"
    "                    )\n"
    "                }\n"
    "            }\n"
    "            d = d.plusDays(1)\n"
    "        }"
)

OLD_SSCH_COLORS_AND_ROWS = (
    "        val altBg = UiStyleHelper.cardAltHex(context)\n"
    "        val (rBg, rBd, rFg) = UiStyleHelper.requestColors(context)\n"
    "        val rFgColor = Color.parseColor(rFg)\n"
    "        val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(context))\n\n"
    "        val box = LinearLayout(context).apply {\n"
    "            orientation = LinearLayout.VERTICAL\n"
    "            background = UiStyleHelper.hairlineBg(context, altBg, 14f)\n"
    "            setPadding(UiStyleHelper.dp(context, 14), UiStyleHelper.dp(context, 11), UiStyleHelper.dp(context, 14), UiStyleHelper.dp(context, 11))\n"
    "        }\n"
    "        box.addView(\n"
    "            TextView(context).apply {\n"
    '                text = if (en) "MY REQUESTS & STATUS" else "ESITETYT TOIVEET JA TILA"\n'
    "                setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))\n"
    "                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)\n"
    "                setTypeface(null, Typeface.BOLD)\n"
    "                letterSpacing = 0.06f\n"
    "                setPadding(0, 0, 0, UiStyleHelper.dp(context, 8))\n"
    "            }\n"
    "        )\n\n"
    "        for (entry in entries) {\n"
    "            val row = LinearLayout(context).apply {\n"
    "                orientation = LinearLayout.HORIZONTAL\n"
    "                gravity = Gravity.CENTER_VERTICAL\n"
    "                background = UiStyleHelper.hairlineBg(context, rBg, 10f, rBd)\n"
    "                setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7))\n"
    "            }\n"
    "            row.addView(\n"
    "                TextView(context).apply {\n"
    "                    text = entry.label\n"
    "                    setTextColor(rFgColor)\n"
    "                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n"
    "                    setTypeface(null, Typeface.BOLD)\n"
    "                    UiStyleHelper.applyTabularNums(this)\n"
    "                },\n"
    "                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)\n"
    "            )\n"
    "            if (entry.detail.isNotEmpty()) {\n"
    "                row.addView(\n"
    "                    TextView(context).apply {\n"
    "                        text = entry.detail\n"
    "                        setTextColor(rFgColor)\n"
    "                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)\n"
    "                        setTypeface(null, Typeface.BOLD)\n"
    "                        setPadding(UiStyleHelper.dp(context, 8), 0, 0, 0)\n"
    "                        UiStyleHelper.applyTabularNums(this)\n"
    "                    }\n"
    "                )\n"
    "            }\n"
    "            box.addView(\n"
    "                row,\n"
    "                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {\n"
    "                    bottomMargin = UiStyleHelper.dp(context, 5)\n"
    "                }\n"
    "            )\n"
    "        }"
)
NEW_SSCH_COLORS_AND_ROWS = (
    "        val altBg = UiStyleHelper.cardAltHex(context)\n"
    "        val defaultReqColors = UiStyleHelper.requestColors(context)\n"
    "        val posColors = UiStyleHelper.positiveColors(context)\n"
    "        val warnColors = UiStyleHelper.warningColors(context)\n"
    "        val negColors = UiStyleHelper.negativeColors(context)\n"
    "        val infoColors = UiStyleHelper.infoColors(context)\n"
    "        val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(context))\n\n"
    "        val box = LinearLayout(context).apply {\n"
    "            orientation = LinearLayout.VERTICAL\n"
    "            background = UiStyleHelper.hairlineBg(context, altBg, 14f)\n"
    "            setPadding(UiStyleHelper.dp(context, 14), UiStyleHelper.dp(context, 11), UiStyleHelper.dp(context, 14), UiStyleHelper.dp(context, 11))\n"
    "        }\n"
    "        box.addView(\n"
    "            TextView(context).apply {\n"
    '                text = if (en) "MY REQUESTS & STATUS" else "ESITETYT TOIVEET JA TILA"\n'
    "                setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))\n"
    "                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)\n"
    "                setTypeface(null, Typeface.BOLD)\n"
    "                letterSpacing = 0.06f\n"
    "                setPadding(0, 0, 0, UiStyleHelper.dp(context, 8))\n"
    "            }\n"
    "        )\n\n"
    "        for (entry in entries) {\n"
    "            val (itemBg, itemBd, itemFg) = when (entry.statusCode) {\n"
    "                null -> defaultReqColors\n"
    "                50 -> posColors\n"
    "                40 -> warnColors\n"
    "                80 -> negColors\n"
    "                else -> infoColors\n"
    "            }\n"
    "            val itemFgColor = Color.parseColor(itemFg)\n"
    "            val row = LinearLayout(context).apply {\n"
    "                orientation = LinearLayout.HORIZONTAL\n"
    "                gravity = Gravity.CENTER_VERTICAL\n"
    "                background = if (onRequestClick != null) {\n"
    "                    UiStyleHelper.rippleHairlineBg(context, itemBg, 10f, strokeHex = itemBd)\n"
    "                } else {\n"
    "                    UiStyleHelper.hairlineBg(context, itemBg, 10f, itemBd)\n"
    "                }\n"
    "                setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7))\n"
    "                if (onRequestClick != null) {\n"
    "                    setOnClickListener {\n"
    "                        UiStyleHelper.performTickHaptic(it)\n"
    "                        onRequestClick(entry.targetDate, entry.endDate)\n"
    "                    }\n"
    "                }\n"
    "            }\n"
    "            row.addView(\n"
    "                TextView(context).apply {\n"
    "                    text = entry.label\n"
    "                    setTextColor(itemFgColor)\n"
    "                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)\n"
    "                    setTypeface(null, Typeface.BOLD)\n"
    "                    UiStyleHelper.applyTabularNums(this)\n"
    "                },\n"
    "                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)\n"
    "            )\n"
    "            if (entry.detail.isNotEmpty()) {\n"
    "                row.addView(\n"
    "                    TextView(context).apply {\n"
    "                        text = entry.detail\n"
    "                        setTextColor(itemFgColor)\n"
    "                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)\n"
    "                        setTypeface(null, Typeface.BOLD)\n"
    "                        setPadding(UiStyleHelper.dp(context, 8), 0, 0, 0)\n"
    "                        UiStyleHelper.applyTabularNums(this)\n"
    "                    }\n"
    "                )\n"
    "            }\n"
    "            if (onRequestClick != null) {\n"
    "                row.addView(\n"
    "                    TextView(context).apply {\n"
    '                        text = ">"\n'
    "                        setTextColor(itemFgColor)\n"
    "                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)\n"
    "                        setTypeface(null, Typeface.BOLD)\n"
    "                        setPadding(UiStyleHelper.dp(context, 8), 0, 0, 0)\n"
    "                    }\n"
    "                )\n"
    "            }\n"
    "            box.addView(\n"
    "                row,\n"
    "                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {\n"
    "                    bottomMargin = UiStyleHelper.dp(context, 5)\n"
    "                }\n"
    "            )\n"
    "        }"
)

OLD_SSCH_SHEET_SIG = (
    "    fun showAllowanceBottomSheet(\n"
    "        context: Context,\n"
    "        periodTitle: String,\n"
    "        summary: ShiftAllowanceSummary,\n"
    "        rangeStart: LocalDate,\n"
    "        rangeEnd: LocalDate,\n"
    "        combinedMap: Map<LocalDate, CalendarDisplayDay>\n"
    "    ) {"
)
NEW_SSCH_SHEET_SIG = (
    "    fun showAllowanceBottomSheet(\n"
    "        context: Context,\n"
    "        periodTitle: String,\n"
    "        summary: ShiftAllowanceSummary,\n"
    "        rangeStart: LocalDate,\n"
    "        rangeEnd: LocalDate,\n"
    "        combinedMap: Map<LocalDate, CalendarDisplayDay>,\n"
    "        onRequestClick: ((LocalDate, LocalDate?) -> Unit)? = null\n"
    "    ) {"
)

OLD_SSCH_SHEET_CALL = "        val monthReqBox = buildRequestsSummaryCardView(context, rangeStart, rangeEnd, combinedMap, en)"
NEW_SSCH_SHEET_CALL = "        val monthReqBox = buildRequestsSummaryCardView(context, rangeStart, rangeEnd, combinedMap, en, onRequestClick)"

OLD_NSV_PERIOD_START = (
    "    private fun showPeriodSummaryDialog(\n"
    "        periodStart: LocalDate,\n"
    "        periodEnd: LocalDate,\n"
    "        stats: PeriodStats,\n"
    "        periodBalance: PeriodBalanceResult?,\n"
    "        combinedMap: Map<LocalDate, CalendarDisplayDay>\n"
    "    ) {"
)
NEW_NSV_PERIOD_START = (
    "    private fun showPeriodSummaryDialog(\n"
    "        periodStart: LocalDate,\n"
    "        periodEnd: LocalDate,\n"
    "        stats: PeriodStats,\n"
    "        periodBalance: PeriodBalanceResult?,\n"
    "        combinedMap: Map<LocalDate, CalendarDisplayDay>,\n"
    "        onDismissReturn: (() -> Unit)? = null\n"
    "    ) {"
)

OLD_NSV_PERIOD_SHOW = (
    "        root.addView(\n"
    "            createDialogCloseButton(en) { dialog.dismiss() },\n"
    "            LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply {\n"
    "                topMargin = dp(6)\n"
    "            }\n"
    "        )\n\n"
    "        dialog.show()\n"
    "    }"
)
NEW_NSV_PERIOD_SHOW = (
    "        var navigatingToChild = false\n"
    "        var returnedToParent = false\n"
    "        fun returnOnce() {\n"
    "            if (!returnedToParent && onDismissReturn != null) {\n"
    "                returnedToParent = true\n"
    "                onDismissReturn.invoke()\n"
    "            }\n"
    "        }\n"
    "        dialog.setOnDismissListener {\n"
    "            if (!navigatingToChild) {\n"
    "                returnOnce()\n"
    "            }\n"
    "        }\n\n"
    "        root.addView(\n"
    "            createDialogCloseButton(en) {\n"
    "                navigatingToChild = false\n"
    "                dialog.dismiss()\n"
    "            },\n"
    "            LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply {\n"
    "                topMargin = dp(6)\n"
    "            }\n"
    "        )\n\n"
    "        dialog.show()\n"
    "    }"
)

OLD_NSV_PERIOD_REQ_BOX = "        val periodReqBox = buildRequestsSummaryCardView(periodStart, periodEnd, combinedMap, en)"
NEW_NSV_PERIOD_REQ_BOX = (
    "        val periodReqBox = buildRequestsSummaryCardView(\n"
    "            rangeStart = periodStart,\n"
    "            rangeEnd = periodEnd,\n"
    "            combinedMap = combinedMap,\n"
    "            en = en,\n"
    "            onRequestClick = { reqStart, reqEnd ->\n"
    "                navigatingToChild = true\n"
    "                dialog.dismiss()\n"
    "                openTargetFromRequest(reqStart, reqEnd, combinedMap) {\n"
    "                    showPeriodSummaryDialog(periodStart, periodEnd, stats, periodBalance, combinedMap, onDismissReturn)\n"
    "                }\n"
    "            }\n"
    "        )"
)

OLD_NSV_DAY_SIG = (
    "    private fun showDayDetailsDialog(\n"
    "        date: LocalDate,\n"
    "        dayData: CalendarDisplayDay?,\n"
    "        holidayName: String?,\n"
    "        shortRestMins: Long?,\n"
    "        dayBalance: DayBalanceInfo?\n"
    "    ) {"
)
NEW_NSV_DAY_SIG = (
    "    private fun showDayDetailsDialog(\n"
    "        date: LocalDate,\n"
    "        dayData: CalendarDisplayDay?,\n"
    "        holidayName: String?,\n"
    "        shortRestMins: Long?,\n"
    "        dayBalance: DayBalanceInfo?,\n"
    "        onDismissReturn: (() -> Unit)? = null\n"
    "    ) {"
)

OLD_NSV_DAY_SHOW = (
    "        root.addView(\n"
    "            createDialogCloseButton(en) { dialog.dismiss() },\n"
    "            LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply {\n"
    "                topMargin = dp(6)\n"
    "            }\n"
    "        )\n\n"
    "        dialog.show()\n"
    "    }"
)
NEW_NSV_DAY_SHOW = (
    "        var returnedToParent = false\n"
    "        dialog.setOnDismissListener {\n"
    "            if (!returnedToParent && onDismissReturn != null) {\n"
    "                returnedToParent = true\n"
    "                onDismissReturn.invoke()\n"
    "            }\n"
    "        }\n\n"
    "        root.addView(\n"
    "            createDialogCloseButton(en) {\n"
    "                dialog.dismiss()\n"
    "            },\n"
    "            LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply {\n"
    "                topMargin = dp(6)\n"
    "            }\n"
    "        )\n\n"
    "        dialog.show()\n"
    "    }"
)

OLD_NSV_WEEK_SIG = "    private fun showSurroundingDaysListSheet(initialDate: LocalDate) {"
NEW_NSV_WEEK_SIG = "    private fun showSurroundingDaysListSheet(initialDate: LocalDate, onDismissReturn: (() -> Unit)? = null) {"

OLD_NSV_WEEK_SHOW = (
    "        root.addView(\n"
    "            createDialogCloseButton(en) { dialog.dismiss() },\n"
    "            LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) }\n"
    "        )\n"
    "        dialog.show()"
)
NEW_NSV_WEEK_SHOW = (
    "        var returnedToParent = false\n"
    "        dialog.setOnDismissListener {\n"
    "            if (!returnedToParent && onDismissReturn != null) {\n"
    "                returnedToParent = true\n"
    "                onDismissReturn.invoke()\n"
    "            }\n"
    "        }\n\n"
    "        root.addView(\n"
    "            createDialogCloseButton(en) {\n"
    "                dialog.dismiss()\n"
    "            },\n"
    "            LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) }\n"
    "        )\n"
    "        dialog.show()"
)

OLD_NSV_BUILD_REQ_HELPER = (
    "    private fun buildRequestsSummaryCardView(\n"
    "        rangeStart: LocalDate,\n"
    "        rangeEnd: LocalDate,\n"
    "        combinedMap: Map<LocalDate, CalendarDisplayDay>,\n"
    "        en: Boolean\n"
    "    ): LinearLayout? =\n"
    "        ShiftSummaryCardsHelper.buildRequestsSummaryCardView(context, rangeStart, rangeEnd, combinedMap, en)"
)
NEW_NSV_BUILD_REQ_HELPER = (
    "    private fun buildRequestsSummaryCardView(\n"
    "        rangeStart: LocalDate,\n"
    "        rangeEnd: LocalDate,\n"
    "        combinedMap: Map<LocalDate, CalendarDisplayDay>,\n"
    "        en: Boolean,\n"
    "        onRequestClick: ((LocalDate, LocalDate?) -> Unit)? = null\n"
    "    ): LinearLayout? =\n"
    "        ShiftSummaryCardsHelper.buildRequestsSummaryCardView(context, rangeStart, rangeEnd, combinedMap, en, onRequestClick)\n\n"
    "    private fun openTargetFromRequest(\n"
    "        reqStart: LocalDate,\n"
    "        reqEnd: LocalDate?,\n"
    "        combinedMap: Map<LocalDate, CalendarDisplayDay>,\n"
    "        onReturnToParent: () -> Unit\n"
    "    ) {\n"
    "        val isMultiDay = reqEnd != null && reqEnd.isAfter(reqStart)\n"
    "        val hasWeekendSpan = if (reqEnd != null) {\n"
    "            var cursor = reqStart\n"
    "            var foundWeekend = false\n"
    "            while (!cursor.isAfter(reqEnd)) {\n"
    "                if (cursor.dayOfWeek.value >= 6) {\n"
    "                    foundWeekend = true\n"
    "                    break\n"
    "                }\n"
    "                cursor = cursor.plusDays(1)\n"
    "            }\n"
    "            foundWeekend\n"
    "        } else {\n"
    "            reqStart.dayOfWeek.value >= 6\n"
    "        }\n"
    "        if (isMultiDay || hasWeekendSpan) {\n"
    "            showSurroundingDaysListSheet(reqStart, onDismissReturn = onReturnToParent)\n"
    "            return\n"
    "        }\n"
    "        val targetYm = java.time.YearMonth.from(reqStart)\n"
    "        if (targetYm != displayedMonth) {\n"
    "            displayedMonth = targetYm\n"
    "            renderCalendarGridIfChanged(forceRender = true)\n"
    "        }\n"
    "        val dayData = combinedMap[reqStart]\n"
    "            ?: (getMemoryMonth(targetYm)?.first?.days?.get(reqStart)\n"
    "                ?: NumeronApiClient.loadMonthDisplayCache(context, targetYm.year, targetYm.monthValue)?.days?.get(reqStart))\n"
    '        val holidayName = if (context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE).getBoolean("show_finnish_holidays", true)) {\n'
    "            FinnishHolidays.holidayName(reqStart, DemoModeHelper.isEnglish(context))\n"
    "        } else {\n"
    "            null\n"
    "        }\n"
    "        showDayDetailsDialog(\n"
    "            date = reqStart,\n"
    "            dayData = dayData,\n"
    "            holidayName = holidayName,\n"
    "            shortRestMins = null,\n"
    "            dayBalance = null,\n"
    "            onDismissReturn = onReturnToParent\n"
    "        )\n"
    "    }"
)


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


def replace_once(text: str, old: str, new: str, label: str) -> tuple[str, bool]:
    if old in text:
        print(f"  [PÄIVITETTY] {label}")
        return text.replace(old, new, 1), True
    if new in text:
        print(f"  [OK - jo sovellettu] {label}")
        return text, False
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return text, False


def patch_summary_cards_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    steps = [
        (OLD_SSCH_SIG, NEW_SSCH_SIG, "ShiftSummaryCardsHelper: onRequestClick-parametri"),
        (OLD_SSCH_ENTRY, NEW_SSCH_ENTRY, "ShiftSummaryCardsHelper: statusCode ja kohdepäivät"),
        (OLD_SSCH_COLORS_AND_ROWS, NEW_SSCH_COLORS_AND_ROWS, "ShiftSummaryCardsHelper: tilavärit, klikkaus ja >-merkki"),
        (OLD_SSCH_SHEET_SIG, NEW_SSCH_SHEET_SIG, "ShiftSummaryCardsHelper: showAllowanceBottomSheet callback"),
        (OLD_SSCH_SHEET_CALL, NEW_SSCH_SHEET_CALL, "ShiftSummaryCardsHelper: välitetty onRequestClick"),
    ]
    any_changed = False
    for old, new, label in steps:
        text, ch = replace_once(text, old, new, label)
        any_changed = any_changed or ch
    if any_changed:
        write_text_keep_nl(path, text, nl)
    return any_changed


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    steps = [
        (OLD_NSV_PERIOD_START, NEW_NSV_PERIOD_START, "NativeShiftsView: period dialog onDismissReturn"),
        (OLD_NSV_PERIOD_REQ_BOX, NEW_NSV_PERIOD_REQ_BOX, "NativeShiftsView: periodReqBox klikkaus ja paluu"),
        (OLD_NSV_PERIOD_SHOW, NEW_NSV_PERIOD_SHOW, "NativeShiftsView: period dialog dismiss/close paluu"),
        (OLD_NSV_DAY_SIG, NEW_NSV_DAY_SIG, "NativeShiftsView: day dialog onDismissReturn"),
        (OLD_NSV_DAY_SHOW, NEW_NSV_DAY_SHOW, "NativeShiftsView: day dialog dismiss/close paluu"),
        (OLD_NSV_WEEK_SIG, NEW_NSV_WEEK_SIG, "NativeShiftsView: week list onDismissReturn"),
        (OLD_NSV_WEEK_SHOW, NEW_NSV_WEEK_SHOW, "NativeShiftsView: week list dismiss/close paluu"),
        (OLD_NSV_BUILD_REQ_HELPER, NEW_NSV_BUILD_REQ_HELPER, "NativeShiftsView: openTargetFromRequest"),
    ]
    any_changed = False
    for old, new, label in steps:
        text, ch = replace_once(text, old, new, label)
        any_changed = any_changed or ch
    if any_changed:
        write_text_keep_nl(path, text, nl)
    return any_changed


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
    for fn, handler in [
        ("ShiftSummaryCardsHelper.kt", patch_summary_cards_helper),
        ("NativeShiftsView.kt", patch_native_shifts_view),
    ]:
        p = find_file(fn)
        if p is not None:
            print(f"Käsitellään: {p}")
            if handler(p):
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
