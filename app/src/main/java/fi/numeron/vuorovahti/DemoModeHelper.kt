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
import androidx.annotation.ArrayRes

object DemoModeHelper {

    private const val PREFS_NAME = "NumeronPrefs"
    const val PREF_APP_LANGUAGE = "app_language"
    const val LANG_SYSTEM = "system"
    const val LANG_FI = "fi"
    const val LANG_EN = "en"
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

    fun getAppLanguage(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(PREF_APP_LANGUAGE, null)?.trim()?.lowercase()
        if (saved == LANG_SYSTEM || saved == LANG_FI || saved == LANG_EN) {
            return saved
        }
        if (isDemoEnabled(context)) {
            val legacyDemo = prefs.getString("demo_language", null)?.trim()?.lowercase()
            if (legacyDemo == LANG_FI || legacyDemo == LANG_EN) {
                return legacyDemo
            }
        }
        return LANG_SYSTEM
    }

    fun setAppLanguage(context: Context, lang: String) {
        val normalized = when (lang.trim().lowercase()) {
            LANG_EN -> LANG_EN
            LANG_FI -> LANG_FI
            else -> LANG_SYSTEM
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(PREF_APP_LANGUAGE, normalized)
            .remove("demo_language")
            .apply()
    }

    fun isEnglish(context: Context): Boolean {
        when (getAppLanguage(context)) {
            LANG_EN -> return true
            LANG_FI -> return false
        }
        val locales = context.resources.configuration.locales
        val sysLang = if (!locales.isEmpty) {
            locales.get(0)?.language ?: Locale.getDefault().language
        } else {
            Locale.getDefault().language
        }
        return !sysLang.equals("fi", ignoreCase = true)
    }

    fun setDemoLanguage(context: Context, lang: String) = setAppLanguage(context, lang)

    @Volatile
    private var cachedEnResources: Pair<String, Resources>? = null
    @Volatile
    private var cachedFiResources: Pair<String, Resources>? = null

    private fun getLocalizedResources(context: Context, en: Boolean): Resources {
        val ctxCfg = context.resources.configuration
        val locales = ctxCfg.locales
        val currentLang = if (!locales.isEmpty) locales.get(0)?.language else null
        val currentIsEn = currentLang != null && !currentLang.equals("fi", ignoreCase = true)
        if (currentIsEn == en) {
            return context.resources
        }
        val appCtx = context.applicationContext
        val baseCfg = appCtx.resources.configuration
        val cfgKey = "${baseCfg.fontScale}|${baseCfg.densityDpi}|${baseCfg.uiMode}|${baseCfg.screenWidthDp}x${baseCfg.screenHeightDp}"
        val cached = if (en) cachedEnResources else cachedFiResources
        if (cached != null && cached.first == cfgKey) return cached.second
        val cfg = Configuration(baseCfg)
        cfg.setLocale(if (en) Locale.ENGLISH else Locale("fi"))
        val created = appCtx.createConfigurationContext(cfg).resources
        if (en) cachedEnResources = cfgKey to created else cachedFiResources = cfgKey to created
        return created
    }

    fun str(context: Context, @StringRes resId: Int, vararg formatArgs: Any): String =
        strByLang(context, isEnglish(context), resId, *formatArgs)

    fun strByLang(context: Context, en: Boolean, @StringRes resId: Int, vararg formatArgs: Any): String {
        val localizedRes = getLocalizedResources(context, en)
        return if (formatArgs.isEmpty()) {
            localizedRes.getString(resId)
        } else {
            localizedRes.getString(resId, *formatArgs)
        }
    }

    fun strArray(context: Context, @ArrayRes resId: Int): Array<String> =
        getLocalizedResources(context, isEnglish(context)).getStringArray(resId)

    fun strArrayByLang(context: Context, en: Boolean, @ArrayRes resId: Int): Array<String> =
        getLocalizedResources(context, en).getStringArray(resId)

    fun generateDemoWorkShifts(context: Context): List<WorkShift> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val variant = prefs.getInt("demo_shift_variant", 0)
        val today = LocalDate.now()

        val shiftTitle = str(context, R.string.ui_8ea76a21)
        val unitName = str(context, R.string.ui_121a8b54)
        val morningDesc = str(context, R.string.ui_386c8914)
        val eveningDesc = str(context, R.string.ui_f50d4143)
        val nightDesc = str(context, R.string.ui_86486bfe)
        val leaveTitle = str(context, R.string.ui_7682b2ff)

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
            title = str(context, R.string.ui_6f95e6ef),
            start = today.minusDays(4).atStartOfDay(),
            end = today.minusDays(3).atStartOfDay(),
            isAllDayLeave = true,
            location = unitName,
            description = str(context, R.string.ui_0b6cfdee)
        )
        val pastMorning = demoShift(-2, 7, -2, 15, morningDesc)
        val todayShift = demoShift(0, 7, 0, 15, morningDesc)
        val partialShift = demoShift(
            1,
            8,
            1,
            12,
            str(context, R.string.ui_4274953f)
        )
        val sharedEvening = demoShift(2, 13, 2, 21, eveningDesc)
        val sharedLeave = WorkShift(
            leaveTitle,
            today.plusDays(5).atStartOfDay(),
            today.plusDays(7).atStartOfDay(),
            true,
            unitName,
            str(context, R.string.ui_db9d273d)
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
        val today = LocalDate.now()
        return listOf(
            PersonRequestItem(
                id = 1,
                type = str(context, R.string.ui_165e7136),
                dateFrom = today.plusDays(10),
                dateTo = today.plusDays(10),
                timeFromText = "",
                timeToText = "",
                info = str(context, R.string.ui_552d6a06),
                statusCode = 50,
                statusDescription = str(context, R.string.ui_01bf96af),
                belongsToSeries = false,
                approvedBy = "esimies@organisaatio.fi",
                approvedDateMs = System.currentTimeMillis() - 3600_000L * 5
            ),
            PersonRequestItem(
                id = 2,
                type = str(context, R.string.notif_default_subtitle),
                dateFrom = today.plusDays(14),
                dateTo = today.plusDays(14),
                timeFromText = "",
                timeToText = "",
                info = "",
                statusCode = 10,
                statusDescription = str(context, R.string.ui_7c52c084),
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
                title = str(context, R.string.ui_bf7c0a81),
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
                title = str(context, R.string.ui_e97111fd),
                dateText = today.minusDays(6).format(FMT_FULL_DATE),
                htmlBody = str(context, R.string.ui_e910d5f3)
            ),
            BulletinItem(
                title = str(context, R.string.ui_6b731233),
                dateText = today.minusDays(14).format(FMT_FULL_DATE),
                htmlBody = str(context, R.string.ui_1caa24d7)
            )
        )
    }

    fun clearDemoDataOnExit(context: Context, onCleared: (() -> Unit)? = null) {
        val appCtx = context.applicationContext
        CalendarSyncHelper.cancelAllShiftReminders(appCtx)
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
                NumeronApiClient.clearStampPanelCaches(appCtx)
                NumeronRequestsApi.clearFormTemplateCache(appCtx)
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
