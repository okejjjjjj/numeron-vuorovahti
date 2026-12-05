package fi.numeron.vuorovahti

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.math.abs
import java.time.YearMonth
import java.io.File

object CalendarSyncHelper {

    const val EVENT_DESCRIPTION_TAG = "Synkronoitu Numeron Vuorovahti -sovelluksesta"
    private const val PREFS_NAME = "NumeronPrefs"
    private const val SHIFTS_CACHE_FILE = "vv_cached_work_shifts.json"

    private val FMT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private val USER_TAG_REGEX = Regex("${Regex.escape(EVENT_DESCRIPTION_TAG)}\\s*\\[(.+?)]")
    private val syncLock = Any()
    private val cacheLock = Any()
    @Volatile
    private var cachedShiftsModMs: Long = -1L
    @Volatile
    private var cachedShiftsFileLen: Long = -1L
    @Volatile
    private var cachedShiftsRawJson: String? = null
    @Volatile
    private var cachedShiftsList: List<WorkShift>? = null

    private val KNOWN_SHIFT_OR_LEAVE_KEYWORDS = listOf(
        "työvuoro", "vuoro", "aamuvuoro", "iltavuoro", "yövuoro", "päivävuoro", "välivuoro",
        "loma", "vuosiloma", "talviloma", "kesäloma", "poissaolo", "vapaa", "koulutus",
        "sairausloma", "isyysvapaa", "vanhempainvapaa", "saldovapaa", "arkipyhä"
    )

    private data class ExistingEvent(
        val eventId: Long,
        val title: String,
        val location: String,
        val description: String,
        val colorKey: String?,
        val startMs: Long,
        val endMs: Long,
        val isAllDay: Boolean,
        val isOwnedByApp: Boolean
    )

    private data class PreparedShift(
        val shift: WorkShift,
        val newStartMs: Long,
        val newEndMs: Long,
        val desiredTitle: String,
        val fullDescription: String,
        val desiredColorKey: String?
    )

    private data class ShiftColorKeys(
        val greenKey: String?,
        val orangeKey: String?,
        val purpleKey: String?,
        val basilGreenKey: String? = null
    )

    private data class ReminderEventItem(
        val displayTitle: String,
        val startMs: Long,
        val endMs: Long
    )

    fun getTargetCalendarId(context: Context): Long? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val available = SettingsDialogHelper.getAvailableCalendars(context)
        val savedId = prefs.getLong("calendar_id", -1L)
        if (savedId > 0 && available.any { it.id == savedId }) return savedId

        val defaultGoogle = available.firstOrNull()
        if (defaultGoogle != null) {
            prefs.edit().putLong("calendar_id", defaultGoogle.id).apply()
        }
        return defaultGoogle?.id
    }

    private fun getUserTag(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString("calendar_user_tag", "").orEmpty().trim()
    }

    private fun formatShiftTitle(baseTitle: String, userTag: String): String {
        return if (userTag.isNotEmpty()) "$baseTitle ($userTag)" else baseTitle
    }

    private fun buildUserTagSuffix(userTag: String): String {
        return if (userTag.isNotEmpty()) "$EVENT_DESCRIPTION_TAG [$userTag]" else EVENT_DESCRIPTION_TAG
    }

    private fun buildFullDescription(comment: String, userTag: String): String {
        val clean = comment.trim()
        val tagLine = buildUserTagSuffix(userTag)
        return if (clean.isEmpty()) tagLine else "$clean\n\n$tagLine"
    }

    private fun isVacationLeaveShift(shift: WorkShift): Boolean {
        if (!shift.isAllDayLeave) return false
        val lower = shift.title.trim().lowercase()
        if (lower.contains("sairaus") || lower.contains("sairas") || lower.contains("sick")) return false
        return lower.contains("loma") ||
            lower.contains("säästövapaa") ||
            lower.contains("lomarahavapaa") ||
            lower.contains("leave")
    }

    private fun normalizeLeaveTitle(rawTitle: String): String {
        val trimmed = rawTitle.trim()
        return if (
            trimmed.equals("vuosiloma, ennalta tiedetty", ignoreCase = true) ||
                trimmed.startsWith("vuosiloma, ennalta tiedetty", ignoreCase = true)
        ) {
            "Loma"
        } else {
            trimmed
        }
    }

    private fun mapAppRgbToGoogleTargetRgb(appRgb: Int): Int = when (appRgb) {
        Color.rgb(22, 101, 74) -> Color.rgb(11, 128, 67)     // Havunvihreä -> Eukalyptus / Basilika
        Color.rgb(62, 138, 110) -> Color.rgb(51, 182, 121)   // Salvia -> Salvia
        Color.rgb(32, 98, 148) -> Color.rgb(3, 155, 229)     // Meren sininen -> Sininen
        Color.rgb(58, 92, 138) -> Color.rgb(63, 81, 181)     // Teräksensininen -> Koboltti
        Color.rgb(106, 58, 128) -> Color.rgb(142, 36, 170)   // Luumu -> Viinirypäle
        Color.rgb(138, 78, 124) -> Color.rgb(121, 134, 203)  // Kanerva -> Ametisti / Laventeli
        Color.rgb(166, 86, 46) -> Color.rgb(244, 81, 30)     // Kupari -> Mandariini
        Color.rgb(168, 124, 38) -> Color.rgb(246, 191, 38)   // Okra -> Banaani
        Color.rgb(156, 58, 58) -> Color.rgb(213, 0, 0)       // Ruosteenpunainen -> Tomaatti
        Color.rgb(82, 92, 108) -> Color.rgb(97, 97, 97)      // Liuskekivi -> Grafiitti
        else -> appRgb
    }

    private fun resolveGoogleShiftColorKeys(context: Context, calendarId: Long): ShiftColorKeys {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val morningRgb = mapAppRgbToGoogleTargetRgb(prefs.getInt("color_morning_rgb", SettingsDialogHelper.DEFAULT_MORNING_RGB))
        val eveningRgb = mapAppRgbToGoogleTargetRgb(prefs.getInt("color_evening_rgb", SettingsDialogHelper.DEFAULT_EVENING_RGB))
        val nightRgb = mapAppRgbToGoogleTargetRgb(prefs.getInt("color_night_rgb", SettingsDialogHelper.DEFAULT_NIGHT_RGB))
        val resolver = context.contentResolver
        var accountName: String? = null
        var accountType: String? = null

        resolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars.ACCOUNT_NAME, CalendarContract.Calendars.ACCOUNT_TYPE),
            "${CalendarContract.Calendars._ID} = ?",
            arrayOf(calendarId.toString()),
            null
        )?.use { c ->
            if (c.moveToFirst()) {
                accountName = c.getString(0)
                accountType = c.getString(1)
            }
        }

        if (accountName.isNullOrEmpty() || accountType.isNullOrEmpty()) {
            return ShiftColorKeys(null, null, null)
        }

        val availableColors = mutableListOf<Pair<String, Int>>()
        resolver.query(
            CalendarContract.Colors.CONTENT_URI,
            arrayOf(CalendarContract.Colors.COLOR_KEY, CalendarContract.Colors.COLOR),
            "${CalendarContract.Colors.ACCOUNT_NAME} = ? AND ${CalendarContract.Colors.ACCOUNT_TYPE} = ? AND ${CalendarContract.Colors.COLOR_TYPE} = ?",
            arrayOf(accountName, accountType, CalendarContract.Colors.TYPE_EVENT.toString()),
            null
        )?.use { c ->
            while (c.moveToNext()) {
                val key = c.getString(0) ?: continue
                val colorInt = c.getInt(1)
                availableColors.add(key to colorInt)
            }
        }

        if (availableColors.isEmpty()) {
            return ShiftColorKeys(null, null, null)
        }

        fun findClosestKey(targetRgb: Int): String? {
            val tr = Color.red(targetRgb)
            val tg = Color.green(targetRgb)
            val tb = Color.blue(targetRgb)
            return availableColors.minByOrNull { (_, colorInt) ->
                val dr = Color.red(colorInt) - tr
                val dg = Color.green(colorInt) - tg
                val db = Color.blue(colorInt) - tb
                dr * dr + dg * dg + db * db
            }?.first
        }

        return ShiftColorKeys(
            greenKey = findClosestKey(morningRgb),
            orangeKey = findClosestKey(eveningRgb),
            purpleKey = findClosestKey(nightRgb),
            basilGreenKey = findClosestKey(Color.rgb(11, 128, 67))
        )
    }

    private fun pickColorKeyForShift(shift: WorkShift, keys: ShiftColorKeys): String? {
        if (shift.isAllDayLeave) {
            return if (isVacationLeaveShift(shift)) (keys.basilGreenKey ?: keys.greenKey) else null
        }
        return when (ShiftDomainUtils.classifyShift(shift)) {
            ShiftDomainUtils.ShiftCategory.NIGHT -> keys.purpleKey
            ShiftDomainUtils.ShiftCategory.EVENING -> keys.orangeKey
            ShiftDomainUtils.ShiftCategory.MORNING -> keys.greenKey
        }
    }

    private fun belongsToCurrentUser(description: String, title: String, userTag: String): Boolean {
        if (!description.contains(EVENT_DESCRIPTION_TAG)) return false
        if (userTag.isEmpty()) {
            return !USER_TAG_REGEX.containsMatchIn(description)
        }
        return description.contains("[$userTag]", ignoreCase = true) ||
            title.endsWith("($userTag)", ignoreCase = true)
    }

    private fun belongsToAnotherUser(description: String, userTag: String): Boolean {
        if (!description.contains(EVENT_DESCRIPTION_TAG)) return false
        val match = USER_TAG_REGEX.find(description)
        if (match != null) {
            val owner = match.groupValues[1].trim()
            return !owner.equals(userTag, ignoreCase = true)
        }
        return userTag.isNotEmpty()
    }

    private fun looksLikeShiftOrLeave(title: String, desiredTitle: String, userTag: String): Boolean {
        val lower = title.lowercase().trim()
        if (userTag.isNotEmpty() && !lower.contains(userTag.lowercase())) {
            return false
        }
        if (lower == desiredTitle.lowercase() || lower.startsWith("työvuoro")) return true
        return KNOWN_SHIFT_OR_LEAVE_KEYWORDS.any { kw ->
            lower == kw || lower.startsWith("$kw ") || lower.startsWith("$kw(") || lower.startsWith("$kw-")
        }
    }

    fun syncShiftsToCalendar(
        context: Context,
        calendarId: Long,
        shifts: List<WorkShift>,
        syncedMonths: Set<YearMonth>? = null
    ): List<CalendarChangeItem> = synchronized(syncLock) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) != PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED
        ) {
            return@synchronized emptyList()
        }

        val resolver = context.contentResolver
        val systemZone = ZoneId.systemDefault()
        val systemZoneId = systemZone.id
        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        val nowMs = now.atZone(systemZone).toInstant().toEpochMilli()
        val todayStartUtcMs = today.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        val queryMinEndMs = minOf(nowMs, todayStartUtcMs)
        val colorKeys = resolveGoogleShiftColorKeys(context, calendarId)
        val userTag = getUserTag(context)

        // Jo alkaneita työvuoroja ei ylikirjoiteta toteutuneilla leimausajoilla;
        // koko päivän lomat suodatetaan paikallisen päivän ja UTC-keskiyön mukaan.
        val upcomingShifts = shifts.filter { shift ->
            if (shift.isAllDayLeave) shift.end.toLocalDate().isAfter(today) else shift.start.isAfter(now)
        }

        val ownedEvents = mutableListOf<ExistingEvent>()
        val unownedCandidateEvents = mutableListOf<ExistingEvent>()

        val projection = arrayOf(
            CalendarContract.Events._ID,
            CalendarContract.Events.TITLE,
            CalendarContract.Events.EVENT_LOCATION,
            CalendarContract.Events.DESCRIPTION,
            CalendarContract.Events.EVENT_COLOR_KEY,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.DTEND,
            CalendarContract.Events.ALL_DAY
        )
        val selection = "${CalendarContract.Events.CALENDAR_ID} = ? AND " +
            "${CalendarContract.Events.DTEND} > ? AND " +
            "${CalendarContract.Events.DELETED} = 0"
        val selectionArgs = arrayOf(calendarId.toString(), queryMinEndMs.toString())

        resolver.query(CalendarContract.Events.CONTENT_URI, projection, selection, selectionArgs, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val title = c.getString(1) ?: ""
                val loc = c.getString(2) ?: ""
                val desc = c.getString(3) ?: ""
                val cKey = c.getString(4)
                val sMs = c.getLong(5)
                val eMs = c.getLong(6)
                val allDay = c.getInt(7) == 1

                if (allDay && eMs <= todayStartUtcMs) continue
                if (!allDay && eMs <= nowMs) continue

                if (belongsToAnotherUser(desc, userTag)) {
                    continue
                }

                val owned = belongsToCurrentUser(desc, title, userTag)
                val ev = ExistingEvent(id, title, loc, desc, cKey, sMs, eMs, allDay, owned)
                if (owned) {
                    ownedEvents.add(ev)
                } else {
                    unownedCandidateEvents.add(ev)
                }
            }
        }

        val unmatchedOwned = ownedEvents.toMutableList()
        val unmatchedExternal = unownedCandidateEvents.toMutableList()
        val detectedChanges = mutableListOf<CalendarChangeItem>()

        val preparedShifts = upcomingShifts.map { shift ->
            val newStartMs = if (shift.isAllDayLeave) {
                shift.start.toInstant(ZoneOffset.UTC).toEpochMilli()
            } else {
                shift.start.atZone(systemZone).toInstant().toEpochMilli()
            }
            val newEndMs = if (shift.isAllDayLeave) {
                shift.end.toInstant(ZoneOffset.UTC).toEpochMilli()
            } else {
                shift.end.atZone(systemZone).toInstant().toEpochMilli()
            }
            val effectiveBaseTitle = if (shift.isAllDayLeave) normalizeLeaveTitle(shift.title) else shift.title
            PreparedShift(
                shift = shift,
                newStartMs = newStartMs,
                newEndMs = newEndMs,
                desiredTitle = formatShiftTitle(
                    if (!shift.isAllDayLeave &&
                        shift.location.isNotBlank() &&
                        !shift.title.endsWith("↗") &&
                        isOtherLocationWorkShift(context, shift.title, shift.location)
                    ) {
                        "${shift.title} ↗"
                    } else {
                        effectiveBaseTitle
                    },
                    userTag
                ),
                fullDescription = buildFullDescription(shift.description, userTag),
                desiredColorKey = pickColorKeyForShift(shift.copy(title = effectiveBaseTitle), colorKeys)
            )
        }

        // Vaihe 1: Tarkat osumat ja kattavat koko päivän lomat pois ennen saman päivän täsmäytystä
        val pendingShifts = mutableListOf<PreparedShift>()
        for (prep in preparedShifts) {
            val shift = prep.shift
            val exactMatch = unmatchedOwned.firstOrNull {
                it.title == prep.desiredTitle &&
                    it.location == shift.location &&
                    it.description == prep.fullDescription &&
                    it.colorKey == prep.desiredColorKey &&
                    it.startMs == prep.newStartMs &&
                    it.endMs == prep.newEndMs &&
                    it.isAllDay == shift.isAllDayLeave
            }
            if (exactMatch != null) {
                unmatchedOwned.remove(exactMatch)
                continue
            }

            if (shift.isAllDayLeave) {
                val coveringOwned = unmatchedOwned.firstOrNull { ex ->
                    ex.isAllDay &&
                        ex.title.equals(prep.desiredTitle, ignoreCase = true) &&
                        ex.startMs < prep.newStartMs &&
                        ex.endMs == prep.newEndMs
                }
                if (coveringOwned != null) {
                    unmatchedOwned.remove(coveringOwned)
                    continue
                }
                val coveringExternal = unmatchedExternal.firstOrNull { ex ->
                    ex.isAllDay &&
                        ex.title.equals(prep.desiredTitle, ignoreCase = true) &&
                        ex.startMs < prep.newStartMs &&
                        ex.endMs == prep.newEndMs
                }
                if (coveringExternal != null) {
                    unmatchedExternal.remove(coveringExternal)
                    continue
                }
            }

            pendingShifts.add(prep)
        }

        // Vaihe 2: Saman päivän täsmäytys (lähimmän aloitusajan mukaan) sekä uusien lisäys
        for (prep in pendingShifts) {
            val shift = prep.shift
            val newStartMs = prep.newStartMs
            val newEndMs = prep.newEndMs
            val desiredTitle = prep.desiredTitle
            val fullDescription = prep.fullDescription
            val desiredColorKey = prep.desiredColorKey

            val sameDayOwned = unmatchedOwned
                .filter { ex ->
                    ex.isAllDay == shift.isAllDayLeave &&
                        isSameCalendarDay(ex.startMs, newStartMs, shift.isAllDayLeave, systemZone) &&
                        (!shift.isAllDayLeave || ex.title.equals(desiredTitle, ignoreCase = true) || ex.startMs == newStartMs)
                }
                .minByOrNull { abs(it.startMs - newStartMs) }
                ?: unmatchedOwned.firstOrNull { ex ->
                    shift.isAllDayLeave &&
                        ex.isAllDay &&
                        ex.title.equals(desiredTitle, ignoreCase = true) &&
                        ex.startMs < newStartMs &&
                        ex.endMs > newStartMs
                }
                ?: unmatchedOwned
                    .filter { ex ->
                        ex.isAllDay == shift.isAllDayLeave &&
                            isSameCalendarDay(ex.startMs, newStartMs, shift.isAllDayLeave, systemZone)
                    }
                    .minByOrNull { abs(it.startMs - newStartMs) }

            val sameDayExternal = if (sameDayOwned == null) {
                unmatchedExternal
                    .filter { ex ->
                        ex.isAllDay == shift.isAllDayLeave &&
                            isSameCalendarDay(ex.startMs, newStartMs, shift.isAllDayLeave, systemZone) &&
                            looksLikeShiftOrLeave(ex.title, desiredTitle, userTag)
                    }
                    .minByOrNull { abs(it.startMs - newStartMs) }
            } else {
                null
            }

            val targetMatch = sameDayOwned ?: sameDayExternal

            if (targetMatch != null) {
                if (sameDayOwned != null) {
                    unmatchedOwned.remove(sameDayOwned)
                } else if (sameDayExternal != null) {
                    unmatchedExternal.remove(sameDayExternal)
                }

                val effectiveStartMs = if (shift.isAllDayLeave && targetMatch.startMs < newStartMs) {
                    targetMatch.startMs
                } else {
                    newStartMs
                }
                val effectiveEndMs = if (shift.isAllDayLeave && syncedMonths != null && targetMatch.endMs > newEndMs) {
                    val newEndExclDate = Instant.ofEpochMilli(newEndMs).atZone(ZoneOffset.UTC).toLocalDate()
                    val existingLastDay = Instant.ofEpochMilli(targetMatch.endMs).atZone(ZoneOffset.UTC).toLocalDate().minusDays(1)
                    if (YearMonth.from(newEndExclDate) !in syncedMonths && YearMonth.from(existingLastDay) !in syncedMonths) {
                        targetMatch.endMs
                    } else {
                        newEndMs
                    }
                } else {
                    newEndMs
                }

                val contentChanged =
                    targetMatch.title != desiredTitle ||
                        targetMatch.location != shift.location ||
                        targetMatch.description != fullDescription ||
                        targetMatch.startMs != effectiveStartMs ||
                        targetMatch.endMs != effectiveEndMs ||
                        targetMatch.isAllDay != shift.isAllDayLeave

                val needsDbUpdate = contentChanged || targetMatch.colorKey != desiredColorKey
                val updatedRows = if (needsDbUpdate) {
                    val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, targetMatch.eventId)
                    val values = ContentValues().apply {
                        put(CalendarContract.Events.TITLE, desiredTitle)
                        put(CalendarContract.Events.EVENT_LOCATION, shift.location)
                        put(CalendarContract.Events.DESCRIPTION, fullDescription)
                        if (desiredColorKey != null) {
                            put(CalendarContract.Events.EVENT_COLOR_KEY, desiredColorKey)
                        } else {
                            putNull(CalendarContract.Events.EVENT_COLOR_KEY)
                        }
                        put(CalendarContract.Events.ALL_DAY, if (shift.isAllDayLeave) 1 else 0)
                        put(CalendarContract.Events.EVENT_TIMEZONE, if (shift.isAllDayLeave) "UTC" else systemZoneId)
                        put(CalendarContract.Events.DTSTART, effectiveStartMs)
                        put(CalendarContract.Events.DTEND, effectiveEndMs)
                    }
                    resolver.update(uri, values, null, null)
                } else {
                    0
                }

                if (updatedRows > 0 && contentChanged) {
                    detectedChanges.add(
                        CalendarChangeItem(
                            id = UUID.randomUUID().toString(),
                            type = ChangeType.MODIFIED,
                            calendarId = calendarId,
                            eventId = targetMatch.eventId,
                            title = desiredTitle,
                            startMs = effectiveStartMs,
                            endMs = effectiveEndMs,
                            isAllDay = shift.isAllDayLeave,
                            location = shift.location,
                            description = fullDescription,
                            prevTitle = targetMatch.title,
                            prevStartMs = targetMatch.startMs,
                            prevEndMs = targetMatch.endMs,
                            prevIsAllDay = targetMatch.isAllDay,
                            prevLocation = targetMatch.location,
                            prevDescription = targetMatch.description
                        )
                    )
                }
            } else {
                val values = ContentValues().apply {
                    put(CalendarContract.Events.CALENDAR_ID, calendarId)
                    put(CalendarContract.Events.TITLE, desiredTitle)
                    put(CalendarContract.Events.EVENT_LOCATION, shift.location)
                    put(CalendarContract.Events.DESCRIPTION, fullDescription)
                    if (desiredColorKey != null) {
                        put(CalendarContract.Events.EVENT_COLOR_KEY, desiredColorKey)
                    }
                    put(CalendarContract.Events.ALL_DAY, if (shift.isAllDayLeave) 1 else 0)
                    put(CalendarContract.Events.EVENT_TIMEZONE, if (shift.isAllDayLeave) "UTC" else systemZoneId)
                    put(CalendarContract.Events.DTSTART, newStartMs)
                    put(CalendarContract.Events.DTEND, newEndMs)
                }
                val insertedUri = resolver.insert(CalendarContract.Events.CONTENT_URI, values)
                if (insertedUri != null) {
                    val newEventId = insertedUri.lastPathSegment?.toLongOrNull()
                    detectedChanges.add(
                        CalendarChangeItem(
                            id = UUID.randomUUID().toString(),
                            type = ChangeType.ADDED,
                            calendarId = calendarId,
                            eventId = newEventId,
                            title = desiredTitle,
                            startMs = newStartMs,
                            endMs = newEndMs,
                            isAllDay = shift.isAllDayLeave,
                            location = shift.location,
                            description = fullDescription
                        )
                    )
                }
            }
        }

        val maxSyncedEndMs = if (syncedMonths == null) {
            shifts.maxOfOrNull { sh ->
                if (sh.isAllDayLeave) {
                    sh.end.toInstant(ZoneOffset.UTC).toEpochMilli()
                } else {
                    sh.end.atZone(systemZone).toInstant().toEpochMilli()
                }
            }
        } else {
            null
        }

        for (removedEx in unmatchedOwned) {
            if (syncedMonths != null) {
                val exZone = if (removedEx.isAllDay) ZoneOffset.UTC else systemZone
                val exYm = YearMonth.from(Instant.ofEpochMilli(removedEx.startMs).atZone(exZone).toLocalDate())
                if (exYm !in syncedMonths) continue
            } else if (maxSyncedEndMs == null || removedEx.startMs >= maxSyncedEndMs) {
                continue
            }
            val alreadyStarted = if (removedEx.isAllDay) {
                removedEx.startMs <= todayStartUtcMs
            } else {
                removedEx.startMs <= nowMs
            }
            if (alreadyStarted) continue
            val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, removedEx.eventId)
            if (resolver.delete(uri, null, null) > 0) {
                detectedChanges.add(
                    CalendarChangeItem(
                        id = UUID.randomUUID().toString(),
                        type = ChangeType.REMOVED,
                        calendarId = calendarId,
                        eventId = null,
                        title = removedEx.title,
                        startMs = removedEx.startMs,
                        endMs = removedEx.endMs,
                        isAllDay = removedEx.isAllDay,
                        location = removedEx.location,
                        description = removedEx.description,
                        prevTitle = removedEx.title,
                        prevStartMs = removedEx.startMs,
                        prevEndMs = removedEx.endMs,
                        prevIsAllDay = removedEx.isAllDay,
                        prevLocation = removedEx.location,
                        prevDescription = removedEx.description
                    )
                )
            }
        }

        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong("last_calendar_sync_ms", System.currentTimeMillis())
            .apply()

        if (detectedChanges.isNotEmpty()) {
            CalendarChangeTracker.mergeChanges(context, detectedChanges)
        }

        detectedChanges
    }

    private fun isSameCalendarDay(ms1: Long, ms2: Long, isAllDay: Boolean, systemZone: ZoneId): Boolean {
        val zone = if (isAllDay) ZoneOffset.UTC else systemZone
        val d1 = Instant.ofEpochMilli(ms1).atZone(zone).toLocalDate()
        val d2 = Instant.ofEpochMilli(ms2).atZone(zone).toLocalDate()
        return d1 == d2
    }

    fun mergeAndSaveCachedShifts(
        context: Context,
        fetchedMonths: Set<YearMonth>,
        newShifts: List<WorkShift>,
        updateWidgets: Boolean = true
    ): List<WorkShift> {
        val existingCached = loadCachedShifts(context).orEmpty()
        val newWorkKeys = HashSet<String>(newShifts.size)
        for (sh in newShifts) {
            if (!sh.isAllDayLeave) {
                newWorkKeys.add("${sh.start}|${sh.end}|${sh.title}")
            }
        }
        val kept = mutableListOf<WorkShift>()
        for (sh in existingCached) {
            if (!sh.isAllDayLeave) {
                val startsInFetched = YearMonth.from(sh.start) in fetchedMonths
                val dupInNew = "${sh.start}|${sh.end}|${sh.title}" in newWorkKeys
                if (!startsInFetched && !dupInNew) kept.add(sh)
            } else {
                val startDate = sh.start.toLocalDate()
                val endExcl = sh.end.toLocalDate()
                if (!endExcl.isAfter(startDate)) continue
                var d = startDate
                var segStart: LocalDate? = null
                while (d.isBefore(endExcl)) {
                    val keepDay = YearMonth.from(d) !in fetchedMonths
                    if (keepDay) {
                        if (segStart == null) segStart = d
                    } else if (segStart != null) {
                        kept.add(sh.copy(start = segStart.atStartOfDay(), end = d.atStartOfDay()))
                        segStart = null
                    }
                    d = d.plusDays(1)
                }
                if (segStart != null) {
                    kept.add(sh.copy(start = segStart.atStartOfDay(), end = endExcl.atStartOfDay()))
                }
            }
        }
        val merged = NumeronParser.mergeConsecutiveLeaves(kept + newShifts)
        saveCachedShifts(context, merged, updateWidgets = updateWidgets)
        return merged
    }

    private fun shiftsCacheFile(context: Context): File =
        File(context.applicationContext.filesDir, SHIFTS_CACHE_FILE)

    fun clearCachedShifts(context: Context) {
        val appCtx = context.applicationContext
        synchronized(cacheLock) {
            cachedShiftsModMs = -1L
            cachedShiftsFileLen = -1L
            cachedShiftsRawJson = null
            cachedShiftsList = null
            try {
                shiftsCacheFile(appCtx).delete()
            } catch (_: Exception) {
            }
        }
        try {
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove("cached_work_shifts_json")
                .apply()
        } catch (_: Exception) {
        }
    }

    fun saveCachedShifts(context: Context, shifts: List<WorkShift>, updateWidgets: Boolean = true) {
        val appCtx = context.applicationContext
        val zone = ZoneId.systemDefault()
        val arr = JSONArray()
        for (shift in shifts) {
            val obj = JSONObject().apply {
                put("title", shift.title)
                if (shift.isAllDayLeave) {
                    put("startDate", shift.start.toLocalDate().toString())
                    put("endDate", shift.end.toLocalDate().toString())
                    put("startMs", shift.start.toInstant(ZoneOffset.UTC).toEpochMilli())
                    put("endMs", shift.end.toInstant(ZoneOffset.UTC).toEpochMilli())
                } else {
                    put("startMs", shift.start.atZone(zone).toInstant().toEpochMilli())
                    put("endMs", shift.end.atZone(zone).toInstant().toEpochMilli())
                }
                put("isAllDayLeave", shift.isAllDayLeave)
                put("location", shift.location)
                put("description", shift.description)
            }
            arr.put(obj)
        }
        val raw = arr.toString()
        val snapshot = shifts.toList()
        synchronized(cacheLock) {
            val file = shiftsCacheFile(appCtx)
            ShiftDomainUtils.writeFileAtomically(file, raw)
            cachedShiftsRawJson = raw
            cachedShiftsList = snapshot
            cachedShiftsModMs = file.lastModified()
            cachedShiftsFileLen = file.length()
        }
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.contains("cached_work_shifts_json")) {
            prefs.edit().remove("cached_work_shifts_json").apply()
        }
        if (updateWidgets) {
            ShiftWidgetProvider.updateAllWidgets(appCtx)
        }
    }

    fun hasCachedShifts(context: Context): Boolean {
        val appCtx = context.applicationContext
        synchronized(cacheLock) {
            if (!cachedShiftsRawJson.isNullOrBlank()) return true
        }
        val file = shiftsCacheFile(appCtx)
        if (file.exists() && file.length() > 2L) return true
        val legacyRaw = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("cached_work_shifts_json", null)
        return !legacyRaw.isNullOrBlank()
    }

    fun loadCachedShifts(context: Context): List<WorkShift>? {
        val appCtx = context.applicationContext
        var loadedModMs = -1L
        var loadedFileLen = -1L
        val raw: String? = synchronized(cacheLock) {
            val file = shiftsCacheFile(appCtx)
            if (file.exists()) {
                val modMs = file.lastModified()
                val fileLen = file.length()
                val mem = cachedShiftsList
                if (mem != null && modMs > 0L && modMs == cachedShiftsModMs && fileLen == cachedShiftsFileLen) {
                    return mem
                }
                loadedModMs = modMs
                loadedFileLen = fileLen
                val diskRaw = try {
                    file.readText(Charsets.UTF_8)
                } catch (_: Exception) {
                    null
                }
                if (diskRaw != null) {
                    if (diskRaw == cachedShiftsRawJson && mem != null) {
                        cachedShiftsModMs = modMs
                        cachedShiftsFileLen = fileLen
                        return mem
                    }
                    diskRaw
                } else {
                    null
                }
            } else {
                // Kertaluontoinen migraatio vanhasta NumeronPrefs-avaimesta omaan JSON-tiedostoon
                val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val legacyRaw = prefs.getString("cached_work_shifts_json", null)
                if (legacyRaw != null) {
                    ShiftDomainUtils.writeFileAtomically(file, legacyRaw)
                    prefs.edit().remove("cached_work_shifts_json").apply()
                    loadedModMs = file.lastModified()
                    loadedFileLen = file.length()
                    if (legacyRaw == cachedShiftsRawJson && cachedShiftsList != null) {
                        cachedShiftsModMs = loadedModMs
                        cachedShiftsFileLen = loadedFileLen
                        return cachedShiftsList
                    }
                    legacyRaw
                } else {
                    cachedShiftsModMs = -1L
                    cachedShiftsFileLen = -1L
                    cachedShiftsRawJson = null
                    cachedShiftsList = null
                    null
                }
            }
        }
        if (raw == null) return null

        val parsed = try {
            val zone = ZoneId.systemDefault()
            val arr = JSONArray(raw)
            val list = ArrayList<WorkShift>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val isAllDay = obj.optBoolean("isAllDayLeave", false)
                val startDateStr = obj.optString("startDate", "")
                val endDateStr = obj.optString("endDate", "")
                val startDt = if (isAllDay && startDateStr.isNotEmpty()) {
                    LocalDate.parse(startDateStr).atStartOfDay()
                } else {
                    Instant.ofEpochMilli(obj.getLong("startMs")).atZone(zone).toLocalDateTime()
                }
                val endDt = if (isAllDay && endDateStr.isNotEmpty()) {
                    LocalDate.parse(endDateStr).atStartOfDay()
                } else {
                    Instant.ofEpochMilli(obj.getLong("endMs")).atZone(zone).toLocalDateTime()
                }
                list.add(
                    WorkShift(
                        title = obj.optString("title", "Työvuoro"),
                        start = startDt,
                        end = endDt,
                        isAllDayLeave = isAllDay,
                        location = obj.optString("location", ""),
                        description = obj.optString("description", "")
                    )
                )
            }
            list
        } catch (_: Exception) {
            null
        }
        if (parsed != null) {
            synchronized(cacheLock) {
                cachedShiftsRawJson = raw
                cachedShiftsList = parsed
                if (loadedModMs > 0L) {
                    cachedShiftsModMs = loadedModMs
                    cachedShiftsFileLen = loadedFileLen
                }
            }
        }
        return parsed
    }

    private fun queryFutureOwnedEventIds(context: Context, calendarId: Long): List<Long> {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return emptyList()
        }
        val nowMs = System.currentTimeMillis()
        val userTag = getUserTag(context)
        val ids = mutableListOf<Long>()
        val projection = arrayOf(
            CalendarContract.Events._ID,
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DESCRIPTION
        )
        val selection = "${CalendarContract.Events.CALENDAR_ID} = ? AND " +
            "${CalendarContract.Events.DTEND} > ? AND " +
            "${CalendarContract.Events.DELETED} = 0"
        val selectionArgs = arrayOf(calendarId.toString(), nowMs.toString())

        context.contentResolver.query(CalendarContract.Events.CONTENT_URI, projection, selection, selectionArgs, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val title = c.getString(1) ?: ""
                val desc = c.getString(2) ?: ""
                if (belongsToAnotherUser(desc, userTag)) continue
                if (belongsToCurrentUser(desc, title, userTag)) {
                    ids.add(id)
                }
            }
        }
        return ids
    }

    fun countFutureSyncedEvents(context: Context, calendarId: Long): Int {
        return queryFutureOwnedEventIds(context, calendarId).size
    }

    fun deleteDemoSyncedEvents(context: Context, calendarId: Long): Int {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) != PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED
        ) {
            return 0
        }
        val resolver = context.contentResolver
        val userTag = getUserTag(context)
        val projection = arrayOf(
            CalendarContract.Events._ID,
            CalendarContract.Events.TITLE,
            CalendarContract.Events.EVENT_LOCATION,
            CalendarContract.Events.DESCRIPTION
        )
        val selection = "${CalendarContract.Events.CALENDAR_ID} = ? AND ${CalendarContract.Events.DELETED} = 0"
        val selectionArgs = arrayOf(calendarId.toString())
        val demoIds = mutableListOf<Long>()

        resolver.query(CalendarContract.Events.CONTENT_URI, projection, selection, selectionArgs, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val title = c.getString(1) ?: ""
                val loc = c.getString(2) ?: ""
                val desc = c.getString(3) ?: ""
                if (belongsToAnotherUser(desc, userTag)) continue
                if (!belongsToCurrentUser(desc, title, userTag)) continue
                val isDemoEvent = title.contains("(Demo)", ignoreCase = true) ||
                    loc.equals("Keskusyksikkö Helmi", ignoreCase = true) ||
                    loc.equals("Central Care Unit Helmi", ignoreCase = true) ||
                    loc.equals("Demo-osasto A", ignoreCase = true) ||
                    loc.equals("Demo Ward A", ignoreCase = true) ||
                    desc.contains("Mennyt sairauslomapäivä", ignoreCase = true) ||
                    desc.contains("Past sick leave", ignoreCase = true)
                if (isDemoEvent) {
                    demoIds.add(id)
                }
            }
        }
        var deletedCount = 0
        for (id in demoIds) {
            val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id)
            if (resolver.delete(uri, null, null) > 0) {
                deletedCount++
            }
        }
        return deletedCount
    }

    fun deleteFutureSyncedEvents(context: Context, calendarId: Long): Int {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) != PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED
        ) {
            return 0
        }
        val resolver = context.contentResolver
        val toDeleteIds = queryFutureOwnedEventIds(context, calendarId)
        var deletedCount = 0
        for (id in toDeleteIds) {
            val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id)
            if (resolver.delete(uri, null, null) > 0) {
                deletedCount++
            }
        }
        if (deletedCount > 0) {
            CalendarChangeTracker.clearChanges(context)
            scheduleShiftReminders(context, calendarId)
        }
        return deletedCount
    }

    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return alarmManager.canScheduleExactAlarms()
    }

    private fun cancelAlarmCodes(
        context: Context,
        alarmManager: AlarmManager,
        actionName: String,
        codes: Set<String>,
        keepCodes: Set<String> = emptySet()
    ) {
        for (codeStr in codes) {
            if (codeStr in keepCodes) continue
            val reqCode = codeStr.toIntOrNull() ?: continue
            val cancelIntent = Intent(context, ShiftReminderReceiver.InternalReceiver::class.java).apply {
                action = actionName
            }
            val existingPi = PendingIntent.getBroadcast(
                context,
                reqCode,
                cancelIntent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (existingPi != null) {
                alarmManager.cancel(existingPi)
                existingPi.cancel()
            }
        }
    }

    fun cancelAllShiftReminders(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        cancelAlarmCodes(
            context,
            alarmManager,
            ShiftReminderReceiver.ACTION_SHIFT_REMINDER,
            prefs.getStringSet("scheduled_alarm_req_codes", emptySet()).orEmpty()
        )
        cancelAlarmCodes(
            context,
            alarmManager,
            ShiftReminderReceiver.ACTION_FORGOTTEN_STAMP_CHECK,
            prefs.getStringSet("scheduled_guard_req_codes", emptySet()).orEmpty()
        )
        prefs.edit()
            .remove("scheduled_alarm_req_codes")
            .remove("scheduled_guard_req_codes")
            .remove("next_reminder_ms")
            .remove("next_reminder_label")
            .apply()
    }

    fun scheduleShiftReminders(context: Context, calendarId: Long? = getTargetCalendarId(context)) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val remindersEnabled = prefs.getBoolean("shift_reminders_enabled", true)
        val guardEnabled = prefs.getBoolean("forgotten_stamp_guard_enabled", true)
        if (!remindersEnabled && !guardEnabled) {
            cancelAllShiftReminders(context)
            return
        }

        val minutesBefore = prefs.getInt("reminder_minutes", 30)
        val guardDelayMins = prefs.getInt("forgotten_stamp_guard_minutes", 15).coerceIn(5, 60)
        val userTag = getUserTag(context)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val now = System.currentTimeMillis()
        val guardWindowMs = (guardDelayMins + 15L) * 60_000L
        val minEndMs = now - guardWindowMs
        val twoWeeksAhead = now + 14L * 24 * 60 * 60 * 1000L
        val zone = ZoneId.systemDefault()

        val userShifts = mutableListOf<ReminderEventItem>()
        val cachedShifts = loadCachedShifts(context)

        if (cachedShifts != null) {
            for (shift in cachedShifts) {
                if (shift.isAllDayLeave) continue
                val startMs = shift.start.atZone(zone).toInstant().toEpochMilli()
                val endMs = shift.end.atZone(zone).toInstant().toEpochMilli()
                if (endMs <= minEndMs || startMs >= twoWeeksAhead) continue

                val baseTitle = formatShiftTitle(shift.title, userTag)
                val shiftRoleInfo = shift.description.substringBefore(EVENT_DESCRIPTION_TAG).lineSequence().firstOrNull()?.trim().orEmpty()
                val displayTitle = if (shiftRoleInfo.isNotEmpty()) "$baseTitle ($shiftRoleInfo)" else baseTitle
                userShifts.add(ReminderEventItem(displayTitle, startMs, endMs))
            }
        } else if (calendarId != null &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
        ) {
            val projection = arrayOf(
                CalendarContract.Events.TITLE,
                CalendarContract.Events.DESCRIPTION,
                CalendarContract.Events.DTSTART,
                CalendarContract.Events.DTEND,
                CalendarContract.Events.ALL_DAY
            )
            val selection = "${CalendarContract.Events.CALENDAR_ID} = ? AND " +
                "${CalendarContract.Events.DESCRIPTION} LIKE ? AND " +
                "${CalendarContract.Events.DTEND} > ? AND " +
                "${CalendarContract.Events.DTSTART} < ? AND " +
                "${CalendarContract.Events.DELETED} = 0"
            val selectionArgs = arrayOf(calendarId.toString(), "%$EVENT_DESCRIPTION_TAG%", minEndMs.toString(), twoWeeksAhead.toString())

            context.contentResolver.query(
                CalendarContract.Events.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                "${CalendarContract.Events.DTSTART} ASC"
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val baseTitle = cursor.getString(0) ?: continue
                    val desc = cursor.getString(1) ?: ""
                    val startMs = cursor.getLong(2)
                    val endMs = cursor.getLong(3)
                    val isAllDay = cursor.getInt(4) == 1

                    if (isAllDay) continue
                    if (!belongsToCurrentUser(desc, baseTitle, userTag)) continue

                    val shiftRoleInfo = desc.substringBefore(EVENT_DESCRIPTION_TAG).lineSequence().firstOrNull()?.trim().orEmpty()
                    val displayTitle = if (shiftRoleInfo.isNotEmpty()) "$baseTitle ($shiftRoleInfo)" else baseTitle
                    userShifts.add(ReminderEventItem(displayTitle, startMs, endMs))
                }
            }
        }

        val sortedShifts = userShifts.sortedBy { it.startMs }
        val maxGapMs = 15L * 60_000L
        var earliestNextTriggerMs = Long.MAX_VALUE
        var earliestNextLabel = ""
        val newReqCodes = HashSet<String>()
        val newGuardCodes = HashSet<String>()

        for (i in sortedShifts.indices) {
            val current = sortedShifts[i]
            val prev = if (i > 0) sortedShifts[i - 1] else null
            val next = if (i < sortedShifts.lastIndex) sortedShifts[i + 1] else null

            val continuesFromPrev = prev != null && (current.startMs - prev.endMs) in (-maxGapMs)..maxGapMs
            val continuesToNext = next != null && (next.startMs - current.endMs) in (-maxGapMs)..maxGapMs

            if (!continuesFromPrev) {
                val startStr = Instant.ofEpochMilli(current.startMs).atZone(zone).toLocalTime().format(FMT_TIME)
                if (remindersEnabled) {
                    val startTrigger = current.startMs - (minutesBefore * 60_000L)
                    if (startTrigger > now) {
                        val code = setExactAlarmSafe(
                            context,
                            alarmManager,
                            startTrigger,
                            current.displayTitle,
                            startStr,
                            isEnding = false,
                            shiftStartMs = current.startMs
                        )
                        newReqCodes.add(code.toString())
                        if (startTrigger < earliestNextTriggerMs) {
                            earliestNextTriggerMs = startTrigger
                            earliestNextLabel = "Sisään (${current.displayTitle}, vuoro klo $startStr)"
                        }
                    } else if (now <= current.startMs + 10L * 60_000L && current.endMs - now > 30L * 60_000L) {
                        // Vuoro on alkamassa hetken kuluttua tai juuri alkanut eikä sisäänleimausmuistutusta ole vielä lähetetty
                        val alreadyNotifiedStart = prefs.getLong("notified_ongoing_start_ms", 0L)
                        if (alreadyNotifiedStart != current.startMs) {
                            prefs.edit().putLong("notified_ongoing_start_ms", current.startMs).apply()
                            ShiftReminderReceiver().showReminderNotification(
                                context = context,
                                shiftTitle = current.displayTitle,
                                timeStr = startStr,
                                isEnding = false,
                                rescheduleNext = false,
                                targetTimeMs = current.startMs
                            )
                        }
                    }
                }
                if (guardEnabled) {
                    val guardStartTrigger = current.startMs + (guardDelayMins * 60_000L)
                    if (guardStartTrigger > now) {
                        val gCode = setForgottenGuardAlarmSafe(
                            context,
                            alarmManager,
                            guardStartTrigger,
                            current.displayTitle,
                            startStr,
                            isEnding = false
                        )
                        newGuardCodes.add(gCode.toString())
                    }
                }
            }

            if (!continuesToNext) {
                val endStr = Instant.ofEpochMilli(current.endMs).atZone(zone).toLocalTime().format(FMT_TIME)
                if (remindersEnabled) {
                    val endTrigger = current.endMs - (minutesBefore * 60_000L)
                    if (endTrigger > now) {
                        val code = setExactAlarmSafe(
                            context,
                            alarmManager,
                            endTrigger,
                            current.displayTitle,
                            endStr,
                            isEnding = true,
                            shiftEndMs = current.endMs
                        )
                        newReqCodes.add(code.toString())
                        if (endTrigger < earliestNextTriggerMs) {
                            earliestNextTriggerMs = endTrigger
                            earliestNextLabel = "Ulos (${current.displayTitle}, päättyy klo $endStr)"
                        }
                    } else if (now <= current.endMs + 10L * 60_000L && now >= current.startMs) {
                        // Vuoro on päättymässä tai juuri päättynyt eikä ulosleimausmuistutusta ole vielä lähetetty
                        val alreadyNotifiedEnd = prefs.getLong("notified_ongoing_end_ms", 0L)
                        if (alreadyNotifiedEnd != current.endMs) {
                            prefs.edit().putLong("notified_ongoing_end_ms", current.endMs).apply()
                            ShiftReminderReceiver().showReminderNotification(
                                context = context,
                                shiftTitle = current.displayTitle,
                                timeStr = endStr,
                                isEnding = true,
                                rescheduleNext = false,
                                targetTimeMs = current.endMs
                            )
                        }
                    }
                }
                if (guardEnabled) {
                    val guardEndTrigger = current.endMs + (guardDelayMins * 60_000L)
                    if (guardEndTrigger > now) {
                        val gCode = setForgottenGuardAlarmSafe(
                            context,
                            alarmManager,
                            guardEndTrigger,
                            current.displayTitle,
                            endStr,
                            isEnding = true
                        )
                        newGuardCodes.add(gCode.toString())
                    }
                }
            }
        }

        cancelAlarmCodes(
            context,
            alarmManager,
            ShiftReminderReceiver.ACTION_SHIFT_REMINDER,
            prefs.getStringSet("scheduled_alarm_req_codes", emptySet()).orEmpty(),
            keepCodes = newReqCodes
        )
        cancelAlarmCodes(
            context,
            alarmManager,
            ShiftReminderReceiver.ACTION_FORGOTTEN_STAMP_CHECK,
            prefs.getStringSet("scheduled_guard_req_codes", emptySet()).orEmpty(),
            keepCodes = newGuardCodes
        )

        prefs.edit().apply {
            putStringSet("scheduled_alarm_req_codes", newReqCodes)
            putStringSet("scheduled_guard_req_codes", newGuardCodes)
            if (earliestNextTriggerMs < Long.MAX_VALUE) {
                putLong("next_reminder_ms", earliestNextTriggerMs)
                putString("next_reminder_label", earliestNextLabel)
            } else {
                remove("next_reminder_ms")
                remove("next_reminder_label")
            }
        }.apply()
    }

    private fun scheduleAlarmBroadcast(
        context: Context,
        alarmManager: AlarmManager,
        reqCode: Int,
        intent: Intent,
        triggerMs: Long
    ) {
        val pi = PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            if (canScheduleExactAlarms(context)) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
            }
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
        }
    }

    private fun setExactAlarmSafe(
        context: Context,
        alarmManager: AlarmManager,
        triggerMs: Long,
        title: String,
        timeStr: String,
        isEnding: Boolean,
        shiftStartMs: Long = 0L,
        shiftEndMs: Long = 0L
    ): Int {
        val reqCode = ((triggerMs / 60_000L).toInt() * 2) + (if (isEnding) 1 else 0)
        val intent = Intent(context, ShiftReminderReceiver.InternalReceiver::class.java).apply {
            action = ShiftReminderReceiver.ACTION_SHIFT_REMINDER
            putExtra("SHIFT_TITLE", title)
            putExtra("SHIFT_TIME", timeStr)
            putExtra("IS_ENDING", isEnding)
            if (shiftStartMs > 0L) {
                putExtra("SHIFT_START_MS", shiftStartMs)
            }
            if (shiftEndMs > 0L) {
                putExtra("SHIFT_END_MS", shiftEndMs)
            }
        }
        scheduleAlarmBroadcast(context, alarmManager, reqCode, intent, triggerMs)
        return reqCode
    }

    private fun setForgottenGuardAlarmSafe(
        context: Context,
        alarmManager: AlarmManager,
        triggerMs: Long,
        title: String,
        timeStr: String,
        isEnding: Boolean
    ): Int {
        val reqCode = 500_000 + (((triggerMs / 60_000L).toInt() and 0x3FFFF) * 2) + (if (isEnding) 1 else 0)
        val intent = Intent(context, ShiftReminderReceiver.InternalReceiver::class.java).apply {
            action = ShiftReminderReceiver.ACTION_FORGOTTEN_STAMP_CHECK
            putExtra("SHIFT_TITLE", title)
            putExtra("SHIFT_TIME", timeStr)
            putExtra("IS_ENDING", isEnding)
        }
        scheduleAlarmBroadcast(context, alarmManager, reqCode, intent, triggerMs)
        return reqCode
    }


    private fun isOtherLocationWorkShift(
        context: Context,
        title: String,
        location: String
    ): Boolean = ShiftDomainUtils.isOtherLocation(context, title, location)
}
