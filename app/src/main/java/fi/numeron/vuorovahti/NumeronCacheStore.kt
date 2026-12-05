package fi.numeron.vuorovahti

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

internal object NumeronCacheStore {

    private data class CachedRequestsEntry(
        val modMs: Long,
        val fileLen: Long,
        val items: List<PersonRequestItem>
    )

    private val cacheIoLock = Any()
    private val requestsMemLock = Any()
    private val cachedRequestsByFilter = HashMap<String, CachedRequestsEntry>()
    @Volatile
    private var cachedStampingModMs: Long = -1L
    @Volatile
    private var cachedStampingState: StampingPageState? = null
    private const val PREFS_NAME = "NumeronPrefs"
    private const val KEY_BULLETIN_DEADLINES = "bulletin_request_deadlines_json"
    private val deadlinesLock = Any()
    @Volatile
    private var cachedBulletinsModMs: Long = -1L
    @Volatile
    private var cachedBulletinsFileLen: Long = -1L
    @Volatile
    private var cachedBulletinsList: List<BulletinItem>? = null
    @Volatile
    private var deadlinesLoaded: Boolean = false
    @Volatile
    private var cachedDeadlinesList: List<PeriodRequestDeadline> = emptyList()
    @Volatile
    var requestDeadlinesVersion: Long = 0L
        private set
    @Volatile
    var requestsCacheVersion: Long = 0L
        private set

    fun clearMemoryCaches() {
        cachedStampingState = null
        cachedStampingModMs = -1L
        cachedBulletinsList = null
        cachedBulletinsModMs = -1L
        cachedBulletinsFileLen = -1L
        synchronized(deadlinesLock) {
            deadlinesLoaded = false
            cachedDeadlinesList = emptyList()
            requestDeadlinesVersion++
        }
        synchronized(requestsMemLock) {
            cachedRequestsByFilter.clear()
            requestsCacheVersion++
        }
    }

    private fun writeFileAtomically(file: File, content: String) {
        synchronized(cacheIoLock) {
            ShiftDomainUtils.writeFileAtomically(file, content)
        }
    }

    fun updateCachedNextDirection(context: Context, stampedIn: Boolean) {
        val nextDir = if (stampedIn) "OUT" else "IN"
        val btnText = if (stampedIn) "Ulos" else "Sisään"
        val existing = loadCachedStampingState(context)
        val updated = if (existing != null) {
            existing.copy(
                nextDirection = nextDir,
                punchButtonText = btnText
            )
        } else {
            StampingPageState(
                shiftTimes = "",
                shiftWorkplace = "",
                shiftDetails = "",
                nextDirection = nextDir,
                punchButtonText = btnText,
                defaultReasonCode = 0,
                reasonCodes = emptyList(),
                latestStamps = emptyList(),
                hasMoreStamps = false,
                currentTake = 6,
                verificationToken = "",
                saveStampUrl = "/WorktimeStamping/SaveStamp",
                validateStampSaveUrl = "/WorktimeStamping/ValidateStampSave",
                getMoreStampsUrl = "/WorktimeStamping/GetMoreStamps",
                fromCache = true
            )
        }
        saveCachedStampingState(context, updated)
    }

    private fun stampingCacheFile(context: Context): File = File(context.cacheDir, "vv_stamping_state.json")

    fun saveCachedStampingState(context: Context, state: StampingPageState) {
        try {
            val root = JSONObject().apply {
                put("shiftTimes", state.shiftTimes)
                put("shiftWorkplace", state.shiftWorkplace)
                put("shiftDetails", state.shiftDetails)
                put("nextDirection", state.nextDirection)
                put("punchButtonText", state.punchButtonText)
                put("defaultReasonCode", state.defaultReasonCode)
                put("hasMoreStamps", state.hasMoreStamps)
                put("currentTake", state.currentTake)
                put("saveStampUrl", state.saveStampUrl)
                put("validateStampSaveUrl", state.validateStampSaveUrl)
                put("getMoreStampsUrl", state.getMoreStampsUrl)
                put("savedAt", System.currentTimeMillis())
            }
            val rcArr = JSONArray()
            for (rc in state.reasonCodes) {
                rcArr.put(JSONObject().apply {
                    put("id", rc.id)
                    put("label", rc.label)
                })
            }
            root.put("reasonCodes", rcArr)

            val stArr = JSONArray()
            for (row in state.latestStamps) {
                stArr.put(JSONObject().apply {
                    put("rowId", row.rowId)
                    put("dayText", row.dayText)
                    put("timeText", row.timeText)
                    put("directionText", row.directionText)
                    put("isIn", row.isIn)
                    put("typeText", row.typeText)
                })
            }
            root.put("latestStamps", stArr)
            val file = stampingCacheFile(context)
            writeFileAtomically(file, root.toString())
            cachedStampingState = state.copy(fromCache = true, verificationToken = "")
            cachedStampingModMs = file.lastModified()
        } catch (_: Exception) {
        }
    }

    fun loadCachedStampingState(context: Context): StampingPageState? {
        return try {
            val file = stampingCacheFile(context)
            if (!file.exists()) {
                cachedStampingState = null
                cachedStampingModMs = -1L
                return null
            }
            val modMs = file.lastModified()
            val mem = cachedStampingState
            if (mem != null && modMs == cachedStampingModMs && modMs > 0L) {
                return mem
            }
            val root = JSONObject(file.readText(Charsets.UTF_8))

            val reasonCodes = mutableListOf<StampReasonCode>()
            val rcArr = root.optJSONArray("reasonCodes")
            if (rcArr != null) {
                for (i in 0 until rcArr.length()) {
                    val o = rcArr.optJSONObject(i) ?: continue
                    reasonCodes.add(StampReasonCode(o.optInt("id", 0), o.optString("label", "")))
                }
            }

            val stamps = mutableListOf<StampHistoryRow>()
            val stArr = root.optJSONArray("latestStamps")
            if (stArr != null) {
                for (i in 0 until stArr.length()) {
                    val o = stArr.optJSONObject(i) ?: continue
                    stamps.add(
                        StampHistoryRow(
                            rowId = o.optString("rowId", ""),
                            dayText = o.optString("dayText", ""),
                            timeText = o.optString("timeText", ""),
                            directionText = o.optString("directionText", ""),
                            isIn = o.optBoolean("isIn", false),
                            typeText = o.optString("typeText", "")
                        )
                    )
                }
            }

            StampingPageState(
                shiftTimes = root.optString("shiftTimes", ""),
                shiftWorkplace = root.optString("shiftWorkplace", ""),
                shiftDetails = root.optString("shiftDetails", ""),
                nextDirection = root.optString("nextDirection", ""),
                punchButtonText = root.optString("punchButtonText", ""),
                defaultReasonCode = root.optInt("defaultReasonCode", 0),
                reasonCodes = reasonCodes,
                latestStamps = stamps,
                hasMoreStamps = root.optBoolean("hasMoreStamps", false),
                currentTake = root.optInt("currentTake", 6),
                verificationToken = "",
                saveStampUrl = root.optString("saveStampUrl", "/WorktimeStamping/SaveStamp"),
                validateStampSaveUrl = root.optString("validateStampSaveUrl", "/WorktimeStamping/ValidateStampSave"),
                getMoreStampsUrl = root.optString("getMoreStampsUrl", "/WorktimeStamping/GetMoreStamps"),
                fromCache = true
            ).also { parsed ->
                cachedStampingState = parsed
                cachedStampingModMs = modMs
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun requestsCacheFile(context: Context, filter: String): File {
        val safe = ShiftDomainUtils.normalizeRequestFilter(filter)
        return File(context.cacheDir, "vv_requests_$safe.json")
    }

    fun saveCachedRequestsJson(
        context: Context,
        filter: String,
        json: String,
        parsedItems: List<PersonRequestItem>? = null
    ) {
        val safe = ShiftDomainUtils.normalizeRequestFilter(filter)
        val file = requestsCacheFile(context, safe)
        writeFileAtomically(file, json)
        synchronized(requestsMemLock) {
            if (parsedItems != null) {
                cachedRequestsByFilter[safe] = CachedRequestsEntry(
                    modMs = file.lastModified(),
                    fileLen = file.length(),
                    items = parsedItems.toList()
                )
            } else {
                cachedRequestsByFilter.remove(safe)
            }
            requestsCacheVersion++
        }
    }

    fun loadCachedRequests(context: Context, filter: String): List<PersonRequestItem>? {
        return try {
            val safe = ShiftDomainUtils.normalizeRequestFilter(filter)
            val file = requestsCacheFile(context, safe)
            if (!file.exists()) {
                synchronized(requestsMemLock) {
                    cachedRequestsByFilter.remove(safe)
                }
                return null
            }
            val modMs = file.lastModified()
            val fileLen = file.length()
            synchronized(requestsMemLock) {
                cachedRequestsByFilter[safe]?.let { mem ->
                    if (modMs > 0L && mem.modMs == modMs && mem.fileLen == fileLen) {
                        return mem.items
                    }
                }
            }
            val parsed = NumeronApiClient.parseRequestsJson(context, file.readText(Charsets.UTF_8))
            if (parsed != null) {
                synchronized(requestsMemLock) {
                    cachedRequestsByFilter[safe] = CachedRequestsEntry(modMs, fileLen, parsed)
                }
            }
            parsed
        } catch (_: Exception) {
            null
        }
    }

    private fun monthCacheFile(context: Context, year: Int, month: Int): File {
        return File(context.cacheDir, "vv_month_${year}_${month}.json")
    }

    fun saveMonthDisplayCache(context: Context, data: MonthDisplayData) {
        try {
            val root = JSONObject().apply {
                put("year", data.year)
                put("month", data.month)
                put("savedAt", System.currentTimeMillis())
            }
            val daysArr = JSONArray()
            for ((date, day) in data.days) {
                val dObj = JSONObject().apply {
                    put("date", date.toString())
                    put("hasCommentCircle", day.hasCommentCircle)
                }
                val shiftsArr = JSONArray()
                for (s in day.shifts) {
                    shiftsArr.put(
                        JSONObject().apply {
                            put("startText", s.startText)
                            put("endText", s.endText)
                            put("startMinutes", s.startMinutes)
                            put("endMinutes", s.endMinutes)
                            put("location", s.location)
                            put("shiftName", s.shiftName)
                            put("role", s.role)
                            put("rawTitle", s.rawTitle)
                        }
                    )
                }
                dObj.put("shifts", shiftsArr)

                val absArr = JSONArray()
                for (a in day.absences) {
                    absArr.put(
                        JSONObject().apply {
                            put("title", a.title)
                            put("kind", a.kind)
                            put("spanDays", a.spanDays)
                        }
                    )
                }
                dObj.put("absences", absArr)

                val reqArr = JSONArray()
                for (r in day.requests) {
                    reqArr.put(r.title)
                }
                dObj.put("requests", reqArr)

                daysArr.put(dObj)
            }
            root.put("days", daysArr)
            writeFileAtomically(monthCacheFile(context, data.year, data.month), root.toString())
        } catch (_: Exception) {
        }
    }

    fun loadMonthDisplayCache(context: Context, year: Int, month: Int): MonthDisplayData? {
        return try {
            val file = monthCacheFile(context, year, month)
            if (!file.exists()) return null
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val daysArr = root.optJSONArray("days") ?: return null
            val map = mutableMapOf<LocalDate, CalendarDisplayDay>()

            for (i in 0 until daysArr.length()) {
                val dObj = daysArr.optJSONObject(i) ?: continue
                val date = try {
                    LocalDate.parse(dObj.optString("date", ""))
                } catch (_: Exception) {
                    continue
                }
                val hasCircle = dObj.optBoolean("hasCommentCircle", false)

                val shifts = mutableListOf<CalendarDisplayShift>()
                val sArr = dObj.optJSONArray("shifts")
                if (sArr != null) {
                    for (j in 0 until sArr.length()) {
                        val s = sArr.optJSONObject(j) ?: continue
                        shifts.add(
                            CalendarDisplayShift(
                                startText = s.optString("startText", ""),
                                endText = s.optString("endText", ""),
                                startMinutes = s.optInt("startMinutes", 0),
                                endMinutes = s.optInt("endMinutes", 0),
                                location = s.optString("location", ""),
                                shiftName = s.optString("shiftName", ""),
                                role = s.optString("role", ""),
                                rawTitle = s.optString("rawTitle", "")
                            )
                        )
                    }
                }

                val absences = mutableListOf<CalendarDisplayAbsence>()
                val aArr = dObj.optJSONArray("absences")
                if (aArr != null) {
                    for (j in 0 until aArr.length()) {
                        val a = aArr.optJSONObject(j) ?: continue
                        absences.add(
                            CalendarDisplayAbsence(
                                title = a.optString("title", ""),
                                kind = a.optString("kind", "other"),
                                spanDays = a.optInt("spanDays", 1)
                            )
                        )
                    }
                }

                val requests = mutableListOf<CalendarDisplayRequest>()
                val rArr = dObj.optJSONArray("requests")
                if (rArr != null) {
                    for (j in 0 until rArr.length()) {
                        val t = rArr.optString(j, "")
                        if (t.isNotEmpty()) requests.add(CalendarDisplayRequest(t))
                    }
                }

                map[date] = CalendarDisplayDay(
                    date = date,
                    shifts = shifts,
                    absences = absences,
                    requests = requests,
                    hasCommentCircle = hasCircle
                )
            }
            MonthDisplayData(year = year, month = month, days = map)
        } catch (_: Exception) {
            null
        }
    }

    fun buildMonthDisplayFromCachedShifts(
        shifts: List<WorkShift>,
        year: Int,
        month: Int
    ): MonthDisplayData? {
        val targetYm = YearMonth.of(year, month)
        val firstDay = targetYm.atDay(1)
        val lastDay = targetYm.atEndOfMonth()

        val shiftsByDate = mutableMapOf<LocalDate, MutableList<CalendarDisplayShift>>()
        val absencesByDate = mutableMapOf<LocalDate, MutableList<CalendarDisplayAbsence>>()
        var matchedAny = false

        for (shift in shifts) {
            if (shift.isAllDayLeave) {
                var d = shift.start.toLocalDate()
                val endExcl = shift.end.toLocalDate()
                val kind = when {
                    shift.title.contains("sairaus", true) || shift.title.contains("hoitovapaa", true) -> "sick"
                    shift.title.contains("loma", true) || shift.title.contains("säästövapaa", true) -> "vacation"
                    else -> "other"
                }
                while (d.isBefore(endExcl)) {
                    if (!d.isBefore(firstDay) && !d.isAfter(lastDay)) {
                        matchedAny = true
                        val list = absencesByDate.getOrPut(d) { mutableListOf() }
                        if (list.none { it.title.equals(shift.title, true) }) {
                            list.add(CalendarDisplayAbsence(shift.title, kind, 1))
                        }
                    }
                    d = d.plusDays(1)
                }
            } else {
                val d = shift.start.toLocalDate()
                if (!d.isBefore(firstDay) && !d.isAfter(lastDay)) {
                    matchedAny = true
                    val startText = String.format(Locale.US, "%d:%02d", shift.start.hour, shift.start.minute)
                    val endText = String.format(Locale.US, "%d:%02d", shift.end.hour, shift.end.minute)
                    val startMin = shift.start.hour * 60 + shift.start.minute
                    val endMin = shift.end.hour * 60 + shift.end.minute
                    val list = shiftsByDate.getOrPut(d) { mutableListOf() }
                    list.add(
                        CalendarDisplayShift(
                            startText = startText,
                            endText = endText,
                            startMinutes = startMin,
                            endMinutes = endMin,
                            location = shift.location,
                            shiftName = shift.title.takeUnless { it.equals("Työvuoro", true) }.orEmpty(),
                            role = shift.description.lineSequence().firstOrNull().orEmpty(),
                            rawTitle = shift.title
                        )
                    )
                }
            }
        }

        if (!matchedAny) return null
        val allDates = (shiftsByDate.keys + absencesByDate.keys)
        val dayMap = mutableMapOf<LocalDate, CalendarDisplayDay>()
        for (d in allDates) {
            dayMap[d] = CalendarDisplayDay(
                date = d,
                shifts = shiftsByDate[d].orEmpty(),
                absences = absencesByDate[d].orEmpty(),
                requests = emptyList(),
                hasCommentCircle = false
            )
        }
        return MonthDisplayData(year = year, month = month, days = dayMap)
    }

    private fun bulletinsCacheFile(context: Context): File =
        File(context.cacheDir, "vv_bulletins.json")

    private fun parseDeadlinesPrefsJson(raw: String): List<PeriodRequestDeadline> {
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<PeriodRequestDeadline>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val start = try { LocalDate.parse(o.optString("start", "")) } catch (_: Exception) { continue }
                val end = try { LocalDate.parse(o.optString("end", "")) } catch (_: Exception) { continue }
                val dl = try { LocalDate.parse(o.optString("deadline", "")) } catch (_: Exception) { continue }
                val label = o.optString("label", "")
                list.add(PeriodRequestDeadline(start, end, dl, label))
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun serializeDeadlinesPrefsJson(list: List<PeriodRequestDeadline>): String {
        val arr = JSONArray()
        for (d in list) {
            arr.put(
                JSONObject().apply {
                    put("start", d.periodStart.toString())
                    put("end", d.periodEnd.toString())
                    put("deadline", d.deadlineDate.toString())
                    put("label", d.periodLabel)
                }
            )
        }
        return arr.toString()
    }

    private fun mergeAndSaveRequestDeadlines(context: Context, parsed: List<PeriodRequestDeadline>) {
        val appCtx = context.applicationContext
        val cutoff = LocalDate.now().minusDays(14)
        synchronized(deadlinesLock) {
            if (!deadlinesLoaded) {
                val raw = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_BULLETIN_DEADLINES, "")
                    .orEmpty()
                cachedDeadlinesList = parseDeadlinesPrefsJson(raw)
                deadlinesLoaded = true
            }
            val map = LinkedHashMap<LocalDate, PeriodRequestDeadline>()
            for (existing in cachedDeadlinesList) {
                if (!existing.periodEnd.isBefore(cutoff)) {
                    map[existing.periodStart] = existing
                }
            }
            for (fresh in parsed) {
                if (!fresh.periodEnd.isBefore(cutoff)) {
                    map[fresh.periodStart] = fresh
                }
            }
            val merged = map.values.sortedBy { it.periodStart }
            if (merged != cachedDeadlinesList) {
                cachedDeadlinesList = merged
                requestDeadlinesVersion++
                appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_BULLETIN_DEADLINES, serializeDeadlinesPrefsJson(merged))
                    .apply()
            }
        }
    }

    fun loadKnownRequestDeadlines(context: Context): List<PeriodRequestDeadline> {
        if (deadlinesLoaded) return cachedDeadlinesList
        val appCtx = context.applicationContext
        synchronized(deadlinesLock) {
            if (deadlinesLoaded) return cachedDeadlinesList
            val raw = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_BULLETIN_DEADLINES, "")
                .orEmpty()
            val cutoff = LocalDate.now().minusDays(14)
            var list = parseDeadlinesPrefsJson(raw).filter { !it.periodEnd.isBefore(cutoff) }
            if (list.isEmpty()) {
                val cachedBuls = loadCachedBulletins(appCtx).orEmpty()
                val fromBuls = ShiftDomainUtils.parseRequestDeadlinesFromBulletins(cachedBuls)
                    .filter { !it.periodEnd.isBefore(cutoff) }
                if (fromBuls.isNotEmpty()) {
                    list = fromBuls
                    appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putString(KEY_BULLETIN_DEADLINES, serializeDeadlinesPrefsJson(list))
                        .apply()
                }
            }
            cachedDeadlinesList = list
            deadlinesLoaded = true
            return list
        }
    }

    fun saveCachedBulletins(context: Context, items: List<BulletinItem>) {
        try {
            val arr = JSONArray()
            for (item in items) {
                arr.put(
                    JSONObject().apply {
                        put("title", item.title)
                        put("dateText", item.dateText)
                        put("htmlBody", item.htmlBody)
                    }
                )
            }
            val file = bulletinsCacheFile(context)
            writeFileAtomically(file, arr.toString())
            cachedBulletinsList = items.toList()
            cachedBulletinsModMs = file.lastModified()
            cachedBulletinsFileLen = file.length()
            mergeAndSaveRequestDeadlines(
                context,
                ShiftDomainUtils.parseRequestDeadlinesFromBulletins(items)
            )
        } catch (_: Exception) {
        }
    }

    fun loadCachedBulletins(context: Context): List<BulletinItem>? {
        return try {
            val file = bulletinsCacheFile(context)
            if (!file.exists()) {
                cachedBulletinsList = null
                cachedBulletinsModMs = -1L
                cachedBulletinsFileLen = -1L
                return null
            }
            val modMs = file.lastModified()
            val fileLen = file.length()
            val mem = cachedBulletinsList
            if (mem != null && modMs > 0L && modMs == cachedBulletinsModMs && fileLen == cachedBulletinsFileLen) {
                return mem
            }
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            val list = ArrayList<BulletinItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = o.optString("title", "").trim()
                val dateText = o.optString("dateText", "").trim()
                val htmlBody = o.optString("htmlBody", "").trim()
                if (title.isNotEmpty() || htmlBody.isNotEmpty()) {
                    list.add(BulletinItem(title, dateText, htmlBody))
                }
            }
            cachedBulletinsList = list
            cachedBulletinsModMs = modMs
            cachedBulletinsFileLen = fileLen
            list
        } catch (_: Exception) {
            null
        }
    }

    fun getStampingCacheSavedAtMs(context: Context): Long {
        val file = stampingCacheFile(context)
        return if (file.exists()) file.lastModified() else 0L
    }

    fun getRequestsCacheSavedAtMs(context: Context, filter: String): Long {
        val file = requestsCacheFile(context, filter)
        return if (file.exists()) file.lastModified() else 0L
    }

    fun getMonthCacheSavedAtMs(context: Context, year: Int, month: Int): Long {
        val file = monthCacheFile(context, year, month)
        return if (file.exists()) file.lastModified() else 0L
    }
}
