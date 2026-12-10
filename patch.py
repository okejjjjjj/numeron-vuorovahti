#!/usr/bin/env python3
# Numeron Vuorovahti - Yövuorojen yhtenäinen kalenteripalkki & demotilan peräkkäiset yövuorot (patch.py)
#
# Korjaa `NativeShiftsWeekListSheet.kt`-tiedoston `tintedShiftBadgeDrawable` ->
# `UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 8f, tintedOverride = true)` -kutsun.
#
# 1. NativeShiftsGridRenderer.kt:
#    - Piirtää keskiyön ylittävät yövuorot (`endMinutes in 1 until startMinutes`) yhtenäisenä
#      palkkina aloitusyön päivän puolivälistä seuraavan päivän puoliväliin (`21:00 → 7:00`).
#    - Peräkkäiset yövuorot erottuvat toisistaan keskellä päivää olevalla 4dp välillä.
# 2. NativeShiftsWeekListSheet.kt:
#    - Näyttää viikko- ja päivänäkymässä edellisen yön vuoron päättymisen päiväkortin yläreunassa.
# 3. DemoModeHelper.kt:
#    - Lisää demotilaan 3 peräkkäistä yövuoroa sekä menneen yövuoron.
# 4. values/strings.xml & values-fi/strings.xml:
#    - Lisää lokalisoidun `night_shift_ends_morning`-merkkijonon.
#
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


GRID_HELPERS_TOP = r'''private data class WeekOvernightSpan(
    val startOffset: Int,
    val endOffset: Int,
    val startsAtMidpoint: Boolean,
    val endsAtMidpoint: Boolean,
    val label: String,
    val bgRgb: Int,
    val fgColor: Int,
    val isOtherLoc: Boolean,
    val hasCurrentMonthDay: Boolean
)

private fun isOvernightShift(shift: CalendarDisplayShift): Boolean =
    shift.endMinutes in 1 until shift.startMinutes

private fun buildSplitOvernightDrawable(
    context: Context,
    rgb: Int,
    rL: Float,
    rR: Float
): android.graphics.drawable.Drawable {
    val radii = floatArrayOf(rL, rL, rR, rR, rR, rR, rL, rL)
    if (!UiStyleHelper.isTintedShifts(context)) {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadii = radii
            setColor(rgb)
        }
    }
    val isLight = UiStyleHelper.isLight(context)
    val fillAlpha = when {
        isLight -> 38
        UiStyleHelper.isAmoled(context) -> 54
        else -> 48
    }
    val strokeAlpha = if (isLight) 95 else 105
    return GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadii = radii
        setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(rgb, fillAlpha))
        setStroke(1, androidx.core.graphics.ColorUtils.setAlphaComponent(rgb, strokeAlpha))
    }
}
'''

OLD_BROKEN_DRAWABLE = r'''private fun buildSplitOvernightDrawable(
    context: Context,
    rgb: Int,
    rL: Float,
    rR: Float
): android.graphics.drawable.Drawable {
    val surface = UiStyleHelper.resolveSurfaceStyle(context)
    val radii = floatArrayOf(rL, rL, rR, rR, rR, rR, rL, rL)
    if (!UiStyleHelper.isTintedShifts(context)) {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadii = radii
            setColor(rgb)
        }
    }
    val fillAlpha = when (surface) {
        UiStyleHelper.SurfaceStyle.LIGHT -> 38
        UiStyleHelper.SurfaceStyle.AMOLED -> 54
        UiStyleHelper.SurfaceStyle.DARK -> 48
    }
    val strokeAlpha = if (surface == UiStyleHelper.SurfaceStyle.LIGHT) 95 else 105
    return GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadii = radii
        setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(rgb, fillAlpha))
        setStroke(1, androidx.core.graphics.ColorUtils.setAlphaComponent(rgb, strokeAlpha))
    }
}'''

FIXED_DRAWABLE = r'''private fun buildSplitOvernightDrawable(
    context: Context,
    rgb: Int,
    rL: Float,
    rR: Float
): android.graphics.drawable.Drawable {
    val radii = floatArrayOf(rL, rL, rR, rR, rR, rR, rL, rL)
    if (!UiStyleHelper.isTintedShifts(context)) {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadii = radii
            setColor(rgb)
        }
    }
    val isLight = UiStyleHelper.isLight(context)
    val fillAlpha = when {
        isLight -> 38
        UiStyleHelper.isAmoled(context) -> 54
        else -> 48
    }
    val strokeAlpha = if (isLight) 95 else 105
    return GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadii = radii
        setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(rgb, fillAlpha))
        setStroke(1, androidx.core.graphics.ColorUtils.setAlphaComponent(rgb, strokeAlpha))
    }
}'''

WEEK_NIGHT_SPANS_COLLECT = r'''        val weekNightSpans = mutableListOf<WeekOvernightSpan>()
        val prevSunDate = weekDates[0].minusDays(1)
        val prevSunData = combinedMap[prevSunDate]
        val prevSunBalance = periodBalance?.dayDetails?.get(prevSunDate)
        prevSunData?.shifts?.forEach { prevSh ->
            if (isOvernightShift(prevSh)) {
                val bgRgb = pickShiftRgb(prevSh, morningRgb, eveningRgb, nightRgb)
                val fgColor = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)
                val isOtherLoc = highlightOther && isOtherLocationShift(prevSh, homeUnit)
                val isAddedFromPlan = prevSunBalance?.changeKind == DayShiftChangeKind.ADDED
                val isModifiedShift = prevSunBalance?.changeKind == DayShiftChangeKind.CHANGED ||
                    prevSunDate in movedOrModifiedDates
                val prefix = when {
                    isOtherLoc && isAddedFromPlan -> "↗ + "
                    isOtherLoc && isModifiedShift -> "↗ ~ "
                    isOtherLoc -> "↗ "
                    isAddedFromPlan -> "+ "
                    isModifiedShift -> "~ "
                    else -> ""
                }
                val monInMonth = (weekDates[0].monthValue == ym.monthValue && weekDates[0].year == ym.year)
                weekNightSpans.add(
                    WeekOvernightSpan(
                        startOffset = 0,
                        endOffset = 0,
                        startsAtMidpoint = false,
                        endsAtMidpoint = true,
                        label = "$prefix→ ${prevSh.endText}",
                        bgRgb = bgRgb,
                        fgColor = fgColor,
                        isOtherLoc = isOtherLoc,
                        hasCurrentMonthDay = monInMonth
                    )
                )
            }
        }
        for (off in 0..6) {
            val d = weekDates[off]
            val dd = weekDayData[off]
            val db = weekDayBalances[off]
            val curInMonth = (d.monthValue == ym.monthValue && d.year == ym.year)
            dd?.shifts?.forEach { sh ->
                if (isOvernightShift(sh)) {
                    val bgRgb = pickShiftRgb(sh, morningRgb, eveningRgb, nightRgb)
                    val fgColor = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)
                    val isOtherLoc = highlightOther && isOtherLocationShift(sh, homeUnit)
                    val isAddedFromPlan = db?.changeKind == DayShiftChangeKind.ADDED
                    val isModifiedShift = db?.changeKind == DayShiftChangeKind.CHANGED ||
                        d in movedOrModifiedDates
                    val prefix = when {
                        isOtherLoc && isAddedFromPlan -> "↗ + "
                        isOtherLoc && isModifiedShift -> "↗ ~ "
                        isOtherLoc -> "↗ "
                        isAddedFromPlan -> "+ "
                        isModifiedShift -> "~ "
                        else -> ""
                    }
                    if (off < 6) {
                        val nextD = weekDates[off + 1]
                        val nextInMonth = (nextD.monthValue == ym.monthValue && nextD.year == ym.year)
                        weekNightSpans.add(
                            WeekOvernightSpan(
                                startOffset = off,
                                endOffset = off + 1,
                                startsAtMidpoint = true,
                                endsAtMidpoint = true,
                                label = "$prefix${sh.startText} → ${sh.endText}",
                                bgRgb = bgRgb,
                                fgColor = fgColor,
                                isOtherLoc = isOtherLoc,
                                hasCurrentMonthDay = curInMonth || nextInMonth
                            )
                        )
                    } else {
                        weekNightSpans.add(
                            WeekOvernightSpan(
                                startOffset = 6,
                                endOffset = 6,
                                startsAtMidpoint = true,
                                endsAtMidpoint = false,
                                label = "$prefix${sh.startText} →",
                                bgRgb = bgRgb,
                                fgColor = fgColor,
                                isOtherLoc = isOtherLoc,
                                hasCurrentMonthDay = curInMonth
                            )
                        )
                    }
                }
            }
        }
'''

EN_STRINGS = [
    ("night_shift_ends_morning", "Night shift ends %1$s (started %2$s)"),
]

FI_STRINGS = [
    ("night_shift_ends_morning", "Yövuoro päättyy %1$s (alkoi %2$s)"),
]


def patch_strings_xml(path: Path, entries: list[tuple[str, str]]) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    to_append = []
    for k, v in entries:
        line = f'    <string name="{k}">{v}</string>'
        pat = re.compile(rf'^[ \t]*<string name="{re.escape(k)}"[^>]*>.*?</string>[ \t]*$', re.MULTILINE | re.DOTALL)
        if pat.search(text):
            text = pat.sub(lambda _m, rep=line: rep, text, count=1)
        else:
            to_append.append(line + "\n")

    if to_append:
        if "</resources>" not in text:
            print(f"  [VIRHE] </resources> ei löytynyt: {path}")
            return False
        text = text.replace("</resources>", "".join(to_append) + "</resources>", 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.relative_to(path.parents[3])}")
        return True
    print(f"  [OK - jo sovellettu] {path.relative_to(path.parents[3])}")
    return False


def patch_grid_renderer(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # Case 1: already patched by previous version -> fix private resolveSurfaceStyle / SurfaceStyle visibility
    if "private data class WeekOvernightSpan(" in text:
        if OLD_BROKEN_DRAWABLE in text:
            text = text.replace(OLD_BROKEN_DRAWABLE, FIXED_DRAWABLE, 1)
            write_text_keep_nl(path, text, nl)
            print("  [PÄIVITETTY - korjattu näkyvyys] NativeShiftsGridRenderer.kt")
            return True
        print("  [OK - jo sovellettu] NativeShiftsGridRenderer.kt")
        return False

    # Case 2: fresh unpatched file -> apply full overnight bar rendering
    top_anchor = '@SuppressLint("ClickableViewAccessibility")'
    if top_anchor not in text:
        print("  [VIRHE] top_anchor ei löytynyt: NativeShiftsGridRenderer.kt")
        return False
    text = text.replace(top_anchor, GRID_HELPERS_TOP + "\n" + top_anchor, 1)

    row_anchor = "        val row = LinearLayout(context).apply {"
    if row_anchor not in text:
        print("  [VIRHE] row_anchor ei löytynyt: NativeShiftsGridRenderer.kt")
        return False
    text = text.replace(row_anchor, WEEK_NIGHT_SPANS_COLLECT + "\n" + row_anchor, 1)

    ph_anchor = "        val spanStartPlaceholders = HashMap<WeekAbsenceSpan, View>()"
    if ph_anchor not in text:
        print("  [VIRHE] ph_anchor ei löytynyt: NativeShiftsGridRenderer.kt")
        return False
    text = text.replace(
        ph_anchor,
        ph_anchor + "\n        val nightPlaceholders = arrayOfNulls<View>(7)",
        1,
    )

    old_shift_loop = """            // 1. TYÖVUOROT AINA YLHÄÄLLÄ (tasaisessa linjassa joka päiväsolussa)
            dayData?.shifts?.forEach { shift ->"""
    new_shift_loop = """            // 1. TYÖVUOROT AINA YLHÄÄLLÄ (tasaisessa linjassa joka päiväsolussa)
            if (weekNightSpans.any { offset in it.startOffset..it.endOffset }) {
                val nightPlaceholder = TextView(context).apply {
                    text = "21:00\\n7:00"
                    UiStyleHelper.applyCappedTextSize(this, 10f)
                    setTypeface(typeface, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    maxLines = 2
                    includeFontPadding = false
                    setLineSpacing(dp(1).toFloat(), 1f)
                    setPadding(dp(2), dp(3), dp(2), dp(3))
                    visibility = View.INVISIBLE
                }
                cell.addView(
                    nightPlaceholder,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(2)
                    }
                )
                nightPlaceholders[offset] = nightPlaceholder
            }

            dayData?.shifts?.filter { !isOvernightShift(it) }?.forEach { shift ->"""
    if old_shift_loop not in text:
        print("  [VIRHE] old_shift_loop ei löytynyt: NativeShiftsGridRenderer.kt")
        return False
    text = text.replace(old_shift_loop, new_shift_loop, 1)

    old_frame_cond = "        if (weekSpans.isEmpty()) {"
    new_frame_cond = "        if (weekSpans.isEmpty() && weekNightSpans.isEmpty()) {"
    if old_frame_cond not in text:
        print("  [VIRHE] old_frame_cond ei löytynyt: NativeShiftsGridRenderer.kt")
        return False
    text = text.replace(old_frame_cond, new_frame_cond, 1)

    old_apply_bounds = """            val applySpanBounds: () -> Unit = {
                val insetPx = dp(2)
                for ((span, spanTv, placeholder) in spanBindings) {"""

    new_apply_bounds = """            val nightSpanBindings = mutableListOf<Pair<WeekOvernightSpan, TextView>>()
            for (nSpan in weekNightSpans) {
                val r = dp(6).toFloat()
                val rL = if (nSpan.startsAtMidpoint) r else 0f
                val rR = if (nSpan.endsAtMidpoint) r else 0f
                val baseBg = if (nSpan.startsAtMidpoint && nSpan.endsAtMidpoint) {
                    UiStyleHelper.shiftBadgeDrawable(context, nSpan.bgRgb, 6f)
                } else {
                    buildSplitOvernightDrawable(context, nSpan.bgRgb, rL, rR)
                }
                val isHalfSegment = (nSpan.startOffset == nSpan.endOffset)
                var lastNightTapX = -1f
                val nightTv = TextView(context).apply {
                    text = nSpan.label
                    setTextColor(nSpan.fgColor)
                    UiStyleHelper.applyCappedTextSize(this, if (isHalfSegment) 8.5f else 9.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    includeFontPadding = false
                    UiStyleHelper.applyTabularNums(this)
                    background = if (nSpan.isOtherLoc) wrapOtherLocationDrawable(context, baseBg, 6f) else baseBg
                    setPadding(if (isHalfSegment) dp(2) else dp(3), dp(3), if (isHalfSegment) dp(2) else dp(3), dp(3))
                    alpha = if (nSpan.hasCurrentMonthDay) 1f else 0.45f
                    visibility = View.INVISIBLE
                    setOnTouchListener { _, ev ->
                        when (ev.actionMasked) {
                            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP -> lastNightTapX = ev.x
                            MotionEvent.ACTION_CANCEL -> lastNightTapX = -1f
                        }
                        false
                    }
                    setOnClickListener { v ->
                        val spanDays = (nSpan.endOffset - nSpan.startOffset + 1).coerceAtLeast(1)
                        val frac = if (v.width > 0 && lastNightTapX >= 0f) {
                            (lastNightTapX / v.width.toFloat()).coerceIn(0f, 0.9999f)
                        } else {
                            0f
                        }
                        val tappedOffset = (nSpan.startOffset + (frac * spanDays).toInt())
                            .coerceIn(nSpan.startOffset, nSpan.endOffset)
                        dayClickActions[tappedOffset]?.invoke()
                    }
                }
                weekFrame.addView(
                    nightTv,
                    FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START)
                )
                nightSpanBindings.add(nSpan to nightTv)
            }

            val applySpanBounds: () -> Unit = {
                val insetPx = dp(2)
                val halfGapPx = dp(2)
                for ((nSpan, nightTv) in nightSpanBindings) {
                    val startCell = dayCells[nSpan.startOffset] ?: continue
                    val endCell = dayCells[nSpan.endOffset] ?: continue
                    val placeholder = nightPlaceholders[nSpan.startOffset] ?: nightPlaceholders[nSpan.endOffset] ?: continue
                    val leftPx = if (nSpan.startsAtMidpoint) {
                        startCell.left + (startCell.width / 2) + halfGapPx
                    } else {
                        startCell.left + dp(1)
                    }
                    val rightPx = if (nSpan.endsAtMidpoint) {
                        endCell.left + (endCell.width / 2) - halfGapPx
                    } else {
                        endCell.right - dp(1)
                    }
                    val targetW = (rightPx - leftPx).coerceAtLeast(0)
                    val targetH = placeholder.height
                    val topPx = row.top + startCell.top + placeholder.top
                    if (targetW > 0 && targetH > 0) {
                        val lp = nightTv.layoutParams as FrameLayout.LayoutParams
                        val changed = lp.width != targetW || lp.height != targetH || lp.leftMargin != leftPx || lp.topMargin != topPx
                        if (changed) {
                            lp.width = targetW
                            lp.height = targetH
                            lp.leftMargin = leftPx
                            lp.topMargin = topPx
                            nightTv.layoutParams = lp
                            nightTv.requestLayout()
                        }
                        nightTv.measure(
                            MeasureSpec.makeMeasureSpec(targetW, MeasureSpec.EXACTLY),
                            MeasureSpec.makeMeasureSpec(targetH, MeasureSpec.EXACTLY)
                        )
                        nightTv.layout(leftPx, topPx, leftPx + targetW, topPx + targetH)
                        if (nightTv.visibility != View.VISIBLE) {
                            nightTv.visibility = View.VISIBLE
                        }
                    }
                }
                for ((span, spanTv, placeholder) in spanBindings) {"""

    if old_apply_bounds not in text:
        print("  [VIRHE] old_apply_bounds ei löytynyt: NativeShiftsGridRenderer.kt")
        return False
    text = text.replace(old_apply_bounds, new_apply_bounds, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsGridRenderer.kt")
        return True
    return False


def patch_week_list_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "incomingOvernightShifts" in text:
        if "UiStyleHelper.tintedShiftBadgeDrawable(" in text:
            text = text.replace(
                "UiStyleHelper.tintedShiftBadgeDrawable(context, bgRgb, 8f)",
                "UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 8f, tintedOverride = true)",
                1,
            )
            write_text_keep_nl(path, text, nl)
            print("  [PÄIVITETTY - korjattu drawable-kutsu] NativeShiftsWeekListSheet.kt")
            return True
        print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")
        return False

    loop_anchor = "        for (entry in entries) {"
    if loop_anchor not in text:
        print("  [VIRHE] loop_anchor ei löytynyt: NativeShiftsWeekListSheet.kt")
        return False
    text = text.replace(
        loop_anchor,
        "        val entryShiftsByDate = entries.associate { it.date to it.shifts }\n" + loop_anchor,
        1,
    )

    shifts_anchor = "            for (sh in entry.shifts) {"
    morning_tail_block = """            val prevDayDate = entry.date.minusDays(1)
            val prevDayShifts = entryShiftsByDate[prevDayDate] ?: combinedMap[prevDayDate]?.shifts.orEmpty()
            val incomingOvernightShifts = prevDayShifts.filter { it.endMinutes in 1 until it.startMinutes }
            for (prevSh in incomingOvernightShifts) {
                dayHasContent = true
                val bgRgb = pickShiftRgb(prevSh, morningRgb, eveningRgb, nightRgb)
                val fgCol = UiStyleHelper.shiftBadgeTextColor(context, bgRgb, tintedOverride = true)
                val isOtherLocList = highlightOther && isOtherLocationShift(prevSh, homeUnit)
                val locRawClean = prevSh.location.replace(NativeShiftsView.LEADING_NUMS_REGEX, "").trim()
                val locClean = ShiftDomainUtils.formatDisplayLocation(context, locRawClean, homeUnit)
                val locWithTag = if (isOtherLocList) {
                    val tag = DemoModeHelper.str(context, R.string.ui_d38cd966)
                    if (locClean.isNotEmpty()) "$locClean ($tag)" else tag
                } else {
                    locClean
                }
                val endLabel = DemoModeHelper.str(
                    context,
                    R.string.night_shift_ends_morning,
                    prevSh.endText,
                    prevSh.startText
                )
                val detailLine = listOf(
                    (if (isOtherLocList) "↗ ↳ " else "↳ ") + endLabel,
                    locWithTag
                ).filter { it.isNotBlank() }.joinToString(" • ")

                dayCard.addView(
                    TextView(context).apply {
                        text = detailLine
                        setTextColor(fgCol)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 8f, tintedOverride = true)
                        setPadding(dp(10), dp(5), dp(10), dp(5))
                        alpha = 0.88f
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            }

"""
    if shifts_anchor not in text:
        print("  [VIRHE] shifts_anchor ei löytynyt: NativeShiftsWeekListSheet.kt")
        return False
    text = text.replace(shifts_anchor, morning_tail_block + shifts_anchor, 1)

    if "&& entry.shifts.isEmpty() && entry.absences.isEmpty()" in text:
        text = text.replace(
            "&& entry.shifts.isEmpty() && entry.absences.isEmpty()",
            "&& incomingOvernightShifts.isEmpty() && entry.shifts.isEmpty() && entry.absences.isEmpty()",
            1,
        )
    elif "if (entry.shifts.isEmpty() && entry.absences.isEmpty()" in text:
        text = text.replace(
            "if (entry.shifts.isEmpty() && entry.absences.isEmpty()",
            "if (incomingOvernightShifts.isEmpty() && entry.shifts.isEmpty() && entry.absences.isEmpty()",
            1,
        )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsWeekListSheet.kt")
        return True
    return False


def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "demoShift(17, 21, 18, 7, nightDesc)" in text:
        print("  [OK - jo sovellettu] DemoModeHelper.kt")
        return False

    old_demo_lists = """        val baseList = if ((variant and 1) == 0) {
            listOf(
                demoShift(-10, 13, -10, 21, eveningDesc),
                demoShift(-9, 7, -9, 15, morningDesc),
                demoShift(-7, 7, -7, 15, morningDesc),
                demoShift(-6, 13, -6, 21, eveningDesc, otherUnitName),
                pastSickLeave,
                pastMorning,
                todayShift,
                partialShift,
                sharedEvening,
                demoShift(3, 21, 4, 7, nightDesc),
                sharedLeave,
                demoShift(10, 7, 10, 15, morningDesc),
                demoShift(11, 13, 11, 21, eveningDesc, otherUnitName),
                demoShift(12, 7, 12, 15, morningDesc),
                demoShift(15, 13, 15, 21, eveningDesc),
                demoShift(16, 7, 16, 15, morningDesc),
                demoShift(18, 21, 19, 7, nightDesc),
                demoShift(22, 7, 22, 15, morningDesc),
                demoShift(23, 13, 23, 21, eveningDesc),
                demoShift(24, 7, 24, 15, morningDesc),
                demoShift(26, 13, 26, 21, eveningDesc),
                demoShift(27, 7, 27, 15, morningDesc)
            )
        } else {
            listOf(
                demoShift(-10, 7, -10, 15, morningDesc),
                demoShift(-9, 13, -9, 21, eveningDesc),
                demoShift(-7, 13, -7, 21, eveningDesc),
                demoShift(-6, 7, -6, 15, morningDesc, otherUnitName),
                pastSickLeave,
                demoShift(-3, 13, -3, 21, eveningDesc),
                todayShift,
                partialShift,
                sharedEvening,
                demoShift(4, 7, 4, 15, morningDesc),
                sharedLeave,
                demoShift(10, 21, 11, 7, nightDesc),
                demoShift(13, 7, 13, 15, morningDesc, otherUnitName),
                demoShift(14, 13, 14, 21, eveningDesc),
                demoShift(17, 7, 17, 15, morningDesc),
                demoShift(18, 13, 18, 21, eveningDesc),
                demoShift(21, 7, 21, 15, morningDesc),
                demoShift(22, 21, 23, 7, nightDesc),
                demoShift(25, 7, 25, 15, morningDesc),
                demoShift(26, 13, 26, 21, eveningDesc)
            )
        }"""

    new_demo_lists = """        val baseList = if ((variant and 1) == 0) {
            listOf(
                demoShift(-12, 21, -11, 7, nightDesc),
                demoShift(-10, 13, -10, 21, eveningDesc),
                demoShift(-9, 7, -9, 15, morningDesc),
                demoShift(-7, 7, -7, 15, morningDesc),
                demoShift(-6, 13, -6, 21, eveningDesc, otherUnitName),
                pastSickLeave,
                pastMorning,
                todayShift,
                partialShift,
                sharedEvening,
                demoShift(3, 21, 4, 7, nightDesc),
                sharedLeave,
                demoShift(10, 7, 10, 15, morningDesc),
                demoShift(11, 13, 11, 21, eveningDesc, otherUnitName),
                demoShift(12, 7, 12, 15, morningDesc),
                demoShift(15, 13, 15, 21, eveningDesc),
                demoShift(16, 7, 16, 15, morningDesc),
                demoShift(17, 21, 18, 7, nightDesc),
                demoShift(18, 21, 19, 7, nightDesc),
                demoShift(19, 21, 20, 7, nightDesc),
                demoShift(22, 7, 22, 15, morningDesc),
                demoShift(23, 13, 23, 21, eveningDesc),
                demoShift(24, 7, 24, 15, morningDesc),
                demoShift(26, 13, 26, 21, eveningDesc),
                demoShift(27, 7, 27, 15, morningDesc)
            )
        } else {
            listOf(
                demoShift(-12, 21, -11, 7, nightDesc),
                demoShift(-10, 7, -10, 15, morningDesc),
                demoShift(-9, 13, -9, 21, eveningDesc),
                demoShift(-7, 13, -7, 21, eveningDesc),
                demoShift(-6, 7, -6, 15, morningDesc, otherUnitName),
                pastSickLeave,
                demoShift(-3, 13, -3, 21, eveningDesc),
                todayShift,
                partialShift,
                sharedEvening,
                demoShift(4, 7, 4, 15, morningDesc),
                sharedLeave,
                demoShift(10, 21, 11, 7, nightDesc),
                demoShift(13, 7, 13, 15, morningDesc, otherUnitName),
                demoShift(14, 13, 14, 21, eveningDesc),
                demoShift(17, 7, 17, 15, morningDesc),
                demoShift(18, 13, 18, 21, eveningDesc),
                demoShift(21, 7, 21, 15, morningDesc),
                demoShift(22, 21, 23, 7, nightDesc),
                demoShift(23, 21, 24, 7, nightDesc),
                demoShift(24, 21, 25, 7, nightDesc),
                demoShift(26, 7, 26, 15, morningDesc),
                demoShift(27, 13, 27, 21, eveningDesc)
            )
        }"""

    if old_demo_lists not in text:
        print("  [VIRHE] old_demo_lists ei löytynyt: DemoModeHelper.kt")
        return False
    text = text.replace(old_demo_lists, new_demo_lists, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt")
        return True
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    changed = 0
    for rel, entries in [
        ("app/src/main/res/values/strings.xml", EN_STRINGS),
        ("app/src/main/res/values-fi/strings.xml", FI_STRINGS),
    ]:
        p = root / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(p, entries):
            changed += 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    for fname, fn in [
        ("NativeShiftsGridRenderer.kt", patch_grid_renderer),
        ("NativeShiftsWeekListSheet.kt", patch_week_list_sheet),
        ("DemoModeHelper.kt", patch_demo_mode_helper),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
