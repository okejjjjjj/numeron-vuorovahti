package fi.numeron.vuorovahti

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * Keskitetty apuluokka käyttäjän toiveiden (active + old) lataamiseen välimuistista,
 * yhdistämiseen kalenteripäivien merkintöihin sekä viikkotason suodatukseen.
 */
data class RequestTemplate(
    val id: String,
    val name: String,
    val typeId: Int,
    val typeLabel: String,
    val isFullDay: Boolean,
    val timeFrom: String,
    val timeTo: String,
    val info: String
)

object ShiftRequestsHelper {

    private val distinctCacheLock = Any()
    @Volatile
    private var cachedDistinctVersion: Long = Long.MIN_VALUE
    @Volatile
    private var cachedDistinctTimestamp: Long = Long.MIN_VALUE
    @Volatile
    private var cachedDistinctList: List<PersonRequestItem>? = null

    private val FI_TO_EN_REQUEST_TYPES: Map<String, String> = mapOf(
        "aamu tai vapaa" to "Morning or day off",
        "aamuvuoro" to "Morning shift",
        "ei aamuvuoroa" to "No morning shift",
        "ei iltavuoroa" to "No evening shift",
        "ei pitkää päivää" to "No long day",
        "ei vapaapäivää" to "No day off",
        "ei yövuoroa" to "No night shift",
        "ilta tai vapaa" to "Evening or day off",
        "iltavuoro" to "Evening shift",
        "koulutus" to "Training",
        "lyhennys (päivätyö)" to "Shortened day (day work)",
        "pitkä päivä" to "Long day",
        "u-vuoro" to "U-shift",
        "vapaapäivä" to "Day off",
        "viikonloppuvapaa (la&su)" to "Weekend off (Sat & Sun)",
        "yö tai vapaa" to "Night or day off",
        "yövuoro" to "Night shift"
    )

    fun translateRequestTypeLabel(context: Context, rawLabel: String): String {
        val trimmed = rawLabel.trim()
        if (trimmed.isEmpty() || !DemoModeHelper.isEnglish(context)) return trimmed
        return FI_TO_EN_REQUEST_TYPES[trimmed.lowercase()] ?: trimmed
    }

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
        if (DemoModeHelper.isDemoEnabled(context)) return DemoModeHelper.getDemoRequestsRevision(context)
        return try {
            NumeronCacheStore.getRequestsCacheSavedAtMs(context, "active") +
                NumeronCacheStore.getRequestsCacheSavedAtMs(context, "old")
        } catch (_: Exception) {
            0L
        }
    }

    fun resolveStatusCode(rawStatus: Int, statusDesc: String = ""): Int {
        if (rawStatus == 10 || rawStatus == 40 || rawStatus == 50 || rawStatus == 80) return rawStatus
        val clean = statusDesc.trim().let { if (it.equals("null", ignoreCase = true)) "" else it }
        if (clean.isEmpty()) return rawStatus
        val lower = clean.lowercase()
        return when {
            lower.contains("odottaa") || lower.contains("pending") || lower.contains("waiting") || lower.contains("väntar") -> 10
            lower.contains("osittain") || lower.contains("partial") || lower.contains("delvis") -> 40
            lower.contains("hylätty") || lower.contains("reject") || lower.contains("denied") || lower.contains("avslag") -> 80
            lower.contains("hyväksytty") || lower.contains("approved") || lower.contains("godkänd") -> 50
            else -> rawStatus
        }
    }

    fun resolveStatusLabelByCode(context: Context, statusCode: Int, fallbackRaw: String = ""): String {
        val clean = fallbackRaw.trim().let { if (it.equals("null", ignoreCase = true)) "" else it }
        return when (resolveStatusCode(statusCode, clean)) {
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

    fun partitionRequestsByDate(
        raw: List<PersonRequestItem>,
        filter: String,
        today: LocalDate = LocalDate.now()
    ): List<PersonRequestItem> {
        val deduped = LinkedHashMap<Int, PersonRequestItem>()
        for (item in raw) {
            deduped.putIfAbsent(item.id, item)
        }
        val list = deduped.values.toList()
        return when (filter) {
            "removed" -> emptyList()
            "old" -> list
                .filter { (it.dateTo ?: it.dateFrom)?.isBefore(today) == true }
                .sortedByDescending { it.dateTo ?: it.dateFrom ?: LocalDate.MIN }
            else -> list
                .filter { (it.dateTo ?: it.dateFrom)?.isBefore(today) != true }
                .sortedWith(compareBy({ it.dateFrom ?: LocalDate.MAX }, { it.id }))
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

    private const val MAX_REQUEST_TEMPLATES = 12

    internal fun serializeTemplatesPure(templates: List<RequestTemplate>): String {
        val arr = JSONArray()
        for (t in templates.take(MAX_REQUEST_TEMPLATES)) {
            arr.put(
                JSONObject().apply {
                    put("id", t.id)
                    put("name", t.name)
                    put("typeId", t.typeId)
                    put("typeLabel", t.typeLabel)
                    put("isFullDay", t.isFullDay)
                    put("timeFrom", t.timeFrom)
                    put("timeTo", t.timeTo)
                    put("info", t.info)
                }
            )
        }
        return arr.toString()
    }

    internal fun parseTemplatesPure(raw: String?): List<RequestTemplate> {
        val s = raw.orEmpty().trim()
        if (s.isEmpty()) return emptyList()
        return try {
            val arr = JSONArray(s)
            val out = ArrayList<RequestTemplate>(arr.length())
            val seen = HashSet<String>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "").trim()
                val name = o.optString("name", "").trim()
                val typeId = o.optInt("typeId", -1)
                if (id.isEmpty() || name.isEmpty() || typeId <= 0 || !seen.add(id)) continue
                out.add(
                    RequestTemplate(
                        id = id,
                        name = name,
                        typeId = typeId,
                        typeLabel = o.optString("typeLabel", "").trim(),
                        isFullDay = o.optBoolean("isFullDay", true),
                        timeFrom = o.optString("timeFrom", "08:00").trim().ifEmpty { "08:00" },
                        timeTo = o.optString("timeTo", "16:00").trim().ifEmpty { "16:00" },
                        info = o.optString("info", "").trim()
                    )
                )
            }
            out.take(MAX_REQUEST_TEMPLATES)
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun getTemplates(context: Context): List<RequestTemplate> {
        val key = ShiftDomainUtils.demoScopedPrefKey(context, PrefKeys.REQUEST_TEMPLATES_JSON)
        return parseTemplatesPure(context.numeronPrefs().getString(key, null))
    }

    fun saveTemplate(context: Context, template: RequestTemplate) {
        val existing = getTemplates(context).filterNot { it.id == template.id }
        val updated = (listOf(template) + existing).take(MAX_REQUEST_TEMPLATES)
        val key = ShiftDomainUtils.demoScopedPrefKey(context, PrefKeys.REQUEST_TEMPLATES_JSON)
        context.numeronPrefs().edit().putString(key, serializeTemplatesPure(updated)).apply()
    }

    fun deleteTemplate(context: Context, templateId: String) {
        val updated = getTemplates(context).filterNot { it.id == templateId }
        val key = ShiftDomainUtils.demoScopedPrefKey(context, PrefKeys.REQUEST_TEMPLATES_JSON)
        val editor = context.numeronPrefs().edit()
        if (updated.isEmpty()) {
            editor.remove(key)
        } else {
            editor.putString(key, serializeTemplatesPure(updated))
        }
        editor.apply()
    }
}
