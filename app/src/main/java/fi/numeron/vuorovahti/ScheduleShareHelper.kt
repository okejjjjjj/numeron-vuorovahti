package fi.numeron.vuorovahti

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.TypedValue
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.graphics.ColorUtils
import java.io.File
import java.io.FileOutputStream
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import android.app.Activity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object ScheduleShareHelper {

    private const val PREFS_NAME = ShiftDomainUtils.PREFS_NAME
    private const val SHARE_CACHE_MAX_AGE_MS = 24L * 60L * 60L * 1000L
    @Volatile
    private var isRenderingPng: Boolean = false

    private val FMT_SHORT_DATE: DateTimeFormatter = ShiftDomainUtils.FMT_SHORT_DATE
    private val FMT_FULL_DATE: DateTimeFormatter = ShiftDomainUtils.FMT_DATE_SINGLE

    private fun shiftDurationMinutes(date: LocalDate, shift: CalendarDisplayShift): Int = ShiftDomainUtils.shiftDurationMinutes(date, shift)

    private fun buildPeriodTitle(context: Context, periodStart: LocalDate, periodEnd: LocalDate): Pair<String, String> {
        val label = "${periodStart.format(FMT_SHORT_DATE)}–${periodEnd.format(FMT_SHORT_DATE)}"
        val title = DemoModeHelper.str(context, R.string.share_period_title, label)
        return label to title
    }

    fun showShareDialog(
        context: Context,
        ym: YearMonth,
        monthTitle: String,
        allDayMap: Map<LocalDate, CalendarDisplayDay>,
        periodStart: LocalDate,
        periodEnd: LocalDate
    ) {
        val dp = { v: Int -> UiStyleHelper.dp(context, v) }
        val btnBg = UiStyleHelper.headerCellHex(context)
        val softTextColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSoftHex(context))

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(6))
        }

        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_c8784115)
                setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context)))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.06f
                setPadding(0, 0, 0, dp(12))
            }
        )

        val (periodLabel, periodTitle) = buildPeriodTitle(context, periodStart, periodEnd)
        val monthStart = ym.atDay(1)
        val monthEnd = ym.atEndOfMonth()

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)

        fun addOptionButton(label: String, primary: Boolean, onClick: () -> Unit) {
            val btn = Button(context).apply {
                text = label
                isAllCaps = false
                setTextColor(if (primary) Color.WHITE else softTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(typeface, Typeface.BOLD)
                background = if (primary) {
                    UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
                }
                setPadding(dp(14), dp(12), dp(14), dp(12))
                minHeight = dp(46)
                minimumHeight = dp(46)
                UiStyleHelper.attachPressScale(this)
                setOnClickListener {
                    dialog.dismiss()
                    onClick()
                }
            }
            root.addView(
                btn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(8)
                }
            )
        }

        val showShiftPeriods = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean("show_shift_periods", true)

        if (showShiftPeriods) {
            addOptionButton(
                DemoModeHelper.str(context, R.string.share_period_img, periodLabel),
                primary = true
            ) {
                shareAsPng(context, periodTitle, periodStart, periodEnd, allDayMap)
            }

            addOptionButton(
                DemoModeHelper.str(context, R.string.share_period_text, periodLabel),
                primary = false
            ) {
                shareAsText(context, periodTitle, periodStart, periodEnd, allDayMap)
            }
        }

        addOptionButton(
            DemoModeHelper.str(context, R.string.share_month_img, monthTitle),
            primary = !showShiftPeriods
        ) {
            shareAsPng(context, monthTitle, monthStart, monthEnd, allDayMap)
        }

        addOptionButton(
            DemoModeHelper.str(context, R.string.share_month_text, monthTitle),
            primary = false
        ) {
            shareAsText(context, monthTitle, monthStart, monthEnd, allDayMap)
        }

        val btnCancel = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_10cb154e)
            isAllCaps = false
            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            background = UiStyleHelper.rippleTransparentBg(context, 12f)
            setOnClickListener { dialog.dismiss() }
        }
        root.addView(
            btnCancel,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(40)
            ).apply {
                topMargin = dp(2)
            }
        )

        dialog.show()
    }

    fun sharePeriodDirectly(
        context: Context,
        periodStart: LocalDate,
        periodEnd: LocalDate,
        allDayMap: Map<LocalDate, CalendarDisplayDay>,
        asImage: Boolean
    ) {
        val (_, title) = buildPeriodTitle(context, periodStart, periodEnd)
        if (asImage) {
            shareAsPng(context, title, periodStart, periodEnd, allDayMap)
        } else {
            shareAsText(context, title, periodStart, periodEnd, allDayMap)
        }
    }

    fun shareAsText(
        context: Context,
        title: String,
        startDate: LocalDate,
        endDate: LocalDate,
        allDayMap: Map<LocalDate, CalendarDisplayDay>
    ) {
        val en = DemoModeHelper.isEnglish(context)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val showHolidays = prefs.getBoolean("show_finnish_holidays", true)
        val highlightOther = DemoModeHelper.isHighlightOtherLocationEnabled(context)
        val homeUnit = DemoModeHelper.resolveHomeUnitName(context)
        val dows = ShiftDomainUtils.getWeekdaysShort(context)

        val sb = StringBuilder()
        sb.append(title).append("\n")
        sb.append("${startDate.format(FMT_FULL_DATE)} – ${endDate.format(FMT_FULL_DATE)}\n")
        sb.append("────────────────────\n")

        var totalMin = 0
        var shiftCount = 0
        var d = startDate
        while (!d.isAfter(endDate)) {
            val day = allDayMap[d]
            val holiday = if (showHolidays) FinnishHolidays.getHolidayName(context, d) else null
            val hasShifts = day != null && day.shifts.isNotEmpty()
            val hasAbs = day != null && day.absences.isNotEmpty()

            if (hasShifts || hasAbs || holiday != null) {
                val dow = dows[d.dayOfWeek.value - 1]
                val dStr = d.format(FMT_SHORT_DATE)
                val items = mutableListOf<String>()

                day?.shifts?.forEach { s ->
                    shiftCount++
                    totalMin += shiftDurationMinutes(d, s)
                    val isOtherLoc = highlightOther && s.location.isNotBlank() &&
                        ShiftDomainUtils.isOtherLocation(homeUnit, s.location, s.rawTitle)
                    val prefix = if (isOtherLoc) "↗ " else ""
                    val displayLoc = ShiftDomainUtils.formatDisplayLocation(context, s.location, homeUnit)
                    val loc = displayLoc.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                    items.add("$prefix${s.startText}–${s.endText}$loc")
                }
                day?.absences?.forEach { a ->
                    items.add(a.title)
                }
                if (holiday != null) {
                    items.add("[$holiday]")
                }
                sb.append("$dow $dStr  ${items.joinToString(" • ")}\n")
            }
            d = d.plusDays(1)
        }

        if (shiftCount > 0) {
            val hoursStr = formatHours(totalMin, en)
            val word = DemoModeHelper.str(context, if (shiftCount == 1) R.string.shift_word_one else R.string.shift_word_many)
            sb.append("────────────────────\n")
            sb.append(DemoModeHelper.str(context, R.string.share_total_line, shiftCount, word, hoursStr))
        } else {
            sb.append(DemoModeHelper.str(context, R.string.ui_93f56589))
        }

        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, sb.toString())
        }
        try {
            context.startActivity(Intent.createChooser(intent, DemoModeHelper.str(context, R.string.ui_9be76301)))
        } catch (_: Exception) {
            Toast.makeText(
                context,
                DemoModeHelper.str(context, R.string.ui_4c5d9a73),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    fun shareAsPng(
        context: Context,
        title: String,
        startDate: LocalDate,
        endDate: LocalDate,
        allDayMap: Map<LocalDate, CalendarDisplayDay>
    ) {
        if (isRenderingPng) {
            Toast.makeText(
                context,
                DemoModeHelper.str(context, R.string.ui_1892d971),
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        isRenderingPng = true
        val appCtx = context.applicationContext
        val dayMapSnapshot = allDayMap.toMap()

        AppCoroutines.launchIo {
            val uri = try {
                val bitmap = renderScheduleBitmap(appCtx, title, startDate, endDate, dayMapSnapshot)
                val outDir = File(appCtx.cacheDir, "shared_schedules").apply { mkdirs() }
                val cutoffMs = System.currentTimeMillis() - SHARE_CACHE_MAX_AGE_MS
                outDir.listFiles()?.forEach { old ->
                    if (old.isFile && old.lastModified() < cutoffMs) {
                        old.delete()
                    }
                }
                val outFile = File(outDir, "vuorolista_${startDate}_${endDate}.png")
                try {
                    FileOutputStream(outFile).use { fos ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 95, fos)
                    }
                } finally {
                    bitmap.recycle()
                }
                FileProvider.getUriForFile(appCtx, "${appCtx.packageName}.fileprovider", outFile)
            } catch (_: Exception) {
                null
            }

            withContext(Dispatchers.Main) {
                try {
                    val hostAct = context as? Activity
                    if (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed)) {
                        return@withContext
                    }
                    if (uri == null) {
                        Toast.makeText(
                            hostAct ?: appCtx,
                            DemoModeHelper.str(context, R.string.ui_760751d4),
                            Toast.LENGTH_SHORT
                        ).show()
                        return@withContext
                    }
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "image/png"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, title)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    val chooser = Intent.createChooser(
                        intent,
                        DemoModeHelper.str(context, R.string.ui_a3a98f2b)
                    ).apply {
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        if (hostAct == null) {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    }
                    (hostAct ?: appCtx).startActivity(chooser)
                } catch (_: Exception) {
                    Toast.makeText(
                        appCtx,
                        DemoModeHelper.str(context, R.string.ui_760751d4),
                        Toast.LENGTH_SHORT
                    ).show()
                } finally {
                    isRenderingPng = false
                }
            }
        }
    }

    private fun renderScheduleBitmap(
        context: Context,
        title: String,
        startDate: LocalDate,
        endDate: LocalDate,
        allDayMap: Map<LocalDate, CalendarDisplayDay>
    ): Bitmap {
        val en = DemoModeHelper.isEnglish(context)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val morningRgb = prefs.getInt("color_morning_rgb", SettingsDialogHelper.DEFAULT_MORNING_RGB)
        val eveningRgb = prefs.getInt("color_evening_rgb", SettingsDialogHelper.DEFAULT_EVENING_RGB)
        val nightRgb = prefs.getInt("color_night_rgb", SettingsDialogHelper.DEFAULT_NIGHT_RGB)
        val showHolidays = prefs.getBoolean("show_finnish_holidays", true)
        val highlightOther = DemoModeHelper.isHighlightOtherLocationEnabled(context)
        val homeUnit = DemoModeHelper.resolveHomeUnitName(context)
        val otherLocStrokeColor = UiStyleHelper.parseColorCached("#F59E0B")
        val tintedShifts = UiStyleHelper.isTintedShifts(context)
        val isLightPng = UiStyleHelper.isLight(context)

        // Ratkaistaan teemavärit kerran ennen viikko-/päiväsilmukoita
        val bgColor = UiStyleHelper.parseColorCached(UiStyleHelper.bgHex(context))
        val cardColor = UiStyleHelper.parseColorCached(UiStyleHelper.cardHex(context))
        val borderColor = UiStyleHelper.parseColorCached(UiStyleHelper.borderHex(context))
        val textPrimaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val textSecondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val textSoftColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSoftHex(context))
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val headerCellColor = UiStyleHelper.parseColorCached(UiStyleHelper.headerCellHex(context))
        val weekendHeaderColor = UiStyleHelper.parseColorCached(UiStyleHelper.weekendHeaderHex(context))
        val weekendTextColor = UiStyleHelper.parseColorCached(UiStyleHelper.weekendTextHex(context))
        val otherMonthCellColor = UiStyleHelper.parseColorCached(UiStyleHelper.otherMonthCellHex(context))
        val holidayCellColor = UiStyleHelper.parseColorCached(UiStyleHelper.holidayCellHex(context))
        val weekendCellColor = UiStyleHelper.parseColorCached(UiStyleHelper.weekendCellHex(context))
        val otherMonthTextColor = UiStyleHelper.parseColorCached(UiStyleHelper.otherMonthTextHex(context))
        val holidayTextColor = UiStyleHelper.parseColorCached(UiStyleHelper.holidayTextHex(context))
        val holidaySubTextColor = UiStyleHelper.parseColorCached(UiStyleHelper.holidaySubTextHex(context))
        val darkBadgeTextColor = UiStyleHelper.parseColorCached("#0B111A")
        val vacBgColor = UiStyleHelper.parseColorCached("#15803D")
        val sickBgColor = UiStyleHelper.parseColorCached("#993A3A")
        val otherAbsBgColor = UiStyleHelper.parseColorCached("#334155")

        val gridStart = startDate.with(DayOfWeek.MONDAY)
        val gridEnd = endDate.with(DayOfWeek.SUNDAY)
        val weekCount = ((ChronoUnit.DAYS.between(gridStart, gridEnd) / 7L) + 1L).toInt().coerceAtLeast(1)

        val width = 1080
        val pad = 32
        val headerH = 122
        val dowH = 44
        val rowH = 136
        val footerH = 88
        val height = pad + headerH + dowH + (weekCount * rowH) + footerH + pad

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(bgColor)

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
            color = borderColor
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textPrimaryColor
            textSize = 40f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            textSize = 24f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val dowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textSecondaryColor
            textSize = 22f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val dayNumPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 22f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 19f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val smallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 16f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        // Otsikko
        val rangeSub = "${startDate.format(FMT_FULL_DATE)} – ${endDate.format(FMT_FULL_DATE)}"
        canvas.drawText(title, pad.toFloat(), (pad + 46).toFloat(), titlePaint)
        canvas.drawText(rangeSub, pad.toFloat(), (pad + 86).toFloat(), subPaint)

        val tableLeft = pad.toFloat()
        val tableWidth = (width - pad * 2).toFloat()
        val colW = tableWidth / 7f
        var y = (pad + headerH).toFloat()

        // Viikonpäiväotsikot
        val dows = ShiftDomainUtils.getWeekdaysShort(context)
        for (c in 0..6) {
            val x = tableLeft + c * colW
            val rect = RectF(x, y, x + colW, y + dowH)
            fillPaint.color = if (c >= 5) weekendHeaderColor else headerCellColor
            canvas.drawRect(rect, fillPaint)
            dowPaint.color = if (c >= 5) weekendTextColor else textSecondaryColor
            canvas.drawText(dows[c], x + colW / 2f, y + dowH * 0.68f, dowPaint)
        }
        y += dowH

        var shiftCount = 0
        var totalMinutes = 0
        var morningCount = 0
        var eveningCount = 0
        var nightCount = 0

        var cursor = gridStart
        for (w in 0 until weekCount) {
            for (c in 0..6) {
                val date = cursor.plusDays(c.toLong())
                val inRange = !date.isBefore(startDate) && !date.isAfter(endDate)
                val isWeekend = (c == 5 || c == 6)
                val holidayName = if (showHolidays && inRange) FinnishHolidays.getHolidayName(context, date) else null
                val dayData = if (inRange) allDayMap[date] else null

                val x = tableLeft + c * colW
                val rect = RectF(x + 2f, y + 2f, x + colW - 2f, y + rowH - 2f)
                fillPaint.color = when {
                    !inRange -> otherMonthCellColor
                    holidayName != null -> holidayCellColor
                    isWeekend -> weekendCellColor
                    else -> cardColor
                }
                canvas.drawRoundRect(rect, 10f, 10f, fillPaint)

                // Päivänumero
                dayNumPaint.color = when {
                    !inRange -> otherMonthTextColor
                    holidayName != null -> holidayTextColor
                    isWeekend -> weekendTextColor
                    else -> textPrimaryColor
                }
                canvas.drawText(date.dayOfMonth.toString(), x + 12f, y + 30f, dayNumPaint)

                var itemY = y + 38f

                // 1. Työvuorot: lasketaan kaikki päivän vuorot koosteeseen ja piirretään enintään 2 soluun
                dayData?.shifts?.forEachIndexed { idx, shift ->
                    shiftCount++
                    totalMinutes += shiftDurationMinutes(date, shift)
                    val bgRgb = when (ShiftDomainUtils.classifyShift(shift)) {
                        ShiftDomainUtils.ShiftCategory.NIGHT -> {
                            nightCount++
                            nightRgb
                        }
                        ShiftDomainUtils.ShiftCategory.EVENING -> {
                            eveningCount++
                            eveningRgb
                        }
                        ShiftDomainUtils.ShiftCategory.MORNING -> {
                            morningCount++
                            morningRgb
                        }
                    }
                    if (idx < 2) {
                        val badgeH = 54f
                        val badgeRect = RectF(x + 7f, itemY, x + colW - 7f, (itemY + badgeH).coerceAtMost(y + rowH - 6f))
                        val fg: Int
                        if (tintedShifts) {
                            fillPaint.color = ColorUtils.setAlphaComponent(bgRgb, if (isLightPng) 38 else 56)
                            canvas.drawRoundRect(badgeRect, 10f, 10f, fillPaint)
                            strokePaint.color = ColorUtils.setAlphaComponent(bgRgb, if (isLightPng) 95 else 115)
                            canvas.drawRoundRect(badgeRect, 10f, 10f, strokePaint)
                            strokePaint.color = borderColor
                            fillPaint.color = bgRgb
                            val accentRect = RectF(badgeRect.left, badgeRect.top, badgeRect.left + 7f, badgeRect.bottom)
                            canvas.drawRoundRect(accentRect, 4f, 4f, fillPaint)
                            fg = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)
                        } else {
                            val lum = 0.299 * Color.red(bgRgb) + 0.587 * Color.green(bgRgb) + 0.114 * Color.blue(bgRgb)
                            fg = if (lum > 150.0) darkBadgeTextColor else Color.WHITE
                            fillPaint.color = bgRgb
                            canvas.drawRoundRect(badgeRect, 10f, 10f, fillPaint)
                        }
                        val isOtherLoc = highlightOther && shift.location.isNotBlank() &&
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
                        canvas.drawText(shift.endText, x + colW / 2f, itemY + 46f, badgeTextPaint)
                        itemY += badgeH + 6f
                    }
                }

                // 2. Poissaolot
                dayData?.absences?.take(1)?.forEach { absItem ->
                    if (itemY + 28f <= y + rowH - 4f) {
                        val absBgColor = when (absItem.kind) {
                            "vacation" -> vacBgColor
                            "sick" -> sickBgColor
                            else -> otherAbsBgColor
                        }
                        val badgeRect = RectF(x + 7f, itemY, x + colW - 7f, itemY + 28f)
                        fillPaint.color = absBgColor
                        canvas.drawRoundRect(badgeRect, 8f, 8f, fillPaint)
                        smallPaint.color = Color.WHITE
                        val clipped = clipText(absItem.title, smallPaint, colW - 22f)
                        canvas.drawText(clipped, x + 11f, itemY + 20f, smallPaint)
                        itemY += 32f
                    }
                }

                // 3. Arkipyhä mahdollisen työvuoron alla
                if (holidayName != null && itemY + 18f <= y + rowH - 4f) {
                    smallPaint.color = holidaySubTextColor
                    val clipped = clipText(holidayName, smallPaint, colW - 18f)
                    canvas.drawText(clipped, x + 10f, itemY + 16f, smallPaint)
                }
            }
            y += rowH
            cursor = cursor.plusWeeks(1)
        }

        // Alakooste
        val footerRect = RectF(tableLeft, y + 14f, tableLeft + tableWidth, y + footerH - 4f)
        fillPaint.color = cardColor
        canvas.drawRoundRect(footerRect, 18f, 18f, fillPaint)
        canvas.drawRoundRect(footerRect, 18f, 18f, strokePaint)

        val summaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textSoftColor
            textSize = 23f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val summaryText = if (shiftCount > 0) {
            val hoursStr = formatHours(totalMinutes, en)
            val word = DemoModeHelper.str(context, if (shiftCount == 1) R.string.shift_word_one else R.string.shift_word_many)
            val parts = mutableListOf<String>()
            if (morningCount > 0) parts.add(DemoModeHelper.str(context, R.string.breakdown_morn, morningCount))
            if (eveningCount > 0) parts.add(DemoModeHelper.str(context, R.string.breakdown_eve, eveningCount))
            if (nightCount > 0) parts.add(DemoModeHelper.str(context, R.string.breakdown_night, nightCount))
            val breakdown = if (parts.isNotEmpty()) "  •  ${parts.joinToString(" / ")}" else ""
            "$shiftCount $word • $hoursStr h$breakdown"
        } else {
            DemoModeHelper.str(context, R.string.ui_a638e01a)
        }
        canvas.drawText(summaryText, width / 2f, y + 58f, summaryPaint)

        return bitmap
    }

    private fun clipText(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        val ellipsis = "…"
        val avail = (maxWidth - paint.measureText(ellipsis)).coerceAtLeast(0f)
        val count = paint.breakText(text, true, avail, null).coerceAtLeast(1)
        return text.substring(0, count.coerceAtMost(text.length)) + ellipsis
    }

    fun formatHours(totalMinutes: Int, en: Boolean): String {
        return if (totalMinutes % 60 == 0) {
            "${totalMinutes / 60}"
        } else {
            String.format(Locale.US, "%.1f", totalMinutes / 60.0).replace(".", if (en) "." else ",")
        }
    }
}
