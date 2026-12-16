package fi.numeron.vuorovahti

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import android.os.Looper

class ShiftWidgetProvider : AppWidgetProvider() {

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
                val snapshot = buildSnapshot(appCtx)
                for (appWidgetId in idsCopy) {
                    applySnapshot(appCtx, appWidgetManager, appWidgetId, snapshot)
                }
            } catch (_: Exception) {
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private val FMT_TIME: DateTimeFormatter = ShiftDomainUtils.FMT_TIME
        private val FMT_DATE: DateTimeFormatter = ShiftDomainUtils.FMT_SHORT_DATE

        private data class WidgetSnapshot(
            val isClockedIn: Boolean,
            val cardBg: Int,
            val accentColor: Int,
            val statusText: String,
            val statusColor: Int,
            val mainLine: String,
            val mainTextColor: Int,
            val subLine: String,
            val subTextColor: Int,
            val btnLabel: String,
            val btnBg: Int
        )

        private fun updateAllWidgetsSync(appCtx: Context) {
            try {
                val manager = AppWidgetManager.getInstance(appCtx)
                val ids = manager.getAppWidgetIds(ComponentName(appCtx, ShiftWidgetProvider::class.java))
                if (ids.isEmpty()) return
                val snapshot = buildSnapshot(appCtx)
                for (id in ids) {
                    applySnapshot(appCtx, manager, id, snapshot)
                }
            } catch (_: Exception) {
            }
        }

        fun updateAllWidgets(context: Context) {
            val appCtx = context.applicationContext
            if (Looper.myLooper() == Looper.getMainLooper()) {
                AppCoroutines.launchIo {
                    updateAllWidgetsSync(appCtx)
                }
            } else {
                updateAllWidgetsSync(appCtx)
            }
        }

        private fun pickShiftColor(context: Context, shift: WorkShift?): Int {
            if (shift == null) return UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
            val prefs = context.numeronPrefs()
            val morningRgb = prefs.getInt("color_morning_rgb", SettingsDialogHelper.DEFAULT_MORNING_RGB)
            val eveningRgb = prefs.getInt("color_evening_rgb", SettingsDialogHelper.DEFAULT_EVENING_RGB)
            val nightRgb = prefs.getInt("color_night_rgb", SettingsDialogHelper.DEFAULT_NIGHT_RGB)
            return when (ShiftDomainUtils.classifyShift(shift)) {
                ShiftDomainUtils.ShiftCategory.NIGHT -> nightRgb
                ShiftDomainUtils.ShiftCategory.EVENING -> eveningRgb
                ShiftDomainUtils.ShiftCategory.MORNING -> morningRgb
            }
        }

        private fun isOtherLocationWidgetShift(context: Context, shift: WorkShift): Boolean {
            if (shift.isAllDayLeave || shift.location.isBlank()) return false
            return ShiftDomainUtils.isOtherLocation(context, shift.location, shift.title)
        }

        private fun formatDurationShort(context: Context, mins: Long): String {
            val h = mins / 60L
            val m = mins % 60L
            return when {
                h > 0L && m > 0L -> DemoModeHelper.str(context, R.string.dur_hm, h, m)
                h > 0L -> DemoModeHelper.str(context, R.string.dur_h, h)
                else -> DemoModeHelper.str(context, R.string.dur_m, m)
            }
        }

        private fun buildSnapshot(context: Context): WidgetSnapshot {
            val isDemo = DemoModeHelper.isDemoEnabled(context)
            val isLight = UiStyleHelper.isLight(context)
            val isAmoled = UiStyleHelper.isAmoled(context)
            val prefs = context.numeronPrefs()

            val isClockedIn = if (isDemo) {
                prefs.getBoolean("demo_stamped_in", false)
            } else {
                NumeronCacheStore.loadCachedStampingState(context)
                    ?.nextDirection?.equals("OUT", ignoreCase = true) == true
            }

            val shifts = if (isDemo) {
                DemoModeHelper.generateDemoWorkShifts(context)
            } else {
                CalendarSyncHelper.loadCachedShifts(context)
            }.orEmpty()

            val now = LocalDateTime.now()
            val today = LocalDate.now()
            val ongoingShift = shifts
                .filter { !it.isAllDayLeave && !it.start.isAfter(now.plusMinutes(30)) && it.end.isAfter(now.minusHours(3)) }
                .minByOrNull { it.start }
            val activeOrNext = shifts
                .filter { !it.isAllDayLeave && it.end.isAfter(now) }
                .minByOrNull { it.start }

            val displayShift = if (isClockedIn && ongoingShift != null) ongoingShift else activeOrNext

            val statusText = when {
                isClockedIn && ongoingShift != null -> {
                    val remMins = Duration.between(now, ongoingShift.end).toMinutes()
                    if (remMins > 0L) {
                        val remStr = formatDurationShort(context, remMins)
                        DemoModeHelper.str(context, R.string.widget_clocked_in_left, remStr)
                    } else if (remMins == 0L) {
                        DemoModeHelper.str(context, R.string.ui_6544d5d8)
                    } else {
                        val overStr = formatDurationShort(context, -remMins)
                        DemoModeHelper.str(context, R.string.widget_clocked_in_over, overStr)
                    }
                }
                isClockedIn -> DemoModeHelper.str(context, R.string.ui_81494dcb)
                activeOrNext != null && !activeOrNext.start.isAfter(now) -> DemoModeHelper.str(context, R.string.ui_85788c42)
                else -> DemoModeHelper.str(context, R.string.ui_47a43d2d)
            }

            val statusColor = UiStyleHelper.parseColorCached(
                if (isClockedIn) UiStyleHelper.positiveTextHex(context) else UiStyleHelper.accentHex(context)
            )
            val mainTextColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
            val subTextColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))

            val mainLine: String
            val subLine: String
            if (displayShift != null) {
                val dayPrefix = when (displayShift.start.toLocalDate()) {
                    today -> DemoModeHelper.str(context, R.string.ui_0f2d125f)
                    today.plusDays(1) -> DemoModeHelper.str(context, R.string.ui_5e794dcb)
                    today.minusDays(1) -> DemoModeHelper.str(context, R.string.ui_bf3bc037)
                    else -> {
                        val dow = ShiftDomainUtils.getWeekdaysShort(context)[displayShift.start.dayOfWeek.value - 1]
                        "$dow ${displayShift.start.format(FMT_DATE)}"
                    }
                }
                val timePart = "${displayShift.start.format(FMT_TIME)}–${displayShift.end.format(FMT_TIME)}"
                val isOtherLoc = isOtherLocationWidgetShift(context, displayShift)
                mainLine = if (isOtherLoc) "↗ $dayPrefix $timePart" else "$dayPrefix $timePart"
                val detailParts = listOf(
                    ShiftDomainUtils.formatDisplayLocation(context, displayShift.location.trim()),
                    displayShift.description.lineSequence().firstOrNull()?.trim().orEmpty()
                ).filter { it.isNotEmpty() }
                subLine = if (detailParts.isNotEmpty()) {
                    detailParts.joinToString(" • ")
                } else {
                    displayShift.title
                }
            } else {
                mainLine = DemoModeHelper.str(context, R.string.widget_no_shifts)
                subLine = DemoModeHelper.str(context, R.string.ui_b3124d45)
            }

            val btnLabel = if (isClockedIn) {
                DemoModeHelper.str(context, R.string.stamp_short_out_caps)
            } else {
                DemoModeHelper.str(context, R.string.stamp_short_in_caps)
            }
            val isEarlyClockOut = isClockedIn && !isDemo && ongoingShift != null &&
                Duration.between(now, ongoingShift.end).toMinutes() in 91L..(16L * 60L)
            val btnBg = when {
                isEarlyClockOut -> R.drawable.bg_notif_btn_neutral
                isClockedIn -> R.drawable.bg_notif_btn_out
                else -> R.drawable.bg_notif_btn_in
            }
            val cardBg = when {
                isLight -> R.drawable.bg_widget_card_light
                isAmoled -> R.drawable.bg_widget_card_amoled
                else -> R.drawable.bg_widget_card
            }
            val accentColor = pickShiftColor(context, displayShift)

            return WidgetSnapshot(
                isClockedIn = isClockedIn,
                cardBg = cardBg,
                accentColor = accentColor,
                statusText = statusText,
                statusColor = statusColor,
                mainLine = mainLine,
                mainTextColor = mainTextColor,
                subLine = subLine,
                subTextColor = subTextColor,
                btnLabel = btnLabel,
                btnBg = btnBg
            )
        }

        private fun applySnapshot(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            snapshot: WidgetSnapshot
        ) {
            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openAppPi = PendingIntent.getActivity(
                context,
                8800 + appWidgetId,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val stampIntent = Intent(context, QuickStampActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("AUTO_STAMP", true)
                putExtra("IS_ENDING", snapshot.isClockedIn)
                putExtra("IS_TEST", false)
                putExtra("CONFIRM_OFF_HOURS", true)
            }
            val stampPi = PendingIntent.getActivity(
                context,
                8900 + appWidgetId,
                stampIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val views = RemoteViews(context.packageName, R.layout.widget_shift_info).apply {
                setInt(R.id.widgetRoot, "setBackgroundResource", snapshot.cardBg)
                setInt(R.id.widgetAccentBar, "setBackgroundColor", snapshot.accentColor)
                setTextViewText(R.id.widgetStatus, snapshot.statusText)
                setTextColor(R.id.widgetStatus, snapshot.statusColor)
                setTextViewText(R.id.widgetShiftMain, snapshot.mainLine)
                setTextColor(R.id.widgetShiftMain, snapshot.mainTextColor)
                setTextViewText(R.id.widgetShiftSub, snapshot.subLine)
                setTextColor(R.id.widgetShiftSub, snapshot.subTextColor)
                setTextViewText(R.id.widgetBtnStamp, snapshot.btnLabel)
                setInt(R.id.widgetBtnStamp, "setBackgroundResource", snapshot.btnBg)
                setOnClickPendingIntent(R.id.widgetInfoArea, openAppPi)
                setOnClickPendingIntent(R.id.widgetBtnStamp, stampPi)
            }
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
