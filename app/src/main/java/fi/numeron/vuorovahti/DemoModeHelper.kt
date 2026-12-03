package fi.numeron.vuorovahti

import android.content.Context
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.Locale

object DemoModeHelper {

    private const val PREFS_NAME = "NumeronPrefs"

    fun isDemoCredentials(org: String, user: String, pass: String): Boolean {
        val cleanOrg = org.trim().trimEnd('/')
        val isDemoOrg = UrlNormalizer.isDemoInput(cleanOrg) ||
            cleanOrg.equals("demo", ignoreCase = true) ||
            cleanOrg.equals("demo.numeronwfm.com", ignoreCase = true) ||
            cleanOrg.equals("https://demo.numeronwfm.com", ignoreCase = true) ||
            cleanOrg.equals("http://demo.numeronwfm.com", ignoreCase = true)
        return isDemoOrg &&
            user.trim().equals("demo", ignoreCase = true) &&
            pass.trim().equals("demo", ignoreCase = true)
    }

    fun isDemoEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val org = prefs.getString("org_raw_input", "").orEmpty().trim()
        val serverUrl = prefs.getString("server_url", "").orEmpty().trim()

        if (org.isEmpty() && serverUrl.isEmpty()) {
            return true
        }
        if (UrlNormalizer.isDemoInput(org) || UrlNormalizer.isDemoInput(serverUrl)) {
            return true
        }
        if (prefs.contains("demo_mode")) {
            return prefs.getBoolean("demo_mode", true)
        }
        val user = SecureCredentialManager.getUsername(context).orEmpty().trim()
        val pass = SecureCredentialManager.getPassword(context).orEmpty()
        val demo = user.isEmpty() || pass.isEmpty() || isDemoCredentials(org.ifEmpty { serverUrl }, user, pass)
        prefs.edit().putBoolean("demo_mode", demo).apply()
        if (!demo) clearDemoDataOnExit(context)
        return demo
    }

    fun isEnglish(context: Context): Boolean {
        if (isDemoEnabled(context)) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            when (prefs.getString("demo_language", null)) {
                "en" -> return true
                "fi" -> return false
            }
        }
        val locales = context.resources.configuration.locales
        val sysLang = if (!locales.isEmpty) {
            locales.get(0)?.language ?: Locale.getDefault().language
        } else {
            Locale.getDefault().language
        }
        return !sysLang.equals("fi", ignoreCase = true)
    }

    fun setDemoLanguage(context: Context, lang: String) {
        val normalized = if (lang.equals("en", ignoreCase = true)) "en" else "fi"
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("demo_language", normalized)
            .apply()
    }

    fun generateDemoWorkShifts(context: Context): List<WorkShift> {
        val en = isEnglish(context)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val variant = prefs.getInt("demo_shift_variant", 0)
        val today = LocalDate.now()

        val shiftTitle = if (en) "Work Shift" else "Työvuoro"
        val unitName = if (en) "Central Care Unit Helmi" else "Keskusyksikkö Helmi"
        val morningDesc = if (en) "Morning • Nurse" else "Aamu • Hoitaja"
        val eveningDesc = if (en) "Evening • Nurse" else "Ilta • Hoitaja"
        val nightDesc = if (en) "Night • Nurse" else "Yö • Hoitaja"
        val leaveTitle = if (en) "Annual Leave (Demo)" else "Vuosiloma (Demo)"

        fun demoShift(startDayOffset: Long, startHour: Int, endDayOffset: Long, endHour: Int, desc: String): WorkShift =
            WorkShift(
                title = shiftTitle,
                start = LocalDateTime.of(today.plusDays(startDayOffset), LocalTime.of(startHour, 0)),
                end = LocalDateTime.of(today.plusDays(endDayOffset), LocalTime.of(endHour, 0)),
                isAllDayLeave = false,
                location = unitName,
                description = desc
            )

        val pastSickLeave = WorkShift(
            title = if (en) "Sick Leave (Demo)" else "Sairausloma (Demo)",
            start = today.minusDays(4).atStartOfDay(),
            end = today.minusDays(3).atStartOfDay(),
            isAllDayLeave = true,
            location = unitName,
            description = if (en) "Past sick leave" else "Mennyt sairauslomapäivä"
        )
        val pastMorning = demoShift(-2, 7, -2, 15, morningDesc)
        val todayShift = demoShift(0, 7, 0, 15, morningDesc)
        val partialShift = demoShift(
            1,
            8,
            1,
            12,
            if (en) "Partial shift • Nurse" else "Osapäivä / lyhyt vuoro • Hoitaja"
        )
        val sharedEvening = demoShift(2, 13, 2, 21, eveningDesc)
        val sharedLeave = WorkShift(
            leaveTitle,
            today.plusDays(5).atStartOfDay(),
            today.plusDays(7).atStartOfDay(),
            true,
            unitName,
            if (en) "Annual leave" else "Vuosiloma"
        )

        return if ((variant and 1) == 0) {
            listOf(
                pastSickLeave,
                pastMorning,
                todayShift,
                partialShift,
                sharedEvening,
                demoShift(3, 21, 4, 7, nightDesc),
                sharedLeave,
                demoShift(8, 12, 8, 20, eveningDesc),
                demoShift(10, 7, 10, 15, morningDesc)
            )
        } else {
            listOf(
                pastSickLeave,
                demoShift(-3, 13, -3, 21, eveningDesc),
                todayShift,
                demoShift(1, 13, 1, 21, eveningDesc),
                partialShift,
                sharedEvening,
                demoShift(4, 7, 4, 15, morningDesc),
                sharedLeave,
                demoShift(9, 21, 10, 7, nightDesc)
            )
        }
    }

    fun clearDemoDataOnExit(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .remove("cached_work_shifts_json")
            .remove("last_calendar_sync_ms")
            .remove("scheduled_alarm_req_codes")
            .remove("scheduled_guard_req_codes")
            .remove("next_reminder_ms")
            .remove("next_reminder_label")
            .apply()
        try {
            context.cacheDir?.listFiles()?.forEach { f ->
                if (f.isFile && (f.name.endsWith(".json") || f.name.endsWith(".tmp"))) {
                    try { f.delete() } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {
        }
        try {
            CalendarChangeTracker.clearChanges(context)
        } catch (_: Exception) {
        }
        try {
            val calId = CalendarSyncHelper.getTargetCalendarId(context)
            if (calId != null) {
                CalendarSyncHelper.deleteFutureSyncedEvents(context, calId)
            }
        } catch (_: Exception) {
        }
        try {
            ShiftWidgetProvider.updateAllWidgets(context)
        } catch (_: Exception) {
        }
    }
}
