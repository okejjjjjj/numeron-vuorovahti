package fi.numeron.vuorovahti

import android.app.Dialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.CalendarContract
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter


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

object CalendarChangeTracker {

    private const val PREFS_NAME = "NumeronPrefs"
    private const val KEY_CHANGES = "last_calendar_changes"

    fun saveChanges(context: Context, changes: List<CalendarChangeItem>) {
        val arr = JSONArray()
        for (item in changes) {
            arr.put(item.toJson())
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CHANGES, arr.toString())
            .apply()
    }

    fun getLastChanges(context: Context): List<CalendarChangeItem> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CHANGES, null) ?: return emptyList()
        val result = mutableListOf<CalendarChangeItem>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                result.add(CalendarChangeItem.fromJson(arr.getJSONObject(i)))
            }
        } catch (_: Exception) {
        }
        return result
    }

    fun mergeChanges(context: Context, newChanges: List<CalendarChangeItem>) {
        if (newChanges.isEmpty()) return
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
    }

    fun clearChanges(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_CHANGES)
            .apply()
    }

    fun formatSummary(changes: List<CalendarChangeItem>): String {
        if (changes.isEmpty()) return "Ei muutoksia"
        val added = changes.count { it.type == ChangeType.ADDED }
        val modified = changes.count { it.type == ChangeType.MODIFIED }
        val removed = changes.count { it.type == ChangeType.REMOVED }
        val parts = mutableListOf<String>()
        if (added > 0) parts.add("$added lisätty")
        if (modified > 0) parts.add("$modified muokattu")
        if (removed > 0) parts.add("$removed poistettu")
        return parts.joinToString(", ")
    }

    private fun formatRange(startMs: Long, endMs: Long, isAllDay: Boolean): String {
        val dateFmt = DateTimeFormatter.ofPattern("dd.MM.yyyy")
        val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
        return if (isAllDay) {
            val sDate = Instant.ofEpochMilli(startMs).atZone(ZoneOffset.UTC).toLocalDate()
            val eDate = Instant.ofEpochMilli(endMs).atZone(ZoneOffset.UTC).toLocalDate().minusDays(1)
            if (eDate.isAfter(sDate)) {
                "${sDate.format(dateFmt)} – ${eDate.format(dateFmt)} (koko päivä)"
            } else {
                "${sDate.format(dateFmt)} (koko päivä)"
            }
        } else {
            val sDt = Instant.ofEpochMilli(startMs).atZone(ZoneId.systemDefault()).toLocalDateTime()
            val eDt = Instant.ofEpochMilli(endMs).atZone(ZoneId.systemDefault()).toLocalDateTime()
            if (sDt.toLocalDate() == eDt.toLocalDate()) {
                "${sDt.format(dateFmt)} klo ${sDt.format(timeFmt)}–${eDt.format(timeFmt)}"
            } else {
                "${sDt.format(dateFmt)} klo ${sDt.format(timeFmt)} – ${eDt.format(dateFmt)} klo ${eDt.format(timeFmt)}"
            }
        }
    }

    private fun extractUserNote(desc: String): String {
        return desc.substringBefore(CalendarSyncHelper.EVENT_DESCRIPTION_TAG).trim()
    }

    fun buildModificationDiffLines(item: CalendarChangeItem): List<String> {
        if (item.type != ChangeType.MODIFIED) return emptyList()
        val diffs = mutableListOf<String>()

        val oldTitle = item.prevTitle?.trim()
        if (!oldTitle.isNullOrEmpty() && oldTitle != item.title.trim()) {
            diffs.add("Otsikko: $oldTitle → ${item.title}")
        }

        val prevStart = item.prevStartMs
        val prevEnd = item.prevEndMs
        if (prevStart != null && prevEnd != null &&
            (prevStart != item.startMs || prevEnd != item.endMs || item.prevIsAllDay != item.isAllDay)
        ) {
            val dateFmt = DateTimeFormatter.ofPattern("dd.MM.yyyy")
            val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
            if (!item.prevIsAllDay && !item.isAllDay) {
                val oldStartDt = Instant.ofEpochMilli(prevStart).atZone(ZoneId.systemDefault()).toLocalDateTime()
                val oldEndDt = Instant.ofEpochMilli(prevEnd).atZone(ZoneId.systemDefault()).toLocalDateTime()
                val newStartDt = Instant.ofEpochMilli(item.startMs).atZone(ZoneId.systemDefault()).toLocalDateTime()
                val newEndDt = Instant.ofEpochMilli(item.endMs).atZone(ZoneId.systemDefault()).toLocalDateTime()

                if (oldStartDt.toLocalDate() == newStartDt.toLocalDate() &&
                    oldEndDt.toLocalDate() == newEndDt.toLocalDate()
                ) {
                    val oldTime = "klo ${oldStartDt.format(timeFmt)}–${oldEndDt.format(timeFmt)}"
                    val newTime = "klo ${newStartDt.format(timeFmt)}–${newEndDt.format(timeFmt)}"
                    diffs.add("Kellonaika (${newStartDt.format(dateFmt)}): $oldTime → $newTime")
                } else {
                    val oldFull = formatRange(prevStart, prevEnd, false)
                    val newFull = formatRange(item.startMs, item.endMs, false)
                    diffs.add("Ajankohta: $oldFull → $newFull")
                }
            } else {
                val oldFull = formatRange(prevStart, prevEnd, item.prevIsAllDay)
                val newFull = formatRange(item.startMs, item.endMs, item.isAllDay)
                diffs.add("Ajankohta: $oldFull → $newFull")
            }
        }

        val oldLoc = item.prevLocation?.trim()
        val newLoc = item.location.trim()
        if (oldLoc != null && oldLoc != newLoc) {
            val fromStr = oldLoc.ifEmpty { "(tyhjä)" }
            val toStr = newLoc.ifEmpty { "(tyhjä)" }
            diffs.add("Sijainti: $fromStr → $toStr")
        }

        val prevDescRaw = item.prevDescription
        if (prevDescRaw != null) {
            val oldNote = extractUserNote(prevDescRaw)
            val newNote = extractUserNote(item.description)
            if (oldNote != newNote) {
                val fromStr = oldNote.ifEmpty { "(tyhjä)" }
                val toStr = newNote.ifEmpty { "(tyhjä)" }
                diffs.add("Lisätiedot: $fromStr → $toStr")
            }
        }

        return diffs
    }

    fun formatNotificationLine(item: CalendarChangeItem): String {
        val whenStr = formatRange(item.startMs, item.endMs, item.isAllDay)
        return when (item.type) {
            ChangeType.ADDED -> "+ ${item.title} ($whenStr)"
            ChangeType.REMOVED -> "- ${item.title} ($whenStr)"
            ChangeType.MODIFIED -> {
                val diffs = buildModificationDiffLines(item)
                if (diffs.isNotEmpty()) {
                    "~ ${item.title}: ${diffs.joinToString("; ")}"
                } else {
                    "~ ${item.title} ($whenStr)"
                }
            }
        }
    }

    fun formatChangeDisplay(item: CalendarChangeItem): String {
        val tag = when (item.type) {
            ChangeType.ADDED -> "[LISÄTTY]"
            ChangeType.MODIFIED -> "[MUOKATTU]"
            ChangeType.REMOVED -> "[POISTETTU]"
        }
        val whenStr = formatRange(item.startMs, item.endMs, item.isAllDay)
        if (item.type == ChangeType.MODIFIED) {
            val diffs = buildModificationDiffLines(item)
            if (diffs.isNotEmpty()) {
                return "$tag ${item.title}\n$whenStr\n${diffs.joinToString("\n")}"
            }
        }
        return "$tag ${item.title}\n$whenStr"
    }

    private fun invalidateShiftCacheAndReschedule(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove("cached_work_shifts_json")
            .apply()
        CalendarSyncHelper.getTargetCalendarId(context)?.let { calId ->
            CalendarSyncHelper.scheduleShiftReminders(context, calId)
        }
    }

    fun revertSingleChange(context: Context, item: CalendarChangeItem): Boolean {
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
                        val sel = "${CalendarContract.Events.CALENDAR_ID} = ? AND ${CalendarContract.Events.TITLE} = ? AND ${CalendarContract.Events.DTSTART} = ? AND ${CalendarContract.Events.DTEND} = ?"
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
                            val sel = "${CalendarContract.Events.CALENDAR_ID} = ? AND ${CalendarContract.Events.TITLE} = ? AND ${CalendarContract.Events.DTSTART} = ?"
                            val args = arrayOf(
                                item.calendarId.toString(),
                                item.title,
                                item.startMs.toString()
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
        val remaining = getLastChanges(context).filterNot { it.id == item.id }
        saveChanges(context, remaining)
        invalidateShiftCacheAndReschedule(context)
        return true
    }

    fun revertAllChanges(context: Context): Int {
        val current = getLastChanges(context).toList()
        val succeededIds = mutableSetOf<String>()
        for (item in current) {
            if (revertSingleChange(context, item)) {
                succeededIds.add(item.id)
            }
        }
        if (succeededIds.isNotEmpty()) {
            val remaining = current.filterNot { it.id in succeededIds }
            saveChanges(context, remaining)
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
                val sel = "${CalendarContract.Events.CALENDAR_ID} = ? AND ${CalendarContract.Events.TITLE} = ? AND ${CalendarContract.Events.DTSTART} = ? AND ${CalendarContract.Events.DTEND} = ?"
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
            val updatedList = getLastChanges(context).map { if (it.id == item.id) updatedItem else it }
            saveChanges(context, updatedList)
            invalidateShiftCacheAndReschedule(context)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun showManageChangesDialog(context: Context, onChanged: (() -> Unit)? = null) {
        val changes = getLastChanges(context)
        fun dp(v: Int): Int = UiStyleHelper.dp(context, v)

        val themeCardAltHex = UiStyleHelper.cardAltHex(context)
        val themeBtnHex = UiStyleHelper.headerCellHex(context)

        val rootLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }

        rootLayout.addView(TextView(context).apply {
            text = "KALENTERIMUUTOSTEN HALLINTA"
            textSize = 11.5f
            letterSpacing = 0.06f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
        })
        rootLayout.addView(TextView(context).apply {
            text = if (changes.isEmpty()) "Ei avoimia muutoksia" else "Yhteenveto: ${formatSummary(changes)}"
            textSize = 16.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))
            setPadding(0, dp(3), 0, dp(12))
        })

        var dialogRef: Dialog? = null

        if (changes.isEmpty()) {
            val emptyBox = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = UiStyleHelper.hairlineBg(context, themeCardAltHex, 14f)
                setPadding(dp(16), dp(18), dp(16), dp(18))
            }
            emptyBox.addView(TextView(context).apply {
                text = "Ei viimeisimpiä synkronoinnin tekemiä kalenterimuutoksia."
                setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                textSize = 14f
            })
            rootLayout.addView(
                emptyBox,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
            )
        } else {
            rootLayout.addView(TextView(context).apply {
                text = "Voit perua yksittäisiä muutoksia, muokata niiden tietoja tai kumota kaikki kerralla:"
                setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
                textSize = 12.5f
                setPadding(0, 0, 0, dp(10))
            })

            for (item in changes) {
                val accentHex = when (item.type) {
                    ChangeType.ADDED -> UiStyleHelper.positiveTextHex(context)
                    ChangeType.MODIFIED -> UiStyleHelper.accentHex(context)
                    ChangeType.REMOVED -> UiStyleHelper.negativeTextHex(context)
                }

                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = UiStyleHelper.hairlineBg(context, themeCardAltHex, 14f)
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        bottomMargin = dp(10)
                    }
                }

                card.addView(TextView(context).apply {
                    text = when (item.type) {
                        ChangeType.ADDED -> "LISÄTTY"
                        ChangeType.MODIFIED -> "MUOKATTU"
                        ChangeType.REMOVED -> "POISTETTU"
                    }
                    textSize = 10.5f
                    letterSpacing = 0.06f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor(accentHex))
                    setPadding(0, 0, 0, dp(4))
                })

                val bodyLines = formatChangeDisplay(item).substringAfter("] ").trim()
                card.addView(TextView(context).apply {
                    text = bodyLines
                    setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))
                    textSize = 13.5f
                    UiStyleHelper.applyTabularNums(this)
                })

                val btnRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(10), 0, 0)
                }

                val (infoBg, infoBd, infoFg) = UiStyleHelper.infoColors(context)
                val btnEdit = Button(context).apply {
                    text = "Muokkaa"
                    isAllCaps = false
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    background = UiStyleHelper.rippleHairlineBg(context, infoBg, 10f, strokeHex = infoBd)
                    setTextColor(Color.parseColor(infoFg))
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    minHeight = 0
                    minimumHeight = dp(38)
                    layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                        marginEnd = dp(8)
                    }
                }

                val (negBg, negBd, negFg) = UiStyleHelper.negativeColors(context)
                val btnRevert = Button(context).apply {
                    text = "Peru muutos"
                    isAllCaps = false
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    background = UiStyleHelper.rippleHairlineBg(context, negBg, 10f, "#33F87171", negBd)
                    setTextColor(Color.parseColor(negFg))
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    minHeight = 0
                    minimumHeight = dp(38)
                    layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
                }

                if (item.type != ChangeType.REMOVED) {
                    btnRow.addView(btnEdit)
                }
                btnRow.addView(btnRevert)
                card.addView(btnRow)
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
                    val appCtx = context.applicationContext
                    val exec = java.util.concurrent.Executors.newSingleThreadExecutor()
                    exec.execute {
                        val ok = try {
                            revertSingleChangeAndSave(appCtx, item)
                        } finally {
                            exec.shutdown()
                        }
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            val act = context as? android.app.Activity
                            if (act != null && (act.isFinishing || act.isDestroyed)) return@post
                            if (ok) {
                                Toast.makeText(appCtx, "Muutos peruttu: ${item.title}", Toast.LENGTH_SHORT).show()
                                if (dialogRef?.isShowing == true) {
                                    dialogRef?.dismiss()
                                }
                                onChanged?.invoke()
                                showManageChangesDialog(context, onChanged)
                            } else {
                                btnRevert.isEnabled = true
                                Toast.makeText(appCtx, "Muutoksen peruminen epäonnistui", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }
        }

        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, 0)
        }

        if (changes.isNotEmpty()) {
            val (negAllBg, negAllBd, negAllFg) = UiStyleHelper.negativeColors(context)
            val btnRevertAll = Button(context).apply {
                text = "Peru kaikki (${changes.size})"
                isAllCaps = false
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, negAllBg, 12f, "#33F87171", negAllBd)
                setTextColor(Color.parseColor(negAllFg))
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setOnClickListener {
                    isEnabled = false
                    val appCtx = context.applicationContext
                    val exec = java.util.concurrent.Executors.newSingleThreadExecutor()
                    exec.execute {
                        val reverted = try {
                            revertAllChanges(appCtx)
                        } finally {
                            exec.shutdown()
                        }
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            val act = context as? android.app.Activity
                            if (act != null && (act.isFinishing || act.isDestroyed)) return@post
                            Toast.makeText(appCtx, "Peruttu $reverted kalenterimuutosta", Toast.LENGTH_LONG).show()
                            if (dialogRef?.isShowing == true) {
                                dialogRef?.dismiss()
                            }
                            onChanged?.invoke()
                        }
                    }
                }
            }
            actionRow.addView(btnRevertAll, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
        }

        val btnAccept = Button(context).apply {
            text = "Hyväksy"
            isAllCaps = false
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
            setTextColor(Color.WHITE)
            UiStyleHelper.attachPressScale(this)
            setOnClickListener {
                clearChanges(context)
                dialogRef?.dismiss()
                onChanged?.invoke()
            }
        }
        actionRow.addView(btnAccept, LinearLayout.LayoutParams(0, dp(44), 1f))
        rootLayout.addView(actionRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val btnClose = Button(context).apply {
            text = "Sulje"
            isAllCaps = false
            textSize = 13.5f
            background = UiStyleHelper.rippleTransparentBg(context, 12f)
            setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
            setOnClickListener { dialogRef?.dismiss() }
        }
        rootLayout.addView(
            btnClose,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)).apply {
                topMargin = dp(6)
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
        fun dp(v: Int): Int = UiStyleHelper.dp(context, v)
        val themeCardAltHex = UiStyleHelper.cardAltHex(context)
        val themeBtnHex = UiStyleHelper.headerCellHex(context)

        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }

        layout.addView(TextView(context).apply {
            text = "MUOKKAA KALENTERITAPAHTUMAA"
            textSize = 11.5f
            letterSpacing = 0.06f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
            setPadding(0, 0, 0, dp(10))
        })

        val lblTitle = TextView(context).apply {
            text = "Tapahtuman otsikko"
            textSize = 12.5f
            setTextColor(Color.parseColor(UiStyleHelper.textMutedHex(context)))
            setPadding(dp(2), 0, 0, dp(5))
        }
        val inputTitle = EditText(context).apply {
            setText(item.title)
            inputType = InputType.TYPE_CLASS_TEXT
            background = UiStyleHelper.hairlineBg(context, themeCardAltHex, 12f)
            setTextColor(Color.parseColor(UiStyleHelper.textPrimaryHex(context)))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            textSize = 14f
        }

        val chkAllDay = CheckBox(context).apply {
            text = "Koko päivän tapahtuma (loma/vapaa)"
            isChecked = item.isAllDay
            setTextColor(Color.parseColor(UiStyleHelper.textSoftHex(context)))
            buttonTintList = android.content.res.ColorStateList.valueOf(Color.parseColor(UiStyleHelper.accentHex(context)))
            setPadding(dp(4), dp(12), 0, dp(12))
        }

        var selectedStart = if (item.isAllDay) {
            Instant.ofEpochMilli(item.startMs).atZone(ZoneOffset.UTC).toLocalDateTime()
        } else {
            Instant.ofEpochMilli(item.startMs).atZone(ZoneId.systemDefault()).toLocalDateTime()
        }

        var selectedEnd = if (item.isAllDay) {
            Instant.ofEpochMilli(item.endMs).atZone(ZoneOffset.UTC).toLocalDateTime().minusDays(1)
        } else {
            Instant.ofEpochMilli(item.endMs).atZone(ZoneId.systemDefault()).toLocalDateTime()
        }

        val dateFmt = DateTimeFormatter.ofPattern("dd.MM.yyyy")
        val timeFmt = DateTimeFormatter.ofPattern("HH:mm")

        fun stylePickerBtn(btn: Button) {
            btn.background = UiStyleHelper.rippleHairlineBg(context, themeCardAltHex, 12f)
            btn.setTextColor(Color.parseColor(UiStyleHelper.accentHex(context)))
            btn.isAllCaps = false
            btn.textSize = 14f
            btn.setTypeface(null, Typeface.BOLD)
            btn.setPadding(dp(14), dp(11), dp(14), dp(11))
            UiStyleHelper.applyTabularNums(btn)
            btn.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
        }

        val btnStartDate = Button(context).apply {
            text = "Alkupäivä: ${selectedStart.format(dateFmt)}"
            stylePickerBtn(this)
        }
        val btnStartTime = Button(context).apply {
            text = "Alkuaika: ${selectedStart.format(timeFmt)}"
            stylePickerBtn(this)
        }
        val btnEndDate = Button(context).apply {
            text = "Loppupäivä: ${selectedEnd.format(dateFmt)}"
            stylePickerBtn(this)
        }
        val btnEndTime = Button(context).apply {
            text = "Loppuaika: ${selectedEnd.format(timeFmt)}"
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
            DatePickerDialog(context, { _, y, m, d ->
                selectedStart = selectedStart.withYear(y).withMonth(m + 1).withDayOfMonth(d)
                btnStartDate.text = "Alkupäivä: ${selectedStart.format(dateFmt)}"
            }, selectedStart.year, selectedStart.monthValue - 1, selectedStart.dayOfMonth).show()
        }

        btnStartTime.setOnClickListener {
            TimePickerDialog(context, { _, h, min ->
                selectedStart = selectedStart.withHour(h).withMinute(min)
                btnStartTime.text = "Alkuaika: ${selectedStart.format(timeFmt)}"
            }, selectedStart.hour, selectedStart.minute, true).show()
        }

        btnEndDate.setOnClickListener {
            DatePickerDialog(context, { _, y, m, d ->
                selectedEnd = selectedEnd.withYear(y).withMonth(m + 1).withDayOfMonth(d)
                btnEndDate.text = "Loppupäivä: ${selectedEnd.format(dateFmt)}"
            }, selectedEnd.year, selectedEnd.monthValue - 1, selectedEnd.dayOfMonth).show()
        }

        btnEndTime.setOnClickListener {
            TimePickerDialog(context, { _, h, min ->
                selectedEnd = selectedEnd.withHour(h).withMinute(min)
                btnEndTime.text = "Loppuaika: ${selectedEnd.format(timeFmt)}"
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
            setPadding(0, dp(6), 0, 0)
        }

        val btnCancel = Button(context).apply {
            text = "Peruuta"
            isAllCaps = false
            background = UiStyleHelper.rippleHairlineBg(context, themeBtnHex, 12f)
            setTextColor(Color.parseColor(UiStyleHelper.textSecondaryHex(context)))
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }

        val btnSave = Button(context).apply {
            text = "Tallenna"
            isAllCaps = false
            setTypeface(null, Typeface.BOLD)
            background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
            setTextColor(Color.WHITE)
            setPadding(dp(20), dp(10), dp(20), dp(10))
            UiStyleHelper.attachPressScale(this)
        }

        footerBar.addView(btnCancel, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
        footerBar.addView(btnSave, LinearLayout.LayoutParams(0, dp(44), 1f))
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
                finalStartMs = selectedStart.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                var eDt = selectedEnd
                if (!eDt.isAfter(selectedStart)) eDt = selectedStart.plusHours(8)
                finalEndMs = eDt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            }

            btnSave.isEnabled = false
            val appCtx = context.applicationContext
            val exec = java.util.concurrent.Executors.newSingleThreadExecutor()
            exec.execute {
                val ok = try {
                    updateSingleEvent(appCtx, item, titleStr, finalStartMs, finalEndMs, allDay)
                } finally {
                    exec.shutdown()
                }
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    val act = context as? android.app.Activity
                    if (act != null && (act.isFinishing || act.isDestroyed)) return@post
                    if (ok) {
                        Toast.makeText(appCtx, "Tapahtuma päivitetty kalenteriin", Toast.LENGTH_SHORT).show()
                        if (dialog.isShowing) {
                            dialog.dismiss()
                        }
                        onSaved()
                    } else {
                        btnSave.isEnabled = true
                        Toast.makeText(appCtx, "Tapahtuman päivitys epäonnistui", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        dialog.show()
    }
}
