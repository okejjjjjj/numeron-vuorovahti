package fi.numeron.vuorovahti

import android.app.Activity
import android.app.Dialog
import android.app.TimePickerDialog
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.provider.CalendarContract
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Duration
import kotlin.math.abs


enum class ChangeType {
    ADDED, MODIFIED, REMOVED
}

data class CalendarChangeItem(
    val id: String,
    val type: ChangeType,
    val calendarId: Long,
    val eventId: Long?, // Nykyisen kalenteritapahtuman ID (ADDED / MODIFIED)
    val title: String,
    val startMs: Long,
    val endMs: Long,
    val isAllDay: Boolean,
    val location: String = "",
    val description: String = "",
    // Edeltävät arvot kumoamista ja vertailua varten (MODIFIED / REMOVED)
    val prevTitle: String? = null,
    val prevStartMs: Long? = null,
    val prevEndMs: Long? = null,
    val prevIsAllDay: Boolean = false,
    val prevLocation: String? = null,
    val prevDescription: String? = null,
    val timestampMs: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("type", type.name)
        put("calendarId", calendarId)
        put("eventId", eventId ?: -1L)
        put("title", title)
        put("startMs", startMs)
        put("endMs", endMs)
        put("isAllDay", isAllDay)
        put("location", location)
        put("description", description)
        if (prevTitle != null) put("prevTitle", prevTitle)
        if (prevStartMs != null) put("prevStartMs", prevStartMs)
        if (prevEndMs != null) put("prevEndMs", prevEndMs)
        put("prevIsAllDay", prevIsAllDay)
        if (prevLocation != null) put("prevLocation", prevLocation)
        if (prevDescription != null) put("prevDescription", prevDescription)
        put("timestampMs", timestampMs)
    }

    companion object {
        fun fromJson(obj: JSONObject): CalendarChangeItem {
            val evId = obj.optLong("eventId", -1L)
            return CalendarChangeItem(
                id = obj.getString("id"),
                type = ChangeType.valueOf(obj.getString("type")),
                calendarId = obj.getLong("calendarId"),
                eventId = if (evId > 0) evId else null,
                title = obj.getString("title"),
                startMs = obj.getLong("startMs"),
                endMs = obj.getLong("endMs"),
                isAllDay = obj.getBoolean("isAllDay"),
                location = obj.optString("location", ""),
                description = obj.optString("description", ""),
                prevTitle = if (obj.has("prevTitle")) obj.getString("prevTitle") else null,
                prevStartMs = if (obj.has("prevStartMs")) obj.getLong("prevStartMs") else null,
                prevEndMs = if (obj.has("prevEndMs")) obj.getLong("prevEndMs") else null,
                prevIsAllDay = obj.optBoolean("prevIsAllDay", false),
                prevLocation = if (obj.has("prevLocation")) obj.getString("prevLocation") else null,
                prevDescription = if (obj.has("prevDescription")) obj.getString("prevDescription") else null,
                timestampMs = obj.optLong("timestampMs", System.currentTimeMillis())
            )
        }
    }
}

internal data class OpenCalendarChangeIndicators(
    val modifiedDates: Set<LocalDate> = emptySet(),
    val addedDates: Set<LocalDate> = emptySet(),
    val removedByDate: Map<LocalDate, Pair<String, String>> = emptyMap(),
    val modifiedPrevTimesByDate: Map<LocalDate, Pair<String, String>> = emptyMap(),
    val relatedMoveDates: Map<LocalDate, LocalDate> = emptyMap()
)

object CalendarChangeTracker {

    private const val KEY_CHANGES = "last_calendar_changes"
    private const val KEY_YEARLY_CHANGE_LOG = PrefKeys.YEARLY_CHANGE_LOG_V1

    private val FMT_DATE: DateTimeFormatter = ShiftDomainUtils.FMT_DATE_PADDED
    private val FMT_TIME: DateTimeFormatter = ShiftDomainUtils.FMT_TIME

    private val trackerLock = Any()

    private fun <T> runAsyncThenUi(
        context: Context,
        work: (Context) -> T,
        onResult: (T) -> Unit
    ) {
        val appCtx = context.applicationContext
        AppCoroutines.launchIo {
            val result = work(appCtx)
            withContext(Dispatchers.Main) {
                val act = context as? Activity
                if (act != null && (act.isFinishing || act.isDestroyed)) return@withContext
                onResult(result)
            }
        }
    }

    @Volatile
    private var cachedChangesRaw: String? = null
    @Volatile
    private var cachedChangesList: List<CalendarChangeItem>? = null
    @Volatile
    var version: Long = 0L
        private set

    fun preload(context: Context) {
        getLastChanges(context.applicationContext)
    }

    internal fun getOpenChangeIndicators(context: Context): OpenCalendarChangeIndicators =
        buildOpenChangeIndicatorsPure(getLastChanges(context))

    internal fun buildOpenChangeIndicatorsPure(
        changes: List<CalendarChangeItem>,
        zone: ZoneId = ZoneId.systemDefault()
    ): OpenCalendarChangeIndicators {
        if (changes.isEmpty()) return OpenCalendarChangeIndicators()
        val modified = LinkedHashSet<LocalDate>()
        val added = LinkedHashSet<LocalDate>()
        val removed = LinkedHashMap<LocalDate, Pair<String, String>>()
        val modifiedPrevTimes = LinkedHashMap<LocalDate, Pair<String, String>>()
        val addedDurByDate = LinkedHashMap<LocalDate, Triple<String, String, Int>>()
        val removedDurByDate = LinkedHashMap<LocalDate, Triple<String, String, Int>>()
        val timeFmt = ShiftDomainUtils.FMT_TIME_H_MM

        for (ch in changes) {
            if (ch.isAllDay) continue
            val sDt = Instant.ofEpochMilli(ch.startMs).atZone(zone).toLocalDateTime()
            val eDt = Instant.ofEpochMilli(ch.endMs).atZone(zone).toLocalDateTime()
            val d = sDt.toLocalDate()
            val sTxt = sDt.toLocalTime().format(timeFmt)
            val eTxt = eDt.toLocalTime().format(timeFmt)
            val durMins = Duration.between(sDt, eDt).toMinutes().toInt().coerceAtLeast(0)
            when (ch.type) {
                ChangeType.MODIFIED -> {
                    modified.add(d)
                    val ps = ch.prevStartMs
                    val pe = ch.prevEndMs
                    if (ps != null && pe != null && ps > 0L && pe > 0L) {
                        val pStart = Instant.ofEpochMilli(ps).atZone(zone).toLocalTime().format(timeFmt)
                        val pEnd = Instant.ofEpochMilli(pe).atZone(zone).toLocalTime().format(timeFmt)
                        modifiedPrevTimes[d] = pStart to pEnd
                    }
                }
                ChangeType.ADDED -> {
                    added.add(d)
                    addedDurByDate[d] = Triple(sTxt, eTxt, durMins)
                }
                ChangeType.REMOVED -> {
                    val ps = ch.prevStartMs?.takeIf { it > 0L } ?: ch.startMs
                    val pe = ch.prevEndMs?.takeIf { it > 0L } ?: ch.endMs
                    val pStartDt = Instant.ofEpochMilli(ps).atZone(zone).toLocalDateTime()
                    val pEndDt = Instant.ofEpochMilli(pe).atZone(zone).toLocalDateTime()
                    val pDate = pStartDt.toLocalDate()
                    val pStartTxt = pStartDt.toLocalTime().format(timeFmt)
                    val pEndTxt = pEndDt.toLocalTime().format(timeFmt)
                    val pDur = Duration.between(pStartDt, pEndDt).toMinutes().toInt().coerceAtLeast(0)
                    removed[pDate] = pStartTxt to pEndTxt
                    removedDurByDate[pDate] = Triple(pStartTxt, pEndTxt, pDur)
                }
            }
        }

        val related = LinkedHashMap<LocalDate, LocalDate>()
        if (removedDurByDate.isNotEmpty() && addedDurByDate.isNotEmpty()) {
            data class MoveCand(val rDate: LocalDate, val aDate: LocalDate, val prio: Int, val dist: Long)
            val cands = mutableListOf<MoveCand>()
            for ((rDate, rInfo) in removedDurByDate) {
                for ((aDate, aInfo) in addedDurByDate) {
                    if (rDate == aDate) continue
                    val dist = abs(ChronoUnit.DAYS.between(rDate, aDate))
                    if (dist > 21L) continue
                    val exactTimes = rInfo.first == aInfo.first && rInfo.second == aInfo.second
                    val sameDur = abs(rInfo.third - aInfo.third) <= 15
                    val prio = when {
                        exactTimes -> 0
                        sameDur && dist <= 7L -> 1
                        removedDurByDate.size == 1 && addedDurByDate.size == 1 -> 2
                        else -> continue
                    }
                    cands.add(MoveCand(rDate, aDate, prio, dist))
                }
            }
            cands.sortWith(compareBy<MoveCand> { it.prio }.thenBy { it.dist })
            val usedR = HashSet<LocalDate>()
            val usedA = HashSet<LocalDate>()
            for (c in cands) {
                if (c.rDate in usedR || c.aDate in usedA) continue
                related[c.rDate] = c.aDate
                related[c.aDate] = c.rDate
                usedR.add(c.rDate)
                usedA.add(c.aDate)
            }
        }

        return OpenCalendarChangeIndicators(
            modifiedDates = modified,
            addedDates = added,
            removedByDate = removed,
            modifiedPrevTimesByDate = modifiedPrevTimes,
            relatedMoveDates = related
        )
    }

    fun saveChanges(context: Context, changes: List<CalendarChangeItem>) = synchronized(trackerLock) {
        val arr = JSONArray()
        for (item in changes) {
            arr.put(item.toJson())
        }
        val serialized = arr.toString()
        context.numeronPrefs()
            .edit()
            .putString(KEY_CHANGES, serialized)
            .apply()
        cachedChangesRaw = serialized
        cachedChangesList = changes.toList()
        version++
    }

    fun getLastChanges(context: Context): List<CalendarChangeItem> = synchronized(trackerLock) {
        val raw = context.numeronPrefs()
            .getString(KEY_CHANGES, null)
        if (raw == null) {
            cachedChangesRaw = null
            cachedChangesList = emptyList()
            return@synchronized emptyList()
        }
        val mem = cachedChangesList
        if (mem != null && raw == cachedChangesRaw) {
            return@synchronized mem
        }
        val result = mutableListOf<CalendarChangeItem>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                try {
                    result.add(CalendarChangeItem.fromJson(arr.getJSONObject(i)))
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }
        val snapshot = result.toList()
        cachedChangesRaw = raw
        cachedChangesList = snapshot
        snapshot
    }

    fun mergeChanges(context: Context, newChanges: List<CalendarChangeItem>) = synchronized(trackerLock) {
        if (newChanges.isEmpty()) return@synchronized
        val existing = getLastChanges(context).toMutableList()
        for (item in newChanges) {
            if (item.eventId != null) {
                existing.removeAll { it.eventId == item.eventId }
            } else if (item.type == ChangeType.REMOVED) {
                existing.removeAll {
                    it.type == ChangeType.REMOVED &&
                        it.calendarId == item.calendarId &&
                        it.title == item.title &&
                        it.startMs == item.startMs &&
                        it.endMs == item.endMs
                }
            }
            existing.add(item)
        }
        val nowMs = System.currentTimeMillis()
        val maxAgeCutoffMs = nowMs - 30L * 24 * 60 * 60 * 1000L
        val endedCutoffMs = nowMs - 7L * 24 * 60 * 60 * 1000L
        val pruned = existing
            .filter { it.timestampMs >= maxAgeCutoffMs && it.endMs >= endedCutoffMs }
            .takeLast(50)
        saveChanges(context, pruned)
        if (!DemoModeHelper.isDemoEnabled(context)) {
            recordYearlyChangeStatsLocked(context, newChanges)
        }
    }

    private fun recordYearlyChangeStatsLocked(context: Context, items: List<CalendarChangeItem>) {
        if (items.isEmpty()) return
        try {
            val prefs = context.applicationContext.numeronPrefs()
            val root = try {
                JSONObject(prefs.getString(KEY_YEARLY_CHANGE_LOG, "{}").orEmpty().ifBlank { "{}" })
            } catch (_: Exception) {
                JSONObject()
            }
            val zone = ZoneId.systemDefault()
            var changed = false
            for (item in items) {
                if (item.isAllDay) continue
                val date = Instant.ofEpochMilli(item.startMs).atZone(zone).toLocalDate()
                val yearKey = date.year.toString()
                val yObj = root.optJSONObject(yearKey) ?: JSONObject()
                val keysArr = yObj.optJSONArray("k") ?: JSONArray()
                val existingKeys = HashSet<String>(keysArr.length() + 4)
                for (i in 0 until keysArr.length()) {
                    existingKeys.add(keysArr.optString(i))
                }
                val fp = "${item.type.name}|$date|${item.startMs}|${item.endMs}|${item.title.take(24)}"
                if (existingKeys.add(fp)) {
                    keysArr.put(fp)
                    while (keysArr.length() > 350) {
                        keysArr.remove(0)
                    }
                    when (item.type) {
                        ChangeType.ADDED -> yObj.put("a", yObj.optInt("a", 0) + 1)
                        ChangeType.MODIFIED -> yObj.put("m", yObj.optInt("m", 0) + 1)
                        ChangeType.REMOVED -> yObj.put("r", yObj.optInt("r", 0) + 1)
                    }
                    yObj.put("k", keysArr)
                    root.put(yearKey, yObj)
                    changed = true
                }
            }
            if (changed) {
                prefs.edit().putString(KEY_YEARLY_CHANGE_LOG, root.toString()).apply()
            }
        } catch (_: Exception) {
        }
    }

    fun getYearlyChangeCounts(context: Context, year: Int): Triple<Int, Int, Int> = synchronized(trackerLock) {
        var added = 0
        var modified = 0
        var removed = 0
        try {
            val raw = context.applicationContext.numeronPrefs().getString(KEY_YEARLY_CHANGE_LOG, "").orEmpty()
            if (raw.isNotBlank()) {
                val yObj = JSONObject(raw).optJSONObject(year.toString())
                if (yObj != null) {
                    added = yObj.optInt("a", 0)
                    modified = yObj.optInt("m", 0)
                    removed = yObj.optInt("r", 0)
                }
            }
        } catch (_: Exception) {
        }
        val zone = ZoneId.systemDefault()
        val live = getLastChanges(context).filter {
            !it.isAllDay && Instant.ofEpochMilli(it.startMs).atZone(zone).year == year
        }
        val liveAdded = live.count { it.type == ChangeType.ADDED }
        val liveMod = live.count { it.type == ChangeType.MODIFIED }
        val liveRem = live.count { it.type == ChangeType.REMOVED }
        Triple(maxOf(added, liveAdded), maxOf(modified, liveMod), maxOf(removed, liveRem))
    }

    fun invalidateCache() = synchronized(trackerLock) {
        cachedChangesRaw = null
        cachedChangesList = null
        version++
    }

    fun clearChanges(context: Context, clearYearlyLog: Boolean = false) = synchronized(trackerLock) {
        val editor = context.applicationContext.numeronPrefs()
            .edit()
            .remove(KEY_CHANGES)
        if (clearYearlyLog) {
            editor.remove(KEY_YEARLY_CHANGE_LOG)
        }
        editor.apply()
        cachedChangesRaw = null
        cachedChangesList = null
        version++
    }

    fun formatSummary(context: Context, changes: List<CalendarChangeItem>): String {
        if (changes.isEmpty()) return DemoModeHelper.str(context, R.string.cal_chg_none)
        val added = changes.count { it.type == ChangeType.ADDED }
        val modified = changes.count { it.type == ChangeType.MODIFIED }
        val removed = changes.count { it.type == ChangeType.REMOVED }
        val parts = mutableListOf<String>()
        if (added > 0) parts.add(DemoModeHelper.str(context, R.string.cal_chg_added_count, added))
        if (modified > 0) parts.add(DemoModeHelper.str(context, R.string.cal_chg_modified_count, modified))
        if (removed > 0) parts.add(DemoModeHelper.str(context, R.string.cal_chg_removed_count, removed))
        return parts.joinToString(", ")
    }

    private fun formatRange(context: Context, startMs: Long, endMs: Long, isAllDay: Boolean): String {
        return if (isAllDay) {
            val sDate = Instant.ofEpochMilli(startMs).atZone(ZoneOffset.UTC).toLocalDate()
            val eDate = Instant.ofEpochMilli(endMs).atZone(ZoneOffset.UTC).toLocalDate().minusDays(1)
            val allDaySuffix = DemoModeHelper.str(context, R.string.cal_chg_all_day_suffix)
            if (eDate.isAfter(sDate)) {
                "${sDate.format(FMT_DATE)} – ${eDate.format(FMT_DATE)} $allDaySuffix"
            } else {
                "${sDate.format(FMT_DATE)} $allDaySuffix"
            }
        } else {
            val zone = ZoneId.systemDefault()
            val sDt = Instant.ofEpochMilli(startMs).atZone(zone).toLocalDateTime()
            val eDt = Instant.ofEpochMilli(endMs).atZone(zone).toLocalDateTime()
            if (sDt.toLocalDate() == eDt.toLocalDate()) {
                DemoModeHelper.str(context, R.string.cal_chg_range_same_day, sDt.format(FMT_DATE), sDt.format(FMT_TIME), eDt.format(FMT_TIME))
            } else {
                DemoModeHelper.str(context, R.string.cal_chg_range_multi_day, sDt.format(FMT_DATE), sDt.format(FMT_TIME), eDt.format(FMT_DATE), eDt.format(FMT_TIME))
            }
        }
    }

    private fun extractUserNote(desc: String): String {
        return desc.substringBefore(CalendarSyncHelper.EVENT_DESCRIPTION_TAG).trim()
    }

    fun buildModificationDiffLines(context: Context, item: CalendarChangeItem): List<String> {
        if (item.type != ChangeType.MODIFIED) return emptyList()
        val diffs = mutableListOf<String>()
        val emptyLabel = DemoModeHelper.str(context, R.string.cal_chg_empty)

        val oldTitle = item.prevTitle?.trim()
        if (!oldTitle.isNullOrEmpty() && oldTitle != item.title.trim()) {
            val lbl = DemoModeHelper.str(context, R.string.cal_chg_lbl_title)
            diffs.add("$lbl: $oldTitle → ${item.title}")
        }

        val prevStart = item.prevStartMs
        val prevEnd = item.prevEndMs
        if (prevStart != null && prevEnd != null &&
            (prevStart != item.startMs || prevEnd != item.endMs || item.prevIsAllDay != item.isAllDay)
        ) {
            if (!item.prevIsAllDay && !item.isAllDay) {
                val zone = ZoneId.systemDefault()
                val oldStartDt = Instant.ofEpochMilli(prevStart).atZone(zone).toLocalDateTime()
                val oldEndDt = Instant.ofEpochMilli(prevEnd).atZone(zone).toLocalDateTime()
                val newStartDt = Instant.ofEpochMilli(item.startMs).atZone(zone).toLocalDateTime()
                val newEndDt = Instant.ofEpochMilli(item.endMs).atZone(zone).toLocalDateTime()

                val startDeltaMins = abs(Duration.between(oldStartDt, newStartDt).toMinutes())
                val endDeltaMins = abs(Duration.between(oldEndDt, newEndDt).toMinutes())
                val titleChanged = !oldTitle.isNullOrEmpty() && oldTitle != item.title.trim()
                val locChanged = item.prevLocation != null && item.prevLocation.trim() != item.location.trim()
                if (startDeltaMins <= 2L && endDeltaMins <= 2L && !titleChanged && !locChanged) {
                    return emptyList()
                }

                if (oldStartDt.toLocalDate() == newStartDt.toLocalDate() &&
                    oldEndDt.toLocalDate() == newEndDt.toLocalDate()
                ) {
                    diffs.add(
                        DemoModeHelper.str(
                            context,
                            R.string.cal_chg_diff_time,
                            newStartDt.format(FMT_DATE),
                            oldStartDt.format(FMT_TIME),
                            oldEndDt.format(FMT_TIME),
                            newStartDt.format(FMT_TIME),
                            newEndDt.format(FMT_TIME)
                        )
                    )
                } else {
                    val oldFull = formatRange(context, prevStart, prevEnd, false)
                    val newFull = formatRange(context, item.startMs, item.endMs, false)
                    val lbl = DemoModeHelper.str(context, R.string.cal_chg_lbl_schedule)
                    diffs.add("$lbl: $oldFull → $newFull")
                }
            } else {
                val oldFull = formatRange(context, prevStart, prevEnd, item.prevIsAllDay)
                val newFull = formatRange(context, item.startMs, item.endMs, item.isAllDay)
                val lbl = DemoModeHelper.str(context, R.string.cal_chg_lbl_schedule)
                diffs.add("$lbl: $oldFull → $newFull")
            }
        }

        val oldLoc = item.prevLocation?.trim()
        val newLoc = item.location.trim()
        if (oldLoc != null && oldLoc != newLoc) {
            val fromStr = oldLoc.ifEmpty { emptyLabel }
            val toStr = newLoc.ifEmpty { emptyLabel }
            val lbl = DemoModeHelper.str(context, R.string.cal_chg_lbl_location)
            diffs.add("$lbl: $fromStr → $toStr")
        }

        val prevDescRaw = item.prevDescription
        if (prevDescRaw != null) {
            val oldNote = extractUserNote(prevDescRaw)
            val newNote = extractUserNote(item.description)
            if (oldNote != newNote) {
                val fromStr = oldNote.ifEmpty { emptyLabel }
                val toStr = newNote.ifEmpty { emptyLabel }
                val lbl = DemoModeHelper.str(context, R.string.cal_chg_lbl_details)
                diffs.add("$lbl: $fromStr → $toStr")
            }
        }

        return diffs
    }

    fun formatNotificationLine(context: Context, item: CalendarChangeItem): String {
        val whenStr = formatRange(context, item.startMs, item.endMs, item.isAllDay)
        return when (item.type) {
            ChangeType.ADDED -> "+ ${item.title} ($whenStr)"
            ChangeType.REMOVED -> "- ${item.title} ($whenStr)"
            ChangeType.MODIFIED -> {
                val diffs = buildModificationDiffLines(context, item)
                if (diffs.isNotEmpty()) {
                    "~ ${item.title}: ${diffs.joinToString("; ")}"
                } else {
                    "~ ${item.title} ($whenStr)"
                }
            }
        }
    }

    fun formatChangeDisplay(context: Context, item: CalendarChangeItem): String {
        val tag = when (item.type) {
            ChangeType.ADDED -> DemoModeHelper.str(context, R.string.cal_chg_tag_added)
            ChangeType.MODIFIED -> DemoModeHelper.str(context, R.string.cal_chg_tag_modified)
            ChangeType.REMOVED -> DemoModeHelper.str(context, R.string.cal_chg_tag_removed)
        }
        val whenStr = formatRange(context, item.startMs, item.endMs, item.isAllDay)
        if (item.type == ChangeType.MODIFIED) {
            val diffs = buildModificationDiffLines(context, item)
            if (diffs.isNotEmpty()) {
                return "$tag ${item.title}\n$whenStr\n${diffs.joinToString("\n")}"
            }
        }
        return "$tag ${item.title}\n$whenStr"
    }

    private fun invalidateShiftCacheAndReschedule(context: Context) {
        CalendarSyncHelper.clearCachedShifts(context)
        CalendarSyncHelper.getTargetCalendarId(context)?.let { calId ->
            ShiftReminderScheduler.scheduleShiftReminders(context, calId)
        }
    }

    fun revertSingleChange(context: Context, item: CalendarChangeItem): Boolean {
        if (item.calendarId == -1L || DemoModeHelper.isDemoEnabled(context)) {
            return DemoModeHelper.revertDemoCalendarChange(context, item)
        }
        return try {
            val resolver = context.contentResolver
            when (item.type) {
                ChangeType.ADDED -> {
                    var removedFromCal = false
                    val eid = item.eventId
                    if (eid != null && eid > 0L) {
                        val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eid)
                        if (resolver.delete(uri, null, null) > 0) {
                            removedFromCal = true
                        }
                    }
                    if (!removedFromCal) {
                        val sel = "${CalendarContract.Events.CALENDAR_ID} = ? AND ${CalendarContract.Events.TITLE} = ? AND ${CalendarContract.Events.DTSTART} = ? AND ${CalendarContract.Events.DTEND} = ? AND ${CalendarContract.Events.DELETED} = 0"
                        val args = arrayOf(
                            item.calendarId.toString(),
                            item.title,
                            item.startMs.toString(),
                            item.endMs.toString()
                        )
                        removedFromCal = resolver.delete(CalendarContract.Events.CONTENT_URI, sel, args) > 0
                    }
                    removedFromCal
                }
                ChangeType.MODIFIED -> {
                    val prevTitle = item.prevTitle
                    val prevStart = item.prevStartMs
                    val prevEnd = item.prevEndMs
                    var restored = false
                    if (!prevTitle.isNullOrEmpty() && prevStart != null && prevEnd != null && prevStart > 0L && prevEnd > 0L) {
                        val values = ContentValues().apply {
                            put(CalendarContract.Events.TITLE, prevTitle)
                            if (item.prevLocation != null) {
                                put(CalendarContract.Events.EVENT_LOCATION, item.prevLocation)
                            }
                            if (item.prevDescription != null) {
                                put(CalendarContract.Events.DESCRIPTION, item.prevDescription)
                            }
                            put(CalendarContract.Events.DTSTART, prevStart)
                            put(CalendarContract.Events.DTEND, prevEnd)
                            put(CalendarContract.Events.ALL_DAY, if (item.prevIsAllDay) 1 else 0)
                            put(
                                CalendarContract.Events.EVENT_TIMEZONE,
                                if (item.prevIsAllDay) "UTC" else ZoneId.systemDefault().id
                            )
                        }
                        val eid = item.eventId
                        if (eid != null && eid > 0L) {
                            val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eid)
                            if (resolver.update(uri, values, null, null) > 0) {
                                restored = true
                            }
                        }
                        if (!restored) {
                            val sel = "${CalendarContract.Events.CALENDAR_ID} = ? AND ${CalendarContract.Events.TITLE} = ? AND ${CalendarContract.Events.DTSTART} = ? AND ${CalendarContract.Events.DTEND} = ? AND ${CalendarContract.Events.DELETED} = 0"
                            val args = arrayOf(
                                item.calendarId.toString(),
                                item.title,
                                item.startMs.toString(),
                                item.endMs.toString()
                            )
                            restored = resolver.update(CalendarContract.Events.CONTENT_URI, values, sel, args) > 0
                        }
                    }
                    restored
                }
                ChangeType.REMOVED -> {
                    val targetCalId = if (item.calendarId > 0L) {
                        item.calendarId
                    } else {
                        CalendarSyncHelper.getTargetCalendarId(context) ?: -1L
                    }
                    if (targetCalId > 0L) {
                        val values = ContentValues().apply {
                            put(CalendarContract.Events.CALENDAR_ID, targetCalId)
                            put(CalendarContract.Events.TITLE, item.title)
                            put(CalendarContract.Events.EVENT_LOCATION, item.location)
                            put(CalendarContract.Events.DESCRIPTION, item.description)
                            put(CalendarContract.Events.DTSTART, item.startMs)
                            put(CalendarContract.Events.DTEND, item.endMs)
                            put(CalendarContract.Events.ALL_DAY, if (item.isAllDay) 1 else 0)
                            put(
                                CalendarContract.Events.EVENT_TIMEZONE,
                                if (item.isAllDay) "UTC" else ZoneId.systemDefault().id
                            )
                        }
                        resolver.insert(CalendarContract.Events.CONTENT_URI, values) != null
                    } else {
                        false
                    }
                }
            }
        } catch (_: Exception) {
            false
        }
    }

    fun revertSingleChangeAndSave(context: Context, item: CalendarChangeItem): Boolean {
        if (!revertSingleChange(context, item)) return false
        synchronized(trackerLock) {
            val remaining = getLastChanges(context).filterNot { it.id == item.id }
            saveChanges(context, remaining)
        }
        invalidateShiftCacheAndReschedule(context)
        return true
    }

    fun revertAllChanges(context: Context): Int {
        val current = getLastChanges(context)
        val succeededIds = mutableSetOf<String>()
        for (item in current) {
            if (revertSingleChange(context, item)) {
                succeededIds.add(item.id)
            }
        }
        if (succeededIds.isNotEmpty()) {
            synchronized(trackerLock) {
                val remaining = getLastChanges(context).filterNot { it.id in succeededIds }
                saveChanges(context, remaining)
            }
            invalidateShiftCacheAndReschedule(context)
        }
        return succeededIds.size
    }

    fun updateSingleEvent(
        context: Context,
        item: CalendarChangeItem,
        newTitle: String,
        newStartMs: Long,
        newEndMs: Long,
        newIsAllDay: Boolean
    ): Boolean {
        if (item.type == ChangeType.REMOVED) return false
        return try {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(CalendarContract.Events.TITLE, newTitle)
                put(CalendarContract.Events.DTSTART, newStartMs)
                put(CalendarContract.Events.DTEND, newEndMs)
                put(CalendarContract.Events.ALL_DAY, if (newIsAllDay) 1 else 0)
                put(
                    CalendarContract.Events.EVENT_TIMEZONE,
                    if (newIsAllDay) "UTC" else ZoneId.systemDefault().id
                )
            }
            var updatedInCal = false
            val eid = item.eventId
            if (eid != null && eid > 0L) {
                val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eid)
                if (resolver.update(uri, values, null, null) > 0) {
                    updatedInCal = true
                }
            }
            if (!updatedInCal) {
                val sel = "${CalendarContract.Events.CALENDAR_ID} = ? AND ${CalendarContract.Events.TITLE} = ? AND ${CalendarContract.Events.DTSTART} = ? AND ${CalendarContract.Events.DTEND} = ? AND ${CalendarContract.Events.DELETED} = 0"
                val args = arrayOf(
                    item.calendarId.toString(),
                    item.title,
                    item.startMs.toString(),
                    item.endMs.toString()
                )
                updatedInCal = resolver.update(CalendarContract.Events.CONTENT_URI, values, sel, args) > 0
            }
            if (!updatedInCal) return false
            val updatedItem = item.copy(
                title = newTitle,
                startMs = newStartMs,
                endMs = newEndMs,
                isAllDay = newIsAllDay
            )
            synchronized(trackerLock) {
                val updatedList = getLastChanges(context).map { if (it.id == item.id) updatedItem else it }
                saveChanges(context, updatedList)
            }
            invalidateShiftCacheAndReschedule(context)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun showManageChangesDialog(context: Context, onChanged: (() -> Unit)? = null) {
        val changes = getLastChanges(context)
        val themeCardAltHex = UiStyleHelper.cardAltHex(context)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))
        val textPrimaryColor = UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context))
        val textMutedColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context))
        val positiveColor = UiStyleHelper.parseColorCached(UiStyleHelper.positiveTextHex(context))
        val negativeColor = UiStyleHelper.parseColorCached(UiStyleHelper.negativeTextHex(context))
        val (infoBg, infoBd, infoFgHex) = UiStyleHelper.infoColors(context)
        val infoFgColor = UiStyleHelper.parseColorCached(infoFgHex)
        val (_, _, negFgHex) = UiStyleHelper.negativeColors(context)
        val negFgColor = UiStyleHelper.parseColorCached(negFgHex)

        val rootLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(20), context.dp(4), context.dp(20), context.dp(8))
        }

        val allLocalOnly = changes.isNotEmpty() && changes.none { it.calendarId != 0L }

        rootLayout.addView(TextView(context).apply {
            text = DemoModeHelper.str(
                context,
                if (allLocalOnly) R.string.cal_chg_local_header else R.string.ui_2d75348a
            )
            textSize = 11.5f
            letterSpacing = 0.06f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(accentColor)
        })
        if (changes.isNotEmpty()) {
            rootLayout.addView(TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.cal_chg_summary_line, formatSummary(context, changes))
                textSize = 16.5f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(textPrimaryColor)
                setPadding(0, context.dp(3), 0, context.dp(12))
            })
        }

        var dialogRef: Dialog? = null

        if (changes.isEmpty()) {
            val emptyBox = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = UiStyleHelper.hairlineBg(context, themeCardAltHex, 14f)
                setPadding(context.dp(16), context.dp(18), context.dp(16), context.dp(18))
            }
            emptyBox.addView(TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.ui_e5a23c35)
                setTextColor(textMutedColor)
                textSize = 14f
            })
            rootLayout.addView(
                emptyBox,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = context.dp(10)
                    bottomMargin = context.dp(12)
                }
            )
        } else {
            rootLayout.addView(TextView(context).apply {
                text = DemoModeHelper.str(
                    context,
                    if (allLocalOnly) R.string.cal_chg_local_sub else R.string.ui_af7df873
                )
                setTextColor(textMutedColor)
                textSize = 12.5f
                setPadding(0, 0, 0, context.dp(10))
            })

            for (item in changes) {
                val badgeColor = when (item.type) {
                    ChangeType.ADDED -> positiveColor
                    ChangeType.MODIFIED -> accentColor
                    ChangeType.REMOVED -> negativeColor
                }

                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = UiStyleHelper.hairlineBg(context, themeCardAltHex, 14f)
                    setPadding(context.dp(14), context.dp(12), context.dp(14), context.dp(12))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        bottomMargin = context.dp(10)
                    }
                }

                card.addView(TextView(context).apply {
                    text = when (item.type) {
                        ChangeType.ADDED -> DemoModeHelper.str(context, R.string.ui_b1a186a1)
                        ChangeType.MODIFIED -> DemoModeHelper.str(context, R.string.ui_40646da0)
                        ChangeType.REMOVED -> DemoModeHelper.str(context, R.string.ui_487a5a54)
                    }
                    textSize = 10.5f
                    letterSpacing = 0.06f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(badgeColor)
                    setPadding(0, 0, 0, context.dp(4))
                })

                val bodyLines = formatChangeDisplay(context, item).substringAfter("] ").trim()
                card.addView(TextView(context).apply {
                    text = bodyLines
                    setTextColor(textPrimaryColor)
                    textSize = 13.5f
                    UiStyleHelper.applyTabularNums(this)
                })

                val btnRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, context.dp(10), 0, 0)
                }

                val btnEdit = Button(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_01d2493b)
                    isAllCaps = false
                    textSize = 13f
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.rippleHairlineBg(context, infoBg, 10f, strokeHex = infoBd)
                    setTextColor(infoFgColor)
                    setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
                    minHeight = 0
                    minimumHeight = context.dp(38)
                    layoutParams = LinearLayout.LayoutParams(0, context.dp(38), 1f).apply {
                        marginEnd = context.dp(8)
                    }
                }

                val btnRevert = Button(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_f6f20626)
                    isAllCaps = false
                    textSize = 13f
                    setTypeface(typeface, Typeface.BOLD)
                    background = UiStyleHelper.dangerOutlineButtonBg(context, 10f)
                    setTextColor(negFgColor)
                    setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
                    minHeight = 0
                    minimumHeight = context.dp(38)
                    layoutParams = LinearLayout.LayoutParams(0, context.dp(38), 1f)
                }

                val isLocalOnly = item.calendarId == 0L
                if (!isLocalOnly) {
                    if (item.type != ChangeType.REMOVED && item.calendarId > 0L) {
                        btnRow.addView(btnEdit)
                    }
                    btnRow.addView(btnRevert)
                    card.addView(btnRow)
                }
                rootLayout.addView(card)

                btnEdit.setOnClickListener {
                    showEditEventDialog(context, item) {
                        dialogRef?.dismiss()
                        onChanged?.invoke()
                        showManageChangesDialog(context, onChanged)
                    }
                }
                btnRevert.setOnClickListener {
                    btnRevert.isEnabled = false
                    runAsyncThenUi(
                        context = context,
                        work = { appCtx -> revertSingleChangeAndSave(appCtx, item) },
                        onResult = { ok ->
                            val appCtx = context.applicationContext
                            if (ok) {
                                Toast.makeText(
                                    appCtx,
                                    DemoModeHelper.str(appCtx, R.string.cal_chg_reverted_single, item.title),
                                    Toast.LENGTH_SHORT
                                ).show()
                                if (dialogRef?.isShowing == true) {
                                    dialogRef?.dismiss()
                                }
                                onChanged?.invoke()
                                showManageChangesDialog(context, onChanged)
                            } else {
                                btnRevert.isEnabled = true
                                Toast.makeText(
                                    appCtx,
                                    DemoModeHelper.str(context, R.string.ui_e90cb6ae),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    )
                }
            }
        }

        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, context.dp(4), 0, 0)
        }

        if (changes.any { it.calendarId != 0L }) {
            val btnRevertAll = Button(context).apply {
                text = DemoModeHelper.str(context, R.string.cal_chg_revert_all_btn, changes.size)
                isAllCaps = false
                textSize = 13f
                setTypeface(typeface, Typeface.BOLD)
                background = UiStyleHelper.dangerOutlineButtonBg(context, 12f)
                setTextColor(negFgColor)
                setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
                setOnClickListener {
                    isEnabled = false
                    runAsyncThenUi(
                        context = context,
                        work = { appCtx -> revertAllChanges(appCtx) },
                        onResult = { reverted ->
                            Toast.makeText(
                                context.applicationContext,
                                DemoModeHelper.str(context.applicationContext, R.string.cal_chg_reverted_count, reverted),
                                Toast.LENGTH_LONG
                            ).show()
                            if (dialogRef?.isShowing == true) {
                                dialogRef?.dismiss()
                            }
                            onChanged?.invoke()
                        }
                    )
                }
            }
            actionRow.addView(btnRevertAll, LinearLayout.LayoutParams(0, context.dp(44), 1f).apply { marginEnd = context.dp(8) })
        }

        val btnAccept = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_8a5d11dc)
            isAllCaps = false
            textSize = 13.5f
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.positiveButtonBg(context, 12f)
            setTextColor(UiStyleHelper.onAccentColor())
            UiStyleHelper.attachPressScale(this)
            setOnClickListener {
                clearChanges(context)
                dialogRef?.dismiss()
                onChanged?.invoke()
            }
        }
        actionRow.addView(btnAccept, LinearLayout.LayoutParams(0, context.dp(44), 1f))
        rootLayout.addView(actionRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val btnClose = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_a4b30410)
            isAllCaps = false
            textSize = 13.5f
            background = UiStyleHelper.rippleTransparentBg(context, 12f)
            setTextColor(textMutedColor)
            setOnClickListener { dialogRef?.dismiss() }
        }
        rootLayout.addView(
            btnClose,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(40)).apply {
                topMargin = context.dp(6)
            }
        )

        val dialog = UiStyleHelper.createBottomSheetDialog(context, rootLayout)
        dialogRef = dialog
        dialog.show()
    }

    private fun showEditEventDialog(
        context: Context,
        item: CalendarChangeItem,
        onSaved: () -> Unit
    ) {
        val themeCardAltHex = UiStyleHelper.cardAltHex(context)
        val themeBtnHex = UiStyleHelper.headerCellHex(context)
        val accentColor = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(context))

        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(20), context.dp(4), context.dp(20), context.dp(8))
        }

        layout.addView(TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_c020026b)
            textSize = 11.5f
            letterSpacing = 0.06f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(accentColor)
            setPadding(0, 0, 0, context.dp(10))
        })

        val lblTitle = TextView(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_2a219192)
            textSize = 12.5f
            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(context)))
            setPadding(context.dp(2), 0, 0, context.dp(5))
        }
        val inputTitle = EditText(context).apply {
            setText(item.title)
            inputType = InputType.TYPE_CLASS_TEXT
            background = UiStyleHelper.hairlineBg(context, themeCardAltHex, 12f)
            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textPrimaryHex(context)))
            setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
            textSize = 14f
        }

        val chkAllDay = CheckBox(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_d956780b)
            isChecked = item.isAllDay
            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textSoftHex(context)))
            buttonTintList = ColorStateList.valueOf(accentColor)
            setPadding(context.dp(4), context.dp(12), 0, context.dp(12))
        }

        var selectedStart = if (item.isAllDay) {
            Instant.ofEpochMilli(item.startMs).atZone(ZoneOffset.UTC).toLocalDateTime()
        } else {
            Instant.ofEpochMilli(item.startMs).atZone(ZoneId.systemDefault()).toLocalDateTime()
        }

        var selectedEnd = if (item.isAllDay) {
            val rawEnd = Instant.ofEpochMilli(item.endMs).atZone(ZoneOffset.UTC).toLocalDateTime().minusDays(1)
            if (rawEnd.toLocalDate().isBefore(selectedStart.toLocalDate())) selectedStart else rawEnd
        } else {
            Instant.ofEpochMilli(item.endMs).atZone(ZoneId.systemDefault()).toLocalDateTime()
        }

        fun stylePickerBtn(btn: Button) {
            btn.background = UiStyleHelper.rippleHairlineBg(context, themeCardAltHex, 12f)
            btn.setTextColor(accentColor)
            btn.isAllCaps = false
            btn.textSize = 14f
            btn.setTypeface(btn.typeface, Typeface.BOLD)
            btn.setPadding(context.dp(14), context.dp(11), context.dp(14), context.dp(11))
            UiStyleHelper.applyTabularNums(btn)
            btn.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = context.dp(8)
            }
        }

        val lblStartDate = DemoModeHelper.str(context, R.string.ui_e0e4d7c4)
        val lblStartTime = DemoModeHelper.str(context, R.string.ui_e317998a)
        val lblEndDate = DemoModeHelper.str(context, R.string.ui_479afb8e)
        val lblEndTime = DemoModeHelper.str(context, R.string.ui_d21b14a8)

        val btnStartDate = Button(context).apply {
            text = "$lblStartDate: ${selectedStart.format(FMT_DATE)}"
            stylePickerBtn(this)
        }
        val btnStartTime = Button(context).apply {
            text = "$lblStartTime: ${selectedStart.format(FMT_TIME)}"
            stylePickerBtn(this)
        }
        val btnEndDate = Button(context).apply {
            text = "$lblEndDate: ${selectedEnd.format(FMT_DATE)}"
            stylePickerBtn(this)
        }
        val btnEndTime = Button(context).apply {
            text = "$lblEndTime: ${selectedEnd.format(FMT_TIME)}"
            stylePickerBtn(this)
        }

        fun updateTimeButtonsVisibility(isAllDayChecked: Boolean) {
            val vis = if (isAllDayChecked) View.GONE else View.VISIBLE
            btnStartTime.visibility = vis
            btnEndTime.visibility = vis
        }
        updateTimeButtonsVisibility(item.isAllDay)
        chkAllDay.setOnCheckedChangeListener { _, isChecked ->
            updateTimeButtonsVisibility(isChecked)
        }

        btnStartDate.setOnClickListener {
            UiStyleHelper.createDatePickerDialog(context, UiStyleHelper.pickerDialogTheme(context), { _, y, m, d ->
                selectedStart = selectedStart.withYear(y).withMonth(m + 1).withDayOfMonth(d)
                btnStartDate.text = "$lblStartDate: ${selectedStart.format(FMT_DATE)}"
            }, selectedStart.year, selectedStart.monthValue - 1, selectedStart.dayOfMonth).show()
        }

        btnStartTime.setOnClickListener {
            TimePickerDialog(context, UiStyleHelper.pickerDialogTheme(context), { _, h, min ->
                selectedStart = selectedStart.withHour(h).withMinute(min)
                btnStartTime.text = "$lblStartTime: ${selectedStart.format(FMT_TIME)}"
            }, selectedStart.hour, selectedStart.minute, true).show()
        }

        btnEndDate.setOnClickListener {
            UiStyleHelper.createDatePickerDialog(context, UiStyleHelper.pickerDialogTheme(context), { _, y, m, d ->
                selectedEnd = selectedEnd.withYear(y).withMonth(m + 1).withDayOfMonth(d)
                btnEndDate.text = "$lblEndDate: ${selectedEnd.format(FMT_DATE)}"
            }, selectedEnd.year, selectedEnd.monthValue - 1, selectedEnd.dayOfMonth).show()
        }

        btnEndTime.setOnClickListener {
            TimePickerDialog(context, UiStyleHelper.pickerDialogTheme(context), { _, h, min ->
                selectedEnd = selectedEnd.withHour(h).withMinute(min)
                btnEndTime.text = "$lblEndTime: ${selectedEnd.format(FMT_TIME)}"
            }, selectedEnd.hour, selectedEnd.minute, true).show()
        }

        layout.addView(lblTitle)
        layout.addView(inputTitle)
        layout.addView(chkAllDay)
        layout.addView(btnStartDate)
        layout.addView(btnStartTime)
        layout.addView(btnEndDate)
        layout.addView(btnEndTime)

        val footerBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, context.dp(6), 0, 0)
        }

        val btnCancel = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_10cb154e)
            isAllCaps = false
            background = UiStyleHelper.rippleHairlineBg(context, themeBtnHex, 12f)
            setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textSecondaryHex(context)))
            setPadding(context.dp(16), context.dp(10), context.dp(16), context.dp(10))
        }

        val btnSave = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_0cf2248b)
            isAllCaps = false
            setTypeface(typeface, Typeface.BOLD)
            background = UiStyleHelper.primaryButtonBg(context, 12f)
            setTextColor(UiStyleHelper.onAccentColor())
            setPadding(context.dp(20), context.dp(10), context.dp(20), context.dp(10))
            UiStyleHelper.attachPressScale(this)
        }

        footerBar.addView(btnCancel, LinearLayout.LayoutParams(0, context.dp(44), 1f).apply { marginEnd = context.dp(8) })
        footerBar.addView(btnSave, LinearLayout.LayoutParams(0, context.dp(44), 1f))
        layout.addView(footerBar)

        val dialog = UiStyleHelper.createBottomSheetDialog(context, layout)

        btnCancel.setOnClickListener { dialog.dismiss() }
        btnSave.setOnClickListener {
            val titleStr = inputTitle.text.toString().trim().ifEmpty { item.title }
            val allDay = chkAllDay.isChecked
            val finalStartMs: Long
            val finalEndMs: Long
            if (allDay) {
                val sDate = selectedStart.toLocalDate()
                var eDate = selectedEnd.toLocalDate()
                if (eDate.isBefore(sDate)) eDate = sDate
                finalStartMs = sDate.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
                finalEndMs = eDate.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
            } else {
                val zone = ZoneId.systemDefault()
                finalStartMs = selectedStart.atZone(zone).toInstant().toEpochMilli()
                var eDt = selectedEnd
                if (!eDt.isAfter(selectedStart)) eDt = selectedStart.plusHours(8)
                finalEndMs = eDt.atZone(zone).toInstant().toEpochMilli()
            }

            btnSave.isEnabled = false
            runAsyncThenUi(
                context = context,
                work = { appCtx -> updateSingleEvent(appCtx, item, titleStr, finalStartMs, finalEndMs, allDay) },
                onResult = { ok ->
                    val appCtx = context.applicationContext
                    if (ok) {
                        Toast.makeText(
                            appCtx,
                            DemoModeHelper.str(context, R.string.ui_0970b2c8),
                            Toast.LENGTH_SHORT
                        ).show()
                        if (dialog.isShowing) {
                            dialog.dismiss()
                        }
                        onSaved()
                    } else {
                        btnSave.isEnabled = true
                        Toast.makeText(
                            appCtx,
                            DemoModeHelper.str(context, R.string.ui_8e4e173c),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            )
        }

        dialog.show()
    }
}
