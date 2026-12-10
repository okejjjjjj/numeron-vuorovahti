package fi.numeron.vuorovahti

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import android.os.Looper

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

    private fun buildNotesJsonLocked(): JSONObject {
        val root = JSONObject()
        for ((date, text) in notes.entries.sortedBy { it.key }) {
            val trimmed = text.trim()
            if (trimmed.isNotEmpty()) {
                root.put(date.toString(), trimmed)
            }
        }
        return root
    }

    private fun buildCompensationsJsonLocked(): JSONObject {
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
        return root
    }

    fun preload(context: Context) {
        val demo = isDemo(context)
        synchronized(lock) {
            ensureLoadedLocked(context, demo)
            ensureCompLoadedLocked(context, demo)
        }
    }

    private fun persistLocked(context: Context, demo: Boolean) {
        try {
            ShiftDomainUtils.writeFileAtomically(storageFile(context, demo), buildNotesJsonLocked().toString())
        } catch (_: Exception) {
        }
    }

    private fun persistCompLocked(context: Context, demo: Boolean) {
        try {
            ShiftDomainUtils.writeFileAtomically(compStorageFile(context, demo), buildCompensationsJsonLocked().toString())
        } catch (_: Exception) {
        }
    }

    private fun schedulePersistLocked(context: Context, demo: Boolean) {
        val appCtx = context.applicationContext
        if (Looper.myLooper() == Looper.getMainLooper()) {
            AppCoroutines.launchIo {
                synchronized(lock) {
                    if (loadedForDemo == demo) {
                        persistLocked(appCtx, demo)
                    }
                }
            }
        } else {
            persistLocked(appCtx, demo)
        }
    }

    private fun schedulePersistCompLocked(context: Context, demo: Boolean) {
        val appCtx = context.applicationContext
        if (Looper.myLooper() == Looper.getMainLooper()) {
            AppCoroutines.launchIo {
                synchronized(lock) {
                    if (compLoadedForDemo == demo) {
                        persistCompLocked(appCtx, demo)
                    }
                }
            }
        } else {
            persistCompLocked(appCtx, demo)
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

    fun clearAllData(context: Context) {
        synchronized(lock) {
            try { storageFile(context, demo = false).delete() } catch (_: Exception) {}
            try { storageFile(context, demo = true).delete() } catch (_: Exception) {}
            try { compStorageFile(context, demo = false).delete() } catch (_: Exception) {}
            try { compStorageFile(context, demo = true).delete() } catch (_: Exception) {}
            notes.clear()
            compensations.clear()
            loadedForDemo = null
            compLoadedForDemo = null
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
            schedulePersistLocked(context, demo)
        }
    }

    fun getAllNotes(context: Context): Map<LocalDate, String> {
        val demo = isDemo(context)
        return synchronized(lock) {
            ensureLoadedLocked(context, demo)
            LinkedHashMap(notes)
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
            buildNotesJsonLocked()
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
                schedulePersistLocked(context, demo)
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
            schedulePersistCompLocked(context, demo)
        }
    }

    fun clearCompensation(context: Context, date: LocalDate) {
        setCompensation(context, date, 0.0, "")
    }

    fun getAllCompensations(context: Context): Map<LocalDate, DayCompensation> {
        val demo = isDemo(context)
        return synchronized(lock) {
            ensureCompLoadedLocked(context, demo)
            LinkedHashMap(compensations)
        }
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
            buildCompensationsJsonLocked()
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
                schedulePersistCompLocked(context, demo)
            }
        }
        return imported
    }
}
