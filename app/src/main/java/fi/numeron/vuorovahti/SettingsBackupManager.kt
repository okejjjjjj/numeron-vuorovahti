package fi.numeron.vuorovahti

import android.content.Context
import android.net.Uri
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import android.app.Activity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Asetusten, omien muistiinpanojen ja PeriodBalanceManager-saldopohjien
 * paikallinen varmuuskopiointi ja palautus yhtenä JSON-tiedostona.
 * Ei koskaan sisällä salasanoja, käyttäjätunnuksia tai istuntoevästeitä.
 */
object SettingsBackupManager {

    private const val FORMAT_VERSION = 1
    private const val MAX_BACKUP_BYTES = 10 * 1024 * 1024

    @Volatile
    private var lastInspectedBackup: Pair<String, JSONObject>? = null

    private val SAFE_PREF_KEYS: Set<String> = setOf(
        PrefKeys.APP_THEME_MODE,
        PrefKeys.APP_LANGUAGE,
        PrefKeys.TINTED_SHIFT_BADGES,
        PrefKeys.COLOR_MORNING_RGB,
        PrefKeys.COLOR_EVENING_RGB,
        PrefKeys.COLOR_NIGHT_RGB,
        PrefKeys.HOME_UNIT_NAME,
        PrefKeys.HIGHLIGHT_OTHER_LOCATION_SHIFTS,
        PrefKeys.SHOW_SHIFT_PERIODS,
        PrefKeys.SHOW_FINNISH_HOLIDAYS,
        PrefKeys.SHOW_SHORT_REST_WARNING,
        PrefKeys.SHIFT_PERIOD_ANCHOR_ISO,
        PrefKeys.PERIOD_BALANCE_TRACKING_ENABLED,
        PrefKeys.SHIFT_REMINDERS_ENABLED,
        PrefKeys.REMINDER_MINUTES,
        PrefKeys.FORGOTTEN_STAMP_GUARD_ENABLED,
        PrefKeys.FORGOTTEN_STAMP_GUARD_MINUTES,
        PrefKeys.LIVE_STAMP_PILL_ENABLED,
        PrefKeys.TRACK_REQUESTS,
        PrefKeys.NOTIFY_SHIFT_CHANGES_ENABLED,
        PrefKeys.SYNC_CALENDAR_ENABLED,
        PrefKeys.CALENDAR_USER_TAG,
        PrefKeys.CONFLICT_CALENDAR_CHECK_ENABLED,
        PrefKeys.ALLOWANCE_ESTIMATES_ENABLED,
        PrefKeys.ALLOWANCE_SALARY_MODE,
        PrefKeys.ALLOWANCE_SALARY_VALUE,
        PrefKeys.ALLOWANCE_MONTHLY_DIVISOR,
        PrefKeys.ALLOWANCE_SALARY_HISTORY_JSON,
        PrefKeys.ALLOWANCE_HOLIDAY_BONUS_MODE,
        PrefKeys.ALLOWANCE_HOLIDAY_BONUS_MONTH,
        PrefKeys.ALLOWANCE_SERVICE_START_DATE,
        PrefKeys.ALLOWANCE_AUTO_EXPERIENCE_BONUS,
        PrefKeys.ALLOWANCE_WORK_TIME_PERCENT,
        PrefKeys.ALLOWANCE_PERIOD_WORK_PERCENT_JSON,
        PrefKeys.ALLOWANCE_WORK_PERCENT_HISTORY_JSON,
        PrefKeys.ALLOWANCE_PAYDAY_DAY,
        PrefKeys.ALLOWANCE_PAYOUT_RULE,
        PrefKeys.ALLOWANCE_PERIOD_PAYOUT_OVERRIDES_JSON,
        PrefKeys.ALLOWANCE_TAX_PERCENT,
        PrefKeys.ALLOWANCE_TAX_HISTORY_JSON,
        PrefKeys.ALLOWANCE_INCLUDE_STATUTORY_DEDUCTIONS,
        PrefKeys.ALLOWANCE_STATUTORY_DEDUCTIONS_PERCENT,
        PrefKeys.ALLOWANCE_UNION_FEE_PERCENT,
        PrefKeys.ALLOWANCE_UNION_FEE_MODE,
        PrefKeys.ALLOWANCE_TAX_INCOME_LIMIT_EUROS,
        PrefKeys.ALLOWANCE_TES_PROFILE,
        PrefKeys.ALLOWANCE_CUSTOM_RULES_JSON,
        PrefKeys.ALLOWANCE_TAX_INCOME_LIMITS_JSON,
        PrefKeys.ALLOWANCE_BENEFITS_JSON,
        PrefKeys.REQUEST_TEMPLATES_JSON,
        PrefKeys.DISMISSED_WORK_PCT_HINT_PERIODS,
        PrefKeys.UNIT_COMMUTE_KM_JSON,
        PrefKeys.UNIT_MERGE_MAP_JSON,
        PrefKeys.YEARLY_COMMUTE_MODE,
        PrefKeys.YEARLY_CHANGE_LOG_V1,
        PrefKeys.PAST_HISTORY_FETCHED_FROM_ISO,
        PrefKeys.CAREER_HISTORY_PROMPT_DISMISSED,
        PrefKeys.APP_SHARED_WITH_FRIEND,
        PrefKeys.APP_BACKUP_EXPORTED,
        PrefKeys.ONBOARDING_COMPLETED
    )

    data class ImportResult(
        val success: Boolean,
        val prefsCount: Int = 0,
        val notesCount: Int = 0,
        val periodsCount: Int = 0,
        val archivedMonthsCount: Int = 0,
        val errorMessage: String? = null
    )

    data class BackupPreview(
        val valid: Boolean,
        val exportedAtMs: Long = 0L,
        val prefsCount: Int = 0,
        val notesCount: Int = 0,
        val periodsCount: Int = 0,
        val archivedMonthsCount: Int = 0,
        val errorMessage: String? = null
    )

    fun buildBackupJson(context: Context): JSONObject {
        val prefs = context.numeronPrefs()
        val allPrefs = prefs.all
        val prefsJson = JSONObject()
        for (key in SAFE_PREF_KEYS) {
            val v = allPrefs[key] ?: continue
            when (v) {
                is Boolean -> prefsJson.put(key, JSONObject().put("t", "b").put("v", v))
                is Int -> prefsJson.put(key, JSONObject().put("t", "i").put("v", v))
                is Long -> prefsJson.put(key, JSONObject().put("t", "l").put("v", v))
                is Float -> prefsJson.put(key, JSONObject().put("t", "f").put("v", v.toDouble()))
                is String -> prefsJson.put(key, JSONObject().put("t", "s").put("v", v))
                is Set<*> -> {
                    val arr = JSONArray()
                    v.filterIsInstance<String>().sorted().forEach { arr.put(it) }
                    prefsJson.put(key, JSONObject().put("t", "ss").put("v", arr))
                }
            }
        }
        YearlyArchiveStore.archiveCompletedCachedMonths(context)
        return JSONObject().apply {
            put("app", "NumeronVuorovahti")
            put("formatVersion", FORMAT_VERSION)
            put("exportedAtMs", System.currentTimeMillis())
            put("prefs", prefsJson)
            put("dayNotes", DayNotesManager.exportNotesJson(context, forceProduction = true))
            put("dayCompensations", DayNotesManager.exportCompensationsJson(context, forceProduction = true))
            put("periodBaselines", PeriodBalanceManager.exportBaselinesJson(context))
            put("yearlyArchive", YearlyArchiveStore.exportArchiveJson(context))
            put("stampArchive", NumeronCacheStore.exportStampArchiveJson(context))
        }
    }

    private val isExporting = AtomicBoolean(false)

    fun exportAndShareBackup(context: Context) {
        if (!isExporting.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        AppCoroutines.launchIo {
            val outFile = try {
                val json = buildBackupJson(appCtx)
                val outDir = ShiftDomainUtils.sharedSchedulesDir(appCtx)
                val dateStr = LocalDate.now().toString()
                File(outDir, "numeron-vuorovahti-backup-$dateStr.json").apply {
                    writeText(json.toString(2), Charsets.UTF_8)
                }
            } catch (_: Exception) {
                null
            }
            withContext(Dispatchers.Main) {
                try {
                    val hostAct = context as? Activity
                    if (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed)) return@withContext
                    if (outFile == null) {
                        Toast.makeText(
                            hostAct ?: appCtx,
                            DemoModeHelper.str(appCtx, R.string.backup_export_failed),
                            Toast.LENGTH_LONG
                        ).show()
                        return@withContext
                    }
                    ShiftDomainUtils.shareFileViaProvider(
                        context = hostAct ?: appCtx,
                        file = outFile,
                        mimeType = "application/json",
                        subject = outFile.name,
                        chooserTitle = DemoModeHelper.str(appCtx, R.string.backup_export_chooser_title)
                    )
                    AppAnnouncementsHelper.markBackupExported(appCtx)
                } catch (_: Exception) {
                    Toast.makeText(
                        appCtx,
                        DemoModeHelper.str(appCtx, R.string.backup_export_failed),
                        Toast.LENGTH_LONG
                    ).show()
                } finally {
                    isExporting.set(false)
                }
            }
        }
    }

    private fun readBackupTextBounded(context: Context, uri: Uri): String? {
        val input = context.contentResolver.openInputStream(uri) ?: return null
        return input.use { stream ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val read = stream.read(buf)
                if (read <= 0) break
                total += read
                if (total > MAX_BACKUP_BYTES) {
                    throw IllegalStateException("Backup file too large")
                }
                out.write(buf, 0, read)
            }
            out.toString(Charsets.UTF_8.name())
        }
    }

    private fun isSupportedBackupRoot(root: JSONObject): Boolean {
        val appTag = root.optString("app", "")
        if (appTag.isNotEmpty() && appTag != "NumeronVuorovahti") return false
        val ver = root.optInt("formatVersion", 0)
        if (ver !in 1..FORMAT_VERSION) return false
        return root.has("prefs") ||
            root.has("dayNotes") ||
            root.has("dayCompensations") ||
            root.has("periodBaselines") ||
            root.has("yearlyArchive") ||
            root.has("stampArchive")
    }

    fun inspectBackupFromUri(context: Context, uri: Uri): BackupPreview {
        lastInspectedBackup = null
        return try {
            val raw = readBackupTextBounded(context, uri)
                ?: return BackupPreview(false, errorMessage = DemoModeHelper.str(context, R.string.backup_import_read_error))
            val root = JSONObject(raw)
            if (!isSupportedBackupRoot(root)) {
                return BackupPreview(false, errorMessage = DemoModeHelper.str(context, R.string.backup_import_invalid))
            }
            lastInspectedBackup = uri.toString() to root
            var prefsCount = 0
            val prefsObj = root.optJSONObject("prefs")
            if (prefsObj != null) {
                val keys = prefsObj.keys()
                while (keys.hasNext()) {
                    val rawKey = keys.next()
                    if (rawKey in SAFE_PREF_KEYS && prefsObj.optJSONObject(rawKey) != null) {
                        prefsCount++
                    }
                }
            }
            val notesCount = (root.optJSONObject("dayNotes")?.length() ?: 0) +
                (root.optJSONObject("dayCompensations")?.length() ?: 0)
            val periodsCount = root.optJSONArray("periodBaselines")?.length() ?: 0
            val archivedMonthsCount = root.optJSONObject("yearlyArchive")?.optJSONObject("months")?.length() ?: 0
            BackupPreview(
                valid = true,
                exportedAtMs = root.optLong("exportedAtMs", 0L),
                prefsCount = prefsCount,
                notesCount = notesCount,
                periodsCount = periodsCount,
                archivedMonthsCount = archivedMonthsCount
            )
        } catch (_: Exception) {
            lastInspectedBackup = null
            BackupPreview(false, errorMessage = DemoModeHelper.str(context, R.string.backup_import_invalid))
        }
    }

    fun importFromUri(context: Context, uri: Uri): ImportResult {
        val cached = lastInspectedBackup
        lastInspectedBackup = null
        return try {
            val root = if (cached != null && cached.first == uri.toString()) {
                cached.second
            } else {
                val raw = readBackupTextBounded(context, uri)
                    ?: return ImportResult(false, errorMessage = DemoModeHelper.str(context, R.string.backup_import_read_error))
                JSONObject(raw)
            }
            if (!isSupportedBackupRoot(root)) {
                return ImportResult(false, errorMessage = DemoModeHelper.str(context, R.string.backup_import_invalid))
            }

            var prefsCount = 0
            val prefsObj = root.optJSONObject("prefs")
            if (prefsObj != null) {
                val prefs = context.numeronPrefs()
                val editor = prefs.edit()
                val importedKeys = HashSet<String>()
                val keys = prefsObj.keys()
                while (keys.hasNext()) {
                    val rawKey = keys.next()
                    if (rawKey !in SAFE_PREF_KEYS) continue
                    val entry = prefsObj.optJSONObject(rawKey) ?: continue
                    when (entry.optString("t", "")) {
                        "b" -> { editor.putBoolean(rawKey, entry.optBoolean("v")); importedKeys.add(rawKey); prefsCount++ }
                        "i" -> { editor.putInt(rawKey, entry.optInt("v")); importedKeys.add(rawKey); prefsCount++ }
                        "l" -> { editor.putLong(rawKey, entry.optLong("v")); importedKeys.add(rawKey); prefsCount++ }
                        "f" -> { editor.putFloat(rawKey, entry.optDouble("v").toFloat()); importedKeys.add(rawKey); prefsCount++ }
                        "s" -> { editor.putString(rawKey, entry.optString("v", "")); importedKeys.add(rawKey); prefsCount++ }
                        "ss" -> {
                            val arr = entry.optJSONArray("v")
                            if (arr != null) {
                                val set = LinkedHashSet<String>()
                                for (i in 0 until arr.length()) {
                                    val s = arr.optString(i, "")
                                    if (s.isNotEmpty()) set.add(s)
                                }
                                editor.putStringSet(rawKey, set)
                                importedKeys.add(rawKey)
                                prefsCount++
                            }
                        }
                    }
                }
                for (safeKey in SAFE_PREF_KEYS) {
                    if (safeKey !in importedKeys && safeKey != PrefKeys.ONBOARDING_COMPLETED) {
                        editor.remove(safeKey)
                    }
                }
                if (prefs.getLong(PrefKeys.CALENDAR_ID, -1L) <= 0L) {
                    editor.putBoolean(PrefKeys.SYNC_CALENDAR_ENABLED, false)
                }
                if (prefs.getStringSet(PrefKeys.CONFLICT_CALENDAR_IDS, null).isNullOrEmpty()) {
                    editor.putBoolean(PrefKeys.CONFLICT_CALENDAR_CHECK_ENABLED, false)
                }
                if (DemoModeHelper.isDemoEnabled(context) && UrlNormalizer.getSavedBaseUrl(context).isNotEmpty()) {
                    editor.putBoolean(PrefKeys.DEMO_MODE, false)
                }
                editor.putBoolean(PrefKeys.CAL_ACTUAL_TIMES_INFO_SHOWN, true)
                editor.apply()
                UiStyleHelper.invalidateThemeCache()
                DemoModeHelper.invalidateLanguageCache()
                ShiftAllowanceHelper.invalidateSalaryCache()
                ShiftDomainUtils.invalidateUnitMergeCache()
            }

            val notesCount = DayNotesManager.importNotesJson(context, root.optJSONObject("dayNotes"), forceProduction = true) +
                DayNotesManager.importCompensationsJson(context, root.optJSONObject("dayCompensations"), forceProduction = true)
            val periodsCount = PeriodBalanceManager.importBaselinesJson(context, root.optJSONArray("periodBaselines"))
            val archivedMonthsCount = YearlyArchiveStore.importArchiveJson(context, root.optJSONObject("yearlyArchive"))
            NumeronCacheStore.importStampArchiveJson(context, root.optJSONObject("stampArchive"))
            HolidayMedalHelper.invalidateCache(clearFallback = true)
            CalendarChangeTracker.invalidateCache()
            AppAnnouncementsHelper.markOnboardingTipsSeenAndHidden(context)
            AppAnnouncementsHelper.invalidatePastMonthsCache()

            ImportResult(
                success = true,
                prefsCount = prefsCount,
                notesCount = notesCount,
                periodsCount = periodsCount,
                archivedMonthsCount = archivedMonthsCount
            )
        } catch (_: Exception) {
            ImportResult(false, errorMessage = DemoModeHelper.str(context, R.string.backup_import_invalid))
        }
    }
}
