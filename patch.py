#!/usr/bin/env python3
# Numeron Vuorovahti - Demotilan elävöittäminen uusilla ominaisuuksilla (patch.py)
#
# 1. DayNotesManager.kt:
#    - Eristää demotilan muistiinpanot ja kertakorvaukset omiin tiedostoihinsa
#      (`vv_demo_day_notes.json` ja `vv_demo_day_compensations.json`), jotta demoesimerkit
#      eivät koskaan sotke oikean käyttäjän omia merkintöjä.
#    - Lisää `clearDemoData(context)`-siivousmetodin.
# 2. ShiftAllowanceHelper.kt:
#    - Eristää demotilan esimerkkipalkan omiin `demo_allowance_salary_*`-avaimiin
#      ja lisää `clearDemoSalarySettings(context)`-metodin.
# 3. DemoModeHelper.kt:
#    - Lisää versioidun alustuksen (`seedDemoExtrasIfNeeded`) `ensureDemoSessionInitialized()`-
#      funktioon, jolloin sovelluksen päivityksessä (sekä uusilla että nykyisillä demokäyttäjillä)
#      demoon ilmaantuvat automaattisesti:
#        * 3 esimerkkimuistiinpanoa (tänään, -2 pv, +2 pv) -> näkyvät kalenterissa,
#          viikkolistassa ja vuosikoosteessa.
#        * 2 esimerkkikertakorvausta (-6 pv: 130 € Hälytysraha, +1 pv: 60 € Vuoronvaihto) ->
#          näkyvät kalenterissa, viikkolistassa ja lisäkortissa.
#        * Esimerkkipalkka (2 950 €/kk, jakaja 163) -> lisien euroarviot ja bruttoarvio
#          näkyvät heti jakso- ja kuukausiyhteenvedossa.
#    - `clearDemoDataOnExit()` siivoaa demo-muistiinpanot, demo-kertakorvaukset,
#      demo-palkan ja seed-avaimet siististi pois oikealle tilille siirryttäessä.
# 4. values/strings.xml & values-fi/strings.xml:
#    - Lisää lokalisoidut esimerkkimuistiinpanojen tekstit suomeksi ja englanniksi.
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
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


DAY_NOTES_MANAGER_KT = r'''package fi.numeron.vuorovahti

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

data class DayCompensation(
    val amountEuros: Double,
    val label: String
)

/**
 * Paikalliset päivä- ja vuorokohtaiset muistiinpanot sekä euromääräiset kertakorvaukset
 * (esim. hälytysraha, vuoronvaihtokorvaus).
 * Demotila käyttää erillisiä tiedostoja, jotta demoesimerkit eivät koskaan sotke oikean
 * käyttäjän omia merkintöjä.
 */
object DayNotesManager {

    private const val FILE_NAME = "vv_day_notes.json"
    private const val DEMO_FILE_NAME = "vv_demo_day_notes.json"
    private const val COMP_FILE_NAME = "vv_day_compensations.json"
    private const val DEMO_COMP_FILE_NAME = "vv_demo_day_compensations.json"

    private val lock = Any()
    private var loadedForDemo: Boolean? = null
    private var compLoadedForDemo: Boolean? = null
    private val notes = LinkedHashMap<LocalDate, String>()
    private val compensations = LinkedHashMap<LocalDate, DayCompensation>()

    @Volatile
    var version: Long = 0L
        private set

    private fun isDemo(context: Context): Boolean = DemoModeHelper.isDemoEnabled(context)

    private fun storageFile(context: Context, demo: Boolean): File =
        File(context.applicationContext.filesDir, if (demo) DEMO_FILE_NAME else FILE_NAME)

    private fun compStorageFile(context: Context, demo: Boolean): File =
        File(context.applicationContext.filesDir, if (demo) DEMO_COMP_FILE_NAME else COMP_FILE_NAME)

    private fun ensureLoadedLocked(context: Context, demo: Boolean) {
        if (loadedForDemo == demo) return
        loadedForDemo = demo
        notes.clear()
        try {
            val file = storageFile(context, demo)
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

    private fun ensureCompLoadedLocked(context: Context, demo: Boolean) {
        if (compLoadedForDemo == demo) return
        compLoadedForDemo = demo
        compensations.clear()
        try {
            val file = compStorageFile(context, demo)
            if (!file.exists()) return
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val date = try { LocalDate.parse(key) } catch (_: Exception) { null } ?: continue
                val obj = root.optJSONObject(key) ?: continue
                val amount = obj.optDouble("amount", 0.0)
                val label = obj.optString("label", "").trim()
                if (amount > 0.0 && amount.isFinite()) {
                    compensations[date] = DayCompensation(amount, label)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun persistLocked(context: Context, demo: Boolean) {
        try {
            val root = JSONObject()
            for ((date, text) in notes.entries.sortedBy { it.key }) {
                if (text.isNotBlank()) {
                    root.put(date.toString(), text.trim())
                }
            }
            ShiftDomainUtils.writeFileAtomically(storageFile(context, demo), root.toString())
        } catch (_: Exception) {
        }
    }

    private fun persistCompLocked(context: Context, demo: Boolean) {
        try {
            val root = JSONObject()
            for ((date, comp) in compensations.entries.sortedBy { it.key }) {
                if (comp.amountEuros > 0.0 && comp.amountEuros.isFinite()) {
                    root.put(
                        date.toString(),
                        JSONObject().apply {
                            put("amount", comp.amountEuros)
                            put("label", comp.label.trim())
                        }
                    )
                }
            }
            ShiftDomainUtils.writeFileAtomically(compStorageFile(context, demo), root.toString())
        } catch (_: Exception) {
        }
    }

    fun clearDemoData(context: Context) {
        synchronized(lock) {
            try { storageFile(context, demo = true).delete() } catch (_: Exception) {}
            try { compStorageFile(context, demo = true).delete() } catch (_: Exception) {}
            if (loadedForDemo == true) {
                notes.clear()
                loadedForDemo = null
            }
            if (compLoadedForDemo == true) {
                compensations.clear()
                compLoadedForDemo = null
            }
            version++
        }
    }

    fun getNote(context: Context, date: LocalDate): String {
        val demo = isDemo(context)
        return synchronized(lock) {
            ensureLoadedLocked(context, demo)
            notes[date].orEmpty()
        }
    }

    fun hasNote(context: Context, date: LocalDate): Boolean {
        val demo = isDemo(context)
        return synchronized(lock) {
            ensureLoadedLocked(context, demo)
            !notes[date].isNullOrBlank()
        }
    }

    fun setNote(context: Context, date: LocalDate, rawText: String) {
        val demo = isDemo(context)
        val cleaned = rawText.trim()
        synchronized(lock) {
            ensureLoadedLocked(context, demo)
            val prev = notes[date].orEmpty()
            if (cleaned == prev) return
            if (cleaned.isEmpty()) {
                notes.remove(date)
            } else {
                notes[date] = cleaned
            }
            version++
            persistLocked(context, demo)
        }
    }

    fun getNotesForYear(context: Context, year: Int): Map<LocalDate, String> {
        val demo = isDemo(context)
        return synchronized(lock) {
            ensureLoadedLocked(context, demo)
            notes.filterKeys { it.year == year }.toSortedMap()
        }
    }

    fun exportNotesJson(context: Context): JSONObject {
        val demo = isDemo(context)
        return synchronized(lock) {
            ensureLoadedLocked(context, demo)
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
        val demo = isDemo(context)
        var imported = 0
        synchronized(lock) {
            ensureLoadedLocked(context, demo)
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
                persistLocked(context, demo)
            }
        }
        return imported
    }

    fun getCompensation(context: Context, date: LocalDate): DayCompensation? {
        val demo = isDemo(context)
        return synchronized(lock) {
            ensureCompLoadedLocked(context, demo)
            compensations[date]
        }
    }

    fun hasCompensation(context: Context, date: LocalDate): Boolean {
        val demo = isDemo(context)
        return synchronized(lock) {
            ensureCompLoadedLocked(context, demo)
            compensations[date] != null
        }
    }

    fun setCompensation(context: Context, date: LocalDate, amountEuros: Double, rawLabel: String) {
        val demo = isDemo(context)
        val cleanedLabel = rawLabel.trim()
        synchronized(lock) {
            ensureCompLoadedLocked(context, demo)
            val prev = compensations[date]
            if (amountEuros <= 0.0 || !amountEuros.isFinite()) {
                if (prev == null) return
                compensations.remove(date)
            } else {
                val next = DayCompensation(amountEuros, cleanedLabel)
                if (prev == next) return
                compensations[date] = next
            }
            version++
            persistCompLocked(context, demo)
        }
    }

    fun clearCompensation(context: Context, date: LocalDate) {
        setCompensation(context, date, 0.0, "")
    }

    fun getCompensationsInRange(
        context: Context,
        startDate: LocalDate,
        endDate: LocalDate
    ): Map<LocalDate, DayCompensation> {
        val demo = isDemo(context)
        return synchronized(lock) {
            ensureCompLoadedLocked(context, demo)
            compensations.filterKeys { !it.isBefore(startDate) && !it.isAfter(endDate) }.toSortedMap()
        }
    }

    fun sumCompensationsInRange(
        context: Context,
        startDate: LocalDate,
        endDate: LocalDate
    ): Double {
        val demo = isDemo(context)
        return synchronized(lock) {
            ensureCompLoadedLocked(context, demo)
            var total = 0.0
            for ((d, c) in compensations) {
                if (!d.isBefore(startDate) && !d.isAfter(endDate)) {
                    total += c.amountEuros
                }
            }
            total
        }
    }

    fun exportCompensationsJson(context: Context): JSONObject {
        val demo = isDemo(context)
        return synchronized(lock) {
            ensureCompLoadedLocked(context, demo)
            val obj = JSONObject()
            for ((date, comp) in compensations.entries.sortedBy { it.key }) {
                if (comp.amountEuros > 0.0 && comp.amountEuros.isFinite()) {
                    obj.put(
                        date.toString(),
                        JSONObject().apply {
                            put("amount", comp.amountEuros)
                            put("label", comp.label)
                        }
                    )
                }
            }
            obj
        }
    }

    fun importCompensationsJson(context: Context, obj: JSONObject?): Int {
        if (obj == null) return 0
        val demo = isDemo(context)
        var imported = 0
        synchronized(lock) {
            ensureCompLoadedLocked(context, demo)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val date = try { LocalDate.parse(key) } catch (_: Exception) { null } ?: continue
                val cObj = obj.optJSONObject(key) ?: continue
                val amount = cObj.optDouble("amount", 0.0)
                val label = cObj.optString("label", "").trim()
                if (amount > 0.0 && amount.isFinite()) {
                    compensations[date] = DayCompensation(amount, label)
                    imported++
                }
            }
            if (imported > 0) {
                version++
                persistCompLocked(context, demo)
            }
        }
        return imported
    }
}
'''

SALARY_METHODS_ISOLATED = r'''    const val SALARY_MODE_MONTHLY = "monthly"
    const val SALARY_MODE_HOURLY = "hourly"
    const val DEFAULT_MONTHLY_DIVISOR = 163

    private const val PREF_SALARY_MODE = "allowance_salary_mode"
    private const val PREF_SALARY_VALUE = "allowance_salary_value"
    private const val PREF_MONTHLY_DIVISOR = "allowance_monthly_divisor"
    private const val PREF_SALARY_HISTORY = "allowance_salary_history_json"

    private const val RATE_EVENING = 0.15
    private const val RATE_NIGHT = 0.40
    private const val RATE_SATURDAY = 0.20
    private const val RATE_SUNDAY = 1.00

    private val EPOCH_DATE: LocalDate = LocalDate.of(1970, 1, 1)

    private fun prefKey(context: Context, baseKey: String): String =
        if (DemoModeHelper.isDemoEnabled(context)) "demo_$baseKey" else baseKey

    fun clearDemoSalarySettings(context: Context) {
        context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove("demo_$PREF_SALARY_MODE")
            .remove("demo_$PREF_SALARY_VALUE")
            .remove("demo_$PREF_MONTHLY_DIVISOR")
            .remove("demo_$PREF_SALARY_HISTORY")
            .apply()
    }

    fun getSalaryMode(context: Context): String {
        val prefs = context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(prefKey(context, PREF_SALARY_MODE), SALARY_MODE_MONTHLY)
        return if (raw == SALARY_MODE_HOURLY) SALARY_MODE_HOURLY else SALARY_MODE_MONTHLY
    }

    fun getSalaryValue(context: Context): Double {
        val prefs = context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(prefKey(context, PREF_SALARY_VALUE), "").orEmpty().trim().replace(",", ".")
        return raw.toDoubleOrNull()?.takeIf { it > 0.0 && it.isFinite() } ?: 0.0
    }

    fun getMonthlyDivisor(context: Context): Int {
        val prefs = context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(prefKey(context, PREF_MONTHLY_DIVISOR), DEFAULT_MONTHLY_DIVISOR).coerceIn(100, 220)
    }

    fun getSalaryHistory(context: Context): List<SalaryHistoryEntry> {
        val prefs = context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)
        val rawJson = prefs.getString(prefKey(context, PREF_SALARY_HISTORY), "").orEmpty().trim()
        val list = mutableListOf<SalaryHistoryEntry>()
        if (rawJson.isNotEmpty()) {
            try {
                val arr = org.json.JSONArray(rawJson)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val fromStr = obj.optString("effectiveFrom", "")
                    val fromDate = try { LocalDate.parse(fromStr) } catch (_: Exception) { continue }
                    val mode = if (obj.optString("mode", "") == SALARY_MODE_HOURLY) SALARY_MODE_HOURLY else SALARY_MODE_MONTHLY
                    val value = obj.optDouble("value", 0.0)
                    val div = obj.optInt("monthlyDivisor", DEFAULT_MONTHLY_DIVISOR).coerceIn(100, 220)
                    if (value > 0.0 && value.isFinite()) {
                        list.add(SalaryHistoryEntry(fromDate, mode, value, div))
                    }
                }
            } catch (_: Exception) {
            }
        }
        if (list.isEmpty()) {
            val legacyVal = getSalaryValue(context)
            if (legacyVal > 0.0) {
                list.add(
                    SalaryHistoryEntry(
                        effectiveFrom = EPOCH_DATE,
                        mode = getSalaryMode(context),
                        value = legacyVal,
                        monthlyDivisor = getMonthlyDivisor(context)
                    )
                )
            }
        }
        return list.sortedBy { it.effectiveFrom }
    }

    private fun serializeHistory(entries: List<SalaryHistoryEntry>): String {
        val arr = org.json.JSONArray()
        for (e in entries.sortedBy { it.effectiveFrom }) {
            arr.put(
                org.json.JSONObject().apply {
                    put("effectiveFrom", e.effectiveFrom.toString())
                    put("mode", e.mode)
                    put("value", e.value)
                    put("monthlyDivisor", e.monthlyDivisor)
                }
            )
        }
        return arr.toString()
    }

    fun saveSalarySettings(
        context: Context,
        mode: String,
        value: Double,
        monthlyDivisor: Int = DEFAULT_MONTHLY_DIVISOR,
        applyToOlder: Boolean = true,
        effectiveFrom: LocalDate = LocalDate.now().withDayOfMonth(1)
    ) {
        val safeMode = if (mode == SALARY_MODE_HOURLY) SALARY_MODE_HOURLY else SALARY_MODE_MONTHLY
        val safeDiv = monthlyDivisor.coerceIn(100, 220)
        val editor = context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE).edit()
        val kMode = prefKey(context, PREF_SALARY_MODE)
        val kVal = prefKey(context, PREF_SALARY_VALUE)
        val kDiv = prefKey(context, PREF_MONTHLY_DIVISOR)
        val kHist = prefKey(context, PREF_SALARY_HISTORY)
        editor.putString(kMode, safeMode)
        editor.putInt(kDiv, safeDiv)
        if (value > 0.0 && value.isFinite()) {
            editor.putString(kVal, String.format(Locale.US, "%.2f", value))
            val updatedHistory = if (applyToOlder) {
                listOf(SalaryHistoryEntry(EPOCH_DATE, safeMode, value, safeDiv))
            } else {
                val cutoff = effectiveFrom
                val existing = getSalaryHistory(context)
                val kept = existing.filter { it.effectiveFrom.isBefore(cutoff) }.toMutableList()
                kept.add(SalaryHistoryEntry(cutoff, safeMode, value, safeDiv))
                kept.sortedBy { it.effectiveFrom }
            }
            editor.putString(kHist, serializeHistory(updatedHistory))
        } else {
            editor.remove(kVal)
            editor.remove(kHist)
        }
        editor.apply()
    }

    fun clearSalarySettings(context: Context) {
        context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(prefKey(context, PREF_SALARY_VALUE))
            .remove(prefKey(context, PREF_SALARY_HISTORY))
            .apply()
    }

    fun resolveSalaryForDate(context: Context, date: LocalDate = LocalDate.now()): SalaryHistoryEntry? {
        val history = getSalaryHistory(context)
        if (history.isEmpty()) return null
        return history.lastOrNull { !it.effectiveFrom.isAfter(date) } ?: history.first()
    }

    fun resolveHourlyRate(context: Context, date: LocalDate = LocalDate.now()): Double? {
        val entry = resolveSalaryForDate(context, date) ?: return null
        return if (entry.mode == SALARY_MODE_HOURLY) {
            entry.value
        } else {
            entry.value / entry.monthlyDivisor.toDouble()
        }
    }

    fun computeEuroEstimate(
        context: Context,
        summary: ShiftAllowanceSummary,
        referenceDate: LocalDate = LocalDate.now()
    ): AllowanceEuroEstimate? {
        val entry = resolveSalaryForDate(context, referenceDate) ?: return null
        val hourly = if (entry.mode == SALARY_MODE_HOURLY) {
            entry.value
        } else {
            entry.value / entry.monthlyDivisor.toDouble()
        }
        val evening = (summary.eveningMinutes / 60.0) * hourly * RATE_EVENING
        val night = (summary.nightMinutes / 60.0) * hourly * RATE_NIGHT
        val saturday = (summary.saturdayMinutes / 60.0) * hourly * RATE_SATURDAY
        val sunday = (summary.sundayMinutes / 60.0) * hourly * RATE_SUNDAY
        val totalAllow = evening + night + saturday + sunday
        val basePay = (summary.totalMinutes / 60.0) * hourly
        return AllowanceEuroEstimate(
            hourlyRate = hourly,
            eveningEuros = evening,
            nightEuros = night,
            saturdayEuros = saturday,
            sundayEuros = sunday,
            totalAllowanceEuros = totalAllow,
            basePayEuros = basePay,
            totalGrossEstimateEuros = basePay + totalAllow,
            appliedEntry = entry
        )
    }

    fun formatEuros(amount: Double, en: Boolean): String {
        val safe = if (amount.isFinite()) amount else 0.0
        val sep = if (en) "." else ","
        val formatted = String.format(Locale.US, "%,.2f", safe)
            .replace(",", " ")
            .replace(".", sep)
        return "$formatted €"
    }
'''

EN_STRINGS = [
    ("demo_note_today", "Student shadowing today"),
    ("demo_note_past", "Medication permits reviewed"),
    ("demo_note_upcoming", "Shift swap agreed with supervisor"),
]

FI_STRINGS = [
    ("demo_note_today", "Opiskelija mukana vuorossa"),
    ("demo_note_past", "Lääkeluvat tarkistettu"),
    ("demo_note_upcoming", "Vuoronvaihto sovittu esihenkilön kanssa"),
]


def patch_strings_xml(path: Path, entries: list[tuple[str, str]]) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    to_append = []
    for k, v in entries:
        line = f'    <string name="{k}">{v}</string>'
        pat = re.compile(rf'^[ \t]*<string name="{re.escape(k)}"[^>]*>.*?</string>[ \t]*$', re.MULTILINE | re.DOTALL)
        if pat.search(text):
            text = pat.sub(lambda _m, rep=line: rep, text, count=1)
        else:
            to_append.append(line + "\n")

    if to_append:
        if "</resources>" not in text:
            print(f"  [VIRHE] </resources> ei löytynyt: {path}")
            return False
        text = text.replace("</resources>", "".join(to_append) + "</resources>", 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.relative_to(path.parents[3])}")
        return True
    print(f"  [OK - jo sovellettu] {path.relative_to(path.parents[3])}")
    return False


def patch_shift_allowance_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "fun clearDemoSalarySettings(" in text:
        print("  [OK - jo sovellettu] ShiftAllowanceHelper.kt")
        return False

    m_marker = '    const val SALARY_MODE_MONTHLY = "monthly"'
    m_idx = text.find(m_marker)
    last_brace = text.rfind("}")
    if m_idx < 0 or last_brace <= m_idx:
        print("  [VIRHE] SALARY_MODE_MONTHLY-ankkuria ei löytynyt: ShiftAllowanceHelper.kt")
        return False

    text = text[:m_idx] + SALARY_METHODS_ISOLATED + "}\n"
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftAllowanceHelper.kt")
        return True
    return False


def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "private fun seedDemoExtrasIfNeeded(" in text:
        print("  [OK - jo sovellettu] DemoModeHelper.kt")
        return False

    # 1. Add seed constants right after KEY_DEMO_REQUESTS_REV
    const_anchor = '    private const val KEY_DEMO_REQUESTS_REV = "demo_requests_rev"'
    const_add = const_anchor + (
        '\n    private const val KEY_DEMO_EXTRAS_SEED_VERSION = "demo_extras_seed_version"'
        '\n    private const val KEY_DEMO_EXTRAS_SEED_DATE = "demo_extras_seed_date"'
        '\n    private const val CURRENT_DEMO_EXTRAS_SEED_VERSION = 1'
    )
    if const_anchor in text:
        text = text.replace(const_anchor, const_add, 1)
    else:
        print("  [VIRHE] KEY_DEMO_REQUESTS_REV-ankkuria ei löytynyt: DemoModeHelper.kt")
        return False

    # 2. Call seedDemoExtrasIfNeeded(context, today, !sameDay) inside ensureDemoSessionInitialized
    init_anchor = """                    ShiftReminderReceiver.scheduleDemoRequestDecisionAlarm(context, 2, decisionAtMs)
                }
            }
        }
        return startMs"""
    init_replace = """                    ShiftReminderReceiver.scheduleDemoRequestDecisionAlarm(context, 2, decisionAtMs)
                }
            }
            seedDemoExtrasIfNeeded(context, today, forceDateRefresh = !sameDay)
        }
        return startMs"""
    if init_anchor in text:
        text = text.replace(init_anchor, init_replace, 1)
    else:
        print("  [VIRHE] ensureDemoSessionInitialized-ankkuria ei löytynyt: DemoModeHelper.kt")
        return False

    # 3. Add seedDemoExtrasIfNeeded() right after ensureDemoSessionInitialized()
    helper_anchor = "    fun getDemoTodayShiftStart(context: Context): LocalDateTime {"
    helper_block = """    private fun seedDemoExtrasIfNeeded(
        context: Context,
        today: LocalDate,
        forceDateRefresh: Boolean
    ) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val seededVer = prefs.getInt(KEY_DEMO_EXTRAS_SEED_VERSION, 0)
        val seededDate = prefs.getString(KEY_DEMO_EXTRAS_SEED_DATE, "").orEmpty()
        val needsSeed = seededVer < CURRENT_DEMO_EXTRAS_SEED_VERSION ||
            (forceDateRefresh && seededDate != today.toString())
        if (!needsSeed) return

        // Esimerkkimuistiinpanot realistisille demovuoropäiville (tänään, -2 pv, +2 pv)
        val demoNotes = listOf(
            today to str(context, R.string.demo_note_today),
            today.minusDays(2) to str(context, R.string.demo_note_past),
            today.plusDays(2) to str(context, R.string.demo_note_upcoming)
        )
        for ((d, noteText) in demoNotes) {
            if (!DayNotesManager.hasNote(context, d)) {
                DayNotesManager.setNote(context, d, noteText)
            }
        }

        // Esimerkkikertakorvaukset (-6 pv toisen yksikön iltavuoroon hälytysraha, +1 pv vuoronvaihto)
        val demoComps = listOf(
            Triple(today.minusDays(6), 130.0, str(context, R.string.day_comp_preset_callout)),
            Triple(today.plusDays(1), 60.0, str(context, R.string.day_comp_preset_swap))
        )
        for ((d, amount, label) in demoComps) {
            if (!DayNotesManager.hasCompensation(context, d)) {
                DayNotesManager.setCompensation(context, d, amount, label)
            }
        }

        // Esimerkkipalkka lisien euroarvioon (2 950 €/kk ÷ 163), jos demopalkkaa ei vielä ole
        if (ShiftAllowanceHelper.getSalaryValue(context) <= 0.0) {
            ShiftAllowanceHelper.saveSalarySettings(
                context = context,
                mode = ShiftAllowanceHelper.SALARY_MODE_MONTHLY,
                value = 2950.0,
                monthlyDivisor = ShiftAllowanceHelper.DEFAULT_MONTHLY_DIVISOR,
                applyToOlder = true
            )
        }

        prefs.edit()
            .putInt(KEY_DEMO_EXTRAS_SEED_VERSION, CURRENT_DEMO_EXTRAS_SEED_VERSION)
            .putString(KEY_DEMO_EXTRAS_SEED_DATE, today.toString())
            .apply()
    }

"""
    if helper_anchor in text:
        text = text.replace(helper_anchor, helper_block + helper_anchor, 1)
    else:
        print("  [VIRHE] getDemoTodayShiftStart-ankkuria ei löytynyt: DemoModeHelper.kt")
        return False

    # 4. Clean up demo notes, compensations, salary & seed prefs in clearDemoDataOnExit
    exit_anchor = "        NativeBulletinsSheet.clearDemoState()"
    exit_replace = (
        "        NativeBulletinsSheet.clearDemoState()\n"
        "        DayNotesManager.clearDemoData(appCtx)\n"
        "        ShiftAllowanceHelper.clearDemoSalarySettings(appCtx)"
    )
    if exit_anchor in text:
        text = text.replace(exit_anchor, exit_replace, 1)

    prefs_exit_anchor = "            .remove(KEY_DEMO_REQUESTS_REV)\n            .apply()"
    prefs_exit_replace = (
        "            .remove(KEY_DEMO_REQUESTS_REV)\n"
        "            .remove(KEY_DEMO_EXTRAS_SEED_VERSION)\n"
        "            .remove(KEY_DEMO_EXTRAS_SEED_DATE)\n"
        "            .apply()"
    )
    if prefs_exit_anchor in text:
        text = text.replace(prefs_exit_anchor, prefs_exit_replace, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt")
        return True
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    if write_new_file_if_changed(pkg / "DayNotesManager.kt", DAY_NOTES_MANAGER_KT):
        changed += 1

    for rel, entries in [
        ("app/src/main/res/values/strings.xml", EN_STRINGS),
        ("app/src/main/res/values-fi/strings.xml", FI_STRINGS),
    ]:
        p = root / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(p, entries):
            changed += 1

    for fname, fn in [
        ("ShiftAllowanceHelper.kt", patch_shift_allowance_helper),
        ("DemoModeHelper.kt", patch_demo_mode_helper),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
