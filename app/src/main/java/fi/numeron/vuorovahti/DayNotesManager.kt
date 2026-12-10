package fi.numeron.vuorovahti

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
