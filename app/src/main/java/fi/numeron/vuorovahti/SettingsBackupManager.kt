package fi.numeron.vuorovahti

import android.content.Context
import android.net.Uri
import android.widget.Toast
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

    private val SAFE_PREF_KEYS: Set<String> = setOf(
        "app_theme_mode",
        "app_language",
        "tinted_shift_badges",
        "color_morning_rgb",
        "color_evening_rgb",
        "color_night_rgb",
        "home_unit_name",
        "highlight_other_location_shifts",
        "show_shift_periods",
        "show_finnish_holidays",
        "show_short_rest_warning",
        "shift_period_anchor_iso",
        "period_balance_tracking_enabled",
        "shift_reminders_enabled",
        "reminder_minutes",
        "forgotten_stamp_guard_enabled",
        "forgotten_stamp_guard_minutes",
        "live_stamp_pill_enabled",
        "track_requests",
        "notify_shift_changes_enabled",
        "sync_calendar_enabled",
        "calendar_user_tag",
        "allowance_salary_mode",
        "allowance_salary_value",
        "allowance_monthly_divisor",
        "allowance_salary_history_json",
        "unit_commute_km_json",
        "unit_merge_map_json",
        "yearly_commute_mode",
        "yearly_change_log_v1"
    )

    private val LEGACY_KEY_MAP: Map<String, String> = mapOf(
        "highlight_other_location" to "highlight_other_location_shifts",
        "shift_reminder_minutes" to "reminder_minutes",
        "live_pill_enabled" to "live_stamp_pill_enabled",
        "track_requests_enabled" to "track_requests",
        "calendar_sync_enabled" to "sync_calendar_enabled"
    )

    data class ImportResult(
        val success: Boolean,
        val prefsCount: Int = 0,
        val notesCount: Int = 0,
        val periodsCount: Int = 0,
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
            }
        }
        YearlyArchiveStore.archiveCompletedCachedMonths(context)
        return JSONObject().apply {
            put("app", "NumeronVuorovahti")
            put("formatVersion", FORMAT_VERSION)
            put("exportedAtMs", System.currentTimeMillis())
            put("prefs", prefsJson)
            put("dayNotes", DayNotesManager.exportNotesJson(context))
            put("dayCompensations", DayNotesManager.exportCompensationsJson(context))
            put("periodBaselines", PeriodBalanceManager.exportBaselinesJson(context))
            put("yearlyArchive", YearlyArchiveStore.exportArchiveJson(context))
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

    fun inspectBackupFromUri(context: Context, uri: Uri): BackupPreview {
        return try {
            val raw = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: return BackupPreview(false, errorMessage = DemoModeHelper.str(context, R.string.backup_import_read_error))
            val root = JSONObject(raw)
            val ver = root.optInt("formatVersion", 0)
            if (ver <= 0 || (!root.has("prefs") && !root.has("dayNotes") && !root.has("periodBaselines"))) {
                return BackupPreview(false, errorMessage = DemoModeHelper.str(context, R.string.backup_import_invalid))
            }
            var prefsCount = 0
            val prefsObj = root.optJSONObject("prefs")
            if (prefsObj != null) {
                val keys = prefsObj.keys()
                while (keys.hasNext()) {
                    val rawKey = keys.next()
                    val k = LEGACY_KEY_MAP[rawKey] ?: rawKey
                    if (k in SAFE_PREF_KEYS && prefsObj.optJSONObject(rawKey) != null) {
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
            BackupPreview(false, errorMessage = DemoModeHelper.str(context, R.string.backup_import_invalid))
        }
    }

    fun importFromUri(context: Context, uri: Uri): ImportResult {
        return try {
            val raw = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: return ImportResult(false, errorMessage = DemoModeHelper.str(context, R.string.backup_import_read_error))
            val root = JSONObject(raw)
            val ver = root.optInt("formatVersion", 0)
            if (ver <= 0 || (!root.has("prefs") && !root.has("dayNotes") && !root.has("periodBaselines"))) {
                return ImportResult(false, errorMessage = DemoModeHelper.str(context, R.string.backup_import_invalid))
            }

            var prefsCount = 0
            val prefsObj = root.optJSONObject("prefs")
            if (prefsObj != null) {
                val editor = context.numeronPrefs().edit()
                val keys = prefsObj.keys()
                while (keys.hasNext()) {
                    val rawKey = keys.next()
                    val k = LEGACY_KEY_MAP[rawKey] ?: rawKey
                    if (k !in SAFE_PREF_KEYS) continue
                    val entry = prefsObj.optJSONObject(rawKey) ?: continue
                    when (entry.optString("t", "")) {
                        "b" -> { editor.putBoolean(k, entry.optBoolean("v")); prefsCount++ }
                        "i" -> { editor.putInt(k, entry.optInt("v")); prefsCount++ }
                        "l" -> { editor.putLong(k, entry.optLong("v")); prefsCount++ }
                        "f" -> { editor.putFloat(k, entry.optDouble("v").toFloat()); prefsCount++ }
                        "s" -> { editor.putString(k, entry.optString("v", "")); prefsCount++ }
                    }
                }
                editor.apply()
                ShiftAllowanceHelper.invalidateSalaryCache()
            }

            val notesCount = DayNotesManager.importNotesJson(context, root.optJSONObject("dayNotes")) +
                DayNotesManager.importCompensationsJson(context, root.optJSONObject("dayCompensations"))
            val periodsCount = PeriodBalanceManager.importBaselinesJson(context, root.optJSONArray("periodBaselines"))
            YearlyArchiveStore.importArchiveJson(context, root.optJSONObject("yearlyArchive"))
            HolidayMedalHelper.invalidateCache()
            CalendarChangeTracker.invalidateCache()
            AppAnnouncementsHelper.invalidatePastMonthsCache()

            ImportResult(
                success = true,
                prefsCount = prefsCount,
                notesCount = notesCount,
                periodsCount = periodsCount
            )
        } catch (_: Exception) {
            ImportResult(false, errorMessage = DemoModeHelper.str(context, R.string.backup_import_invalid))
        }
    }
}
