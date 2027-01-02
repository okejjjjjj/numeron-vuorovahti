package fi.numeron.vuorovahti

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

internal object NumeronCacheStore {

    private data class CachedRequestsEntry(
        val modMs: Long,
        val fileLen: Long,
        val items: List<PersonRequestItem>
    )

    private data class CachedMonthEntry(
        val modMs: Long,
        val fileLen: Long,
        val data: MonthDisplayData
    )

    private const val MAX_MEMORY_MONTHS = 24
    private val monthMemLock = Any()
    private val cachedMonthsByKey = LinkedHashMap<String, CachedMonthEntry>(24, 0.75f, true)
    @Volatile
    var monthCacheVersion: Long = 0L
        private set

    private val requestsMemLock = Any()
    private val cachedRequestsByFilter = HashMap<String, CachedRequestsEntry>()
    @Volatile
    private var cachedStampingModMs: Long = -1L
    @Volatile
    private var cachedStampingState: StampingPageState? = null
    private const val STAMP_ARCHIVE_FILE_NAME = "vv_stamp_archive.json"
    private const val MAX_ARCHIVED_STAMP_ROWS = 2500
    private val stampArchiveLock = Any()
    @Volatile
    private var cachedStampArchiveModMs: Long = -1L
    @Volatile
    private var cachedStampArchiveRows: List<StampHistoryRow>? = null
    private val deadlinesLock = Any()
    @Volatile
    private var cachedBulletinsModMs: Long = -1L
    @Volatile
    private var cachedBulletinsFileLen: Long = -1L
    @Volatile
    private var cachedBulletinsList: List<BulletinItem>? = null
    @Volatile
    private var cachedDeadlinesSource: List<BulletinItem>? = null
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
        synchronized(stampArchiveLock) {
            cachedStampArchiveRows = null
            cachedStampArchiveModMs = -1L
        }
        cachedBulletinsList = null
        cachedBulletinsModMs = -1L
        cachedBulletinsFileLen = -1L
        cachedNumeronComments = null
        synchronized(deadlinesLock) {
            cachedDeadlinesSource = null
            cachedDeadlinesList = emptyList()
            deadlinesPreloaded = false
            requestDeadlinesVersion++
        }
        synchronized(requestsMemLock) {
            cachedRequestsByFilter.clear()
            requestsCacheVersion++
        }
        synchronized(monthMemLock) {
            cachedMonthsByKey.clear()
            monthCacheVersion++
        }
        HolidayMedalHelper.invalidateCache()
    }

    fun clearLanguageDependentDiskCaches(context: Context) {
        clearMemoryCaches()
        try {
            val cacheDir = context.applicationContext.cacheDir ?: return
            cacheDir.listFiles()?.forEach { f ->
                if (!f.isFile) return@forEach
                val n = f.name
                if (n == "vv_stamping_state.json" ||
                    n.startsWith("vv_requests_") ||
                    n.startsWith("vv_month_")
                ) {
                    try { f.delete() } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {
        }
    }

    fun clearAccountDiskCaches(context: Context) {
        clearLanguageDependentDiskCaches(context)
        clearStampArchive(context)
        try {
            bulletinsCacheFile(context).delete()
        } catch (_: Exception) {
        }
        try {
            numeronCommentsCacheFile(context).delete()
        } catch (_: Exception) {
        }
    }

    private fun writeFileAtomically(file: File, content: String) {
        ShiftDomainUtils.writeFileAtomically(file, content)
    }

    private fun stampingCacheFile(context: Context): File = File(context.cacheDir, "vv_stamping_state.json")

    internal fun normalizeStampRowDayTextPure(
        row: StampHistoryRow,
        referenceDate: LocalDate = LocalDate.now()
    ): StampHistoryRow {
        val dayClean = row.dayText.trim().lowercase()
        val resolvedDate = when (dayClean) {
            "tänään", "today", "idag" -> referenceDate
            "eilen", "yesterday", "igår" -> referenceDate.minusDays(1)
            else -> return row
        }
        return row.copy(dayText = resolvedDate.format(ShiftDomainUtils.FMT_DATE_PADDED))
    }

    fun saveCachedStampingState(context: Context, state: StampingPageState) {
        try {
            val today = LocalDate.now()
            val normalizedStamps = state.latestStamps.map { normalizeStampRowDayTextPure(it, today) }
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
            for (row in normalizedStamps) {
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
            cachedStampingState = state.copy(
                latestStamps = normalizedStamps,
                fromCache = true,
                verificationToken = ""
            )
            cachedStampingModMs = file.lastModified()
            if (!DemoModeHelper.isDemoEnabled(context) && normalizedStamps.isNotEmpty()) {
                mergeStampRowsIntoArchive(context, normalizedStamps)
            }
        } catch (_: Exception) {
        }
    }

    private fun stampArchiveFile(context: Context): File =
        File(context.applicationContext.filesDir, STAMP_ARCHIVE_FILE_NAME)

    internal fun mergeStampHistoryRowsPure(
        existing: List<StampHistoryRow>,
        incoming: List<StampHistoryRow>,
        maxRows: Int = MAX_ARCHIVED_STAMP_ROWS,
        referenceDate: LocalDate = LocalDate.now()
    ): List<StampHistoryRow> {
        fun normalizeRow(row: StampHistoryRow): Pair<StampHistoryRow, String>? {
            val dt = ShiftDomainUtils.parseStampRowDateTime(row, referenceDate) ?: return null
            val normDay = dt.toLocalDate().format(ShiftDomainUtils.FMT_DATE_PADDED)
            val normTime = dt.toLocalTime().format(ShiftDomainUtils.FMT_TIME)
            val norm = row.copy(
                dayText = normDay,
                timeText = normTime,
                directionText = if (row.isIn) "IN" else "OUT"
            )
            val sortKey = dt.toString()
            return norm to sortKey
        }

        val byKey = LinkedHashMap<String, Pair<StampHistoryRow, String>>(existing.size + incoming.size)
        val idToKey = HashMap<String, String>()

        fun upsert(row: StampHistoryRow) {
            val (norm, sortKey) = normalizeRow(row) ?: return
            val cleanId = norm.rowId.trim().takeIf { it.isNotEmpty() && it != "0" }
            val contentKey = "${norm.dayText}|${norm.timeText}|${norm.isIn}"
            val key = if (cleanId != null) {
                idToKey[cleanId]?.let { prevKey ->
                    if (prevKey != "id:$cleanId") byKey.remove(prevKey)
                }
                byKey.remove("dt:$contentKey")
                idToKey[cleanId] = "id:$cleanId"
                "id:$cleanId"
            } else {
                val dupByContent = byKey.entries.firstOrNull { (_, pair) ->
                    val r = pair.first
                    r.dayText == norm.dayText && r.timeText == norm.timeText && r.isIn == norm.isIn
                }?.key
                dupByContent ?: "dt:$contentKey"
            }
            byKey[key] = norm to sortKey
        }

        for (r in existing) upsert(r)
        for (r in incoming) upsert(r)

        return byKey.values
            .sortedByDescending { it.second }
            .take(maxRows.coerceAtLeast(1))
            .map { it.first }
    }

    fun loadArchivedStampRows(context: Context): List<StampHistoryRow> {
        return synchronized(stampArchiveLock) {
            try {
                val file = stampArchiveFile(context)
                if (!file.exists()) {
                    cachedStampArchiveRows = emptyList()
                    cachedStampArchiveModMs = -1L
                    return@synchronized emptyList()
                }
                val modMs = file.lastModified()
                val mem = cachedStampArchiveRows
                if (mem != null && modMs == cachedStampArchiveModMs && modMs > 0L) {
                    return@synchronized mem
                }
                val root = JSONObject(file.readText(Charsets.UTF_8))
                val arr = root.optJSONArray("stamps") ?: return@synchronized emptyList()
                val out = ArrayList<StampHistoryRow>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val dayText = o.optString("d", "")
                    val timeText = o.optString("t", "")
                    if (dayText.isBlank() || timeText.isBlank()) continue
                    val isIn = o.optBoolean("in", false)
                    out.add(
                        StampHistoryRow(
                            rowId = o.optString("id", ""),
                            dayText = dayText,
                            timeText = timeText,
                            directionText = if (isIn) "IN" else "OUT",
                            isIn = isIn,
                            typeText = o.optString("tp", "")
                        )
                    )
                }
                cachedStampArchiveRows = out
                cachedStampArchiveModMs = modMs
                out
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    private fun writeStampArchiveLocked(context: Context, rows: List<StampHistoryRow>) {
        val arr = JSONArray()
        for (r in rows) {
            arr.put(JSONObject().apply {
                if (r.rowId.isNotBlank()) put("id", r.rowId)
                put("d", r.dayText)
                put("t", r.timeText)
                put("in", r.isIn)
                if (r.typeText.isNotBlank()) put("tp", r.typeText)
            })
        }
        val root = JSONObject().apply {
            put("version", 1)
            put("stamps", arr)
        }
        val file = stampArchiveFile(context)
        writeFileAtomically(file, root.toString())
        cachedStampArchiveRows = rows
        cachedStampArchiveModMs = file.lastModified()
    }

    fun mergeStampRowsIntoArchive(context: Context, incomingRows: List<StampHistoryRow>) {
        if (incomingRows.isEmpty()) return
        synchronized(stampArchiveLock) {
            try {
                val existing = loadArchivedStampRows(context)
                val merged = mergeStampHistoryRowsPure(existing, incomingRows)
                if (merged == existing) return
                writeStampArchiveLocked(context, merged)
            } catch (_: Exception) {
            }
        }
    }

    fun removeStampFromArchive(context: Context, stampId: Long) {
        if (stampId <= 0L) return
        val targetId = stampId.toString()
        synchronized(stampArchiveLock) {
            try {
                val existing = loadArchivedStampRows(context)
                if (existing.isEmpty()) return
                val filtered = existing.filterNot { it.rowId.trim() == targetId }
                if (filtered.size == existing.size) return
                writeStampArchiveLocked(context, filtered)
            } catch (_: Exception) {
            }
        }
    }

    fun loadStampHistoryForAccuracy(context: Context): List<StampHistoryRow> {
        val archived = loadArchivedStampRows(context)
        val latest = loadCachedStampingState(context)?.latestStamps.orEmpty()
        if (latest.isEmpty()) return archived
        val savedAtMs = getStampingCacheSavedAtMs(context)
        val refDate = if (savedAtMs > 0L) {
            Instant.ofEpochMilli(savedAtMs).atZone(ZoneId.systemDefault()).toLocalDate()
        } else {
            LocalDate.now()
        }
        return mergeStampHistoryRowsPure(archived, latest, referenceDate = refDate)
    }

    fun exportStampArchiveJson(context: Context): JSONObject {
        val rows = loadArchivedStampRows(context)
        val arr = JSONArray()
        for (r in rows) {
            arr.put(JSONObject().apply {
                if (r.rowId.isNotBlank()) put("id", r.rowId)
                put("d", r.dayText)
                put("t", r.timeText)
                put("in", r.isIn)
                if (r.typeText.isNotBlank()) put("tp", r.typeText)
            })
        }
        return JSONObject().apply {
            put("version", 1)
            put("stamps", arr)
        }
    }

    fun importStampArchiveJson(context: Context, root: JSONObject?): Int {
        if (root == null) return 0
        val arr = root.optJSONArray("stamps") ?: return 0
        val incoming = ArrayList<StampHistoryRow>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val dayText = o.optString("d", "")
            val timeText = o.optString("t", "")
            if (dayText.isBlank() || timeText.isBlank()) continue
            val isIn = o.optBoolean("in", false)
            incoming.add(
                StampHistoryRow(
                    rowId = o.optString("id", ""),
                    dayText = dayText,
                    timeText = timeText,
                    directionText = if (isIn) "IN" else "OUT",
                    isIn = isIn,
                    typeText = o.optString("tp", "")
                )
            )
        }
        if (incoming.isEmpty()) return 0
        return synchronized(stampArchiveLock) {
            try {
                val existing = loadArchivedStampRows(context)
                val merged = mergeStampHistoryRowsPure(existing, incoming)
                if (merged != existing) {
                    writeStampArchiveLocked(context, merged)
                }
                incoming.size
            } catch (_: Exception) {
                0
            }
        }
    }

    fun clearStampArchive(context: Context) {
        synchronized(stampArchiveLock) {
            cachedStampArchiveRows = null
            cachedStampArchiveModMs = -1L
            try {
                stampArchiveFile(context).delete()
            } catch (_: Exception) {
            }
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

            val savedAtMs = root.optLong("savedAt", 0L).takeIf { it > 0L } ?: modMs
            val cacheRefDate = if (savedAtMs > 0L) {
                Instant.ofEpochMilli(savedAtMs).atZone(ZoneId.systemDefault()).toLocalDate()
            } else {
                LocalDate.now()
            }
            val stamps = mutableListOf<StampHistoryRow>()
            val stArr = root.optJSONArray("latestStamps")
            if (stArr != null) {
                for (i in 0 until stArr.length()) {
                    val o = stArr.optJSONObject(i) ?: continue
                    val rawRow = StampHistoryRow(
                        rowId = o.optString("rowId", ""),
                        dayText = o.optString("dayText", ""),
                        timeText = o.optString("timeText", ""),
                        directionText = o.optString("directionText", ""),
                        isIn = o.optBoolean("isIn", false),
                        typeText = o.optString("typeText", "")
                    )
                    stamps.add(normalizeStampRowDayTextPure(rawRow, cacheRefDate))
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
            val parsed = NumeronRequestsApi.parseRequestsJson(context, file.readText(Charsets.UTF_8))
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
            val file = monthCacheFile(context, data.year, data.month)
            writeFileAtomically(file, root.toString())
            val key = "${data.year}-${data.month}"
            synchronized(monthMemLock) {
                cachedMonthsByKey[key] = CachedMonthEntry(file.lastModified(), file.length(), data)
                while (cachedMonthsByKey.size > MAX_MEMORY_MONTHS) {
                    val oldest = cachedMonthsByKey.keys.firstOrNull() ?: break
                    cachedMonthsByKey.remove(oldest)
                }
                monthCacheVersion++
            }
            YearlyArchiveStore.archiveMonth(context, data, onlyCompletedPast = true)
            HolidayMedalHelper.invalidateCache()
            AppAnnouncementsHelper.invalidatePastMonthsCache()
        } catch (_: Exception) {
        }
    }

    fun loadMonthDisplayCache(context: Context, year: Int, month: Int): MonthDisplayData? {
        return try {
            val key = "$year-$month"
            val file = monthCacheFile(context, year, month)
            if (!file.exists()) {
                synchronized(monthMemLock) { cachedMonthsByKey.remove(key) }
                return null
            }
            val modMs = file.lastModified()
            val fileLen = file.length()
            synchronized(monthMemLock) {
                cachedMonthsByKey[key]?.let { mem ->
                    if (modMs > 0L && mem.modMs == modMs && mem.fileLen == fileLen) {
                        return mem.data
                    }
                }
            }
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
                                location = s.optString("location", "").let { loc ->
                                    if (ShiftDomainUtils.isGenericShiftPlaceholder(loc)) "" else loc
                                },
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
            val parsed = MonthDisplayData(year = year, month = month, days = map)
            synchronized(monthMemLock) {
                cachedMonthsByKey[key] = CachedMonthEntry(modMs, fileLen, parsed)
                while (cachedMonthsByKey.size > MAX_MEMORY_MONTHS) {
                    val oldest = cachedMonthsByKey.keys.firstOrNull() ?: break
                    cachedMonthsByKey.remove(oldest)
                }
            }
            parsed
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
                val kind = ShiftDomainUtils.classifyAbsenceKind(shift.title)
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

    @Volatile
    private var deadlinesPreloaded: Boolean = false

    fun getMemoryCachedBulletinDeadlines(): List<PeriodRequestDeadline>? = synchronized(deadlinesLock) {
        if (deadlinesPreloaded) cachedDeadlinesList else null
    }

    fun getCurrentBulletinDeadlines(context: Context): List<PeriodRequestDeadline> {
        val bulletins = loadCachedBulletins(context)
        if (bulletins == null) {
            synchronized(deadlinesLock) {
                cachedDeadlinesSource = null
                cachedDeadlinesList = emptyList()
                deadlinesPreloaded = true
            }
            return emptyList()
        }
        synchronized(deadlinesLock) {
            if (cachedDeadlinesSource === bulletins && deadlinesPreloaded) {
                return cachedDeadlinesList
            }
            val parsed = ShiftDomainUtils.parseRequestDeadlinesFromBulletins(bulletins)
            cachedDeadlinesSource = bulletins
            cachedDeadlinesList = parsed
            deadlinesPreloaded = true
            return parsed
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
            val snapshot = items.toList()
            cachedBulletinsList = snapshot
            cachedBulletinsModMs = file.lastModified()
            cachedBulletinsFileLen = file.length()
                val parsedDeadlines = ShiftDomainUtils.parseRequestDeadlinesFromBulletins(snapshot)
            synchronized(deadlinesLock) {
                cachedDeadlinesSource = snapshot
                cachedDeadlinesList = parsedDeadlines
                deadlinesPreloaded = true
                requestDeadlinesVersion++
            }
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
            synchronized(deadlinesLock) {
                cachedDeadlinesSource = null
                requestDeadlinesVersion++
            }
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

    private fun numeronCommentsCacheFile(context: Context): File =
        File(context.applicationContext.cacheDir, "vv_numeron_comments.json")

    fun saveNumeronComments(context: Context, entries: List<DayListEntry>) {
        if (DemoModeHelper.isDemoEnabled(context) || entries.isEmpty()) return
        try {
            val file = numeronCommentsCacheFile(context)
            val root = if (file.exists()) {
                try { JSONObject(file.readText(Charsets.UTF_8)) } catch (_: Exception) { JSONObject() }
            } else {
                JSONObject()
            }
            var changed = false
            for (e in entries) {
                val key = e.date.toString()
                val cleaned = e.comments.map { it.trim() }.filter { it.isNotEmpty() }
                if (cleaned.isNotEmpty()) {
                    val arr = JSONArray()
                    cleaned.forEach { arr.put(it) }
                    val newStr = arr.toString()
                    if (root.optJSONArray(key)?.toString() != newStr) {
                        root.put(key, arr)
                        changed = true
                    }
                } else if (root.has(key)) {
                    root.remove(key)
                    changed = true
                }
            }
            if (changed) {
                writeFileAtomically(file, root.toString())
                cachedNumeronComments = null
            }
        } catch (_: Exception) {
        }
    }

    @Volatile
    private var cachedNumeronComments: Pair<Long, Map<LocalDate, List<String>>>? = null

    fun getMemoryCachedNumeronComments(context: Context): Map<LocalDate, List<String>>? {
        if (DemoModeHelper.isDemoEnabled(context)) return emptyMap()
        return cachedNumeronComments?.second
    }

    fun preloadNumeronComments(context: Context) {
        loadNumeronComments(context)
    }

    fun loadNumeronComments(context: Context): Map<LocalDate, List<String>> {
        if (DemoModeHelper.isDemoEnabled(context)) return emptyMap()
        return try {
            val file = numeronCommentsCacheFile(context)
            if (!file.exists()) {
                cachedNumeronComments = null
                return emptyMap()
            }
            val lm = file.lastModified()
            cachedNumeronComments?.let { (cachedLm, cachedMap) ->
                if (cachedLm == lm) return cachedMap
            }
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val out = LinkedHashMap<LocalDate, List<String>>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val d = try { LocalDate.parse(k) } catch (_: Exception) { continue }
                val arr = root.optJSONArray(k) ?: continue
                val list = ArrayList<String>(arr.length())
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "").trim()
                    if (s.isNotEmpty()) list.add(s)
                }
                if (list.isNotEmpty()) out[d] = list
            }
            cachedNumeronComments = lm to out
            out
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun saveNumeronCommentStrings(context: Context, commentsByDate: Map<LocalDate, List<String>>) {
        if (DemoModeHelper.isDemoEnabled(context) || commentsByDate.isEmpty()) return
        try {
            val file = File(context.applicationContext.cacheDir, "vv_numeron_comments.json")
            val root = if (file.exists()) {
                try { JSONObject(file.readText(Charsets.UTF_8)) } catch (_: Exception) { JSONObject() }
            } else {
                JSONObject()
            }
            var changed = false
            for ((date, rawList) in commentsByDate) {
                val key = date.toString()
                val cleaned = rawList.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                if (cleaned.isNotEmpty()) {
                    val arr = JSONArray()
                    cleaned.forEach { arr.put(it) }
                    val newStr = arr.toString()
                    if (root.optJSONArray(key)?.toString() != newStr) {
                        root.put(key, arr)
                        changed = true
                    }
                }
            }
            if (changed) {
                writeFileAtomically(file, root.toString())
                cachedNumeronComments = null
            }
        } catch (_: Exception) {
        }
    }

    fun getMonthCacheSavedAtMs(context: Context, year: Int, month: Int): Long {
        val file = monthCacheFile(context, year, month)
        return if (file.exists()) file.lastModified() else 0L
    }
}
