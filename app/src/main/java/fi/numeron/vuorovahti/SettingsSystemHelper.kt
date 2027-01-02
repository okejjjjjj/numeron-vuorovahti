package fi.numeron.vuorovahti

import android.Manifest
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.CalendarContract
import android.provider.Settings
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import androidx.work.WorkManager

data class CalendarOption(
    val id: Long,
    val name: String,
    val accountName: String,
    val accountType: String,
    val color: Int = 0,
    val localTag: String = "Local"
) {
    override fun toString(): String {
        val typeTag = if (accountType == "com.google") "Google" else localTag
        val acct = accountName.trim()
        return if (acct.isEmpty() || acct.equals(name.trim(), ignoreCase = true)) {
            "$name [$typeTag]"
        } else {
            "$name ($acct) [$typeTag]"
        }
    }
}

data class ShiftColorChoice(
    val name: String,
    val rgb: Int
) {
    override fun toString(): String = name
}

internal object SettingsSystemHelper {

    private val FMT_TS_FI: DateTimeFormatter = ShiftDomainUtils.FMT_TS_FI
    private val FMT_TS_EN: DateTimeFormatter = ShiftDomainUtils.FMT_TS_EN

    fun getAvailableCalendars(context: Context): List<CalendarOption> =
        queryCalendars(context, writableOnly = true)

    fun getReadableCalendars(context: Context): List<CalendarOption> =
        queryCalendars(context, writableOnly = false)

    private fun queryCalendars(context: Context, writableOnly: Boolean): List<CalendarOption> {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return emptyList()
        }
        val list = mutableListOf<Pair<CalendarOption, Boolean>>()
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.ACCOUNT_TYPE,
            CalendarContract.Calendars.IS_PRIMARY,
            CalendarContract.Calendars.CALENDAR_COLOR
        )
        val selection = if (writableOnly) {
            "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ? AND ${CalendarContract.Calendars.VISIBLE} = 1"
        } else {
            "${CalendarContract.Calendars.VISIBLE} = 1"
        }
        val selectionArgs = if (writableOnly) {
            arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString())
        } else {
            null
        }

        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                val name = cursor.getString(1) ?: (DemoModeHelper.str(context, R.string.ui_872a78e9))
                val account = cursor.getString(2) ?: ""
                val accountType = cursor.getString(3) ?: ""
                val isPrimary = cursor.getInt(4) == 1
                val calColor = if (!cursor.isNull(5)) cursor.getInt(5) else 0
                list.add(CalendarOption(id, name, account, accountType, calColor, DemoModeHelper.str(context, R.string.cal_type_local)) to isPrimary)
            }
        }
        return list
            .sortedWith(
                compareBy<Pair<CalendarOption, Boolean>>(
                    { if (it.first.accountType == "com.google") 0 else 1 },
                    { if (it.second) 0 else 1 },
                    { it.first.id }
                )
            )
            .map { it.first }
    }

    fun formatTimestamp(ms: Long, fallback: String, en: Boolean = false): String {
        if (ms <= 0L) return fallback
        val fmt = if (en) FMT_TS_EN else FMT_TS_FI
        return Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(fmt)
    }

    fun launchSystemSettingsIntent(context: Context, intent: Intent): Boolean {
        return try {
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun openPlayStorePage(context: Context) {
        val pkg = context.packageName
        val marketIntent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg"))
        if (!launchSystemSettingsIntent(context, marketIntent)) {
            launchSystemSettingsIntent(context, Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$pkg")))
        }
    }

    fun shareAppWithFriend(context: Context) {
        val playUrl = "https://play.google.com/store/apps/details?id=${context.packageName}"
        val shareText = DemoModeHelper.str(context, R.string.share_app_message, playUrl)
        val subject = DemoModeHelper.str(context, R.string.share_app_subject)
        val chooserTitle = DemoModeHelper.str(context, R.string.share_app_chooser_title)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, shareText)
        }
        val chooser = Intent.createChooser(sendIntent, chooserTitle)
        if (launchSystemSettingsIntent(context, chooser)) {
            AppAnnouncementsHelper.markAppSharedWithFriend(context)
        }
    }

    fun openPrivacyPolicy(context: Context) {
        val url = SettingsDialogHelper.PRIVACY_POLICY_URL.trim()
        if (url.startsWith("https://") || url.startsWith("http://")) {
            if (!launchSystemSettingsIntent(context, Intent(Intent.ACTION_VIEW, Uri.parse(url)))) {
                Toast.makeText(
                    context,
                    DemoModeHelper.str(context, R.string.ui_23bf3694),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    fun openBatteryOptimizationSettings(context: Context) {
        val pkgUri = Uri.parse("package:${context.packageName}")
        if (!launchSystemSettingsIntent(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))) {
            launchSystemSettingsIntent(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    fun openNotificationSettings(context: Context) {
        val pkgUri = Uri.parse("package:${context.packageName}")
        val notifIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        }
        if (!launchSystemSettingsIntent(context, notifIntent)) {
            launchSystemSettingsIntent(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
        }
    }

    fun openLiveUpdatesSettings(context: Context) {
        val pkgUri = Uri.parse("package:${context.packageName}")
        val liveIntent = Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS").apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            data = pkgUri
        }
        if (!launchSystemSettingsIntent(context, liveIntent)) {
            val fallbackLiveIntent = Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS").apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
            if (!launchSystemSettingsIntent(context, fallbackLiveIntent)) {
                openNotificationSettings(context)
            }
        }
    }

    fun openExactAlarmSettings(context: Context) {
        val pkgUri = Uri.parse("package:${context.packageName}")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val exactIntent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkgUri)
            if (!launchSystemSettingsIntent(context, exactIntent)) {
                launchSystemSettingsIntent(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
            }
        } else {
            launchSystemSettingsIntent(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
        }
    }

    fun requestPinWidget(context: Context, providerClass: Class<out AppWidgetProvider>) {
        val appCtx = context.applicationContext
        try {
            val awm = AppWidgetManager.getInstance(appCtx)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && awm.isRequestPinAppWidgetSupported) {
                val component = ComponentName(appCtx, providerClass)
                val requested = awm.requestPinAppWidget(component, null, null)
                if (requested) return
            }
        } catch (_: Exception) {
        }
        Toast.makeText(
            context,
            DemoModeHelper.str(context, R.string.settings_widget_pin_unsupported),
            Toast.LENGTH_LONG
        ).show()
    }

    fun areAppNotificationsAllowed(context: Context): Boolean {
        val hasRuntimePerm = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return hasRuntimePerm && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun wipeLocalAppData(appCtx: Context) {
        try {
            ShiftReminderScheduler.cancelAllShiftReminders(appCtx)
        } catch (_: Exception) {
        }
        try {
            WorkManager.getInstance(appCtx).cancelAllWork()
        } catch (_: Exception) {
        }
        appCtx.numeronPrefs()
            .edit()
            .clear()
            .apply()
        SecureCredentialManager.clearCredentials(appCtx)
        BackgroundAuthHelper.clearSessionCache(appCtx)
        NumeronApiClient.clearStampPanelCaches(appCtx)
        NumeronRequestsApi.clearFormTemplateCache(appCtx)
        NativeBulletinsSheet.clearDemoState()
        AppAnnouncementsHelper.clearDemoState()
        PeriodBalanceManager.clearAllBaselines(appCtx)
        YearlyArchiveStore.clearAll(appCtx)
        NumeronCacheStore.clearStampArchive(appCtx)
        DayNotesManager.clearAllData(appCtx)
        ShiftAllowanceHelper.invalidateSalaryCache()
        ShiftDomainUtils.invalidateUnitMergeCache()
        CalendarSyncHelper.clearCachedShifts(appCtx)
        CalendarChangeTracker.clearChanges(appCtx, clearYearlyLog = true)
        HolidayMedalHelper.invalidateCache(clearFallback = true)
        AppAnnouncementsHelper.invalidatePastMonthsCache()
        ShiftSyncCoordinator.clearAttemptedUnitEnrichCache()
        ShiftReminderReceiver.cancelActiveStampNotifications(appCtx)
        appCtx.cacheDir?.listFiles()?.forEach { f ->
            if (f.isFile && (f.name.endsWith(".json") || f.name.endsWith(".tmp"))) {
                try { f.delete() } catch (_: Exception) {}
            }
        }
        NumeronCacheStore.clearMemoryCaches()
        File(appCtx.cacheDir, "shared_schedules").listFiles()?.forEach { f ->
            try { f.delete() } catch (_: Exception) {}
        }
        DemoModeHelper.invalidateLanguageCache()
        UiStyleHelper.invalidateThemeCache()
        ShiftWidgetProvider.updateAllWidgets(appCtx)
        QuickStampTileService.requestTileUpdate(appCtx)
    }

    fun testCredentialsAsync(
        context: Context,
        baseUrl: String,
        username: String,
        password: String,
        callback: (Boolean, String) -> Unit
    ): Job {
        val appCtx = context.applicationContext
        return AppCoroutines.launchIo {
            val (success, msg) = BackgroundAuthHelper.testCredentials(appCtx, baseUrl, username, password)
            withContext(Dispatchers.Main) {
                callback(success, msg)
            }
        }
    }
}
