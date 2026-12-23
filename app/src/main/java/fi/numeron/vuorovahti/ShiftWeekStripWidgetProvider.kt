package fi.numeron.vuorovahti

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.View
import android.widget.RemoteViews
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter

class ShiftWeekStripWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        val appCtx = context.applicationContext
        val idsCopy = appWidgetIds.copyOf()
        val pendingResult = goAsync()
        AppCoroutines.launchIo {
            try {
                val snap = buildSnapshot(appCtx)
                for (id in idsCopy) {
                    applySnapshot(appCtx, appWidgetManager, id, snap)
                }
            } catch (_: Exception) {
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private val FMT_SHORT_DATE: DateTimeFormatter = ShiftDomainUtils.FMT_SHORT_DATE
        private val FMT_TIME: DateTimeFormatter = ShiftDomainUtils.FMT_TIME

        private val CELL_IDS = intArrayOf(
            R.id.weekDay0, R.id.weekDay1, R.id.weekDay2, R.id.weekDay3,
            R.id.weekDay4, R.id.weekDay5, R.id.weekDay6
        )
        private val BG_IDS = intArrayOf(
            R.id.weekDayBg0, R.id.weekDayBg1, R.id.weekDayBg2, R.id.weekDayBg3,
            R.id.weekDayBg4, R.id.weekDayBg5, R.id.weekDayBg6
        )
        private val RING_IDS = intArrayOf(
            R.id.weekDayRing0, R.id.weekDayRing1, R.id.weekDayRing2, R.id.weekDayRing3,
            R.id.weekDayRing4, R.id.weekDayRing5, R.id.weekDayRing6
        )
        private val DOW_IDS = intArrayOf(
            R.id.weekDayDow0, R.id.weekDayDow1, R.id.weekDayDow2, R.id.weekDayDow3,
            R.id.weekDayDow4, R.id.weekDayDow5, R.id.weekDayDow6
        )
        private val NUM_IDS = intArrayOf(
            R.id.weekDayNum0, R.id.weekDayNum1, R.id.weekDayNum2, R.id.weekDayNum3,
            R.id.weekDayNum4, R.id.weekDayNum5, R.id.weekDayNum6
        )
        private val TAG_IDS = intArrayOf(
            R.id.weekDayTag0, R.id.weekDayTag1, R.id.weekDayTag2, R.id.weekDayTag3,
            R.id.weekDayTag4, R.id.weekDayTag5, R.id.weekDayTag6
        )
        private val BAR_IDS = intArrayOf(
            R.id.weekDayBar0, R.id.weekDayBar1, R.id.weekDayBar2, R.id.weekDayBar3,
            R.id.weekDayBar4, R.id.weekDayBar5, R.id.weekDayBar6
        )

        private data class DayCell(
            val date: LocalDate,
            val dowText: String,
            val dowColor: Int,
            val numText: String,
            val numColor: Int,
            val tagText: String,
            val tagColor: Int,
            val barColor: Int?,
            val barAlpha: Int,
            val isToday: Boolean
        )

        private data class WeekSnapshot(
            val cardBg: Int,
            val titleText: String,
            val rangeText: String,
            val accentColor: Int,
            val mutedColor: Int,
            val todayBgColor: Int,
            val days: List<DayCell>
        )

        internal fun updateAllWidgetsSync(appCtx: Context) {
            try {
                val manager = AppWidgetManager.getInstance(appCtx)
                val ids = manager.getAppWidgetIds(ComponentName(appCtx, ShiftWeekStripWidgetProvider::class.java))
                if (ids.isEmpty()) return
                val snap = buildSnapshot(appCtx)
                for (id in ids) {
                    applySnapshot(appCtx, manager, id, snap)
                }
            } catch (_: Exception) {
            }
        }

        fun updateAllWidgets(context: Context) {
            val appCtx = context.applicationContext
            if (Looper.myLooper() == Looper.getMainLooper()) {
                AppCoroutines.launchIo { updateAllWidgetsSync(appCtx) }
            } else {
                updateAllWidgetsSync(appCtx)
            }
        }

        private fun compactShiftTag(shift: WorkShift, isOther: Boolean): String {
            val prefix = if (isOther) "↗" else ""
            return if (shift.start.minute == 0 && shift.end.minute == 0) {
                "$prefix${shift.start.hour}–${shift.end.hour}"
            } else {
                "$prefix${shift.start.format(FMT_TIME)}"
            }
        }

        private fun buildSnapshot(context: Context): WeekSnapshot {
            val isDemo = DemoModeHelper.isDemoEnabled(context)
            val isLight = UiStyleHelper.isLight(context)
            val isAmoled = UiStyleHelper.isAmoled(context)
            val prefs = context.numeronPrefs()

            val morningRgb = prefs.getInt("color_morning_rgb", SettingsDialogHelper.DEFAULT_MORNING_RGB)
            val eveningRgb = prefs.getInt("color_evening_rgb", SettingsDialogHelper.DEFAULT_EVENING_RGB)
            val nightRgb = prefs.getInt("color_night_rgb", SettingsDialogHelper.DEFAULT_NIGHT_RGB)

            val shifts = if (isDemo) {
                DemoModeHelper.generateDemoWorkShifts(context)
            } else {
                CalendarSyncHelper.loadCachedShifts(context)
            }.orEmpty()

            val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
            val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
            val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
            val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
            val weekendColor = UiStyleHelper.parseColorCached(UiStyleHelper.weekendTextHex(context))
            val otherLocColor = UiStyleHelper.parseColorCached(UiStyleHelper.otherLocationBarHex(context))
            val todayBgColor = UiStyleHelper.parseColorCached(UiStyleHelper.todayCellHex(context))
            val vacColor = UiStyleHelper.parseColorCached(UiStyleHelper.vacationBadgeBgHex(context))
            val sickColor = UiStyleHelper.parseColorCached(UiStyleHelper.sickBadgeBgHex(context))
            val otherAbsColor = UiStyleHelper.parseColorCached(UiStyleHelper.otherAbsenceBadgeBgHex(context))

            val weekdays = ShiftDomainUtils.getWeekdaysShort(context)
            val today = LocalDate.now()
            val endDay = today.plusDays(6)

            val workByStart = HashMap<LocalDate, MutableList<WorkShift>>()
            val overnightInto = HashMap<LocalDate, WorkShift>()
            val allDayLeaves = shifts.filter { it.isAllDayLeave }

            for (ws in shifts) {
                if (ws.isAllDayLeave) continue
                val sd = ws.start.toLocalDate()
                workByStart.getOrPut(sd) { mutableListOf() }.add(ws)
                val ed = ws.end.toLocalDate()
                if (ed.isAfter(sd) && (ws.end.hour > 0 || ws.end.minute > 0)) {
                    overnightInto.putIfAbsent(ed, ws)
                }
            }

            val leaveLabel = DemoModeHelper.str(context, R.string.widget_week_leave)
            val sickLabel = DemoModeHelper.str(context, R.string.widget_week_sick)

            val cells = (0..6).map { i ->
                val date = today.plusDays(i.toLong())
                val isToday = (i == 0)
                val isWeekend = date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY
                val dowText = weekdays[date.dayOfWeek.value - 1]
                val dowColor = when {
                    isToday -> accentColor
                    isWeekend -> weekendColor
                    else -> mutedColor
                }
                val ws = workByStart[date]?.minByOrNull { it.start }
                val prevNight = overnightInto[date]
                val leave = allDayLeaves.firstOrNull {
                    !it.start.toLocalDate().isAfter(date) && it.end.toLocalDate().isAfter(date)
                }

                val tagText: String
                val tagColor: Int
                val barColor: Int?
                val barAlpha: Int
                when {
                    ws != null -> {
                        val isOther = ws.location.isNotBlank() &&
                            ShiftDomainUtils.isOtherLocation(context, ws.location, ws.title)
                        val cat = ShiftDomainUtils.classifyShift(ws)
                        barColor = when (cat) {
                            ShiftDomainUtils.ShiftCategory.NIGHT -> nightRgb
                            ShiftDomainUtils.ShiftCategory.EVENING -> eveningRgb
                            ShiftDomainUtils.ShiftCategory.MORNING -> morningRgb
                        }
                        barAlpha = 255
                        tagText = compactShiftTag(ws, isOther)
                        tagColor = if (isOther) otherLocColor else primaryColor
                    }
                    prevNight != null -> {
                        barColor = nightRgb
                        barAlpha = 145
                        tagText = "→${prevNight.end.hour}"
                        tagColor = secondaryColor
                    }
                    leave != null -> {
                        val lower = leave.title.lowercase()
                        val isSick = ShiftDomainUtils.isSickStyledAbsence(
                            if (lower.contains("sair") || lower.contains("sick")) "sick" else "other",
                            leave.title
                        )
                        val isVac = lower.contains("loma") || lower.contains("leave") || lower.contains("vacation")
                        barColor = when {
                            isSick -> sickColor
                            isVac -> vacColor
                            else -> otherAbsColor
                        }
                        barAlpha = 235
                        tagText = if (isSick) sickLabel else leaveLabel
                        tagColor = secondaryColor
                    }
                    else -> {
                        barColor = null
                        barAlpha = 0
                        tagText = "–"
                        tagColor = mutedColor
                    }
                }

                DayCell(
                    date = date,
                    dowText = dowText,
                    dowColor = dowColor,
                    numText = date.dayOfMonth.toString(),
                    numColor = if (isToday) accentColor else primaryColor,
                    tagText = tagText,
                    tagColor = tagColor,
                    barColor = barColor,
                    barAlpha = barAlpha,
                    isToday = isToday
                )
            }

            val cardBg = when {
                isLight -> R.drawable.bg_widget_card_light
                isAmoled -> R.drawable.bg_widget_card_amoled
                else -> R.drawable.bg_widget_card
            }
            val titleText = if (shifts.isEmpty()) {
                DemoModeHelper.str(context, R.string.widget_week_empty)
            } else {
                DemoModeHelper.str(context, R.string.widget_week_title)
            }
            val rangeText = "${today.format(FMT_SHORT_DATE)}–${endDay.format(FMT_SHORT_DATE)}"

            return WeekSnapshot(
                cardBg = cardBg,
                titleText = titleText,
                rangeText = rangeText,
                accentColor = accentColor,
                mutedColor = mutedColor,
                todayBgColor = todayBgColor,
                days = cells
            )
        }

        private fun applySnapshot(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            snap: WeekSnapshot
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_week_strip).apply {
                setInt(R.id.weekWidgetRoot, "setBackgroundResource", snap.cardBg)
                setTextViewText(R.id.weekWidgetTitle, snap.titleText)
                setTextColor(R.id.weekWidgetTitle, snap.accentColor)
                setTextViewText(R.id.weekWidgetRange, snap.rangeText)
                setTextColor(R.id.weekWidgetRange, snap.mutedColor)

                for (i in 0..6) {
                    val cell = snap.days[i]
                    setTextViewText(DOW_IDS[i], cell.dowText)
                    setTextColor(DOW_IDS[i], cell.dowColor)
                    setTextViewText(NUM_IDS[i], cell.numText)
                    setTextColor(NUM_IDS[i], cell.numColor)
                    setTextViewText(TAG_IDS[i], cell.tagText)
                    setTextColor(TAG_IDS[i], cell.tagColor)

                    if (cell.isToday) {
                        setViewVisibility(BG_IDS[i], View.VISIBLE)
                        setInt(BG_IDS[i], "setColorFilter", snap.todayBgColor)
                        setInt(BG_IDS[i], "setImageAlpha", 235)
                        setViewVisibility(RING_IDS[i], View.VISIBLE)
                        setInt(RING_IDS[i], "setColorFilter", snap.accentColor)
                    } else {
                        setViewVisibility(BG_IDS[i], View.INVISIBLE)
                        setViewVisibility(RING_IDS[i], View.GONE)
                    }

                    if (cell.barColor != null) {
                        setViewVisibility(BAR_IDS[i], View.VISIBLE)
                        setInt(BAR_IDS[i], "setColorFilter", cell.barColor)
                        setInt(BAR_IDS[i], "setImageAlpha", cell.barAlpha)
                    } else {
                        setViewVisibility(BAR_IDS[i], View.INVISIBLE)
                    }

                    val openDateIntent = Intent(context, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                        putExtra("OPEN_SHIFTS_DATE", cell.date.toString())
                    }
                    val pi = PendingIntent.getActivity(
                        context,
                        9100 + (appWidgetId % 50) * 10 + i,
                        openDateIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    setOnClickPendingIntent(CELL_IDS[i], pi)
                }
            }
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
