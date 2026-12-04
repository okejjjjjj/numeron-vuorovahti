package fi.numeron.vuorovahti

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.widget.RemoteViews
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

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
        CoroutineScope(Dispatchers.IO).launch {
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
        private const val PREFS_NAME = "NumeronPrefs"
        private val FMT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
        private val FMT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d.M.")
        private val FI_DOW = arrayOf("Ma", "Ti", "Ke", "To", "Pe", "La", "Su")
        private val EN_DOW = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        private val LEADING_NUMS_REGEX = Regex("^\\d+\\s*")
        private val NON_ALNUM_REGEX = Regex("[^a-zåäö0-9]+")
        private val MULTI_SPACE_REGEX = Regex("\\s+")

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

        fun updateAllWidgets(context: Context) {
            try {
                val appCtx = context.applicationContext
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

        private fun pickShiftColor(context: Context, shift: WorkShift?): Int {
            if (shift == null) return Color.parseColor(UiStyleHelper.accentHex(context))
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val morningRgb = prefs.getInt("color_morning_rgb", SettingsDialogHelper.DEFAULT_MORNING_RGB)
            val eveningRgb = prefs.getInt("color_evening_rgb", SettingsDialogHelper.DEFAULT_EVENING_RGB)
            val nightRgb = prefs.getInt("color_night_rgb", SettingsDialogHelper.DEFAULT_NIGHT_RGB)
            val startMin = shift.start.hour * 60 + shift.start.minute
            val endMin = shift.end.hour * 60 + shift.end.minute
            val crossesMidnight = shift.end.toLocalDate().isAfter(shift.start.toLocalDate()) || endMin < startMin
            return when {
                crossesMidnight || startMin >= 20 * 60 || startMin < 4 * 60 -> nightRgb
                startMin >= 11 * 60 + 30 -> eveningRgb
                else -> morningRgb
            }
        }

        private fun normalizeWidgetUnitToken(raw: String): String {
            val noLeadingNums = raw.replace(LEADING_NUMS_REGEX, " ")
            return noLeadingNums.lowercase().replace(NON_ALNUM_REGEX, " ").trim().replace(MULTI_SPACE_REGEX, " ")
        }

        private fun isOtherLocationWidgetShift(context: Context, shift: WorkShift): Boolean {
            if (shift.isAllDayLeave || shift.location.isBlank()) return false
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (!prefs.getBoolean("highlight_other_location_shifts", true)) return false
            val homeUnitRaw = prefs.getString("home_unit_name", "").orEmpty()
            val homeTokens = homeUnitRaw
                .split(",", ";", "|")
                .map { normalizeWidgetUnitToken(it) }
                .filter { it.length >= 2 }
            if (homeTokens.isEmpty()) return false

            val candidates = listOf(shift.location, shift.title)
                .map { normalizeWidgetUnitToken(it) }
                .filter { it.isNotEmpty() }
            if (candidates.isEmpty()) return false

            val matchesHome = candidates.any { cand ->
                homeTokens.any { h ->
                    cand.contains(h) || (cand.length >= 3 && h.contains(cand))
                }
            }
            return !matchesHome
        }

        private fun formatDurationShort(mins: Long, en: Boolean): String {
            val h = mins / 60L
            val m = mins % 60L
            return if (en) {
                if (h > 0L && m > 0L) "${h}h ${m}m" else if (h > 0L) "${h}h" else "${m}m"
            } else {
                if (h > 0L && m > 0L) "$h h $m min" else if (h > 0L) "$h h" else "$m min"
            }
        }

        private fun buildSnapshot(context: Context): WidgetSnapshot {
            val en = DemoModeHelper.isEnglish(context)
            val isDemo = DemoModeHelper.isDemoEnabled(context)
            val isLight = UiStyleHelper.isLight(context)
            val isAmoled = UiStyleHelper.isAmoled(context)
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

            val isClockedIn = if (isDemo) {
                prefs.getBoolean("demo_stamped_in", false)
            } else {
                NumeronApiClient.loadCachedStampingState(context)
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
                        val remStr = formatDurationShort(remMins, en)
                        if (en) "● CLOCKED IN • $remStr left" else "● TÖISSÄ • Jäljellä $remStr"
                    } else if (remMins == 0L) {
                        if (en) "● CLOCKED IN • Shift done" else "● TÖISSÄ • Vuoro täynnä"
                    } else {
                        val overStr = formatDurationShort(-remMins, en)
                        if (en) "● CLOCKED IN • +$overStr" else "● TÖISSÄ • Ylitöillä +$overStr"
                    }
                }
                isClockedIn -> if (en) "● CLOCKED IN" else "● TÖISSÄ"
                activeOrNext != null && !activeOrNext.start.isAfter(now) -> if (en) "SHIFT IN PROGRESS" else "VUORO KÄYNNISSÄ"
                else -> if (en) "NEXT SHIFT" else "SEURAAVA VUORO"
            }

            val statusColor = Color.parseColor(
                if (isClockedIn) UiStyleHelper.positiveTextHex(context) else UiStyleHelper.accentHex(context)
            )
            val mainTextColor = Color.parseColor(UiStyleHelper.textPrimaryHex(context))
            val subTextColor = Color.parseColor(UiStyleHelper.textMutedHex(context))

            val mainLine: String
            val subLine: String
            if (displayShift != null) {
                val dayPrefix = when (displayShift.start.toLocalDate()) {
                    today -> if (en) "Today" else "Tänään"
                    today.plusDays(1) -> if (en) "Tomorrow" else "Huomenna"
                    today.minusDays(1) -> if (en) "Yesterday" else "Eilen"
                    else -> {
                        val dow = (if (en) EN_DOW else FI_DOW)[displayShift.start.dayOfWeek.value - 1]
                        "$dow ${displayShift.start.format(FMT_DATE)}"
                    }
                }
                val timePart = "${displayShift.start.format(FMT_TIME)}–${displayShift.end.format(FMT_TIME)}"
                val isOtherLoc = isOtherLocationWidgetShift(context, displayShift)
                mainLine = if (isOtherLoc) "↗ $dayPrefix $timePart" else "$dayPrefix $timePart"
                val detailParts = listOf(
                    displayShift.location.trim(),
                    displayShift.description.lineSequence().firstOrNull()?.trim().orEmpty()
                ).filter { it.isNotEmpty() }
                subLine = if (detailParts.isNotEmpty()) {
                    detailParts.joinToString(" • ")
                } else {
                    displayShift.title
                }
            } else {
                mainLine = if (en) "No upcoming shifts" else "Ei tulevia vuoroja"
                subLine = if (en) "Tap to open Vuorovahti" else "Napauta avataksesi Vuorovahti"
            }

            val btnLabel = if (isClockedIn) {
                if (en) "OUT" else "ULOS"
            } else {
                if (en) "IN" else "SISÄÄN"
            }
            val btnBg = if (isClockedIn) R.drawable.bg_notif_btn_out else R.drawable.bg_notif_btn_in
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
