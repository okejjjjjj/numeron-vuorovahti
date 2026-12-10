package fi.numeron.vuorovahti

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
 * Tallennetaan atomisesti JSON-tiedostoihin sovelluksen sisäiseen tallennustilaan.
 */
object DayNotesManager {

    private const val FILE_NAME = "vv_day_notes.json"
    private const val COMP_FILE_NAME = "vv_day_compensations.json"
    private val lock = Any()
    private var loaded: Boolean = false
    private var compLoaded: Boolean = false
    private val notes = LinkedHashMap<LocalDate, String>()
    private val compensations = LinkedHashMap<LocalDate, DayCompensation>()

    @Volatile
    var version: Long = 0L
        private set

    private fun storageFile(context: Context): File =
        File(context.applicationContext.filesDir, FILE_NAME)

    private fun compStorageFile(context: Context): File =
        File(context.applicationContext.filesDir, COMP_FILE_NAME)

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

    private fun ensureCompLoadedLocked(context: Context) {
        if (compLoaded) return
        compLoaded = true
        try {
            val file = compStorageFile(context)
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

    private fun persistCompLocked(context: Context) {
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
            ShiftDomainUtils.writeFileAtomically(compStorageFile(context), root.toString())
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

    fun getCompensation(context: Context, date: LocalDate): DayCompensation? {
        return synchronized(lock) {
            ensureCompLoadedLocked(context)
            compensations[date]
        }
    }

    fun hasCompensation(context: Context, date: LocalDate): Boolean {
        return synchronized(lock) {
            ensureCompLoadedLocked(context)
            compensations[date] != null
        }
    }

    fun setCompensation(context: Context, date: LocalDate, amountEuros: Double, rawLabel: String) {
        val cleanedLabel = rawLabel.trim()
        synchronized(lock) {
            ensureCompLoadedLocked(context)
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
            persistCompLocked(context)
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
        return synchronized(lock) {
            ensureCompLoadedLocked(context)
            compensations.filterKeys { !it.isBefore(startDate) && !it.isAfter(endDate) }.toSortedMap()
        }
    }

    fun sumCompensationsInRange(
        context: Context,
        startDate: LocalDate,
        endDate: LocalDate
    ): Double {
        return synchronized(lock) {
            ensureCompLoadedLocked(context)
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
        return synchronized(lock) {
            ensureCompLoadedLocked(context)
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
        var imported = 0
        synchronized(lock) {
            ensureCompLoadedLocked(context)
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
                persistCompLocked(context)
            }
        }
        return imported
    }
}
