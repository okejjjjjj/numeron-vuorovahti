package fi.numeron.vuorovahti

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

/**
 * Kompakti pysyvä kuukausiarkisto vuosikoosteita ja nippelitietoja varten (`filesDir/vv_yearly_archive.json`).
 *
 * Tallentaa jokaisesta päättyneestä kuukaudesta vain vuosikoosteen, työmatkojen, osastoyhdistämisten
 * ja nippelitietojen laskentaan tarvittavat päiväkohtaiset minimitiedot:
 * - vuoron alku- ja loppuminuutit + toimipisteen nimi (taulukoitu indeksillä tilan säästämiseksi)
 * - poissaolobittimaski (1 = sairausloma, 2 = muu poissaolo/loma)
 *
 * Tiedostokoko on vain ~4–6 Kt / vuosi, ja tiedosto säilyy pysyvästi `filesDir`-kansiossa,
 * vaikka yli 24 kk vanhat kuukausivälimuistit (`cacheDir/vv_month_*.json`) poistetaan.
 */
internal object YearlyArchiveStore {

    private const val FILE_NAME = "vv_yearly_archive.json"
    private const val FORMAT_VERSION = 1
    private val MONTH_FILE_REGEX = ShiftDomainUtils.MONTH_CACHE_FILE_REGEX

    private val lock = Any()
    @Volatile
    var version: Long = 0L
        private set
    private var loaded: Boolean = false
    private val monthsMap = LinkedHashMap<String, JSONObject>()

    private fun archiveFile(context: Context): File =
        File(context.applicationContext.filesDir, FILE_NAME)

    private fun monthKey(year: Int, month: Int): String =
        String.format(Locale.US, "%04d-%02d", year, month)



    private fun ensureLoadedLocked(appCtx: Context) {
        if (loaded) return
        monthsMap.clear()
        try {
            val root = JsonFileStore.readJsonObject(archiveFile(appCtx))
            if (root != null) {
                val mObj = root.optJSONObject("months")
                if (mObj != null) {
                    val keys = mObj.keys()
                    val sortedKeys = ArrayList<String>()
                    while (keys.hasNext()) {
                        sortedKeys.add(keys.next())
                    }
                    sortedKeys.sort()
                    for (k in sortedKeys) {
                        val entry = mObj.optJSONObject(k) ?: continue
                        monthsMap[k] = entry
                    }
                }
            }
        } catch (_: Exception) {
        }
        loaded = true
    }

    private fun buildRootJsonLocked(): JSONObject {
        val mObj = JSONObject()
        for (k in monthsMap.keys.sorted()) {
            val entry = monthsMap[k] ?: continue
            mObj.put(k, entry)
        }
        return JSONObject().apply {
            put("version", FORMAT_VERSION)
            put("months", mObj)
        }
    }

    private fun persistLocked(appCtx: Context): Boolean {
        val ok = JsonFileStore.writeAtomically(archiveFile(appCtx), buildRootJsonLocked().toString())
        if (ok) {
            version++
            HolidayMedalHelper.invalidateCache()
            AppAnnouncementsHelper.invalidatePastMonthsCache()
        }
        return ok
    }

    internal fun encodeAbsenceMaskPure(absences: List<CalendarDisplayAbsence>): Int {
        var absMask = 0
        for (abs in absences) {
            val isPartial = ShiftDomainUtils.isPartialAbsence(abs.title) ||
                ShiftDomainUtils.parseAbsenceTimeRange(abs.title) != null
            if (isPartial) continue
            val lower = abs.title.lowercase()
            val isSick = abs.kind == "sick" || lower.contains("sair") || lower.contains("sick")
            val isVac = ShiftAllowanceHelper.isAnnualVacationForPayIncrement(abs.title, abs.kind)
            absMask = absMask or when {
                isSick -> 1
                isVac -> 4
                else -> 2
            }
        }
        return absMask
    }

    private fun encodeMonth(data: MonthDisplayData): JSONObject {
        val unitIndexMap = LinkedHashMap<String, Int>()
        val unitsArr = JSONArray()
        val daysArr = JSONArray()

        fun unitIdx(rawLocation: String): Int {
            val loc = rawLocation.trim()
            if (loc.isEmpty() || ShiftDomainUtils.isGenericShiftPlaceholder(loc)) return -1
            return unitIndexMap.getOrPut(loc) {
                val idx = unitsArr.length()
                unitsArr.put(loc)
                idx
            }
        }

        val sortedDates = data.days.keys
            .filter { it.year == data.year && it.monthValue == data.month }
            .sorted()

        for (date in sortedDates) {
            val day = data.days[date] ?: continue
            val absMask = encodeAbsenceMaskPure(day.absences)
            if (day.shifts.isEmpty() && absMask == 0) continue

            val shiftsArr = JSONArray()
            for (sh in day.shifts) {
                shiftsArr.put(
                    JSONArray().apply {
                        put(sh.startMinutes)
                        put(sh.endMinutes)
                        put(unitIdx(sh.location))
                    }
                )
            }
            daysArr.put(
                JSONArray().apply {
                    put(date.dayOfMonth)
                    put(shiftsArr)
                    put(absMask)
                }
            )
        }

        return JSONObject().apply {
            put("u", unitsArr)
            put("d", daysArr)
        }
    }

    private fun decodeMonth(context: Context, year: Int, month: Int, obj: JSONObject): MonthDisplayData {
        val uArr = obj.optJSONArray("u")
        val units = ArrayList<String>(uArr?.length() ?: 0)
        if (uArr != null) {
            for (i in 0 until uArr.length()) {
                units.add(uArr.optString(i, ""))
            }
        }

        val daysMap = LinkedHashMap<LocalDate, CalendarDisplayDay>()
        val dArr = obj.optJSONArray("d")
        val maxDay = try {
            YearMonth.of(year, month).lengthOfMonth()
        } catch (_: Exception) {
            31
        }
        if (dArr != null) {
            for (i in 0 until dArr.length()) {
                val row = dArr.optJSONArray(i) ?: continue
                val dom = row.optInt(0, 0)
                if (dom !in 1..maxDay) continue
                val date = try {
                    LocalDate.of(year, month, dom)
                } catch (_: Exception) {
                    continue
                }

                val shifts = ArrayList<CalendarDisplayShift>()
                val sArr = row.optJSONArray(1)
                if (sArr != null) {
                    for (j in 0 until sArr.length()) {
                        val sItem = sArr.optJSONArray(j) ?: continue
                        val startMin = sItem.optInt(0, 0)
                        val endMin = sItem.optInt(1, 0)
                        val uIdx = sItem.optInt(2, -1)
                        val rawLoc = if (uIdx in units.indices) units[uIdx] else ""
                        val loc = if (ShiftDomainUtils.isGenericShiftPlaceholder(rawLoc)) "" else rawLoc
                        shifts.add(
                            CalendarDisplayShift(
                                startText = ShiftDomainUtils.formatClockMinutes(startMin),
                                endText = ShiftDomainUtils.formatClockMinutes(endMin),
                                startMinutes = startMin,
                                endMinutes = endMin,
                                location = loc,
                                shiftName = "",
                                role = "",
                                rawTitle = ""
                            )
                        )
                    }
                }

                val absMask = row.optInt(2, 0)
                val absences = ArrayList<CalendarDisplayAbsence>()
                if ((absMask and 1) != 0) {
                    absences.add(
                        CalendarDisplayAbsence(
                            title = DemoModeHelper.str(context, R.string.archive_absence_sick),
                            kind = "sick",
                            spanDays = 1
                        )
                    )
                }
                if ((absMask and 4) != 0) {
                    absences.add(
                        CalendarDisplayAbsence(
                            title = DemoModeHelper.str(context, R.string.archive_absence_vacation),
                            kind = "vacation",
                            spanDays = 1
                        )
                    )
                }
                if ((absMask and 2) != 0) {
                    absences.add(
                        CalendarDisplayAbsence(
                            title = DemoModeHelper.str(context, R.string.archive_absence_other),
                            kind = "other",
                            spanDays = 1
                        )
                    )
                }

                daysMap[date] = CalendarDisplayDay(
                    date = date,
                    shifts = shifts,
                    absences = absences,
                    requests = emptyList(),
                    hasCommentCircle = false
                )
            }
        }

        // Varmistaa, että myös täysin tyhjä arkistoitu kuukausi näkyy katettuna kuukautena (coveredMonths)
        if (daysMap.isEmpty()) {
            val firstDay = LocalDate.of(year, month, 1)
            daysMap[firstDay] = CalendarDisplayDay(
                date = firstDay,
                shifts = emptyList(),
                absences = emptyList(),
                requests = emptyList(),
                hasCommentCircle = false
            )
        }

        return MonthDisplayData(year = year, month = month, days = daysMap)
    }

    /**
     * Arkistoi yksittäisen kuukauden pysyvään vuosiarkistoon.
     * Kun [onlyCompletedPast] on true, arkistoidaan vain jo päättyneet menneet kuukaudet.
     * Palauttaa true, jos kuukausi on turvallisesti arkistossa.
     */
    fun archiveMonth(
        context: Context,
        data: MonthDisplayData,
        onlyCompletedPast: Boolean = true
    ): Boolean {
        if (DemoModeHelper.isDemoEnabled(context)) return false
        if (data.days.isEmpty()) return false
        val ym = try {
            YearMonth.of(data.year, data.month)
        } catch (_: Exception) {
            return false
        }
        if (onlyCompletedPast && !ym.isBefore(YearMonth.now())) return false

        val appCtx = context.applicationContext
        val key = monthKey(data.year, data.month)
        val encoded = encodeMonth(data)
        val encodedStr = encoded.toString()

        synchronized(lock) {
            ensureLoadedLocked(appCtx)
            val existing = monthsMap[key]
            if (existing != null && existing.toString() == encodedStr) {
                return true
            }
            monthsMap[key] = encoded
            return persistLocked(appCtx)
        }
    }

    /**
     * Varmistaa, että yksittäinen poistettavaksi merkitty kuukausivälimuisti on arkistoitu
     * ennen tiedoston poistoa. Palauttaa true, jos tiedoston voi turvallisesti poistaa.
     */
    fun archiveMonthsBatch(
        context: Context,
        months: List<MonthDisplayData>,
        onlyCompletedPast: Boolean = true
    ): Int {
        if (DemoModeHelper.isDemoEnabled(context) || months.isEmpty()) return 0
        val appCtx = context.applicationContext
        val nowYm = YearMonth.now()
        val encodedList = ArrayList<Pair<String, JSONObject>>(months.size)
        for (data in months) {
            if (data.days.isEmpty()) continue
            val ym = try {
                YearMonth.of(data.year, data.month)
            } catch (_: Exception) {
                continue
            }
            if (onlyCompletedPast && !ym.isBefore(nowYm)) continue
            encodedList.add(monthKey(data.year, data.month) to encodeMonth(data))
        }
        if (encodedList.isEmpty()) return 0
        var written = 0
        synchronized(lock) {
            ensureLoadedLocked(appCtx)
            var dirty = false
            for ((key, enc) in encodedList) {
                val existing = monthsMap[key]
                if (existing == null || existing.toString() != enc.toString()) {
                    monthsMap[key] = enc
                    dirty = true
                    written++
                }
            }
            if (dirty) {
                persistLocked(appCtx)
            }
        }
        return written
    }

    fun ensureMonthArchivedBeforeDelete(context: Context, year: Int, month: Int): Boolean {
        if (DemoModeHelper.isDemoEnabled(context)) return true
        val md = NumeronCacheStore.loadMonthDisplayCache(context, year, month)
            ?: return true // tyhjä/viallinen tiedosto voidaan poistaa
        if (md.days.isEmpty()) return true
        return archiveMonth(context, md, onlyCompletedPast = false)
    }

    /**
     * Arkistoi kerralla kaikki `cacheDir`-kansiossa olevat päättyneet menneet kuukaudet,
     * joita ei vielä ole pysyvässä vuosiarkistossa (yksi atomikirjoitus).
     */
    fun archiveCompletedCachedMonths(context: Context) {
        if (DemoModeHelper.isDemoEnabled(context)) return
        val appCtx = context.applicationContext
        val nowYm = YearMonth.now()
        val files = try {
            appCtx.cacheDir?.listFiles()
        } catch (_: Exception) {
            null
        } ?: return

        val pending = ArrayList<Pair<String, JSONObject>>()
        val existingKeys: Set<String> = synchronized(lock) {
            ensureLoadedLocked(appCtx)
            monthsMap.keys.toSet()
        }

        for (f in files) {
            if (!f.isFile || f.length() <= 32L) continue
            val m = MONTH_FILE_REGEX.matchEntire(f.name) ?: continue
            val y = m.groupValues[1].toIntOrNull() ?: continue
            val mo = m.groupValues[2].toIntOrNull() ?: continue
            val ym = try { YearMonth.of(y, mo) } catch (_: Exception) { continue }
            if (!ym.isBefore(nowYm)) continue
            val key = monthKey(y, mo)
            if (key in existingKeys) continue
            val md = NumeronCacheStore.loadMonthDisplayCache(appCtx, y, mo) ?: continue
            if (md.days.isEmpty()) continue
            pending.add(key to encodeMonth(md))
        }

        if (pending.isEmpty()) return
        synchronized(lock) {
            ensureLoadedLocked(appCtx)
            var changed = false
            for ((k, enc) in pending) {
                val cur = monthsMap[k]
                if (cur == null || cur.toString() != enc.toString()) {
                    monthsMap[k] = enc
                    changed = true
                }
            }
            if (changed) {
                persistLocked(appCtx)
            }
        }
    }

    fun loadArchivedMonth(context: Context, year: Int, month: Int): MonthDisplayData? {
        if (DemoModeHelper.isDemoEnabled(context)) return null
        val appCtx = context.applicationContext
        val key = monthKey(year, month)
        val obj = synchronized(lock) {
            ensureLoadedLocked(appCtx)
            monthsMap[key]
        } ?: return null
        return try {
            decodeMonth(context, year, month, obj)
        } catch (_: Exception) {
            null
        }
    }

    fun getArchivedYears(context: Context): Set<Int> {
        if (DemoModeHelper.isDemoEnabled(context)) return emptySet()
        val appCtx = context.applicationContext
        val years = LinkedHashSet<Int>()
        synchronized(lock) {
            ensureLoadedLocked(appCtx)
            for (k in monthsMap.keys) {
                val y = k.substringBefore('-').toIntOrNull()
                if (y != null && y in 2000..2100) {
                    years.add(y)
                }
            }
        }
        return years
    }

    fun getArchivedYearMonths(context: Context): List<YearMonth> {
        if (DemoModeHelper.isDemoEnabled(context)) return emptyList()
        val appCtx = context.applicationContext
        val result = ArrayList<YearMonth>()
        synchronized(lock) {
            ensureLoadedLocked(appCtx)
            for (k in monthsMap.keys) {
                val y = k.substringBefore('-').toIntOrNull() ?: continue
                val m = k.substringAfter('-', "").toIntOrNull() ?: continue
                if (y in 2000..2100 && m in 1..12) {
                    result.add(YearMonth.of(y, m))
                }
            }
        }
        result.sort()
        return result
    }

    fun getEarliestArchivedMonth(context: Context): YearMonth? {
        if (DemoModeHelper.isDemoEnabled(context)) return null
        val appCtx = context.applicationContext
        var earliest: YearMonth? = null
        synchronized(lock) {
            ensureLoadedLocked(appCtx)
            for (k in monthsMap.keys) {
                val y = k.substringBefore('-').toIntOrNull() ?: continue
                val m = k.substringAfter('-', "").toIntOrNull() ?: continue
                if (y in 2000..2100 && m in 1..12) {
                    val ym = YearMonth.of(y, m)
                    if (earliest == null || ym.isBefore(earliest)) {
                        earliest = ym
                    }
                }
            }
        }
        return earliest
    }

    fun exportArchiveJson(context: Context): JSONObject {
        val appCtx = context.applicationContext
        synchronized(lock) {
            ensureLoadedLocked(appCtx)
            return JSONObject(buildRootJsonLocked().toString())
        }
    }

    fun importArchiveJson(context: Context, archiveRoot: JSONObject?): Int {
        if (archiveRoot == null) return 0
        val mObj = archiveRoot.optJSONObject("months") ?: return 0
        val appCtx = context.applicationContext
        var imported = 0
        synchronized(lock) {
            ensureLoadedLocked(appCtx)
            val keys = mObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val entry = mObj.optJSONObject(k) ?: continue
                if (!entry.has("d")) continue
                monthsMap[k] = entry
                imported++
            }
            if (imported > 0) {
                persistLocked(appCtx)
            }
        }
        return imported
    }

    fun clearAll(context: Context) {
        val appCtx = context.applicationContext
        synchronized(lock) {
            monthsMap.clear()
            loaded = true
            try {
                archiveFile(appCtx).delete()
            } catch (_: Exception) {
            }
            version++
            HolidayMedalHelper.invalidateCache()
        }
    }
}
