package fi.numeron.vuorovahti

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Eriytetyt kooste- ja lisäkortit (SOTE-TES haittatyölisät, kuukausiyhteenveto,
 * jakson/kuukauden omat toiveet ja tila) keventämään NativeShiftsView-luokkaa.
 */
object ShiftSummaryCardsHelper {

    private val FMT_SHORT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d.M.")

    fun buildAllowanceCardView(
        context: Context,
        summary: ShiftAllowanceSummary,
        en: Boolean
    ): LinearLayout {
        val altBg = UiStyleHelper.cardAltHex(context)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyleHelper.hairlineBg(context, altBg, 14f)
            setPadding(UiStyleHelper.dp(context, 14), UiStyleHelper.dp(context, 11), UiStyleHelper.dp(context, 14), UiStyleHelper.dp(context, 11))
        }
        box.addView(
            TextView(context).apply {
                text = if (en) "SOTE-TES ALLOWANCE ESTIMATE" else "HAITTATYÖLISÄT (SOTE-TES ARVIO)"
                setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.06f
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 8))
            }
        )

        var shownRows = 0
        fun addRow(label: String, mins: Int, accentHex: String) {
            if (mins <= 0) return
            shownRows++
            val r = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, UiStyleHelper.dp(context, 3), 0, UiStyleHelper.dp(context, 3))
            }
            val dot = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor(accentHex))
                }
            }
            r.addView(
                dot,
                LinearLayout.LayoutParams(UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 7)).apply {
                    marginEnd = UiStyleHelper.dp(context, 8)
                }
            )
            r.addView(
                TextView(context).apply {
                    text = label
                    setTextColor(Color.parseColor(UiStyleHelper.textSecondaryHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            r.addView(
                TextView(context).apply {
                    text = ShiftAllowanceHelper.formatMinutesAsHoursAndMins(mins, en)
                    setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTypeface(null, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
            box.addView(r, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }

        addRow(if (en) "Evening 18–22 (15%)" else "Iltatyö 18–22 (15 %)", summary.eveningMinutes, "#F59E0B")
        addRow(if (en) "Night 22–07 (40%)" else "Yötyö 22–07 (40 %)", summary.nightMinutes, "#A855F7")
        addRow(if (en) "Saturday 06–18 (20%)" else "Lauantaityö 06–18 (20 %)", summary.saturdayMinutes, "#38BDF8")
        addRow(if (en) "Sunday / Holiday (100%)" else "Su / pyhä & aatto 18–24 (100 %)", summary.sundayMinutes, "#F87171")

        if (shownRows == 0) {
            box.addView(
                TextView(context).apply {
                    text = if (en) "No evening, night or weekend allowances" else "Ei ilta-, yö- tai viikonloppulisiä"
                    setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setPadding(0, UiStyleHelper.dp(context, 2), 0, UiStyleHelper.dp(context, 2))
                }
            )
        }

        if (summary.dstAdjustmentMinutes != 0) {
            val dstDeltaStr = PeriodBalanceManager.formatSignedExact(summary.dstAdjustmentMinutes, en)
            val dstSeasonLabel = if (summary.dstAdjustmentMinutes > 0) {
                if (en) "winter time" else "talviaika"
            } else {
                if (en) "summer time" else "kesäaika"
            }
            val (iBg, iBd, iFg) = UiStyleHelper.infoColors(context)
            box.addView(
                TextView(context).apply {
                    text = if (en) {
                        "DST change included: $dstDeltaStr ($dstSeasonLabel)"
                    } else {
                        "Kellojen siirto huomioitu: $dstDeltaStr ($dstSeasonLabel)"
                    }
                    setTextColor(Color.parseColor(iFg))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTypeface(null, Typeface.BOLD)
                    background = UiStyleHelper.hairlineBg(context, iBg, 8f, iBd)
                    setPadding(
                        UiStyleHelper.dp(context, 10),
                        UiStyleHelper.dp(context, 5),
                        UiStyleHelper.dp(context, 10),
                        UiStyleHelper.dp(context, 5)
                    )
                    UiStyleHelper.applyTabularNums(this)
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = UiStyleHelper.dp(context, 6)
                }
            )
        }

        box.addView(
            TextView(context).apply {
                text = if (en) {
                    "Calculated from calendar times (DST changes included; excludes unpaid breaks)."
                } else {
                    "Laskettu kalenterin kellonajoista (kellojen siirto huomioitu, ei sisällä palkattomia ruokataukoja)."
                }
                setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setPadding(0, UiStyleHelper.dp(context, 7), 0, 0)
            }
        )
        return box
    }

    fun buildRequestsSummaryCardView(
        context: Context,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        combinedMap: Map<LocalDate, CalendarDisplayDay>,
        en: Boolean,
        onRequestClick: ((LocalDate, LocalDate?) -> Unit)? = null
    ): LinearLayout? {
        if (DemoModeHelper.isDemoEnabled(context)) return null
        val cachedReqs = ShiftRequestsHelper.loadDistinctUserRequests(context)

        val overlappingCached = cachedReqs.filter { item ->
            val fromD = item.dateFrom ?: return@filter false
            val toD = item.dateTo ?: fromD
            !toD.isBefore(rangeStart) && !fromD.isAfter(rangeEnd)
        }.sortedBy { it.dateFrom ?: LocalDate.MAX }

        data class RangeReqEntry(
            val label: String,
            val detail: String,
            val statusCode: Int? = null,
            val targetDate: LocalDate,
            val endDate: LocalDate? = null
        )

        val entries = mutableListOf<RangeReqEntry>()

        for (item in overlappingCached) {
            val fromD = item.dateFrom ?: continue
            val toD = item.dateTo ?: fromD
            val clampedStart = if (fromD.isBefore(rangeStart)) rangeStart else fromD
            val clampedEnd = if (toD.isAfter(rangeEnd)) rangeEnd else toD
            val dateRangeStr = if (clampedStart == clampedEnd) {
                clampedStart.format(FMT_SHORT_DATE)
            } else {
                "${clampedStart.format(FMT_SHORT_DATE)}–${clampedEnd.format(FMT_SHORT_DATE)}"
            }
            val timeStr = ShiftRequestsHelper.formatTimeRange(item)
            val statusStr = ShiftRequestsHelper.resolveStatusLabel(item, en)
            val detailParts = mutableListOf<String>()
            if (timeStr.isNotEmpty()) detailParts.add(timeStr.trim())
            if (statusStr.isNotEmpty()) detailParts.add(statusStr)

            entries.add(
                RangeReqEntry(
                    label = "$dateRangeStr • ${item.type.ifBlank { if (en) "Request" else "Toive" }}",
                    detail = detailParts.joinToString(" • "),
                    statusCode = item.statusCode,
                    targetDate = clampedStart,
                    endDate = if (clampedEnd.isAfter(clampedStart)) clampedEnd else null
                )
            )
        }

        var d = rangeStart
        while (!d.isAfter(rangeEnd)) {
            val day = combinedMap[d]
            day?.requests?.forEach { req ->
                val alreadyInCached = overlappingCached.any { item ->
                    val f = item.dateFrom ?: return@any false
                    val t = item.dateTo ?: f
                    !d.isBefore(f) && !d.isAfter(t) &&
                        (req.title.contains(item.type, ignoreCase = true) || item.type.contains(req.title, ignoreCase = true))
                }
                if (!alreadyInCached) {
                    entries.add(
                        RangeReqEntry(
                            label = "${d.format(FMT_SHORT_DATE)} • ${req.title}",
                            detail = "",
                            statusCode = null,
                            targetDate = d,
                            endDate = null
                        )
                    )
                }
            }
            d = d.plusDays(1)
        }

        if (entries.isEmpty()) return null

        val altBg = UiStyleHelper.cardAltHex(context)
        val defaultReqColors = UiStyleHelper.requestColors(context)
        val posColors = UiStyleHelper.positiveColors(context)
        val warnColors = UiStyleHelper.warningColors(context)
        val negColors = UiStyleHelper.negativeColors(context)
        val infoColors = UiStyleHelper.infoColors(context)
        val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(context))

        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyleHelper.hairlineBg(context, altBg, 14f)
            setPadding(UiStyleHelper.dp(context, 14), UiStyleHelper.dp(context, 11), UiStyleHelper.dp(context, 14), UiStyleHelper.dp(context, 11))
        }
        box.addView(
            TextView(context).apply {
                text = if (en) "MY REQUESTS & STATUS" else "ESITETYT TOIVEET JA TILA"
                setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.06f
                setPadding(0, 0, 0, UiStyleHelper.dp(context, 8))
            }
        )

        for (entry in entries) {
            val (itemBg, itemBd, itemFg) = when (entry.statusCode) {
                null -> defaultReqColors
                50 -> posColors
                40 -> warnColors
                80 -> negColors
                else -> infoColors
            }
            val itemFgColor = Color.parseColor(itemFg)
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = if (onRequestClick != null) {
                    UiStyleHelper.rippleHairlineBg(context, itemBg, 10f, strokeHex = itemBd)
                } else {
                    UiStyleHelper.hairlineBg(context, itemBg, 10f, itemBd)
                }
                setPadding(UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7), UiStyleHelper.dp(context, 10), UiStyleHelper.dp(context, 7))
                if (onRequestClick != null) {
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        onRequestClick(entry.targetDate, entry.endDate)
                    }
                }
            }
            row.addView(
                TextView(context).apply {
                    text = entry.label
                    setTextColor(itemFgColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTypeface(null, Typeface.BOLD)
                    UiStyleHelper.applyTabularNums(this)
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            if (entry.detail.isNotEmpty()) {
                row.addView(
                    TextView(context).apply {
                        text = entry.detail
                        setTextColor(itemFgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(null, Typeface.BOLD)
                        setPadding(UiStyleHelper.dp(context, 8), 0, 0, 0)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
            }
            if (onRequestClick != null) {
                row.addView(
                    TextView(context).apply {
                        text = ">"
                        setTextColor(itemFgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setTypeface(null, Typeface.BOLD)
                        setPadding(UiStyleHelper.dp(context, 8), 0, 0, 0)
                    }
                )
            }
            box.addView(
                row,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiStyleHelper.dp(context, 5)
                }
            )
        }

        box.addView(
            TextView(context).apply {
                text = if (en) {
                    "Based on cached requests; open Requests tab to refresh statuses."
                } else {
                    "Perustuu välimuistin toiveisiin; päivitä tilat Toiveet-välilehdeltä."
                }
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setPadding(0, UiStyleHelper.dp(context, 2), 0, 0)
            }
        )

        return box
    }

    fun showAllowanceBottomSheet(
        context: Context,
        periodTitle: String,
        summary: ShiftAllowanceSummary,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        combinedMap: Map<LocalDate, CalendarDisplayDay>,
        onRequestClick: ((LocalDate, LocalDate?) -> Unit)? = null,
        onDismissReturn: (() -> Unit)? = null
    ) {
        val en = DemoModeHelper.isEnglish(context)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 4), UiStyleHelper.dp(context, 20), UiStyleHelper.dp(context, 6))
        }

        root.addView(
            TextView(context).apply {
                text = if (en) "MONTHLY HOURS & ALLOWANCES" else "KUUKAUDEN TUNNIT JA LISÄT"
                setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.06f
            }
        )
        val hoursStr = ScheduleShareHelper.formatHours(summary.totalMinutes, en)
        val word = if (en) (if (summary.shiftCount == 1) "shift" else "shifts") else (if (summary.shiftCount == 1) "vuoro" else "vuoroa")
        root.addView(
            TextView(context).apply {
                text = "$periodTitle  •  ${summary.shiftCount} $word ($hoursStr h)"
                setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
                setTypeface(null, Typeface.BOLD)
                setPadding(0, UiStyleHelper.dp(context, 4), 0, UiStyleHelper.dp(context, 12))
                UiStyleHelper.applyTabularNums(this)
            }
        )

        root.addView(
            buildAllowanceCardView(context, summary, en),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = UiStyleHelper.dp(context, 10)
            }
        )

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)
        var navigatingToChild = false
        var returnedToParent = false
        fun returnOnce() {
            if (!returnedToParent && onDismissReturn != null) {
                returnedToParent = true
                onDismissReturn.invoke()
            }
        }
        dialog.setOnDismissListener {
            if (!navigatingToChild) {
                returnOnce()
            }
        }

        val boundClick: ((LocalDate, LocalDate?) -> Unit)? = if (onRequestClick != null) {
            { reqStart, reqEnd ->
                navigatingToChild = true
                dialog.dismiss()
                onRequestClick(reqStart, reqEnd)
            }
        } else {
            null
        }

        val monthReqBox = buildRequestsSummaryCardView(context, rangeStart, rangeEnd, combinedMap, en, boundClick)
        if (monthReqBox != null) {
            root.addView(
                monthReqBox,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = UiStyleHelper.dp(context, 10)
                }
            )
        }

        val closeBtn = Button(context).apply {
            text = if (en) "Close" else "Sulje"
            isAllCaps = false
            setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            background = UiStyleHelper.rippleTransparentBg(context, 12f)
            setOnClickListener {
                navigatingToChild = false
                dialog.dismiss()
            }
        }
        root.addView(
            closeBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiStyleHelper.dp(context, 40))
        )
        dialog.show()
    }
}
