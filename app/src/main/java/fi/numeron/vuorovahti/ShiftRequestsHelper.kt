package fi.numeron.vuorovahti

import android.content.Context
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Keskitetty apuluokka käyttäjän toiveiden (active + old) lataamiseen välimuistista,
 * yhdistämiseen kalenteripäivien merkintöihin sekä viikkotason suodatukseen.
 */
object ShiftRequestsHelper {

    private val distinctCacheLock = Any()
    @Volatile
    private var cachedDistinctVersion: Long = Long.MIN_VALUE
    @Volatile
    private var cachedDistinctTimestamp: Long = Long.MIN_VALUE
    @Volatile
    private var cachedDistinctList: List<PersonRequestItem>? = null

    fun preload(context: Context) {
        if (DemoModeHelper.isDemoEnabled(context)) return
        loadDistinctUserRequests(context)
    }

    fun loadDistinctUserRequests(context: Context): List<PersonRequestItem> {
        if (DemoModeHelper.isDemoEnabled(context)) return DemoModeHelper.generateDemoRequests(context)
        return try {
            val ver = NumeronCacheStore.requestsCacheVersion
            val ts = getRequestsCacheTimestamp(context)
            val mem = cachedDistinctList
            if (mem != null && ver == cachedDistinctVersion && ts == cachedDistinctTimestamp) {
                return mem
            }
            val built = (NumeronCacheStore.loadCachedRequests(context, "active").orEmpty() +
                NumeronCacheStore.loadCachedRequests(context, "old").orEmpty())
                .distinctBy { it.id.toString().trim() }
            synchronized(distinctCacheLock) {
                cachedDistinctList = built
                cachedDistinctVersion = ver
                cachedDistinctTimestamp = ts
            }
            built
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun getRequestsCacheTimestamp(context: Context): Long {
        if (DemoModeHelper.isDemoEnabled(context)) return 0L
        return try {
            NumeronCacheStore.getRequestsCacheSavedAtMs(context, "active") +
                NumeronCacheStore.getRequestsCacheSavedAtMs(context, "old")
        } catch (_: Exception) {
            0L
        }
    }

    fun resolveStatusLabelByCode(context: Context, statusCode: Int, fallbackRaw: String = ""): String {
        val clean = fallbackRaw.trim().let { if (it.equals("null", ignoreCase = true)) "" else it }
        val resolvedCode = when {
            statusCode == 10 || statusCode == 40 || statusCode == 50 || statusCode == 80 -> statusCode
            clean.isEmpty() -> statusCode
            else -> {
                val lower = clean.lowercase()
                when {
                    lower.contains("odottaa") || lower.contains("pending") || lower.contains("waiting") || lower.contains("väntar") -> 10
                    lower.contains("osittain") || lower.contains("partial") || lower.contains("delvis") -> 40
                    lower.contains("hylätty") || lower.contains("reject") || lower.contains("denied") || lower.contains("avslag") -> 80
                    lower.contains("hyväksytty") || lower.contains("approved") || lower.contains("godkänd") -> 50
                    else -> statusCode
                }
            }
        }
        return when (resolvedCode) {
            50 -> DemoModeHelper.str(context, R.string.req_status_approved)
            40 -> DemoModeHelper.str(context, R.string.req_status_partial)
            80 -> DemoModeHelper.str(context, R.string.req_status_rejected)
            10 -> DemoModeHelper.str(context, R.string.req_status_pending)
            else -> clean
        }
    }

    fun resolveStatusLabel(context: Context, item: PersonRequestItem?): String {
        if (item == null) return ""
        return resolveStatusLabelByCode(context, item.statusCode, item.statusDescription)
    }

    fun formatTimeRange(item: PersonRequestItem?): String {
        if (item == null) return ""
        val fromStr = item.timeFromText.toString().trim()
        val toStr = item.timeToText.toString().trim()
        return if (fromStr.isNotEmpty() && toStr.isNotEmpty() && fromStr != "null" && toStr != "null") {
            " ($fromStr–$toStr)"
        } else {
            ""
        }
    }

    fun mergeRequestsForDate(
        date: LocalDate,
        displayRequests: List<CalendarDisplayRequest>,
        cachedRequests: List<PersonRequestItem>
    ): List<Pair<String, PersonRequestItem?>> {
        val dateCached = cachedRequests.filter { item ->
            val fromD = item.dateFrom ?: return@filter false
            val toD = item.dateTo ?: fromD
            !date.isBefore(fromD) && !date.isAfter(toD)
        }
        val merged = mutableListOf<Pair<String, PersonRequestItem?>>()
        displayRequests.forEach { req ->
            val matched = dateCached.firstOrNull { item ->
                req.title.contains(item.type, ignoreCase = true) ||
                    item.type.contains(req.title, ignoreCase = true)
            }
            merged.add(req.title to matched)
        }
        for (item in dateCached) {
            val itemIdStr = item.id.toString().trim()
            val alreadyListed = merged.any { (existingTitle, existingItem) ->
                val exIdStr = existingItem?.id?.toString()?.trim().orEmpty()
                (itemIdStr.isNotEmpty() && itemIdStr != "null" && exIdStr == itemIdStr) ||
                    existingTitle.contains(item.type, ignoreCase = true) ||
                    item.type.contains(existingTitle, ignoreCase = true)
            }
            if (!alreadyListed) {
                merged.add(item.type to item)
            }
        }
        return merged
    }

    fun hasAnyEntryInWeek(
        context: Context,
        date: LocalDate,
        combinedMap: Map<LocalDate, CalendarDisplayDay>
    ): Boolean {
        val monday = date.with(DayOfWeek.MONDAY)
        val sunday = monday.plusDays(6)
        for (off in 0..6) {
            val d = monday.plusDays(off.toLong())
            val day = combinedMap[d]
            if (day != null && (day.shifts.isNotEmpty() || day.absences.isNotEmpty() || day.requests.isNotEmpty())) {
                return true
            }
        }
        val cachedReqs = loadDistinctUserRequests(context)
        return cachedReqs.any { item ->
            val fromD = item.dateFrom ?: return@any false
            val toD = item.dateTo ?: fromD
            !toD.isBefore(monday) && !fromD.isAfter(sunday)
        }
    }
}
