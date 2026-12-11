#!/usr/bin/env python3
# Numeron Vuorovahti - Pysyvä kompakti vuosiarkisto vanhenevien kuukausitietojen säilyttämiseen (patch.py)
#
# 1. YearlyArchiveStore.kt (uusi):
#    - Tallentaa pysyvään `filesDir/vv_yearly_archive.json`-tiedostoon (~4–6 Kt / vuosi)
#      päättyneiden kuukausien päiväkohtaiset vuorot (alku/loppuminuutit + toimipiste) ja
#      poissaolobittimaskin (sairausloma / muu).
#    - Mahdollistaa täydellisen vuosikoosteen, osastojen yhdistämisen, työmatkojen muokkauksen,
#      nippelitiedot, Suomen kartan sekä CSV/PDF-viennit myös yli 24 kk vanhoilta vuosilta,
#      vaikka raskaammat kuukausivälimuistit (`cacheDir/vv_month_*.json`) siivotaan pois.
# 2. ShiftReminderReceiver.kt:
#    - Arkistoi `cleanupAppCaches`-huollossa kaikki päättyneet kuukaudet ja varmistaa
#      `YearlyArchiveStore.ensureMonthArchivedBeforeDelete(context, y, mo)` ennen jokaisen
#      vanhentuneen `vv_month_*.json`-tiedoston poistoa.
# 3. NumeronCacheStore.kt:
#    - Arkistoi päättyneet menneet kuukaudet automaattisesti heti `saveMonthDisplayCache`-tallennuksessa
#      (suojaa myös Androidin omalta välimuistisiivoukselta sekä "Hae vuoden YYYY tiedot" -hauilta).
# 4. YearlyReportHelper.kt:
#    - Lukee kuukaudet järjestyksessä: 1) tuore kuukausivälimuisti, 2) pysyvä vuosiarkisto,
#      3) työvuorovälimuisti. Ei pyydä hakemaan uudelleen jo arkistoituja kuukausia.
#    - Sisällyttää arkistoidut vuodet `resolveAvailableYears`-selaimeen.
# 5. SettingsBackupManager.kt & SettingsSystemHelper.kt:
#    - Sisällyttää vuosiarkiston JSON-varmuuskopioon/palautukseen (taaksepäin yhteensopiva)
#      ja tyhjentää arkiston sovelluksen täystietojen nollauksessa (`wipeLocalAppData`).
# 6. values/strings.xml & values-fi/strings.xml:
#    - Päivittää `yearly_cache_hint`-tekstin mainitsemaan myös vuosiarkiston.
# 7. YearlyFunStatsHelper.kt:
#    - Korjaa käännösvirheen ('public' function exposes its 'internal' parameter type): muuttaa
#      `internal object YearlyFunStatsHelper` -> `object YearlyFunStatsHelper`.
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


YEARLY_ARCHIVE_STORE_KT = r'''package fi.numeron.vuorovahti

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
    private val MONTH_FILE_REGEX = Regex("^vv_month_(\\d{4})_(\\d{1,2})\\.json$")

    private val lock = Any()
    private var loaded: Boolean = false
    private val monthsMap = LinkedHashMap<String, JSONObject>()

    private fun archiveFile(context: Context): File =
        File(context.applicationContext.filesDir, FILE_NAME)

    private fun monthKey(year: Int, month: Int): String =
        String.format(Locale.US, "%04d-%02d", year, month)

    private fun formatClockMinutes(mins: Int): String {
        val norm = if (mins == 24 * 60) 0 else mins.coerceIn(0, 24 * 60 - 1)
        return String.format(Locale.US, "%d:%02d", norm / 60, norm % 60)
    }

    private fun ensureLoadedLocked(appCtx: Context) {
        if (loaded) return
        monthsMap.clear()
        try {
            val file = archiveFile(appCtx)
            if (file.exists()) {
                val root = JSONObject(file.readText(Charsets.UTF_8))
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
        return try {
            val raw = buildRootJsonLocked().toString()
            ShiftDomainUtils.writeFileAtomically(archiveFile(appCtx), raw)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun encodeMonth(data: MonthDisplayData): JSONObject {
        val unitIndexMap = LinkedHashMap<String, Int>()
        val unitsArr = JSONArray()
        val daysArr = JSONArray()

        fun unitIdx(rawLocation: String): Int {
            val loc = rawLocation.trim()
            if (loc.isEmpty()) return -1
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
            var absMask = 0
            for (abs in day.absences) {
                val lower = abs.title.lowercase()
                val isSick = abs.kind == "sick" || lower.contains("sair") || lower.contains("sick")
                absMask = absMask or if (isSick) 1 else 2
            }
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

    private fun decodeMonth(year: Int, month: Int, obj: JSONObject): MonthDisplayData {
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
                        val loc = if (uIdx in units.indices) units[uIdx] else ""
                        shifts.add(
                            CalendarDisplayShift(
                                startText = formatClockMinutes(startMin),
                                endText = formatClockMinutes(endMin),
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
                    absences.add(CalendarDisplayAbsence(title = "Sairausloma", kind = "sick", spanDays = 1))
                }
                if ((absMask and 2) != 0) {
                    absences.add(CalendarDisplayAbsence(title = "Poissaolo", kind = "other", spanDays = 1))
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
            decodeMonth(year, month, obj)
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
        }
    }
}
'''


def write_archive_store(path: Path) -> bool:
    norm_new = YEARLY_ARCHIVE_STORE_KT.replace("\r\n", "\n")
    if path.exists():
        cur, nl = read_text_keep_nl(path)
        if cur == norm_new:
            print("  [OK - jo sovellettu] YearlyArchiveStore.kt")
            return False
        write_text_keep_nl(path, norm_new, nl)
        print("  [PÄIVITETTY] YearlyArchiveStore.kt")
        return True
    path.write_text(norm_new, encoding="utf-8", newline="\n")
    print("  [LUOTU] YearlyArchiveStore.kt")
    return True


def patch_cache_store(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "YearlyArchiveStore.archiveMonth(" in text:
        print("  [OK - jo sovellettu] NumeronCacheStore.kt")
        return False

    anchor = "            writeFileAtomically(monthCacheFile(context, data.year, data.month), root.toString())"
    rep = anchor + "\n            YearlyArchiveStore.archiveMonth(context, data, onlyCompletedPast = true)"
    if anchor not in text:
        print("  [VIRHE] saveMonthDisplayCache-ankkuria ei löytynyt: NumeronCacheStore.kt")
        return False
    text = text.replace(anchor, rep, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronCacheStore.kt")
        return True
    return False


def patch_reminder_receiver(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "YearlyArchiveStore.ensureMonthArchivedBeforeDelete(" in text:
        print("  [OK - jo sovellettu] ShiftReminderReceiver.kt")
        return False

    # 1. Arkistoi päättyneet kuukaudet eräajona ennen siivousta
    anchor_batch = "            // 2. Poista yli "
    if anchor_batch in text and "YearlyArchiveStore.archiveCompletedCachedMonths(" not in text:
        text = text.replace(
            anchor_batch,
            "            // 1b. Arkistoi päättyneet menneet kuukaudet pysyvään vuosiarkistoon\n"
            "            YearlyArchiveStore.archiveCompletedCachedMonths(context)\n\n"
            + anchor_batch,
            1,
        )

    # 2. Varmista arkistointi ennen jokaisen vanhentuneen kuukausivälimuistin poistoa (12 kk tai 24 kk)
    pat_del = re.compile(
        r'                if \(ymDate != null && ymDate\.isBefore\((twelveMonthsAgo|twentyFourMonthsAgo)\)\) \{\n'
        r'                    f\.delete\(\)\n'
        r'                \}'
    )
    if not pat_del.search(text):
        print("  [VIRHE] cleanupAppCaches-poistoankkuria ei löytynyt: ShiftReminderReceiver.kt")
        return False

    text = pat_del.sub(
        lambda m: (
            f"                if (ymDate != null && ymDate.isBefore({m.group(1)})) {{\n"
            "                    if (YearlyArchiveStore.ensureMonthArchivedBeforeDelete(context, y, mo)) {\n"
            "                        f.delete()\n"
            "                    }\n"
            "                }"
        ),
        text,
        count=1,
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt")
        return True
    return False


def patch_yearly_report_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "YearlyArchiveStore.loadArchivedMonth(" in text and "YearlyArchiveStore.getArchivedYears(" in text:
        print("  [OK - jo sovellettu] YearlyReportHelper.kt")
        return False

    # 1. computeReport: tue sekä uutta (missingMonths / diskCache) että perusversiota
    old_new_loop = """            val diskCache = if (isDemo) null else NumeronCacheStore.loadMonthDisplayCache(context, year, month)
            val md = if (isDemo) {
                NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts, year, month)
            } else {
                diskCache ?: fallbackShifts.takeIf { it.isNotEmpty() }?.let {
                    NumeronCacheStore.buildMonthDisplayFromCachedShifts(it, year, month)
                }
            }
            if (!isDemo && month <= maxFetchableMonth && diskCache == null) {
                missingMonths.add(month)
            }"""

    new_new_loop = """            val diskCache = if (isDemo) null else NumeronCacheStore.loadMonthDisplayCache(context, year, month)
            val archivedMonth = if (isDemo || diskCache != null) null else YearlyArchiveStore.loadArchivedMonth(context, year, month)
            val md = if (isDemo) {
                NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts, year, month)
            } else {
                diskCache
                    ?: archivedMonth
                    ?: fallbackShifts.takeIf { it.isNotEmpty() }?.let {
                        NumeronCacheStore.buildMonthDisplayFromCachedShifts(it, year, month)
                    }
            }
            if (!isDemo && month <= maxFetchableMonth && diskCache == null && archivedMonth == null) {
                missingMonths.add(month)
            }"""

    old_base_loop = """            val md = if (isDemo) {
                NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts, year, month)
            } else {
                NumeronCacheStore.loadMonthDisplayCache(context, year, month)
                    ?: fallbackShifts.takeIf { it.isNotEmpty() }?.let {
                        NumeronCacheStore.buildMonthDisplayFromCachedShifts(it, year, month)
                    }
            }"""

    new_base_loop = """            val md = if (isDemo) {
                NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts, year, month)
            } else {
                NumeronCacheStore.loadMonthDisplayCache(context, year, month)
                    ?: YearlyArchiveStore.loadArchivedMonth(context, year, month)
                    ?: fallbackShifts.takeIf { it.isNotEmpty() }?.let {
                        NumeronCacheStore.buildMonthDisplayFromCachedShifts(it, year, month)
                    }
            }"""

    if "YearlyArchiveStore.loadArchivedMonth(" not in text:
        if old_new_loop in text:
            text = text.replace(old_new_loop, new_new_loop, 1)
        elif old_base_loop in text:
            text = text.replace(old_base_loop, new_base_loop, 1)
        else:
            print("  [VIRHE] computeReport-kuukausisilmukkaa ei löytynyt: YearlyReportHelper.kt")
            return False

    # 2. resolveAvailableYears: lisää arkistoidut vuodet selattaviin vuosiin
    if "YearlyArchiveStore.getArchivedYears(" not in text:
        anchor_years = """            CalendarSyncHelper.loadCachedShifts(context)?.forEach { sh ->
                val y = sh.start.year
                if (y <= maxYear) years.add(y)
            }"""
        rep_years = anchor_years + """
            YearlyArchiveStore.getArchivedYears(context).forEach { y ->
                if (y <= maxYear) years.add(y)
            }"""
        if anchor_years not in text:
            print("  [VIRHE] resolveAvailableYears-ankkuria ei löytynyt: YearlyReportHelper.kt")
            return False
        text = text.replace(anchor_years, rep_years, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyReportHelper.kt")
        return True
    return False


def patch_backup_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "YearlyArchiveStore.exportArchiveJson(" in text and "YearlyArchiveStore.importArchiveJson(" in text:
        print("  [OK - jo sovellettu] SettingsBackupManager.kt")
        return False

    old_exp = '            put("periodBaselines", PeriodBalanceManager.exportBaselinesJson(context))'
    new_exp = old_exp + '\n            put("yearlyArchive", YearlyArchiveStore.exportArchiveJson(context))'
    if "YearlyArchiveStore.exportArchiveJson(" not in text:
        if old_exp not in text:
            print("  [VIRHE] exportBaselinesJson-ankkuria ei löytynyt: SettingsBackupManager.kt")
            return False
        text = text.replace(old_exp, new_exp, 1)

    old_imp = '            val periodsCount = PeriodBalanceManager.importBaselinesJson(context, root.optJSONArray("periodBaselines"))'
    new_imp = old_imp + '\n            YearlyArchiveStore.importArchiveJson(context, root.optJSONObject("yearlyArchive"))'
    if "YearlyArchiveStore.importArchiveJson(" not in text:
        if old_imp not in text:
            print("  [VIRHE] importBaselinesJson-ankkuria ei löytynyt: SettingsBackupManager.kt")
            return False
        text = text.replace(old_imp, new_imp, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsBackupManager.kt")
        return True
    return False


def patch_system_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "YearlyArchiveStore.clearAll(" in text:
        print("  [OK - jo sovellettu] SettingsSystemHelper.kt")
        return False

    anchor = "        PeriodBalanceManager.clearAllBaselines(appCtx)"
    rep = anchor + "\n        YearlyArchiveStore.clearAll(appCtx)"
    if anchor not in text:
        print("  [VIRHE] clearAllBaselines-ankkuria ei löytynyt: SettingsSystemHelper.kt")
        return False
    text = text.replace(anchor, rep, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsSystemHelper.kt")
        return True
    return False


def patch_strings_xml(path: Path, new_hint: str, label: str) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    line = f'    <string name="yearly_cache_hint">{new_hint}</string>'
    pat = re.compile(r'^[ \t]*<string name="yearly_cache_hint"[^>]*>.*?</string>[ \t]*$', re.MULTILINE | re.DOTALL)
    if pat.search(text):
        text = pat.sub(lambda _m, rep=line: rep, text, count=1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {label}")
        return True
    print(f"  [OK - jo sovellettu] {label}")
    return False


def patch_fun_stats_visibility(path: Path) -> bool:
    if not path.exists():
        return False
    text, nl = read_text_keep_nl(path)
    orig = text
    if "internal object YearlyFunStatsHelper {" in text:
        text = text.replace(
            "internal object YearlyFunStatsHelper {",
            "object YearlyFunStatsHelper {",
            1,
        )
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyFunStatsHelper.kt")
        return True
    print("  [OK - jo sovellettu] YearlyFunStatsHelper.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    res = root / "app/src/main/res"
    changed = 0

    if write_archive_store(pkg / "YearlyArchiveStore.kt"):
        changed += 1

    if patch_fun_stats_visibility(pkg / "YearlyFunStatsHelper.kt"):
        changed += 1

    for fname, fn in [
        ("NumeronCacheStore.kt", patch_cache_store),
        ("ShiftReminderReceiver.kt", patch_reminder_receiver),
        ("YearlyReportHelper.kt", patch_yearly_report_helper),
        ("SettingsBackupManager.kt", patch_backup_manager),
        ("SettingsSystemHelper.kt", patch_system_helper),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    for rel, hint in [
        ("values/strings.xml", "Based on local app cache and permanent yearly archive."),
        ("values-fi/strings.xml", "Perustuu sovelluksen paikalliseen välimuistiin ja pysyvään vuosiarkistoon."),
    ]:
        p = res / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(p, hint, rel):
            changed += 1

    print(f"\nValmis! Muokattuja/luotuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
