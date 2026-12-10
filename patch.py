#!/usr/bin/env python3
# Numeron Vuorovahti - 3 uutta ominaisuutta (patch.py):
# 1. Omat päivä- ja vuorokohtaiset muistiinpanot (DayNotesManager + kalenteriruutu + viikkolista)
# 2. Asetusten, muistiinpanojen ja saldopohjien varmuuskopiointi (JSON vienti & tuonti)
# 3. Vuosi- ja työmatkakooste (CSV / PDF) kalenterin lisävalikosta
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import sys
from pathlib import Path


def find_repo_root() -> Path | None:
    for c in [Path("."), Path("numeron-vuorovahti-2-with-light-theme")]:
        if (c / "app/src/main/java/fi/numeron/vuorovahti").is_dir():
            return c
    for p in Path(".").rglob("MainActivity.kt"):
        if ".git" not in p.parts and "build" not in p.parts:
            for parent in p.parents:
                if (parent / "app/src/main/AndroidManifest.xml").exists():
                    return parent
    return None


def read_text_keep_nl(path: Path) -> tuple[str, str]:
    raw = path.read_bytes().decode("utf-8")
    nl = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), nl


def write_text_keep_nl(path: Path, content: str, nl: str) -> None:
    out = content.replace("\r\n", "\n")
    if nl == "\r\n":
        out = out.replace("\n", "\r\n")
    path.write_bytes(out.encode("utf-8"))


def ensure_import(text: str, imp: str) -> str:
    if f"import {imp}" in text:
        return text
    lines = text.splitlines()
    last_imp_idx = -1
    for idx, line in enumerate(lines):
        if line.startswith("import "):
            last_imp_idx = idx
    if last_imp_idx >= 0:
        lines = lines[: last_imp_idx + 1] + [f"import {imp}"] + lines[last_imp_idx + 1 :]
        return "\n".join(lines) + ("\n" if text.endswith("\n") else "")
    return text


def write_new_file_if_changed(path: Path, content: str) -> bool:
    norm = content.replace("\r\n", "\n")
    if path.exists():
        cur = path.read_bytes().decode("utf-8").replace("\r\n", "\n")
        if cur == norm:
            print(f"  [OK - jo sovellettu] {path.name}")
            return False
    path.write_bytes(norm.encode("utf-8"))
    print(f"  [LUOTU/PÄIVITETTY] {path.name}")
    return True


def apply_replacements(path: Path, replacements: list[tuple[str, str]], add_imports: list[str] | None = None) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if add_imports:
        for imp in add_imports:
            text = ensure_import(text, imp)
    for old, new in replacements:
        if old in text:
            text = text.replace(old, new, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.name}")
        return True
    print(f"  [OK - jo sovellettu] {path.name}")
    return False


DAY_NOTES_MANAGER_KT = r'''package fi.numeron.vuorovahti

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/**
 * Paikalliset päivä- ja vuorokohtaiset muistiinpanot.
 * Tallennetaan atomisesti JSON-tiedostoon sovelluksen sisäiseen tallennustilaan.
 */
object DayNotesManager {

    private const val FILE_NAME = "vv_day_notes.json"
    private val lock = Any()
    private var loaded: Boolean = false
    private val notes = LinkedHashMap<LocalDate, String>()

    @Volatile
    var version: Long = 0L
        private set

    private fun storageFile(context: Context): File =
        File(context.applicationContext.filesDir, FILE_NAME)

    private fun ensureLoadedLocked(context: Context) {
        if (loaded) return
        loaded = true
        try {
            val file = storageFile(context)
            if (!file.exists()) return
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val date = try { LocalDate.parse(key) } catch (_: Exception) { null } ?: continue
                val value = root.optString(key, "").trim()
                if (value.isNotEmpty()) {
                    notes[date] = value
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun persistLocked(context: Context) {
        try {
            val root = JSONObject()
            for ((date, text) in notes.entries.sortedBy { it.key }) {
                if (text.isNotBlank()) {
                    root.put(date.toString(), text.trim())
                }
            }
            ShiftDomainUtils.writeFileAtomically(storageFile(context), root.toString())
        } catch (_: Exception) {
        }
    }

    fun getNote(context: Context, date: LocalDate): String {
        return synchronized(lock) {
            ensureLoadedLocked(context)
            notes[date].orEmpty()
        }
    }

    fun hasNote(context: Context, date: LocalDate): Boolean {
        return synchronized(lock) {
            ensureLoadedLocked(context)
            !notes[date].isNullOrBlank()
        }
    }

    fun setNote(context: Context, date: LocalDate, rawText: String) {
        val cleaned = rawText.trim()
        synchronized(lock) {
            ensureLoadedLocked(context)
            val prev = notes[date].orEmpty()
            if (cleaned == prev) return
            if (cleaned.isEmpty()) {
                notes.remove(date)
            } else {
                notes[date] = cleaned
            }
            version++
            persistLocked(context)
        }
    }

    fun getNotesForYear(context: Context, year: Int): Map<LocalDate, String> {
        return synchronized(lock) {
            ensureLoadedLocked(context)
            notes.filterKeys { it.year == year }.toSortedMap()
        }
    }

    fun exportNotesJson(context: Context): JSONObject {
        return synchronized(lock) {
            ensureLoadedLocked(context)
            val obj = JSONObject()
            for ((date, text) in notes.entries.sortedBy { it.key }) {
                if (text.isNotBlank()) {
                    obj.put(date.toString(), text)
                }
            }
            obj
        }
    }

    fun importNotesJson(context: Context, obj: JSONObject?): Int {
        if (obj == null) return 0
        var imported = 0
        synchronized(lock) {
            ensureLoadedLocked(context)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val date = try { LocalDate.parse(key) } catch (_: Exception) { null } ?: continue
                val text = obj.optString(key, "").trim()
                if (text.isNotEmpty()) {
                    notes[date] = text
                    imported++
                }
            }
            if (imported > 0) {
                version++
                persistLocked(context)
            }
        }
        return imported
    }
}
'''

SETTINGS_BACKUP_MANAGER_KT = r'''package fi.numeron.vuorovahti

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
        "cal_color_leave"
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

            val notesCount = DayNotesManager.importNotesJson(context, root.optJSONObject("dayNotes"))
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
'''

YEARLY_REPORT_HELPER_KT = r'''package fi.numeron.vuorovahti

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.util.TypedValue
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.LinearLayout.HORIZONTAL
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.VERTICAL
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate

/**
 * Vuosi- ja työmatkakooste (CSV & PDF).
 * Kerää valitun vuoden välimuistissa olevat työpäivät, vuorojakauman (aamu/ilta/yö),
 * yksikkökohtaisen erittelyn (matkakuluvähennyksiä ja kilometrikorvauksia varten),
 * sairauspoissaolot sekä omat muistiinpanot.
 */
object YearlyReportHelper {

    data class UnitStats(
        val unitName: String,
        val workedDays: Int,
        val shiftCount: Int,
        val totalMinutes: Int
    )

    data class ShiftLogRow(
        val date: LocalDate,
        val startText: String,
        val endText: String,
        val durationMinutes: Int,
        val shiftType: String,
        val unitName: String,
        val note: String
    )

    data class YearlyReportData(
        val year: Int,
        val coveredMonths: Int,
        val workedDays: Int,
        val totalShifts: Int,
        val totalMinutes: Int,
        val morningCount: Int,
        val eveningCount: Int,
        val nightCount: Int,
        val sickDays: Int,
        val otherAbsenceDays: Int,
        val noteCount: Int,
        val units: List<UnitStats>,
        val rows: List<ShiftLogRow>
    )

    private fun classifyShiftKind(shift: CalendarDisplayShift): String {
        return when {
            shift.startMinutes >= 20 * 60 || shift.endMinutes < shift.startMinutes -> "night"
            shift.startMinutes >= 12 * 60 -> "evening"
            else -> "morning"
        }
    }

    private fun shiftKindLabel(context: Context, kind: String): String {
        return when (kind) {
            "night" -> DemoModeHelper.str(context, R.string.yearly_type_night)
            "evening" -> DemoModeHelper.str(context, R.string.yearly_type_evening)
            else -> DemoModeHelper.str(context, R.string.yearly_type_morning)
        }
    }

    fun computeReport(context: Context, year: Int): YearlyReportData {
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val demoShifts by lazy { if (isDemo) DemoModeHelper.generateDemoWorkShifts(context) else emptyList() }
        val fallbackShifts by lazy { if (!isDemo) CalendarSyncHelper.loadCachedShifts(context).orEmpty() else emptyList() }
        val yearNotes = DayNotesManager.getNotesForYear(context, year)
        val homeUnitFallback = DemoModeHelper.resolveHomeUnitName(context).ifBlank {
            DemoModeHelper.str(context, R.string.yearly_unknown_unit)
        }

        val allDays = LinkedHashMap<LocalDate, CalendarDisplayDay>()
        var coveredMonths = 0

        for (month in 1..12) {
            val md = if (isDemo) {
                NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts, year, month)
            } else {
                NumeronCacheStore.loadMonthDisplayCache(context, year, month)
                    ?: fallbackShifts.takeIf { it.isNotEmpty() }?.let {
                        NumeronCacheStore.buildMonthDisplayFromCachedShifts(it, year, month)
                    }
            }
            if (md != null && md.days.isNotEmpty()) {
                coveredMonths++
                for ((d, day) in md.days) {
                    if (d.year == year) {
                        allDays[d] = day
                    }
                }
            }
        }

        val workedDates = LinkedHashSet<LocalDate>()
        val sickDates = LinkedHashSet<LocalDate>()
        val otherAbsDates = LinkedHashSet<LocalDate>()

        val unitDates = LinkedHashMap<String, MutableSet<LocalDate>>()
        val unitShiftCounts = LinkedHashMap<String, Int>()
        val unitMinutes = LinkedHashMap<String, Int>()
        val rows = ArrayList<ShiftLogRow>()

        var totalShifts = 0
        var totalMinutes = 0
        var morningCount = 0
        var eveningCount = 0
        var nightCount = 0

        for (date in allDays.keys.sorted()) {
            val day = allDays[date] ?: continue
            val note = yearNotes[date].orEmpty()

            if (day.shifts.isNotEmpty()) {
                workedDates.add(date)
                for (sh in day.shifts) {
                    val mins = ShiftDomainUtils.shiftDurationMinutes(date, sh)
                    val kind = classifyShiftKind(sh)
                    when (kind) {
                        "night" -> nightCount++
                        "evening" -> eveningCount++
                        else -> morningCount++
                    }
                    totalShifts++
                    totalMinutes += mins

                    val unitRaw = sh.location.trim().ifBlank { homeUnitFallback }
                    unitDates.getOrPut(unitRaw) { LinkedHashSet() }.add(date)
                    unitShiftCounts[unitRaw] = (unitShiftCounts[unitRaw] ?: 0) + 1
                    unitMinutes[unitRaw] = (unitMinutes[unitRaw] ?: 0) + mins

                    rows.add(
                        ShiftLogRow(
                            date = date,
                            startText = sh.startText,
                            endText = sh.endText,
                            durationMinutes = mins,
                            shiftType = shiftKindLabel(context, kind),
                            unitName = unitRaw,
                            note = note
                        )
                    )
                }
            }

            for (abs in day.absences) {
                val lower = abs.title.lowercase()
                val isSick = abs.kind == "sick" || lower.contains("sair") || lower.contains("sick")
                if (isSick) {
                    sickDates.add(date)
                } else {
                    otherAbsDates.add(date)
                }
            }
        }

        val units = unitDates.keys.map { u ->
            UnitStats(
                unitName = u,
                workedDays = unitDates[u]?.size ?: 0,
                shiftCount = unitShiftCounts[u] ?: 0,
                totalMinutes = unitMinutes[u] ?: 0
            )
        }.sortedWith(compareByDescending<UnitStats> { it.workedDays }.thenByDescending { it.totalMinutes })

        return YearlyReportData(
            year = year,
            coveredMonths = coveredMonths,
            workedDays = workedDates.size,
            totalShifts = totalShifts,
            totalMinutes = totalMinutes,
            morningCount = morningCount,
            eveningCount = eveningCount,
            nightCount = nightCount,
            sickDays = sickDates.size,
            otherAbsenceDays = otherAbsDates.size,
            noteCount = yearNotes.size,
            units = units,
            rows = rows
        )
    }

    fun showDialog(context: Context, initialYear: Int = LocalDate.now().year) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val btnBg = UiStyleHelper.headerCellHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val accentColor = UiStyleHelper.parseColorCached(accentHex)
        val primaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val secondaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context))
        val mutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))

        var selectedYear = initialYear
        var currentReport = computeReport(context, selectedYear)

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }

        root.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.yearly_report_title)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                isAllCaps = true
                letterSpacing = 0.06f
            }
        )

        val yearRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(10))
        }
        val yearTitleTv = TextView(context).apply {
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            UiStyleHelper.applyTabularNums(this)
        }
        val contentHost = LinearLayout(context).apply { orientation = VERTICAL }

        fun renderYear() {
            currentReport = computeReport(context, selectedYear)
            yearTitleTv.text = selectedYear.toString()
            contentHost.removeAllViews()

            val hoursStr = PeriodBalanceManager.formatHoursDecimal(currentReport.totalMinutes, en)
            val summaryBox = LinearLayout(context).apply {
                orientation = VERTICAL
                background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }

            fun addStatRow(label: String, value: String) {
                val r = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    setPadding(0, dp(2), 0, dp(2))
                }
                r.addView(
                    TextView(context).apply {
                        text = label
                        setTextColor(secondaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                )
                r.addView(
                    TextView(context).apply {
                        text = value
                        setTextColor(primaryColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setTypeface(typeface, Typeface.BOLD)
                        UiStyleHelper.applyTabularNums(this)
                    }
                )
                summaryBox.addView(r)
            }

            addStatRow(DemoModeHelper.str(context, R.string.yearly_stat_worked_days), "${currentReport.workedDays}")
            addStatRow(DemoModeHelper.str(context, R.string.yearly_stat_shifts_hours), "${currentReport.totalShifts} • $hoursStr h")
            addStatRow(
                DemoModeHelper.str(context, R.string.yearly_stat_distribution),
                DemoModeHelper.str(
                    context,
                    R.string.yearly_dist_fmt,
                    currentReport.morningCount,
                    currentReport.eveningCount,
                    currentReport.nightCount
                )
            )
            addStatRow(DemoModeHelper.str(context, R.string.yearly_stat_sick_days), "${currentReport.sickDays}")
            addStatRow(DemoModeHelper.str(context, R.string.yearly_stat_other_abs), "${currentReport.otherAbsenceDays}")
            addStatRow(DemoModeHelper.str(context, R.string.yearly_stat_months_covered), "${currentReport.coveredMonths} / 12")
            contentHost.addView(summaryBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })

            if (currentReport.units.isNotEmpty()) {
                contentHost.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.yearly_units_header)
                        setTextColor(accentColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTypeface(typeface, Typeface.BOLD)
                        isAllCaps = true
                        letterSpacing = 0.05f
                        setPadding(0, dp(2), 0, dp(6))
                    }
                )
                val unitsBox = LinearLayout(context).apply {
                    orientation = VERTICAL
                    background = UiStyleHelper.hairlineBg(context, altBg, 12f)
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                }
                for (u in currentReport.units) {
                    val uHours = PeriodBalanceManager.formatHoursDecimal(u.totalMinutes, en)
                    val row = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        setPadding(0, dp(3), 0, dp(3))
                    }
                    row.addView(
                        TextView(context).apply {
                            text = u.unitName
                            setTextColor(primaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setTypeface(typeface, Typeface.BOLD)
                        },
                        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                    )
                    row.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.yearly_unit_row_val, u.workedDays, uHours)
                            setTextColor(secondaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                    unitsBox.addView(row)
                }
                contentHost.addView(unitsBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
            } else {
                contentHost.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.yearly_empty_hint)
                        setTextColor(mutedColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setPadding(0, dp(4), 0, dp(8))
                    }
                )
            }

            contentHost.addView(
                TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.yearly_cache_hint)
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setPadding(0, dp(2), 0, dp(8))
                }
            )
        }

        val btnPrev = Button(context).apply {
            text = "◀"
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                selectedYear--
                renderYear()
            }
        }
        val btnNext = Button(context).apply {
            text = "▶"
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                selectedYear++
                renderYear()
            }
        }
        yearRow.addView(btnPrev, LayoutParams(dp(44), dp(36)))
        yearRow.addView(yearTitleTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        yearRow.addView(btnNext, LayoutParams(dp(44), dp(36)))
        root.addView(yearRow)

        val scroll = ScrollView(context).apply {
            addView(contentHost)
        }
        root.addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, dp(320)))

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)

        val btnRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setPadding(0, dp(10), 0, dp(4))
        }
        val btnCsv = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.yearly_export_csv)
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                exportCsv(context, currentReport)
            }
        }
        val btnPdf = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.yearly_export_pdf)
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                exportPdf(context, currentReport)
            }
        }
        btnRow.addView(btnCsv, LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
        btnRow.addView(btnPdf, LayoutParams(0, dp(42), 1f))
        root.addView(btnRow)

        renderYear()
        dialog.show()
    }

    private fun csvEscape(raw: String): String {
        val cleaned = raw.replace("\r", " ").replace("\n", " ")
        return if (cleaned.contains(';') || cleaned.contains('"')) {
            val doubled = cleaned.replace("\"", "\"\"")
            "\"$doubled\""
        } else {
            cleaned
        }
    }

    fun exportCsv(context: Context, report: YearlyReportData) {
        try {
            val en = DemoModeHelper.isEnglish(context)
            val sb = StringBuilder()
            sb.append('\uFEFF')
            sb.appendLine("${DemoModeHelper.str(context, R.string.yearly_report_title)};${report.year}")
            sb.appendLine("${DemoModeHelper.str(context, R.string.yearly_stat_worked_days)};${report.workedDays}")
            sb.appendLine("${DemoModeHelper.str(context, R.string.yearly_stat_shifts_hours)};${report.totalShifts};${PeriodBalanceManager.formatHoursDecimal(report.totalMinutes, en)} h")
            sb.appendLine("${DemoModeHelper.str(context, R.string.yearly_stat_sick_days)};${report.sickDays}")
            sb.appendLine("${DemoModeHelper.str(context, R.string.yearly_stat_other_abs)};${report.otherAbsenceDays}")
            sb.appendLine()
            sb.appendLine(DemoModeHelper.str(context, R.string.yearly_csv_units_header))
            for (u in report.units) {
                val hStr = PeriodBalanceManager.formatHoursDecimal(u.totalMinutes, en)
                sb.appendLine("${csvEscape(u.unitName)};${u.workedDays};${u.shiftCount};$hStr")
            }
            sb.appendLine()
            sb.appendLine(DemoModeHelper.str(context, R.string.yearly_csv_shifts_header))
            for (r in report.rows) {
                val hStr = PeriodBalanceManager.formatHoursDecimal(r.durationMinutes, en)
                sb.appendLine(
                    "${r.date.format(ShiftDomainUtils.FMT_DATE_PADDED)};${r.startText};${r.endText};$hStr;${csvEscape(r.shiftType)};${csvEscape(r.unitName)};${csvEscape(r.note)}"
                )
            }

            val appCtx = context.applicationContext
            val outDir = File(appCtx.cacheDir, "shared_schedules").apply { mkdirs() }
            val outFile = File(outDir, "vuosikooste-${report.year}.csv")
            outFile.writeText(sb.toString(), Charsets.UTF_8)
            shareFile(context, outFile, "text/csv")
        } catch (_: Exception) {
            Toast.makeText(context, DemoModeHelper.str(context, R.string.yearly_export_failed), Toast.LENGTH_LONG).show()
        }
    }

    fun exportPdf(context: Context, report: YearlyReportData) {
        val pdf = PdfDocument()
        try {
            val en = DemoModeHelper.isEnglish(context)
            val pageW = 595
            val pageH = 842
            val margin = 42f
            var pageNum = 1

            var page = pdf.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
            var canvas = page.canvas
            var y = 52f

            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#0F172A")
                textSize = 18f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#475569")
                textSize = 10.5f
            }
            val secPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#1D4ED8")
                textSize = 12f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#1E293B")
                textSize = 10.5f
            }
            val boldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#0F172A")
                textSize = 10.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val linePaint = Paint().apply {
                color = Color.parseColor("#CBD5E1")
                strokeWidth = 1f
            }

            fun ensureSpace(needed: Float) {
                if (y + needed > pageH - 42f) {
                    pdf.finishPage(page)
                    pageNum++
                    page = pdf.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
                    canvas = page.canvas
                    y = 48f
                }
            }

            canvas.drawText("${DemoModeHelper.str(context, R.string.yearly_report_title)} ${report.year}", margin, y, titlePaint)
            y += 18f
            canvas.drawText(
                "${DemoModeHelper.str(context, R.string.app_name)} • ${LocalDate.now().format(ShiftDomainUtils.FMT_DATE_PADDED)}",
                margin,
                y,
                subPaint
            )
            y += 14f
            canvas.drawLine(margin, y, pageW - margin, y, linePaint)
            y += 22f

            val totalHoursStr = PeriodBalanceManager.formatHoursDecimal(report.totalMinutes, en)
            val summaryPairs = listOf(
                DemoModeHelper.str(context, R.string.yearly_stat_worked_days) to "${report.workedDays}",
                DemoModeHelper.str(context, R.string.yearly_stat_shifts_hours) to "${report.totalShifts} ($totalHoursStr h)",
                DemoModeHelper.str(context, R.string.yearly_stat_distribution) to DemoModeHelper.str(
                    context, R.string.yearly_dist_fmt, report.morningCount, report.eveningCount, report.nightCount
                ),
                DemoModeHelper.str(context, R.string.yearly_stat_sick_days) to "${report.sickDays}",
                DemoModeHelper.str(context, R.string.yearly_stat_other_abs) to "${report.otherAbsenceDays}",
                DemoModeHelper.str(context, R.string.yearly_stat_months_covered) to "${report.coveredMonths} / 12"
            )
            for ((k, v) in summaryPairs) {
                canvas.drawText(k, margin, y, bodyPaint)
                canvas.drawText(v, 280f, y, boldPaint)
                y += 16f
            }

            y += 14f
            ensureSpace(40f)
            canvas.drawText(DemoModeHelper.str(context, R.string.yearly_units_header), margin, y, secPaint)
            y += 16f
            canvas.drawLine(margin, y - 6f, pageW - margin, y - 6f, linePaint)
            for (u in report.units) {
                ensureSpace(18f)
                val uHours = PeriodBalanceManager.formatHoursDecimal(u.totalMinutes, en)
                canvas.drawText(u.unitName.take(42), margin, y, boldPaint)
                canvas.drawText(DemoModeHelper.str(context, R.string.yearly_unit_row_val, u.workedDays, uHours), 340f, y, bodyPaint)
                y += 16f
            }

            if (report.rows.isNotEmpty()) {
                y += 14f
                ensureSpace(40f)
                canvas.drawText(DemoModeHelper.str(context, R.string.yearly_pdf_shifts_header), margin, y, secPaint)
                y += 16f
                canvas.drawLine(margin, y - 6f, pageW - margin, y - 6f, linePaint)
                for (r in report.rows) {
                    ensureSpace(16f)
                    val dateStr = r.date.format(ShiftDomainUtils.FMT_DATE_PADDED)
                    val lineText = "$dateStr  ${r.startText}–${r.endText}  ${r.shiftType}  •  ${r.unitName.take(28)}"
                    canvas.drawText(lineText, margin, y, bodyPaint)
                    y += 14f
                    if (r.note.isNotBlank()) {
                        ensureSpace(14f)
                        canvas.drawText("    ${r.note.take(70)}", margin, y, subPaint)
                        y += 13f
                    }
                }
            }

            pdf.finishPage(page)

            val appCtx = context.applicationContext
            val outDir = File(appCtx.cacheDir, "shared_schedules").apply { mkdirs() }
            val outFile = File(outDir, "vuosikooste-${report.year}.pdf")
            FileOutputStream(outFile).use { fos -> pdf.writeTo(fos) }
            shareFile(context, outFile, "application/pdf")
        } catch (_: Exception) {
            Toast.makeText(context, DemoModeHelper.str(context, R.string.yearly_export_failed), Toast.LENGTH_LONG).show()
        } finally {
            pdf.close()
        }
    }

    private fun shareFile(context: Context, file: File, mimeType: String) {
        val appCtx = context.applicationContext
        val uri = FileProvider.getUriForFile(appCtx, "${appCtx.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, file.name).apply {
            if (context !is android.app.Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(chooser)
    }
}
'''


EN_STRINGS = """    <string name="day_note_chip_add">+ Note</string>
    <string name="day_note_chip_edit">Edit note</string>
    <string name="day_note_dialog_title">PERSONAL NOTE</string>
    <string name="day_note_hint">E.g. student shadowing, shift swap, extra info…</string>
    <string name="day_note_save">Save</string>
    <string name="day_note_delete">Delete</string>
    <string name="day_note_prefix">Note: %1$s</string>
    <string name="backup_section_title">Backup (JSON)</string>
    <string name="backup_section_desc">Export or restore app colors, home unit, notification settings, personal notes, and saved period baselines as a single JSON file. Passwords and login sessions are never included.</string>
    <string name="backup_btn_export">Export backup (JSON)</string>
    <string name="backup_btn_import">Import backup (JSON)</string>
    <string name="backup_export_chooser_title">Save or share backup</string>
    <string name="backup_export_failed">Failed to export backup file.</string>
    <string name="backup_import_read_error">Could not read the selected file.</string>
    <string name="backup_import_invalid">The selected file is not a valid Numeron Vuorovahti backup.</string>
    <string name="backup_import_ok">Restored %1$d settings, %2$d notes, and %3$d period baselines.</string>
    <string name="yearly_menu_action">Yearly &amp; commute report (CSV/PDF)</string>
    <string name="yearly_report_title">Yearly &amp; Commute Report</string>
    <string name="yearly_stat_worked_days">Worked days</string>
    <string name="yearly_stat_shifts_hours">Shifts &amp; hours</string>
    <string name="yearly_stat_distribution">Shift split</string>
    <string name="yearly_dist_fmt">M %1$d • E %2$d • N %3$d</string>
    <string name="yearly_stat_sick_days">Sick leave days</string>
    <string name="yearly_stat_other_abs">Other absence days</string>
    <string name="yearly_stat_months_covered">Cached months in year</string>
    <string name="yearly_units_header">Work units (for commuting / tax)</string>
    <string name="yearly_unit_row_val">%1$d d • %2$s h</string>
    <string name="yearly_empty_hint">No cached shifts found for this year yet. Browse months in the calendar to include them.</string>
    <string name="yearly_cache_hint">Based on months cached locally in the app.</string>
    <string name="yearly_export_csv">Export CSV</string>
    <string name="yearly_export_pdf">Export PDF</string>
    <string name="yearly_export_failed">Failed to create report file.</string>
    <string name="yearly_unknown_unit">Unspecified unit</string>
    <string name="yearly_type_morning">Morning</string>
    <string name="yearly_type_evening">Evening</string>
    <string name="yearly_type_night">Night</string>
    <string name="yearly_csv_units_header">Unit;Worked days;Shifts;Hours</string>
    <string name="yearly_csv_shifts_header">Date;Start;End;Hours;Type;Unit;Note</string>
    <string name="yearly_pdf_shifts_header">Shift log</string>
"""

FI_STRINGS = """    <string name="day_note_chip_add">+ Muistiinpano</string>
    <string name="day_note_chip_edit">Muokkaa</string>
    <string name="day_note_dialog_title">OMA MUISTIINPANO</string>
    <string name="day_note_hint">Esim. opiskelija mukana, vuoronvaihto, lisätieto…</string>
    <string name="day_note_save">Tallenna</string>
    <string name="day_note_delete">Poista</string>
    <string name="day_note_prefix">Muistiinpano: %1$s</string>
    <string name="backup_section_title">Varmuuskopiointi (JSON)</string>
    <string name="backup_section_desc">Vie tai palauta värikoodit, kotiyksikkö, ilmoitusasetukset, omat muistiinpanot ja tallennetut saldopohjat yhtenä JSON-tiedostona. Salasanoja tai kirjautumistietoja ei koskaan tallenneta tiedostoon.</string>
    <string name="backup_btn_export">Vie varmuuskopio (JSON)</string>
    <string name="backup_btn_import">Tuo varmuuskopio (JSON)</string>
    <string name="backup_export_chooser_title">Tallenna tai jaa varmuuskopio</string>
    <string name="backup_export_failed">Varmuuskopion vienti epäonnistui.</string>
    <string name="backup_import_read_error">Valittua tiedostoa ei voitu lukea.</string>
    <string name="backup_import_invalid">Valittu tiedosto ei ole kelvollinen Numeron Vuorovahti -varmuuskopio.</string>
    <string name="backup_import_ok">Palautettu %1$d asetusta, %2$d muistiinpanoa ja %3$d saldopohjaa.</string>
    <string name="yearly_menu_action">Vuosi- ja työmatkakooste (CSV/PDF)</string>
    <string name="yearly_report_title">Vuosi- ja työmatkakooste</string>
    <string name="yearly_stat_worked_days">Työpäivät</string>
    <string name="yearly_stat_shifts_hours">Vuorot ja tunnit</string>
    <string name="yearly_stat_distribution">Vuorojakauma</string>
    <string name="yearly_dist_fmt">A %1$d • I %2$d • Y %3$d</string>
    <string name="yearly_stat_sick_days">Sairauspoissaolopäivät</string>
    <string name="yearly_stat_other_abs">Muut poissaolopäivät</string>
    <string name="yearly_stat_months_covered">Välimuistissa olevat kuukaudet</string>
    <string name="yearly_units_header">Toimipisteet (matkakuluihin / verotukseen)</string>
    <string name="yearly_unit_row_val">%1$d pv • %2$s h</string>
    <string name="yearly_empty_hint">Tälle vuodelle ei löytynyt vielä välimuistissa olevia vuoroja. Selaa kuukausia kalenterissa lisätäksesi ne koosteeseen.</string>
    <string name="yearly_cache_hint">Perustuu sovelluksen paikalliseen kuukausivälimuistiin.</string>
    <string name="yearly_export_csv">Vie CSV</string>
    <string name="yearly_export_pdf">Vie PDF</string>
    <string name="yearly_export_failed">Koostetiedoston luonti epäonnistui.</string>
    <string name="yearly_unknown_unit">Määrittelemätön yksikkö</string>
    <string name="yearly_type_morning">Aamu</string>
    <string name="yearly_type_evening">Ilta</string>
    <string name="yearly_type_night">Yö</string>
    <string name="yearly_csv_units_header">Yksikkö;Työpäivät;Vuorot;Tunnit</string>
    <string name="yearly_csv_shifts_header">Päivämäärä;Alku;Loppu;Tunnit;Tyyppi;Yksikkö;Muistiinpano</string>
    <string name="yearly_pdf_shifts_header">Vuoroluettelo</string>
"""


def patch_strings_xml(path: Path, block: str) -> bool:
    text, nl = read_text_keep_nl(path)
    if 'name="day_note_chip_add"' in text:
        print(f"  [OK - jo sovellettu] {path.relative_to(path.parents[3])}")
        return False
    if "</resources>" not in text:
        print(f"  [VIRHE] </resources> ei löytynyt: {path}")
        return False
    new_text = text.replace("</resources>", block + "</resources>", 1)
    write_text_keep_nl(path, new_text, nl)
    print(f"  [PÄIVITETTY] {path.relative_to(path.parents[3])}")
    return True


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, body in [
        ("DayNotesManager.kt", DAY_NOTES_MANAGER_KT),
        ("SettingsBackupManager.kt", SETTINGS_BACKUP_MANAGER_KT),
        ("YearlyReportHelper.kt", YEARLY_REPORT_HELPER_KT),
    ]:
        if write_new_file_if_changed(pkg / fname, body):
            changed += 1

    for rel, blk in [
        ("app/src/main/res/values/strings.xml", EN_STRINGS),
        ("app/src/main/res/values-fi/strings.xml", FI_STRINGS),
    ]:
        if patch_strings_xml(root / rel, blk):
            changed += 1

    p = pkg / "NativeShiftsGridRenderer.kt"
    if "DayNotesManager.hasNote(" not in p.read_text(encoding="utf-8"):
        if apply_replacements(
            p,
            [
                (
                    """            if (dayData?.hasCommentCircle == true) {
                val dot = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(commentDotColor)
                    }
                    alpha = contentAlpha
                }
                topRow.addView(
                    dot,
                    LayoutParams(dp(6), dp(6)).apply {
                        marginEnd = dp(2)
                    }
                )
            }""",
                    """            if (dayData?.hasCommentCircle == true) {
                val dot = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(commentDotColor)
                    }
                    alpha = contentAlpha
                }
                topRow.addView(
                    dot,
                    LayoutParams(dp(6), dp(6)).apply {
                        marginEnd = dp(2)
                    }
                )
            }

            if (DayNotesManager.hasNote(context, date)) {
                val noteDot = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(UiStyleHelper.parseColorCached("#F59E0B"))
                    }
                    alpha = contentAlpha
                }
                topRow.addView(
                    noteDot,
                    LayoutParams(dp(6), dp(6)).apply {
                        marginEnd = dp(2)
                    }
                )
            }""",
                )
            ],
        ):
            changed += 1
    else:
        print("  [OK - jo sovellettu] NativeShiftsGridRenderer.kt")

    p = pkg / "NativeShiftsView.kt"
    if "DayNotesManager.version" not in p.read_text(encoding="utf-8"):
        if apply_replacements(
            p,
            [
                (
                    '        val dlVer = NumeronCacheStore.requestDeadlinesVersion\n'
                    '        return "$displayedMonth|$en|$isDemo|$themeKey|$tinted|$morningRgb|$highlightOther|$homeUnit|$eveningRgb|$nightRgb|$showPeriods|$showHolidays|$showShortRest|$balanceEnabled|$balVer|$currentMonthLoaded|${adjacentLoadedMonths.size}|$anchor|$openChangesKey|$reqCacheTs|$dlVer|${LocalDate.now()}"',
                    '        val dlVer = NumeronCacheStore.requestDeadlinesVersion\n'
                    '        val notesVer = DayNotesManager.version\n'
                    '        return "$displayedMonth|$en|$isDemo|$themeKey|$tinted|$morningRgb|$highlightOther|$homeUnit|$eveningRgb|$nightRgb|$showPeriods|$showHolidays|$showShortRest|$balanceEnabled|$balVer|$currentMonthLoaded|${adjacentLoadedMonths.size}|$anchor|$openChangesKey|$reqCacheTs|$dlVer|$notesVer|${LocalDate.now()}"',
                )
            ],
        ):
            changed += 1
    else:
        print("  [OK - jo sovellettu] NativeShiftsView.kt")

    p = pkg / "NativeShiftsWeekListSheet.kt"
    if "DayNotesManager.getNote(" not in p.read_text(encoding="utf-8"):
        if apply_replacements(
            p,
            [
                (
                    """            if ((DemoModeHelper.isDemoEnabled(context) || UrlNormalizer.getSavedBaseUrl(context).isNotBlank()) &&
                !isNewRequestBlockedForPeriod(entry.date)
            ) {""",
                    """            val existingPersonalNote = DayNotesManager.getNote(context, entry.date)
            fun openNoteEditorDialog() {
                val noteRoot = LinearLayout(context).apply {
                    orientation = VERTICAL
                    setPadding(dp(20), dp(6), dp(20), dp(10))
                }
                noteRoot.addView(
                    TextView(context).apply {
                        text = "${DemoModeHelper.str(context, R.string.day_note_dialog_title)} • ${entry.date.format(FMT_DATE_PADDED)}"
                        setTextColor(accentColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        letterSpacing = 0.06f
                        setPadding(0, 0, 0, dp(10))
                    }
                )
                val noteEdit = EditText(context).apply {
                    setText(existingPersonalNote)
                    hint = DemoModeHelper.str(context, R.string.day_note_hint)
                    setTextColor(primaryColor)
                    setHintTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    minLines = 3
                    maxLines = 6
                    gravity = Gravity.TOP or Gravity.START
                    background = UiStyleHelper.hairlineBg(context, altBg, 10f)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                }
                noteRoot.addView(noteEdit, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) })
                val noteDialog = UiStyleHelper.createBottomSheetDialog(context, noteRoot)
                val btnRow = LinearLayout(context).apply { orientation = HORIZONTAL }
                if (existingPersonalNote.isNotEmpty()) {
                    val btnDel = Button(context).apply {
                        text = DemoModeHelper.str(context, R.string.day_note_delete)
                        isAllCaps = false
                        setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.negativeColors(context).third))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.rippleHairlineBg(context, UiStyleHelper.negativeColors(context).first, 10f, strokeHex = UiStyleHelper.negativeColors(context).second)
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            DayNotesManager.setNote(context, entry.date, "")
                            noteDialog.dismiss()
                            renderCalendarGridIfChanged()
                            renderEntries(entries, entry.date, cachedUserRequests)
                        }
                    }
                    btnRow.addView(btnDel, LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
                }
                val btnSave = Button(context).apply {
                    text = DemoModeHelper.str(context, R.string.day_note_save)
                    isAllCaps = false
                    setTextColor(android.graphics.Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 10f)
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        DayNotesManager.setNote(context, entry.date, noteEdit.text?.toString().orEmpty())
                        noteDialog.dismiss()
                        renderCalendarGridIfChanged()
                        renderEntries(entries, entry.date, cachedUserRequests)
                    }
                }
                btnRow.addView(btnSave, LayoutParams(0, dp(42), 1f))
                noteRoot.addView(btnRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                noteDialog.show()
            }

            val noteChip = TextView(context).apply {
                text = if (existingPersonalNote.isNotEmpty()) {
                    DemoModeHelper.str(context, R.string.day_note_chip_edit)
                } else {
                    DemoModeHelper.str(context, R.string.day_note_chip_add)
                }
                setTextColor(if (existingPersonalNote.isNotEmpty()) UiStyleHelper.parseColorCached("#D97706") else softColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, btnBg, 99f)
                setPadding(dp(8), dp(3), dp(8), dp(3))
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    openNoteEditorDialog()
                }
            }
            dayHeaderRow.addView(
                noteChip,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(6)
                }
            )

            if ((DemoModeHelper.isDemoEnabled(context) || UrlNormalizer.getSavedBaseUrl(context).isNotBlank()) &&
                !isNewRequestBlockedForPeriod(entry.date)
            ) {""",
                ),
                (
                    """            if (entry.shifts.isEmpty() && entry.absences.isEmpty() && entry.comments.isEmpty() && mergedDayRequests.isEmpty() && (weekHasWorkOrAbsence || entry.otherRequests.isEmpty())) {""",
                    """            if (existingPersonalNote.isNotEmpty()) {
                dayHasContent = true
                val (wBg, wBd, wFg) = UiStyleHelper.warningColors(context)
                dayCard.addView(
                    TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.day_note_prefix, existingPersonalNote)
                        setTextColor(UiStyleHelper.parseColorCached(wFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = UiStyleHelper.rippleHairlineBg(context, wBg, 8f, strokeHex = wBd)
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            openNoteEditorDialog()
                        }
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )
            }

            if (existingPersonalNote.isEmpty() && entry.shifts.isEmpty() && entry.absences.isEmpty() && entry.comments.isEmpty() && mergedDayRequests.isEmpty() && (weekHasWorkOrAbsence || entry.otherRequests.isEmpty())) {""",
                ),
            ],
            add_imports=["android.widget.EditText"],
        ):
            changed += 1
    else:
        print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")

    p = pkg / "NativeShiftsDialogs.kt"
    if "YearlyReportHelper.showDialog(" not in p.read_text(encoding="utf-8"):
        if apply_replacements(
            p,
            [
                (
                    """    addActionRow(
        label = DemoModeHelper.str(context, R.string.ui_1940a576),
        iconRes = R.drawable.ic_share,
        iconTintHex = UiStyleHelper.textSecondaryHex(context)
    ) {
        openShareMenu()
    }""",
                    """    addActionRow(
        label = DemoModeHelper.str(context, R.string.ui_1940a576),
        iconRes = R.drawable.ic_share,
        iconTintHex = UiStyleHelper.textSecondaryHex(context)
    ) {
        openShareMenu()
    }

    addActionRow(
        label = DemoModeHelper.str(context, R.string.yearly_menu_action),
        iconRes = R.drawable.ic_list,
        iconTintHex = accentHex
    ) {
        YearlyReportHelper.showDialog(context, displayedMonth.year)
    }""",
                )
            ],
        ):
            changed += 1
    else:
        print("  [OK - jo sovellettu] NativeShiftsDialogs.kt")

    p = pkg / "PeriodBalanceManager.kt"
    if "fun exportBaselinesJson(" not in p.read_text(encoding="utf-8"):
        if apply_replacements(
            p,
            [
                (
                    """    fun getPlannedDayBaseline(context: Context, periodStart: LocalDate, date: LocalDate): PlannedDayBaseline? {
        return getBaseline(context, periodStart)?.plannedDays?.get(date)
    }""",
                    """    fun getPlannedDayBaseline(context: Context, periodStart: LocalDate, date: LocalDate): PlannedDayBaseline? {
        return getBaseline(context, periodStart)?.plannedDays?.get(date)
    }

    fun exportBaselinesJson(context: Context): JSONArray {
        return synchronized(lock) {
            ensureLoadedLocked(context)
            val arr = JSONArray()
            for (b in baselines.values.sortedBy { it.periodStart }) {
                val obj = JSONObject().apply {
                    put("periodStart", b.periodStart.toString())
                    put("periodEnd", b.periodEnd.toString())
                    put("manualOverride", b.manualOverride)
                    put("updatedAtMs", b.updatedAtMs)
                    put("isFrozen", b.isFrozen)
                    if (b.frozenPlannedMinutes > 0) put("frozenPlannedMinutes", b.frozenPlannedMinutes)
                    if (b.lastEffectiveMinutes != null) put("lastEffectiveMinutes", b.lastEffectiveMinutes)
                    if (b.lastDiffMinutes != null) put("lastDiffMinutes", b.lastDiffMinutes)
                    if (b.lastCreditedSickDays > 0) put("lastCreditedSickDays", b.lastCreditedSickDays)
                    if (b.lastCreditedSickMinutes > 0) put("lastCreditedSickMinutes", b.lastCreditedSickMinutes)
                }
                val mArr = JSONArray()
                for (m in b.capturedMonths.sorted()) mArr.put(m)
                obj.put("capturedMonths", mArr)
                val dArr = JSONArray()
                for ((date, entry) in b.plannedDays.entries.sortedBy { it.key }) {
                    dArr.put(
                        JSONObject().apply {
                            put("date", date.toString())
                            put("minutes", entry.minutes)
                            put("startText", entry.startText)
                            put("endText", entry.endText)
                        }
                    )
                }
                obj.put("plannedDays", dArr)
                arr.put(obj)
            }
            arr
        }
    }

    fun importBaselinesJson(context: Context, arr: JSONArray?): Int {
        if (arr == null || arr.length() == 0) return 0
        var imported = 0
        synchronized(lock) {
            ensureLoadedLocked(context)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                try {
                    val start = LocalDate.parse(obj.optString("periodStart", ""))
                    val end = try {
                        LocalDate.parse(obj.optString("periodEnd", ""))
                    } catch (_: Exception) {
                        start.plusDays(ShiftDomainUtils.PERIOD_DAYS - 1L)
                    }
                    val months = mutableSetOf<String>()
                    val mArr = obj.optJSONArray("capturedMonths")
                    if (mArr != null) {
                        for (j in 0 until mArr.length()) {
                            val m = mArr.optString(j, "").trim()
                            if (m.isNotEmpty()) months.add(m)
                        }
                    }
                    val daysMap = LinkedHashMap<LocalDate, PlannedDayBaseline>()
                    val dArr = obj.optJSONArray("plannedDays")
                    if (dArr != null) {
                        for (j in 0 until dArr.length()) {
                            val dObj = dArr.optJSONObject(j) ?: continue
                            val dDate = try { LocalDate.parse(dObj.optString("date", "")) } catch (_: Exception) { continue }
                            val mins = dObj.optInt("minutes", 0)
                            if (mins > 0) {
                                daysMap[dDate] = PlannedDayBaseline(
                                    minutes = mins,
                                    startText = dObj.optString("startText", ""),
                                    endText = dObj.optString("endText", "")
                                )
                            }
                        }
                    }
                    val isFrozen = obj.optBoolean("isFrozen", false)
                    val frozenPlan = obj.optInt("frozenPlannedMinutes", 0)
                    val lastEff = if (obj.has("lastEffectiveMinutes") && !obj.isNull("lastEffectiveMinutes")) obj.optInt("lastEffectiveMinutes") else null
                    val lastDiff = if (obj.has("lastDiffMinutes") && !obj.isNull("lastDiffMinutes")) obj.optInt("lastDiffMinutes") else null
                    baselines[start] = PeriodBaseline(
                        periodStart = start,
                        periodEnd = end,
                        plannedDays = daysMap,
                        capturedMonths = months,
                        manualOverride = obj.optBoolean("manualOverride", false),
                        updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis()),
                        isFrozen = isFrozen,
                        frozenPlannedMinutes = frozenPlan,
                        lastEffectiveMinutes = lastEff,
                        lastDiffMinutes = lastDiff,
                        lastCreditedSickDays = obj.optInt("lastCreditedSickDays", 0),
                        lastCreditedSickMinutes = obj.optInt("lastCreditedSickMinutes", 0)
                    )
                    imported++
                } catch (_: Exception) {
                }
            }
            if (imported > 0) {
                version++
                persistLocked(context)
            }
        }
        return imported
    }""",
                )
            ],
        ):
            changed += 1
    else:
        print("  [OK - jo sovellettu] PeriodBalanceManager.kt")

    p = pkg / "SettingsAboutTabBuilder.kt"
    if "SettingsBackupManager.exportAndShareBackup(" not in p.read_text(encoding="utf-8"):
        if apply_replacements(
            p,
            [
                (
                    """    fun build(
        context: Context,
        secAbout: LinearLayout,
        ui: SettingsUiKit
    ): SettingsAboutTabResult {""",
                    """    fun build(
        context: Context,
        secAbout: LinearLayout,
        ui: SettingsUiKit,
        onImportBackup: (() -> Unit)? = null
    ): SettingsAboutTabResult {""",
                ),
                (
                    """        secAbout.removeAllViews()
        secAbout.addView(aboutCard)
        secAbout.addView(supportCard)""",
                    """        val backupCard = ui.createSectionCard(secAbout, DemoModeHelper.str(context, R.string.backup_section_title))
        backupCard.addView(TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.backup_section_desc)
            textSize = 12.5f
            setTextColor(ui.secondaryTextColor)
            setPadding(0, 0, 0, ui.dp(8))
        })
        val btnExportBackup = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.backup_btn_export)
            ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                SettingsBackupManager.exportAndShareBackup(context)
            }
        }
        backupCard.addView(btnExportBackup)
        if (onImportBackup != null) {
            val btnImportBackup = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.backup_btn_import)
                ui.styleButton(this, ui.themeBtnHex, ui.themeBorderHex, ui.themeAccent)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    onImportBackup.invoke()
                }
            }
            backupCard.addView(btnImportBackup)
        }

        secAbout.removeAllViews()
        secAbout.addView(aboutCard)
        secAbout.addView(backupCard)
        secAbout.addView(supportCard)""",
                ),
            ],
        ):
            changed += 1
    else:
        print("  [OK - jo sovellettu] SettingsAboutTabBuilder.kt")

    p = pkg / "SettingsDialogHelper.kt"
    if "onImportBackup: (() -> Unit)? = null" not in p.read_text(encoding="utf-8"):
        if apply_replacements(
            p,
            [
                (
                    """        onSaved: () -> Unit,
        onBulletinsChanged: () -> Unit = {}
    ) {""",
                    """        onSaved: () -> Unit,
        onBulletinsChanged: () -> Unit = {},
        onImportBackup: (() -> Unit)? = null
    ) {""",
                ),
                (
                    "        val aboutTab = SettingsAboutTabBuilder.build(context, secAbout, ui)",
                    """        val aboutTab = SettingsAboutTabBuilder.build(
            context = context,
            secAbout = secAbout,
            ui = ui,
            onImportBackup = onImportBackup?.let { cb ->
                {
                    dialog.dismiss()
                    cb.invoke()
                }
            }
        )""",
                ),
            ],
        ):
            changed += 1
    else:
        print("  [OK - jo sovellettu] SettingsDialogHelper.kt")

    p = pkg / "MainActivity.kt"
    if "backupImportLauncher" not in p.read_text(encoding="utf-8"):
        if apply_replacements(
            p,
            [
                (
                    "    private var appliedLangEn: Boolean = false",
                    """    private var appliedLangEn: Boolean = false

    private val backupImportLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val res = SettingsBackupManager.importFromUri(this, uri)
        if (res.success) {
            Toast.makeText(
                this,
                DemoModeHelper.str(this, R.string.backup_import_ok, res.prefsCount, res.notesCount, res.periodsCount),
                Toast.LENGTH_LONG
            ).show()
            val appCtx = applicationContext
            AppCoroutines.launchIo {
                ShiftReminderScheduler.scheduleShiftReminders(appCtx)
                ShiftWidgetProvider.updateAllWidgets(appCtx)
                QuickStampTileService.requestTileUpdate(appCtx)
            }
            if (!applyAppThemeColors()) {
                navigateToTab(currentTab)
            }
        } else {
            Toast.makeText(
                this,
                res.errorMessage ?: DemoModeHelper.str(this, R.string.backup_import_invalid),
                Toast.LENGTH_LONG
            ).show()
        }
    }""",
                ),
                (
                    """                onBulletinsChanged = { nativeStampView?.refreshBulletinsDisplay() },
                onSaved = {""",
                    """                onBulletinsChanged = { nativeStampView?.refreshBulletinsDisplay() },
                onImportBackup = {
                    backupImportLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                },
                onSaved = {""",
                ),
            ],
            add_imports=["androidx.activity.result.contract.ActivityResultContracts"],
        ):
            changed += 1
    else:
        print("  [OK - jo sovellettu] MainActivity.kt")

    print(f"\nValmis! Muokattuja / luotuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
