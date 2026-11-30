#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2-with-light-theme) – Yhtenäiset monipäiväiset poissaolopalkit (patch_continuous_absence_bar.py):
- NativeShiftsView.kt:
  * Piirtää usean päivän poissaolot (esim. Vuosiloma, Sairausloma) viikkorivin yhteisenä
    yhtenäisenä palkkina FrameLayout-kerroksessa yli päiväsolujen välien (ilman rakoja)
  * Koko poissaolon otsikko (esim. "Vuosiloma") mahtuu näkyviin yhtenäisen palkin leveydelle
    katkeamatta ensimmäisen päiväsolun reunaan
  * Huomioi viikonvaihdon (esim. la–su + ma–ke): jatkoreuna on suora, päätyreuna pyöristetty,
    ja otsikko näytetään uuden viikkorivin alussa
  * Varaa jokaisessa päiväsolussa saman tekstikorkuisen näkymättömän tilan, jotta mahdolliset
    pyhäpäivät tai toiveet pysyvät siististi palkin alla eri fonttikoillakin
  * Palkin napautus tunnistaa X-koordinaatista oikean päiväsarakkeen ja avaa kyseisen päivän
    yksityiskohtanäkymän normaalisti
- app/build.gradle.kts:
  * Nostaa versionCode +1 ja versionName +1 (idempotentti)
"""

import re
import sys
from pathlib import Path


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
    if new in content:
        print(f"  [OK - jo sovellettu] {label}")
        return content
    if old in content:
        print(f"  [PÄIVITETTY] {label}")
        return content.replace(old, new, 1)
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return content


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Lisää luokkatason private data class WeekAbsenceSpan PeriodStats-luokan yhteyteen
    old_period_stats = r"""    private data class PeriodStats(
        val shiftCount: Int,
        val totalMinutes: Int,
        val morningCount: Int,
        val eveningCount: Int,
        val nightCount: Int
    )"""

    new_period_stats = r"""    private data class PeriodStats(
        val shiftCount: Int,
        val totalMinutes: Int,
        val morningCount: Int,
        val eveningCount: Int,
        val nightCount: Int
    )

    private data class WeekAbsenceSpan(
        val key: String,
        val title: String,
        val kind: String,
        val startOffset: Int,
        val endOffset: Int,
        val continuesLeft: Boolean,
        val continuesRight: Boolean,
        val lane: Int,
        val hasCurrentMonthDay: Boolean
    )"""

    text = replace_once(
        text,
        old_period_stats,
        new_period_stats,
        "NativeShiftsView: WeekAbsenceSpan-tietoluokka"
    )

    # 2. Korvaa viikkorivin piirto yhtenäisellä monipäiväisellä poissaolopalkkikerroksella
    old_week_block = r"""            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                minimumHeight = dp(74)
                setPadding(0, dp(2), 0, dp(2))
            }

            // Viikkonumero + hento vasen jaksoraita LayerDrawablena (ei View(MATCH_PARENT) -venymistä)
            val weekNum = weekStart.get(weekFields.weekOfWeekBasedYear())
            val wkTv = TextView(context).apply {
                text = weekNum.toString()
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setPadding(dp(4), dp(5), dp(2), dp(4))
                UiStyleHelper.applyTabularNums(this)
                if (showShiftPeriods) {
                    val accent = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = UiStyleHelper.dpF(context, 99f)
                        setColor(Color.parseColor(periodAccentHex))
                        alpha = 190
                    }
                    background = android.graphics.drawable.LayerDrawable(arrayOf(accent)).apply {
                        setLayerWidth(0, dp(2))
                        setLayerGravity(0, Gravity.START or Gravity.FILL_VERTICAL)
                        setLayerInsetTop(0, dp(3))
                        setLayerInsetBottom(0, dp(3))
                    }
                }
            }
            row.addView(wkTv, LayoutParams(dp(24), LayoutParams.MATCH_PARENT))

            for (offset in 0..6) {
                val date = weekStart.plusDays(offset.toLong())
                val isCurrentMonth = (date.monthValue == ym.monthValue && date.year == ym.year)
                val contentAlpha = if (isCurrentMonth) 1f else 0.45f
                val isToday = (date == today)
                val isPast = date.isBefore(today)
                val isWeekend = (offset == 5 || offset == 6)
                val holidayName = if (showHolidays) FinnishHolidays.getHolidayName(date, en) else null
                val dayData = combinedMap[date]
                val dayBalance = periodBalance?.dayDetails?.get(date)
                val shortRestMins = if (showShortRest) computeShortRestMinutes(date, combinedMap) else null

                if (isCurrentMonth && dayData != null) {
                    for (shift in dayData.shifts) {
                        shiftCount++
                        val dur = if (shift.endMinutes >= shift.startMinutes) {
                            shift.endMinutes - shift.startMinutes
                        } else {
                            (24 * 60 - shift.startMinutes) + shift.endMinutes
                        }
                        totalMinutes += dur
                        val crossesMidnight = shift.endMinutes < shift.startMinutes
                        when {
                            crossesMidnight || shift.startMinutes >= 20 * 60 || shift.startMinutes < 4 * 60 -> nightCount++
                            shift.startMinutes >= 11 * 60 + 30 -> eveningCount++
                            else -> morningCount++
                        }
                    }
                }

                val cellBgColor = when {
                    !isCurrentMonth -> UiStyleHelper.otherMonthCellHex(context)
                    holidayName != null -> UiStyleHelper.holidayCellHex(context)
                    isToday -> UiStyleHelper.todayCellHex(context)
                    isPast -> if (isWeekend) UiStyleHelper.pastWeekendCellHex(context) else UiStyleHelper.pastCellHex(context)
                    isWeekend -> UiStyleHelper.weekendCellHex(context)
                    else -> UiStyleHelper.cardHex(context)
                }

                val cell = LinearLayout(context).apply {
                    orientation = VERTICAL
                    background = UiStyleHelper.softCalendarCellBg(context, cellBgColor)
                    setPadding(dp(2), dp(3), dp(2), dp(3))
                    minimumHeight = dp(72)
                    setOnClickListener { showDayDetailsDialog(date, dayData, holidayName, shortRestMins, dayBalance) }
                }

                // 0. Päivänumero (tänään kirkas #38BDF8-ympyrä) + varoitusikoni + kommenttipallukka
                val topRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 0, 0, dp(3))
                }

                val numWrap = FrameLayout(context)
                val numTv = TextView(context).apply {
                    text = date.dayOfMonth.toString()
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    UiStyleHelper.applyTabularNums(this)
                    if (isToday) {
                        setTextColor(Color.parseColor(UiStyleHelper.todayCircleTextHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTypeface(null, Typeface.BOLD)
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                        }
                    } else {
                        setTextColor(
                            when {
                                !isCurrentMonth && holidayName != null -> Color.parseColor(UiStyleHelper.otherMonthHolidayTextHex(context))
                                !isCurrentMonth && isWeekend -> Color.parseColor(UiStyleHelper.otherMonthWeekendTextHex(context))
                                !isCurrentMonth -> Color.parseColor(UiStyleHelper.otherMonthTextHex(context))
                                holidayName != null -> Color.parseColor(UiStyleHelper.holidayTextHex(context))
                                isWeekend -> Color.parseColor(UiStyleHelper.weekendTextHex(context))
                                else -> Color.parseColor(UiStyleHelper.textSoftHex(context))
                            }
                        )
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(null, Typeface.BOLD)
                        setPadding(dp(2), 0, 0, 0)
                    }
                }
                if (isToday) {
                    numWrap.addView(numTv, FrameLayout.LayoutParams(dp(21), dp(21), Gravity.START or Gravity.CENTER_VERTICAL))
                } else {
                    numWrap.addView(numTv, FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(21), Gravity.START or Gravity.CENTER_VERTICAL))
                }
                topRow.addView(numWrap, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

                if (shortRestMins != null) {
                    val warnIv = ImageView(context).apply {
                        setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_warning, UiStyleHelper.warningIconHex(context)))
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        alpha = contentAlpha
                    }
                    topRow.addView(
                        warnIv,
                        LayoutParams(dp(11), dp(11)).apply {
                            marginEnd = dp(2)
                        }
                    )
                }

                if (dayData?.hasCommentCircle == true) {
                    val dot = View(context).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(Color.parseColor("#F59E0B"))
                        }
                        alpha = contentAlpha
                    }
                    topRow.addView(
                        dot,
                        LayoutParams(dp(6), dp(6)).apply {
                            marginEnd = dp(2)
                        }
                    )
                }
                cell.addView(topRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

                // 1. TYÖVUOROT AINA YLHÄÄLLÄ (tasaisessa linjassa joka päiväsolussa)
                dayData?.shifts?.forEach { shift ->
                    val bgRgb = pickShiftRgb(shift, morningRgb, eveningRgb, nightRgb)
                    val fgColor = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)
                    val label = "${shift.startText}\n${shift.endText}"
                    val badge = TextView(context).apply {
                        text = label
                        setTextColor(fgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        setTypeface(null, Typeface.BOLD)
                        gravity = Gravity.CENTER
                        maxLines = 2
                        includeFontPadding = false
                        setLineSpacing(dp(1).toFloat(), 1f)
                        UiStyleHelper.applyTabularNums(this)
                        background = UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 6f)
                        setPadding(dp(2), dp(3), dp(2), dp(3))
                        alpha = contentAlpha
                    }
                    cell.addView(
                        badge,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(2)
                        }
                    )
                }

                // 2. POISSAOLOT (hyvitetty sairausloma / yhtenäiset lomapalkit)
                val prevDate = date.minusDays(1)
                val nextDate = date.plusDays(1)
                val prevAbsences = if (offset > 0) combinedMap[prevDate]?.absences.orEmpty() else emptyList()
                val nextAbsences = if (offset < 6) combinedMap[nextDate]?.absences.orEmpty() else emptyList()

                dayData?.absences?.forEach { absItem ->
                    if (absItem.kind == "sick" &&
                        dayBalance?.isCreditedSick == true &&
                        dayBalance.plannedStartText.isNotEmpty() &&
                        dayData.shifts.isEmpty()
                    ) {
                        val sickBox = LinearLayout(context).apply {
                            orientation = VERTICAL
                            gravity = Gravity.CENTER
                            background = UiStyleHelper.hairlineBg(context, "#991B1B", 6f, "#66F87171")
                            setPadding(dp(2), dp(3), dp(2), dp(3))
                            alpha = contentAlpha
                        }
                        sickBox.addView(
                            TextView(context).apply {
                                text = "${dayBalance.plannedStartText}\n${dayBalance.plannedEndText}"
                                setTextColor(Color.WHITE)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                                setTypeface(null, Typeface.BOLD)
                                gravity = Gravity.CENTER
                                maxLines = 2
                                includeFontPadding = false
                                UiStyleHelper.applyTabularNums(this)
                            },
                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                        )
                        sickBox.addView(
                            TextView(context).apply {
                                text = if (en) "SL cred." else "SL hyv."
                                setTextColor(Color.parseColor("#FECACA"))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 8f)
                                setTypeface(null, Typeface.BOLD)
                                gravity = Gravity.CENTER
                                maxLines = 1
                                includeFontPadding = false
                            },
                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                        )
                        cell.addView(
                            sickBox,
                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                                bottomMargin = dp(2)
                            }
                        )
                    } else {
                        val connectedLeft = prevAbsences.any { it.title.equals(absItem.title, ignoreCase = true) }
                        val connectedRight = nextAbsences.any { it.title.equals(absItem.title, ignoreCase = true) }
                        val (bgHex, fgHex) = when (absItem.kind) {
                            "vacation" -> "#15803D" to "#FFFFFF"
                            "sick" -> "#B91C1C" to "#FFFFFF"
                            else -> "#334155" to "#F1F5F9"
                        }
                        val r = dp(5).toFloat()
                        val rL = if (connectedLeft) 0f else r
                        val rR = if (connectedRight) 0f else r
                        val badge = TextView(context).apply {
                            text = if (connectedLeft) " " else absItem.title
                            setTextColor(Color.parseColor(fgHex))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                            setTypeface(null, Typeface.BOLD)
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            includeFontPadding = false
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.RECTANGLE
                                setColor(Color.parseColor(bgHex))
                                cornerRadii = floatArrayOf(rL, rL, rR, rR, rR, rR, rL, rL)
                            }
                            setPadding(if (connectedLeft) 0 else dp(3), dp(2), if (connectedRight) 0 else dp(3), dp(2))
                            alpha = contentAlpha
                        }
                        cell.addView(
                            badge,
                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                                bottomMargin = dp(2)
                            }
                        )
                    }
                }

                // 3. ARKIPYHÄ MAHDOLLISEN TYÖVUORON ALLA
                if (holidayName != null) {
                    val holTv = TextView(context).apply {
                        text = holidayName
                        setTextColor(Color.parseColor(UiStyleHelper.holidaySubTextHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
                        setTypeface(null, Typeface.BOLD)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        includeFontPadding = false
                        setPadding(dp(2), dp(1), dp(1), dp(1))
                        alpha = contentAlpha
                    }
                    cell.addView(
                        holTv,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(2)
                        }
                    )
                }

                // 4. TOIVEET
                dayData?.requests?.forEach { req ->
                    val badge = TextView(context).apply {
                        val (reqBg, reqBd, reqFg) = UiStyleHelper.requestColors(context)
                        text = req.title
                        setTextColor(Color.parseColor(reqFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                        setTypeface(null, Typeface.BOLD)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        includeFontPadding = false
                        background = UiStyleHelper.hairlineBg(context, reqBg, 5f, reqBd)
                        setPadding(dp(3), dp(2), dp(3), dp(2))
                        alpha = contentAlpha
                    }
                    cell.addView(
                        badge,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(2)
                        }
                    )
                }

                row.addView(
                    cell,
                    LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                        marginStart = dp(1)
                        marginEnd = dp(1)
                    }
                )
            }

            gridContainer.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))"""

    new_week_block = r"""            // Kerää viikon säännölliset (ei-hyvitetyt) poissaolot ja yhdistä peräkkäiset päivät yhtenäisiksi palkeiksi
            val weekDates = Array(7) { off -> weekStart.plusDays(off.toLong()) }
            val weekDayData = Array(7) { off -> combinedMap[weekDates[off]] }
            val weekDayBalances = Array(7) { off -> periodBalance?.dayDetails?.get(weekDates[off]) }
            val weekRegularKeysByDay = Array(7) { off ->
                val dd = weekDayData[off]
                val db = weekDayBalances[off]
                val map = LinkedHashMap<String, Pair<String, String>>()
                dd?.absences?.forEach { absItem ->
                    val isCredited = absItem.kind == "sick" &&
                        db?.isCreditedSick == true &&
                        db.plannedStartText.isNotEmpty() &&
                        dd.shifts.isEmpty()
                    if (!isCredited) {
                        val k = "${absItem.kind}|${absItem.title.trim().lowercase()}"
                        if (!map.containsKey(k)) map[k] = absItem.title to absItem.kind
                    }
                }
                map
            }
            val weekHeaderWeight = IntArray(7) { off ->
                val dd = weekDayData[off]
                val db = weekDayBalances[off]
                val shiftCnt = dd?.shifts?.size ?: 0
                val credCnt = dd?.absences?.count { absItem ->
                    absItem.kind == "sick" &&
                        db?.isCreditedSick == true &&
                        db.plannedStartText.isNotEmpty() &&
                        dd.shifts.isEmpty()
                } ?: 0
                shiftCnt * 100 + credCnt
            }

            val weekSpans = mutableListOf<WeekAbsenceSpan>()
            val spannedKeysByDay = Array(7) { HashSet<String>() }
            val seenRunKeys = HashSet<String>()
            val laneOccupancy = mutableListOf<BooleanArray>()

            for (startOff in 0..6) {
                for ((key, pair) in weekRegularKeysByDay[startOff]) {
                    val runTag = "$startOff|$key"
                    if (runTag in seenRunKeys) continue
                    var endOff = startOff
                    while (endOff + 1 <= 6 &&
                        weekRegularKeysByDay[endOff + 1].containsKey(key) &&
                        weekHeaderWeight[endOff + 1] == weekHeaderWeight[startOff]
                    ) {
                        endOff++
                        seenRunKeys.add("$endOff|$key")
                    }
                    if (endOff > startOff) {
                        val (spanTitle, spanKind) = pair
                        val prevWeekAbs = if (startOff == 0) combinedMap[weekDates[0].minusDays(1)]?.absences.orEmpty() else emptyList()
                        val nextWeekAbs = if (endOff == 6) combinedMap[weekDates[6].plusDays(1)]?.absences.orEmpty() else emptyList()
                        val contLeft = startOff == 0 && prevWeekAbs.any {
                            it.kind == spanKind && it.title.trim().equals(spanTitle.trim(), ignoreCase = true)
                        }
                        val contRight = endOff == 6 && nextWeekAbs.any {
                            it.kind == spanKind && it.title.trim().equals(spanTitle.trim(), ignoreCase = true)
                        }
                        var chosenLane = -1
                        for (l in laneOccupancy.indices) {
                            if ((startOff..endOff).none { laneOccupancy[l][it] }) {
                                chosenLane = l
                                break
                            }
                        }
                        if (chosenLane == -1) {
                            chosenLane = laneOccupancy.size
                            laneOccupancy.add(BooleanArray(7))
                        }
                        var anyInMonth = false
                        for (dOff in startOff..endOff) {
                            laneOccupancy[chosenLane][dOff] = true
                            spannedKeysByDay[dOff].add(key)
                            val d = weekDates[dOff]
                            if (d.monthValue == ym.monthValue && d.year == ym.year) anyInMonth = true
                        }
                        weekSpans.add(
                            WeekAbsenceSpan(
                                key = key,
                                title = spanTitle,
                                kind = spanKind,
                                startOffset = startOff,
                                endOffset = endOff,
                                continuesLeft = contLeft,
                                continuesRight = contRight,
                                lane = chosenLane,
                                hasCurrentMonthDay = anyInMonth
                            )
                        )
                    }
                }
            }

            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                minimumHeight = dp(74)
                setPadding(0, dp(2), 0, dp(2))
            }

            // Viikkonumero + hento vasen jaksoraita LayerDrawablena (ei View(MATCH_PARENT) -venymistä)
            val weekNum = weekStart.get(weekFields.weekOfWeekBasedYear())
            val wkTv = TextView(context).apply {
                text = weekNum.toString()
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setPadding(dp(4), dp(5), dp(2), dp(4))
                UiStyleHelper.applyTabularNums(this)
                if (showShiftPeriods) {
                    val accent = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = UiStyleHelper.dpF(context, 99f)
                        setColor(Color.parseColor(periodAccentHex))
                        alpha = 190
                    }
                    background = android.graphics.drawable.LayerDrawable(arrayOf(accent)).apply {
                        setLayerWidth(0, dp(2))
                        setLayerGravity(0, Gravity.START or Gravity.FILL_VERTICAL)
                        setLayerInsetTop(0, dp(3))
                        setLayerInsetBottom(0, dp(3))
                    }
                }
            }
            row.addView(wkTv, LayoutParams(dp(24), LayoutParams.MATCH_PARENT))

            val dayCells = arrayOfNulls<LinearLayout>(7)
            val dayClickActions = arrayOfNulls<() -> Unit>(7)
            val spanStartPlaceholders = HashMap<WeekAbsenceSpan, View>()

            for (offset in 0..6) {
                val date = weekDates[offset]
                val isCurrentMonth = (date.monthValue == ym.monthValue && date.year == ym.year)
                val contentAlpha = if (isCurrentMonth) 1f else 0.45f
                val isToday = (date == today)
                val isPast = date.isBefore(today)
                val isWeekend = (offset == 5 || offset == 6)
                val holidayName = if (showHolidays) FinnishHolidays.getHolidayName(date, en) else null
                val dayData = weekDayData[offset]
                val dayBalance = weekDayBalances[offset]
                val shortRestMins = if (showShortRest) computeShortRestMinutes(date, combinedMap) else null

                if (isCurrentMonth && dayData != null) {
                    for (shift in dayData.shifts) {
                        shiftCount++
                        val dur = if (shift.endMinutes >= shift.startMinutes) {
                            shift.endMinutes - shift.startMinutes
                        } else {
                            (24 * 60 - shift.startMinutes) + shift.endMinutes
                        }
                        totalMinutes += dur
                        val crossesMidnight = shift.endMinutes < shift.startMinutes
                        when {
                            crossesMidnight || shift.startMinutes >= 20 * 60 || shift.startMinutes < 4 * 60 -> nightCount++
                            shift.startMinutes >= 11 * 60 + 30 -> eveningCount++
                            else -> morningCount++
                        }
                    }
                }

                val cellBgColor = when {
                    !isCurrentMonth -> UiStyleHelper.otherMonthCellHex(context)
                    holidayName != null -> UiStyleHelper.holidayCellHex(context)
                    isToday -> UiStyleHelper.todayCellHex(context)
                    isPast -> if (isWeekend) UiStyleHelper.pastWeekendCellHex(context) else UiStyleHelper.pastCellHex(context)
                    isWeekend -> UiStyleHelper.weekendCellHex(context)
                    else -> UiStyleHelper.cardHex(context)
                }

                val clickAction: () -> Unit = { showDayDetailsDialog(date, dayData, holidayName, shortRestMins, dayBalance) }
                dayClickActions[offset] = clickAction

                val cell = LinearLayout(context).apply {
                    orientation = VERTICAL
                    background = UiStyleHelper.softCalendarCellBg(context, cellBgColor)
                    setPadding(dp(2), dp(3), dp(2), dp(3))
                    minimumHeight = dp(72)
                    setOnClickListener { clickAction() }
                }
                dayCells[offset] = cell

                // 0. Päivänumero (tänään kirkas #38BDF8-ympyrä) + varoitusikoni + kommenttipallukka
                val topRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 0, 0, dp(3))
                }

                val numWrap = FrameLayout(context)
                val numTv = TextView(context).apply {
                    text = date.dayOfMonth.toString()
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    UiStyleHelper.applyTabularNums(this)
                    if (isToday) {
                        setTextColor(Color.parseColor(UiStyleHelper.todayCircleTextHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTypeface(null, Typeface.BOLD)
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(Color.parseColor(UiStyleHelper.accentHex(context)))
                        }
                    } else {
                        setTextColor(
                            when {
                                !isCurrentMonth && holidayName != null -> Color.parseColor(UiStyleHelper.otherMonthHolidayTextHex(context))
                                !isCurrentMonth && isWeekend -> Color.parseColor(UiStyleHelper.otherMonthWeekendTextHex(context))
                                !isCurrentMonth -> Color.parseColor(UiStyleHelper.otherMonthTextHex(context))
                                holidayName != null -> Color.parseColor(UiStyleHelper.holidayTextHex(context))
                                isWeekend -> Color.parseColor(UiStyleHelper.weekendTextHex(context))
                                else -> Color.parseColor(UiStyleHelper.textSoftHex(context))
                            }
                        )
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(null, Typeface.BOLD)
                        setPadding(dp(2), 0, 0, 0)
                    }
                }
                if (isToday) {
                    numWrap.addView(numTv, FrameLayout.LayoutParams(dp(21), dp(21), Gravity.START or Gravity.CENTER_VERTICAL))
                } else {
                    numWrap.addView(numTv, FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(21), Gravity.START or Gravity.CENTER_VERTICAL))
                }
                topRow.addView(numWrap, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

                if (shortRestMins != null) {
                    val warnIv = ImageView(context).apply {
                        setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_warning, UiStyleHelper.warningIconHex(context)))
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        alpha = contentAlpha
                    }
                    topRow.addView(
                        warnIv,
                        LayoutParams(dp(11), dp(11)).apply {
                            marginEnd = dp(2)
                        }
                    )
                }

                if (dayData?.hasCommentCircle == true) {
                    val dot = View(context).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(Color.parseColor("#F59E0B"))
                        }
                        alpha = contentAlpha
                    }
                    topRow.addView(
                        dot,
                        LayoutParams(dp(6), dp(6)).apply {
                            marginEnd = dp(2)
                        }
                    )
                }
                cell.addView(topRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

                // 1. TYÖVUOROT AINA YLHÄÄLLÄ (tasaisessa linjassa joka päiväsolussa)
                dayData?.shifts?.forEach { shift ->
                    val bgRgb = pickShiftRgb(shift, morningRgb, eveningRgb, nightRgb)
                    val fgColor = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)
                    val label = "${shift.startText}\n${shift.endText}"
                    val badge = TextView(context).apply {
                        text = label
                        setTextColor(fgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        setTypeface(null, Typeface.BOLD)
                        gravity = Gravity.CENTER
                        maxLines = 2
                        includeFontPadding = false
                        setLineSpacing(dp(1).toFloat(), 1f)
                        UiStyleHelper.applyTabularNums(this)
                        background = UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 6f)
                        setPadding(dp(2), dp(3), dp(2), dp(3))
                        alpha = contentAlpha
                    }
                    cell.addView(
                        badge,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(2)
                        }
                    )
                }

                // 2. POISSAOLOT (hyvitetty sairausloma / tilavaraukset yhtenäisille lomapalkeille / yksittäispäivät)
                dayData?.absences?.forEach { absItem ->
                    if (absItem.kind == "sick" &&
                        dayBalance?.isCreditedSick == true &&
                        dayBalance.plannedStartText.isNotEmpty() &&
                        dayData.shifts.isEmpty()
                    ) {
                        val sickBox = LinearLayout(context).apply {
                            orientation = VERTICAL
                            gravity = Gravity.CENTER
                            background = UiStyleHelper.hairlineBg(context, "#991B1B", 6f, "#66F87171")
                            setPadding(dp(2), dp(3), dp(2), dp(3))
                            alpha = contentAlpha
                        }
                        sickBox.addView(
                            TextView(context).apply {
                                text = "${dayBalance.plannedStartText}\n${dayBalance.plannedEndText}"
                                setTextColor(Color.WHITE)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                                setTypeface(null, Typeface.BOLD)
                                gravity = Gravity.CENTER
                                maxLines = 2
                                includeFontPadding = false
                                UiStyleHelper.applyTabularNums(this)
                            },
                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                        )
                        sickBox.addView(
                            TextView(context).apply {
                                text = if (en) "SL cred." else "SL hyv."
                                setTextColor(Color.parseColor("#FECACA"))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 8f)
                                setTypeface(null, Typeface.BOLD)
                                gravity = Gravity.CENTER
                                maxLines = 1
                                includeFontPadding = false
                            },
                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                        )
                        cell.addView(
                            sickBox,
                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                                bottomMargin = dp(2)
                            }
                        )
                    }
                }

                val maxLaneForDay = weekSpans
                    .filter { offset in it.startOffset..it.endOffset }
                    .maxOfOrNull { it.lane } ?: -1
                if (maxLaneForDay >= 0) {
                    for (laneIdx in 0..maxLaneForDay) {
                        val placeholder = TextView(context).apply {
                            text = "A"
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                            setTypeface(null, Typeface.BOLD)
                            maxLines = 1
                            includeFontPadding = false
                            setPadding(0, dp(2), 0, dp(2))
                            visibility = View.INVISIBLE
                        }
                        cell.addView(
                            placeholder,
                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                                bottomMargin = dp(2)
                            }
                        )
                        val startingSpan = weekSpans.firstOrNull { it.lane == laneIdx && it.startOffset == offset }
                        if (startingSpan != null) {
                            spanStartPlaceholders[startingSpan] = placeholder
                        }
                    }
                }

                val prevDate = date.minusDays(1)
                val nextDate = date.plusDays(1)
                val prevAbsences = combinedMap[prevDate]?.absences.orEmpty()
                val nextAbsences = combinedMap[nextDate]?.absences.orEmpty()

                dayData?.absences?.forEach { absItem ->
                    val isCredited = absItem.kind == "sick" &&
                        dayBalance?.isCreditedSick == true &&
                        dayBalance.plannedStartText.isNotEmpty() &&
                        dayData.shifts.isEmpty()
                    val itemKey = "${absItem.kind}|${absItem.title.trim().lowercase()}"
                    if (!isCredited && itemKey !in spannedKeysByDay[offset]) {
                        val connectedLeft = prevAbsences.any { it.title.equals(absItem.title, ignoreCase = true) }
                        val connectedRight = nextAbsences.any { it.title.equals(absItem.title, ignoreCase = true) }
                        val (bgHex, fgHex) = when (absItem.kind) {
                            "vacation" -> "#15803D" to "#FFFFFF"
                            "sick" -> "#B91C1C" to "#FFFFFF"
                            else -> "#334155" to "#F1F5F9"
                        }
                        val r = dp(5).toFloat()
                        val rL = if (connectedLeft) 0f else r
                        val rR = if (connectedRight) 0f else r
                        val badge = TextView(context).apply {
                            text = if (connectedLeft && offset > 0) " " else absItem.title
                            setTextColor(Color.parseColor(fgHex))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                            setTypeface(null, Typeface.BOLD)
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            includeFontPadding = false
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.RECTANGLE
                                setColor(Color.parseColor(bgHex))
                                cornerRadii = floatArrayOf(rL, rL, rR, rR, rR, rR, rL, rL)
                            }
                            setPadding(if (connectedLeft && offset > 0) 0 else dp(3), dp(2), if (connectedRight && offset < 6) 0 else dp(3), dp(2))
                            alpha = contentAlpha
                        }
                        cell.addView(
                            badge,
                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                                bottomMargin = dp(2)
                            }
                        )
                    }
                }

                // 3. ARKIPYHÄ MAHDOLLISEN TYÖVUORON ALLA
                if (holidayName != null) {
                    val holTv = TextView(context).apply {
                        text = holidayName
                        setTextColor(Color.parseColor(UiStyleHelper.holidaySubTextHex(context)))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
                        setTypeface(null, Typeface.BOLD)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        includeFontPadding = false
                        setPadding(dp(2), dp(1), dp(1), dp(1))
                        alpha = contentAlpha
                    }
                    cell.addView(
                        holTv,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(2)
                        }
                    )
                }

                // 4. TOIVEET
                dayData?.requests?.forEach { req ->
                    val badge = TextView(context).apply {
                        val (reqBg, reqBd, reqFg) = UiStyleHelper.requestColors(context)
                        text = req.title
                        setTextColor(Color.parseColor(reqFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                        setTypeface(null, Typeface.BOLD)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        includeFontPadding = false
                        background = UiStyleHelper.hairlineBg(context, reqBg, 5f, reqBd)
                        setPadding(dp(3), dp(2), dp(3), dp(2))
                        alpha = contentAlpha
                    }
                    cell.addView(
                        badge,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(2)
                        }
                    )
                }

                row.addView(
                    cell,
                    LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                        marginStart = dp(1)
                        marginEnd = dp(1)
                    }
                )
            }

            if (weekSpans.isEmpty()) {
                gridContainer.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            } else {
                val weekFrame = FrameLayout(context)
                weekFrame.addView(row, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

                val spanBindings = mutableListOf<Triple<WeekAbsenceSpan, TextView, View>>()
                for (span in weekSpans) {
                    val placeholder = spanStartPlaceholders[span] ?: continue
                    val (bgHex, fgHex) = when (span.kind) {
                        "vacation" -> "#15803D" to "#FFFFFF"
                        "sick" -> "#B91C1C" to "#FFFFFF"
                        else -> "#334155" to "#F1F5F9"
                    }
                    val r = dp(5).toFloat()
                    val rL = if (span.continuesLeft) 0f else r
                    val rR = if (span.continuesRight) 0f else r
                    var lastTapX = 0f
                    val spanTv = TextView(context).apply {
                        text = span.title
                        setTextColor(Color.parseColor(fgHex))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                        setTypeface(null, Typeface.BOLD)
                        gravity = Gravity.CENTER_VERTICAL or Gravity.START
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        includeFontPadding = false
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            setColor(Color.parseColor(bgHex))
                            cornerRadii = floatArrayOf(rL, rL, rR, rR, rR, rR, rL, rL)
                        }
                        setPadding(dp(5), dp(2), dp(5), dp(2))
                        alpha = if (span.hasCurrentMonthDay) 1f else 0.45f
                        visibility = View.INVISIBLE
                        setOnTouchListener { _, ev ->
                            if (ev.actionMasked == MotionEvent.ACTION_DOWN || ev.actionMasked == MotionEvent.ACTION_UP) {
                                lastTapX = ev.x
                            }
                            false
                        }
                        setOnClickListener { v ->
                            val spanDays = (span.endOffset - span.startOffset + 1).coerceAtLeast(1)
                            val frac = if (v.width > 0) (lastTapX / v.width.toFloat()).coerceIn(0f, 0.9999f) else 0f
                            val tappedOffset = (span.startOffset + (frac * spanDays).toInt()).coerceIn(span.startOffset, span.endOffset)
                            dayClickActions[tappedOffset]?.invoke()
                        }
                    }
                    weekFrame.addView(
                        spanTv,
                        FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START)
                    )
                    spanBindings.add(Triple(span, spanTv, placeholder))
                }

                row.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    val insetPx = dp(2)
                    weekFrame.post {
                        for ((span, spanTv, placeholder) in spanBindings) {
                            val startCell = dayCells[span.startOffset] ?: continue
                            val endCell = dayCells[span.endOffset] ?: continue
                            val leftPx = if (span.continuesLeft) startCell.left else startCell.left + insetPx
                            val rightPx = if (span.continuesRight) endCell.right else endCell.right - insetPx
                            val targetW = (rightPx - leftPx).coerceAtLeast(0)
                            val targetH = placeholder.height
                            val topPx = row.top + startCell.top + placeholder.top
                            if (targetW > 0 && targetH > 0) {
                                val lp = spanTv.layoutParams as FrameLayout.LayoutParams
                                if (lp.width != targetW || lp.height != targetH || lp.leftMargin != leftPx || lp.topMargin != topPx) {
                                    lp.width = targetW
                                    lp.height = targetH
                                    lp.leftMargin = leftPx
                                    lp.topMargin = topPx
                                    spanTv.layoutParams = lp
                                }
                                if (spanTv.visibility != View.VISIBLE) {
                                    spanTv.visibility = View.VISIBLE
                                }
                            }
                        }
                    }
                }

                gridContainer.addView(weekFrame, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            }"""

    text = replace_once(
        text,
        old_week_block,
        new_week_block,
        "NativeShiftsView: yhtenäiset monipäiväiset poissaolopalkit viikkorivin päälle"
    )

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

    nsh_path = find_file("NativeShiftsView.kt")
    if nsh_path is None:
        print("[VIRHE] NativeShiftsView.kt ei löytynyt!")
        return 1

    print(f"Käsitellään: {nsh_path}")
    nsh_changed = patch_native_shifts_view(nsh_path)
    if nsh_changed:
        changed += 1

    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=nsh_changed):
            changed += 1
    else:
        print("[EI LÖYTYNYT] build.gradle.kts")

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
