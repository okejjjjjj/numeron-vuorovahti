package fi.numeron.vuorovahti

import android.content.Context
import java.time.LocalDate

/**
 * Yhteinen kolmiportainen kuukausidatan lukukerros vuosikoosteille, pyhämitaleille
 * ja Hall of Fame -tilastoille:
 * 1) Demotila -> DemoModeHelper.generateDemoWorkShifts
 * 2) Kuukausivälimuisti -> NumeronCacheStore.loadMonthDisplayCache
 * 3) Pysyvä vuosiarkisto -> YearlyArchiveStore.loadArchivedMonth
 * 4) Varakopio -> CalendarSyncHelper.loadCachedShifts
 */
internal object YearDataLoader {

    private val MONTH_CACHE_YEAR_REGEX = Regex("^vv_month_(\\d{4})_")

    data class MonthLoadResult(
        val data: MonthDisplayData?,
        val hasPrimarySource: Boolean
    )

    fun loadMonthDetailed(
        context: Context,
        year: Int,
        month: Int,
        isDemo: Boolean,
        demoShifts: Lazy<List<WorkShift>>,
        fallbackShifts: Lazy<List<WorkShift>>
    ): MonthLoadResult {
        if (isDemo) {
            val md = NumeronCacheStore.buildMonthDisplayFromCachedShifts(demoShifts.value, year, month)
            return MonthLoadResult(data = md, hasPrimarySource = md != null)
        }
        val diskCache = NumeronCacheStore.loadMonthDisplayCache(context, year, month)
        if (diskCache != null) {
            return MonthLoadResult(data = diskCache, hasPrimarySource = true)
        }
        val archived = YearlyArchiveStore.loadArchivedMonth(context, year, month)
        if (archived != null) {
            return MonthLoadResult(data = archived, hasPrimarySource = true)
        }
        val fallback = fallbackShifts.value.takeIf { it.isNotEmpty() }?.let {
            NumeronCacheStore.buildMonthDisplayFromCachedShifts(it, year, month)
        }
        return MonthLoadResult(data = fallback, hasPrimarySource = false)
    }

    fun loadMonth(
        context: Context,
        year: Int,
        month: Int,
        isDemo: Boolean,
        demoShifts: Lazy<List<WorkShift>>,
        fallbackShifts: Lazy<List<WorkShift>>,
        memo: MutableMap<Long, MonthDisplayData?>? = null
    ): MonthDisplayData? {
        val key = (year.toLong() shl 4) or month.toLong()
        if (memo != null && memo.containsKey(key)) {
            return memo[key]
        }
        val loaded = loadMonthDetailed(context, year, month, isDemo, demoShifts, fallbackShifts).data
        memo?.put(key, loaded)
        return loaded
    }

    /**
     * Palauttaa vain ne vuodet, joilta löytyy aidosti tallennettua dataa
     * (ei täytä tyhjiä menneitä vuosia turhaan).
     */
    fun resolveYearsWithData(context: Context, maxYear: Int = LocalDate.now().year): List<Int> {
        val years = HashSet<Int>()
        if (DemoModeHelper.isDemoEnabled(context)) {
            DemoModeHelper.generateDemoWorkShifts(context).forEach { sh ->
                val y = sh.start.year
                if (y <= maxYear) years.add(y)
            }
        } else {
            try {
                context.applicationContext.cacheDir?.listFiles()?.forEach { f ->
                    if (!f.isFile || f.length() <= 32L) return@forEach
                    val m = MONTH_CACHE_YEAR_REGEX.find(f.name) ?: return@forEach
                    val y = m.groupValues[1].toIntOrNull() ?: return@forEach
                    if (y <= maxYear) years.add(y)
                }
            } catch (_: Exception) {
            }
            CalendarSyncHelper.loadCachedShifts(context)?.forEach { sh ->
                val y = sh.start.year
                if (y <= maxYear) years.add(y)
            }
            YearlyArchiveStore.getArchivedYears(context).forEach { y ->
                if (y <= maxYear) years.add(y)
            }
        }
        return years.sorted()
    }
}
