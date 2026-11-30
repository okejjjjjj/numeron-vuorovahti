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

        val sharedEvening = demoShift(2, 13, 2, 21, eveningDesc)
        val sharedLeave = WorkShift(leaveTitle, today.plusDays(5).atStartOfDay(), today.plusDays(7).atStartOfDay(), true)

        return if ((variant and 1) == 0) {
            listOf(
                demoShift(1, 7, 1, 15, morningDesc),
                sharedEvening,
                demoShift(3, 21, 4, 7, nightDesc),
                sharedLeave
            )
        } else {
            listOf(
                demoShift(1, 13, 1, 21, eveningDesc),
                sharedEvening,
                demoShift(4, 7, 4, 15, morningDesc),
                sharedLeave
            )
        }
    }
}
