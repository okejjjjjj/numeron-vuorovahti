package fi.numeron.vuorovahti

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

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
        "highlight_other_location",
        "show_shift_periods",
        "show_finnish_holidays",
        "show_short_rest_warning",
        "shift_period_anchor_iso",
        "period_balance_tracking_enabled",
        "shift_reminders_enabled",
        "shift_reminder_minutes",
        "forgotten_stamp_guard_enabled",
        "forgotten_stamp_guard_minutes",
        "live_pill_enabled",
        "track_requests_enabled",
        "notify_shift_changes_enabled",
        "calendar_sync_enabled",
        "calendar_user_tag",
        "sync_all_day_leaves",
        "cal_color_morning",
        "cal_color_evening",
        "cal_color_night",
        "cal_color_leave",
        "allowance_salary_mode",
        "allowance_salary_value",
        "allowance_monthly_divisor",
        "allowance_salary_history_json"
    )

    data class ImportResult(
        val success: Boolean,
        val prefsCount: Int = 0,
        val notesCount: Int = 0,
        val periodsCount: Int = 0,
        val errorMessage: String? = null
    )

    fun buildBackupJson(context: Context): JSONObject {
        val prefs = context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)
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
        return JSONObject().apply {
            put("app", "NumeronVuorovahti")
            put("formatVersion", FORMAT_VERSION)
            put("exportedAtMs", System.currentTimeMillis())
            put("prefs", prefsJson)
            put("dayNotes", DayNotesManager.exportNotesJson(context))
            put("dayCompensations", DayNotesManager.exportCompensationsJson(context))
            put("periodBaselines", PeriodBalanceManager.exportBaselinesJson(context))
        }
    }

    fun exportAndShareBackup(context: Context) {
        try {
            val appCtx = context.applicationContext
            val json = buildBackupJson(appCtx)
            val outDir = File(appCtx.cacheDir, "shared_schedules").apply { mkdirs() }
            val dateStr = LocalDate.now().toString()
            val outFile = File(outDir, "numeron-vuorovahti-backup-$dateStr.json")
            outFile.writeText(json.toString(2), Charsets.UTF_8)

            val uri = FileProvider.getUriForFile(
                appCtx,
                "${appCtx.packageName}.fileprovider",
                outFile
            )
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, outFile.name)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(
                shareIntent,
                DemoModeHelper.str(context, R.string.backup_export_chooser_title)
            ).apply {
                if (context !is android.app.Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(chooser)
        } catch (_: Exception) {
            Toast.makeText(
                context,
                DemoModeHelper.str(context, R.string.backup_export_failed),
                Toast.LENGTH_LONG
            ).show()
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
                val editor = context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE).edit()
                val keys = prefsObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (k !in SAFE_PREF_KEYS) continue
                    val entry = prefsObj.optJSONObject(k) ?: continue
                    when (entry.optString("t", "")) {
                        "b" -> { editor.putBoolean(k, entry.optBoolean("v")); prefsCount++ }
                        "i" -> { editor.putInt(k, entry.optInt("v")); prefsCount++ }
                        "l" -> { editor.putLong(k, entry.optLong("v")); prefsCount++ }
                        "f" -> { editor.putFloat(k, entry.optDouble("v").toFloat()); prefsCount++ }
                        "s" -> { editor.putString(k, entry.optString("v", "")); prefsCount++ }
                    }
                }
                editor.apply()
            }

            val notesCount = DayNotesManager.importNotesJson(context, root.optJSONObject("dayNotes")) +
                DayNotesManager.importCompensationsJson(context, root.optJSONObject("dayCompensations"))
            val periodsCount = PeriodBalanceManager.importBaselinesJson(context, root.optJSONArray("periodBaselines"))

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
