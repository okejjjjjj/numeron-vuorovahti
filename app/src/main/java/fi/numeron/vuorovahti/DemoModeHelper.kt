package fi.numeron.vuorovahti

import android.content.Context
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.Locale
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.content.res.Configuration
import androidx.annotation.StringRes
import android.content.res.Resources

object DemoModeHelper {

    private const val PREFS_NAME = "NumeronPrefs"
    private const val MAX_DEMO_HISTORY_ROWS = 20
    private val FMT_FULL_DATE: DateTimeFormatter = ShiftDomainUtils.FMT_DATE_PADDED
    private val FMT_TIME: DateTimeFormatter = ShiftDomainUtils.FMT_TIME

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

    @Volatile
    private var cachedEnResources: Resources? = null
    @Volatile
    private var cachedFiResources: Resources? = null

    private fun getLocalizedResources(context: Context, en: Boolean): Resources {
        val locales = context.resources.configuration.locales
        val currentLang = if (!locales.isEmpty) locales.get(0)?.language else null
        val currentIsEn = currentLang != null && !currentLang.equals("fi", ignoreCase = true)
        if (currentIsEn == en) {
            return context.resources
        }
        val cached = if (en) cachedEnResources else cachedFiResources
        if (cached != null) return cached
        val appCtx = context.applicationContext
        val cfg = Configuration(appCtx.resources.configuration)
        cfg.setLocale(if (en) Locale.ENGLISH else Locale("fi"))
        val created = appCtx.createConfigurationContext(cfg).resources
        if (en) cachedEnResources = created else cachedFiResources = created
        return created
    }

    fun str(context: Context, @StringRes resId: Int, vararg formatArgs: Any): String {
        val localizedRes = getLocalizedResources(context, isEnglish(context))
        return if (formatArgs.isEmpty()) {
            localizedRes.getString(resId)
        } else {
            localizedRes.getString(resId, *formatArgs)
        }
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

    fun defaultDemoStampHistory(context: Context): String {
        val today = LocalDate.now()
        val pastWork = generateDemoWorkShifts(context)
            .filter { !it.isAllDayLeave && it.start.toLocalDate().isBefore(today) }
            .maxByOrNull { it.start }
        return if (pastWork != null) {
            val dStr = pastWork.start.toLocalDate().format(FMT_FULL_DATE)
            val sStr = pastWork.start.toLocalTime().format(FMT_TIME)
            val eStr = pastWork.end.toLocalTime().format(FMT_TIME)
            "$dStr | $eStr | Ulos\n$dStr | $sStr | Sisään"
        } else {
            val prev = today.minusDays(2).format(FMT_FULL_DATE)
            "$prev | 15:00 | Ulos\n$prev | 07:00 | Sisään"
        }
    }

    fun recordDemoStamp(context: Context, wantIn: Boolean): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val nowDate = LocalDate.now().format(FMT_FULL_DATE)
        val nowTime = LocalTime.now().format(FMT_TIME)
        val defaultHistory = defaultDemoStampHistory(context)
        val oldHistory = prefs.getString("demo_stamp_history", defaultHistory) ?: defaultHistory
        val dirFi = if (wantIn) "Sisään" else "Ulos"
        val newHistory = ("$nowDate | $nowTime | $dirFi\n$oldHistory")
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(MAX_DEMO_HISTORY_ROWS)
            .joinToString("\n")
        prefs.edit()
            .putBoolean("demo_stamped_in", wantIn)
            .putString("demo_stamp_history", newHistory)
            .apply()
        return nowTime
    }

    fun generateDemoRequests(context: Context): List<PersonRequestItem> {
        val en = isEnglish(context)
        val today = LocalDate.now()
        return listOf(
            PersonRequestItem(
                id = 1,
                type = if (en) "Day off" else "Vapaapäivä",
                dateFrom = today.plusDays(10),
                dateTo = today.plusDays(10),
                timeFromText = "",
                timeToText = "",
                info = if (en) "Family event" else "Perhejuhla",
                statusCode = 50,
                statusDescription = if (en) "Approved" else "Hyväksytty",
                belongsToSeries = false,
                approvedBy = "esimies@organisaatio.fi",
                approvedDateMs = System.currentTimeMillis() - 3600_000L * 5
            ),
            PersonRequestItem(
                id = 2,
                type = if (en) "Morning shift" else "Aamuvuoro",
                dateFrom = today.plusDays(14),
                dateTo = today.plusDays(14),
                timeFromText = "",
                timeToText = "",
                info = "",
                statusCode = 10,
                statusDescription = if (en) "Pending" else "Odottaa käsittelyä",
                belongsToSeries = false,
                approvedBy = "",
                approvedDateMs = null
            )
        )
    }

    fun generateDemoBulletins(context: Context): List<BulletinItem> {
        val en = isEnglish(context)
        val today = LocalDate.now()
        val futureRange = ShiftDomainUtils.resolvePeriodRange(context, today.plusDays(42))
        val deadlineDate = today.plusDays(5)
        val rangeStr = "${futureRange.start.dayOfMonth}.${futureRange.start.monthValue}.-${futureRange.end.dayOfMonth}.${futureRange.end.monthValue}.${futureRange.end.year}"
        val dlStr = "${deadlineDate.dayOfMonth}.${deadlineDate.monthValue}.${deadlineDate.year}"
        return listOf(
            BulletinItem(
                title = if (en) "Shift requests for upcoming period" else "Työvuorotoiveet tulevalle jaksolle",
                dateText = today.minusDays(1).format(FMT_FULL_DATE),
                htmlBody = if (en) {
                    "<p>Shift requests for period ($rangeStr) must be submitted by <b>$dlStr</b>.</p>" +
                        "<p>Remember to add notes for any training or partial-day requests.</p>"
                } else {
                    "<p>Jakson ($rangeStr) työvuorotoiveet tulee jättää <b>$dlStr</b> mennessä.</p>" +
                        "<p>Lisääthän selitteen koulutuspäiviin ja osapäivätoiveisiin.</p>"
                }
            ),
            BulletinItem(
                title = if (en) "Updated time stamping instructions" else "Päivitetty ohje työaikaleimauksiin",
                dateText = today.minusDays(6).format(FMT_FULL_DATE),
                htmlBody = if (en) {
                    "<p>If you forget to clock in or out, you can add a missing stamp directly from the Stamping tab.</p>"
                } else {
                    "<p>Unohtuneen leimauksen voi lisätä suoraan Leimaus-näkymän <b>Lisää puuttuva leimaus</b> -toiminnolla.</p>"
                }
            ),
            BulletinItem(
                title = if (en) "Planned maintenance window" else "Suunniteltu huoltokatko viikonloppuna",
                dateText = today.minusDays(14).format(FMT_FULL_DATE),
                htmlBody = if (en) {
                    "<p>Short maintenance break on Sunday between 02:00 and 03:00.</p>"
                } else {
                    "<p>Järjestelmässä on lyhyt huoltokatko sunnuntain vastaisena yönä klo 02.00–03.00.</p>"
                }
            )
        )
    }

    fun clearDemoDataOnExit(context: Context, onCleared: (() -> Unit)? = null) {
        val appCtx = context.applicationContext
        CalendarSyncHelper.clearCachedShifts(appCtx)
        NativeBulletinsSheet.clearDemoState()
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .remove("last_calendar_sync_ms")
            .remove("scheduled_alarm_req_codes")
            .remove("scheduled_guard_req_codes")
            .remove("next_reminder_ms")
            .remove("next_reminder_label")
            .remove("demo_stamped_in")
            .remove("demo_stamp_history")
            .remove("demo_language")
            .remove("demo_shift_variant")
            .remove("bulletin_request_deadlines_json")
            .apply()
        AppCoroutines.launchIo {
            try {
                appCtx.cacheDir?.listFiles()?.forEach { f ->
                    if (f.isFile && (f.name.endsWith(".json") || f.name.endsWith(".tmp"))) {
                        try { f.delete() } catch (_: Exception) {}
                    }
                }
            } catch (_: Exception) {
            }
            try {
                NumeronCacheStore.clearMemoryCaches()
            } catch (_: Exception) {
            }
            try {
                CalendarChangeTracker.clearChanges(appCtx)
            } catch (_: Exception) {
            }
            try {
                val calId = CalendarSyncHelper.getTargetCalendarId(appCtx)
                if (calId != null) {
                    CalendarSyncHelper.deleteDemoSyncedEvents(appCtx, calId)
                }
            } catch (_: Exception) {
            }
            try {
                ShiftWidgetProvider.updateAllWidgets(appCtx)
            } catch (_: Exception) {
            }
            if (onCleared != null) {
                withContext(Dispatchers.Main) {
                    onCleared.invoke()
                }
            }
        }
    }
}
