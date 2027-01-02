package fi.numeron.vuorovahti

import android.content.Context
import android.content.ClipData
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.time.YearMonth
import android.content.SharedPreferences
import org.json.JSONObject
import kotlin.math.abs

/**
 * Keskitetty domain-logiikka vuorojen kestoille ja luokittelulle, kotiosastotarkistukselle,
 * 3 viikon jaksologiikalle, toiverajoille, viikonpäiville, tiedostokirjoitukselle ja HTTP UA:lle.
 */
internal object ShiftDomainUtils {

    enum class ShiftCategory { MORNING, EVENING, NIGHT }

    data class PeriodRange(
        val index: Long,
        val start: LocalDate,
        val end: LocalDate
    )

    const val PREFS_NAME = "NumeronPrefs"
    const val PERIOD_DAYS = 21L
    const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    fun getWeekdaysShort(context: Context): Array<String> =
        DemoModeHelper.strArray(context, R.array.weekdays_short)

    fun getWeekdaysFull(context: Context): Array<String> =
        DemoModeHelper.strArray(context, R.array.weekdays_full)

    val FMT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    val FMT_TIME_H_MM: DateTimeFormatter = DateTimeFormatter.ofPattern("H:mm")
    val FMT_DATE_PADDED: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")
    val FMT_SHORT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d.M.")
    val FMT_DATE_SINGLE: DateTimeFormatter = DateTimeFormatter.ofPattern("d.M.yyyy")
    val FMT_DAY_MONTH_PADDED: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.")
    val FMT_DATE_US: DateTimeFormatter = DateTimeFormatter.ofPattern("MM/dd/yyyy")
    val FMT_DATE_TIME_FULL: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
    val FMT_DATE_TIME_SHORT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM. HH:mm")
    val FMT_TS_FI: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy 'klo' HH:mm")
    val FMT_TS_EN: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy 'at' HH:mm")

    val MONTH_CACHE_FILE_REGEX = Regex("^vv_month_(\\d{4})_(\\d{1,2})\\.json$")
    val LEADING_NUMS_REGEX = Regex("^\\d+\\s*")
    private val GENERIC_SHIFT_PLACEHOLDER_REGEX = Regex(
        "^(?:\\d+\\s+)?(?:työ(?:tä|aikaa?|vuoroa?)?|vuoroa?|töitä|works?(?:\\s+time)?|shifts?|arbeten?|arbetstid|pass)$",
        RegexOption.IGNORE_CASE
    )

    /**
     * Tunnistaa Numeronin kuukausinäkymän tiivistetyn monivuoropäivän yleisnimikkeen
     * (esim. "2 työtä", "työtä", "2 works", "2 shifts"), joka ei ole oikea toimipiste.
     */
    fun isGenericShiftPlaceholder(raw: String?): Boolean {
        val cleaned = raw?.trim()?.replace(MULTI_SPACE_REGEX, " ").orEmpty()
        if (cleaned.isEmpty()) return false
        return GENERIC_SHIFT_PLACEHOLDER_REGEX.matches(cleaned)
    }
    private val NON_ALNUM_REGEX = Regex("[^a-zåäö0-9]+")
    val MULTI_SPACE_REGEX = Regex("\\s+")
    private val UNIT_SEGMENT_SPLIT_REGEX = Regex("(?:\\s+[-–—]\\s+|[/,;|•·()]+)")
    private val UNIT_WORD_SPLIT_REGEX = Regex("[\\s_]+")
    private val UNIT_STOP_WORDS = setOf("ja", "tai", "sekä", "the", "and", "for", "with")
    private val STAMP_TIME_REGEX = Regex("(\\d{1,2}):(\\d{2})")
    private val STAMP_DATE_DMY_REGEX = Regex("(\\d{1,2})\\.(\\d{1,2})\\.(\\d{4})")
    private val STAMP_DATE_MDY_REGEX = Regex("(\\d{1,2})/(\\d{1,2})/(\\d{4})")
    private val STAMP_DATE_ISO_REGEX = Regex("(\\d{4})-(\\d{1,2})-(\\d{1,2})")
    private val HTML_TAG_REGEX = Regex("<[^>]+>")
    private val BULLETIN_RANGE_REGEX = Regex("(\\d{1,2})\\.(\\d{1,2})\\.(?:(\\d{4}))?\\s*[-–—]\\s*(\\d{1,2})\\.(\\d{1,2})\\.(\\d{4})")
    private val BULLETIN_PERIOD_LABEL_REGEX = Regex("(?:jakso\\w*|lista\\w*|period)\\s+(\\d{1,2}/\\d{4})", RegexOption.IGNORE_CASE)
    private val BULLETIN_DEADLINE_BEFORE_REGEX = Regex("(\\d{1,2})\\.(\\d{1,2})\\.(?:(\\d{4}))?(?:\\s*(?:klo\\s*\\d{1,2}[:.]\\d{2}))?\\s*mennessä", RegexOption.IGNORE_CASE)
    private val BULLETIN_DEADLINE_AFTER_REGEX = Regex("(?:viimeistään|päättyy|sulkeutuu|lukitt\\w*|lukitaan|by|deadline|until|locks?|locked)\\s+(?:[a-zäöå]+\\s+)?(\\d{1,2})\\.(\\d{1,2})\\.(?:(\\d{4}))?", RegexOption.IGNORE_CASE)
    private val fileIoLock = Any()

    fun parseFlexibleServerDate(raw: String): LocalDate? {
        val clean = raw.trim()
        if (clean.isEmpty()) return null
        val dmy = STAMP_DATE_DMY_REGEX.find(clean)
        if (dmy != null) {
            return try {
                LocalDate.of(dmy.groupValues[3].toInt(), dmy.groupValues[2].toInt(), dmy.groupValues[1].toInt())
            } catch (_: Exception) {
                null
            }
        }
        val mdy = STAMP_DATE_MDY_REGEX.find(clean)
        if (mdy != null) {
            return try {
                LocalDate.of(mdy.groupValues[3].toInt(), mdy.groupValues[1].toInt(), mdy.groupValues[2].toInt())
            } catch (_: Exception) {
                null
            }
        }
        val iso = STAMP_DATE_ISO_REGEX.find(clean)
        if (iso != null) {
            return try {
                LocalDate.of(iso.groupValues[1].toInt(), iso.groupValues[2].toInt(), iso.groupValues[3].toInt())
            } catch (_: Exception) {
                null
            }
        }
        return null
    }

    fun parseStampRowDateTime(
        row: StampHistoryRow,
        referenceDate: LocalDate = LocalDate.now()
    ): LocalDateTime? {
        val timeMatch = STAMP_TIME_REGEX.find(row.timeText.trim()) ?: return null
        val hh = timeMatch.groupValues[1].toIntOrNull() ?: return null
        val mm = timeMatch.groupValues[2].toIntOrNull() ?: return null
        val time = try {
            LocalTime.of(hh, mm)
        } catch (_: Exception) {
            return null
        }
        val dayClean = row.dayText.trim().lowercase()
        val date = when {
            dayClean == "tänään" || dayClean == "today" || dayClean == "idag" -> referenceDate
            dayClean == "eilen" || dayClean == "yesterday" || dayClean == "igår" -> referenceDate.minusDays(1)
            else -> parseFlexibleServerDate(dayClean)
        } ?: return null
        return LocalDateTime.of(date, time)
    }

    fun parseStampRowEpochMs(row: StampHistoryRow, zone: ZoneId = ZoneId.systemDefault()): Long? =
        parseStampRowDateTime(row)?.atZone(zone)?.toInstant()?.toEpochMilli()

    fun normalizeRequestFilter(filter: String): String = when (filter) {
        "old", "removed" -> filter
        else -> "active"
    }

    fun classifyShift(
        startMinutes: Int,
        endMinutes: Int,
        crossesMidnight: Boolean = endMinutes < startMinutes
    ): ShiftCategory = when {
        crossesMidnight || startMinutes >= 20 * 60 || startMinutes < 4 * 60 -> ShiftCategory.NIGHT
        startMinutes >= 11 * 60 + 30 -> ShiftCategory.EVENING
        else -> ShiftCategory.MORNING
    }

    fun classifyShift(shift: CalendarDisplayShift): ShiftCategory =
        classifyShift(shift.startMinutes, shift.endMinutes, shift.endMinutes < shift.startMinutes)

    fun classifyShift(shift: WorkShift): ShiftCategory {
        val startMin = shift.start.hour * 60 + shift.start.minute
        val endMin = shift.end.hour * 60 + shift.end.minute
        val crossesMidnight = shift.end.toLocalDate().isAfter(shift.start.toLocalDate()) || endMin < startMin
        return classifyShift(startMin, endMin, crossesMidnight)
    }

    fun shiftDurationMinutes(startMinutes: Int, endMinutes: Int): Int =
        if (endMinutes >= startMinutes) {
            endMinutes - startMinutes
        } else {
            (24 * 60 - startMinutes) + endMinutes
        }

    fun shiftDurationMinutes(shift: CalendarDisplayShift): Int =
        shiftDurationMinutes(shift.startMinutes, shift.endMinutes)

    fun resolveShiftZonedBounds(
        date: LocalDate,
        startMinutes: Int,
        endMinutes: Int,
        zone: ZoneId = ZoneId.systemDefault()
    ): Pair<ZonedDateTime, ZonedDateTime> {
        val safeStart = startMinutes.coerceIn(0, 24 * 60 - 1)
        val safeEnd = endMinutes.coerceIn(0, 24 * 60)
        val startDt = LocalDateTime.of(date, LocalTime.of(safeStart / 60, safeStart % 60))
        val endDate = if (safeEnd < safeStart || safeEnd == 24 * 60) date.plusDays(1) else date
        val endTime = if (safeEnd == 24 * 60) LocalTime.MIDNIGHT else LocalTime.of(safeEnd / 60, safeEnd % 60)
        val endDt = LocalDateTime.of(endDate, endTime)
        val startZdt = startDt.atZone(zone)
        var endZdt = endDt.atZone(zone)
        if (!endZdt.isAfter(startZdt) && endDt.isAfter(startDt)) {
            endZdt = endZdt.withLaterOffsetAtOverlap()
        }
        return startZdt to endZdt
    }

    fun shiftDurationMinutes(
        date: LocalDate,
        startMinutes: Int,
        endMinutes: Int,
        zone: ZoneId = ZoneId.systemDefault()
    ): Int {
        val (startZdt, endZdt) = resolveShiftZonedBounds(date, startMinutes, endMinutes, zone)
        return Duration.between(startZdt, endZdt).toMinutes().toInt().coerceAtLeast(0)
    }

    fun shiftDurationMinutes(
        date: LocalDate,
        shift: CalendarDisplayShift,
        zone: ZoneId = ZoneId.systemDefault()
    ): Int = shiftDurationMinutes(date, shift.startMinutes, shift.endMinutes, zone)

    data class BundledDisplayShift(
        val primary: CalendarDisplayShift,
        val parts: List<CalendarDisplayShift>,
        val isBundled: Boolean
    )

    fun bundleConsecutiveDisplayShifts(
        shifts: List<CalendarDisplayShift>,
        maxGapMinutes: Int = 15
    ): List<BundledDisplayShift> {
        if (shifts.isEmpty()) return emptyList()
        if (shifts.size == 1) {
            val s = shifts.first()
            return listOf(BundledDisplayShift(primary = s, parts = listOf(s), isBundled = false))
        }
        val sorted = shifts.sortedWith(compareBy<CalendarDisplayShift> { it.startMinutes }.thenBy { it.endMinutes })
        val result = ArrayList<BundledDisplayShift>(sorted.size)
        var chain = mutableListOf(sorted.first())

        fun flushChain() {
            if (chain.size == 1) {
                val single = chain.first()
                result.add(BundledDisplayShift(primary = single, parts = listOf(single), isBundled = false))
            } else {
                val first = chain.first()
                val last = chain.last()
                val locs = chain.map { it.location.trim() }.filter { it.isNotEmpty() }.distinct()
                val names = chain.map { it.shiftName.trim() }.filter { it.isNotEmpty() }.distinct()
                val roles = chain.map { it.role.trim() }.filter { it.isNotEmpty() }.distinct()
                val merged = CalendarDisplayShift(
                    startText = first.startText,
                    endText = last.endText,
                    startMinutes = first.startMinutes,
                    endMinutes = last.endMinutes,
                    location = locs.joinToString(" • "),
                    shiftName = names.joinToString(" / "),
                    role = roles.joinToString(" / "),
                    rawTitle = first.rawTitle
                )
                result.add(BundledDisplayShift(primary = merged, parts = chain.toList(), isBundled = true))
            }
        }

        for (i in 1 until sorted.size) {
            val prev = chain.last()
            val next = sorted[i]
            val prevCrossesMidnight = prev.endMinutes < prev.startMinutes
            val gap = next.startMinutes - prev.endMinutes
            if (!prevCrossesMidnight && gap in (-maxGapMinutes)..maxGapMinutes) {
                chain.add(next)
            } else {
                flushChain()
                chain = mutableListOf(next)
            }
        }
        flushChain()
        return result
    }

    fun decimalSeparator(en: Boolean): String = if (en) "." else ","

    fun formatHoursDecimal(totalMinutes: Int, en: Boolean): String {
        val sep = decimalSeparator(en)
        return String.format(Locale.US, "%.1f", totalMinutes / 60.0).replace(".", sep)
    }

    fun formatSignedHoursDecimal(diffMinutes: Int, en: Boolean): String {
        val sep = decimalSeparator(en)
        if (diffMinutes == 0) return "±0${sep}0 h"
        val sign = if (diffMinutes > 0) "+" else "−"
        val absStr = formatHoursDecimal(abs(diffMinutes), en)
        return "$sign$absStr h"
    }

    fun formatDurationShort(context: Context, mins: Long): String {
        val safeMins = mins.coerceAtLeast(0L)
        val h = safeMins / 60L
        val m = safeMins % 60L
        return when {
            h > 0L && m > 0L -> DemoModeHelper.str(context, R.string.dur_hm, h, m)
            h > 0L -> DemoModeHelper.str(context, R.string.dur_h, h)
            else -> DemoModeHelper.str(context, R.string.dur_m, m)
        }
    }

    fun formatDecimal(value: Double, en: Boolean, decimals: Int = 1): String {
        val sep = decimalSeparator(en)
        val safe = if (value.isFinite() && value >= 0.0) value else 0.0
        val fmt = if (decimals <= 0) "%,.0f" else "%,.${decimals}f"
        return String.format(Locale.US, fmt, safe).replace(",", " ").replace(".", sep)
    }

    fun formatClockMinutes(mins: Int): String {
        val norm = if (mins == 24 * 60) 0 else mins.coerceIn(0, 24 * 60 - 1)
        return String.format(Locale.US, "%d:%02d", norm / 60, norm % 60)
    }

    fun normalizeUnitToken(raw: String): String {
        val noLeadingNums = raw.replace(LEADING_NUMS_REGEX, " ")
        return noLeadingNums.lowercase()
            .replace(NON_ALNUM_REGEX, " ")
            .trim()
            .replace(MULTI_SPACE_REGEX, " ")
    }

    fun extractSuggestedUnitTokens(locations: Iterable<String>, maxCount: Int = 14): List<String> {
        // norm -> Triple(näyttöteksti, esiintymiskerrat, sanojen määrä)
        val counts = LinkedHashMap<String, Triple<String, Int, Int>>()
        for (rawLoc in locations) {
            if (isGenericShiftPlaceholder(rawLoc)) continue
            val cleanFull = rawLoc.replace(LEADING_NUMS_REGEX, "").trim()
            if (cleanFull.length < 2 || isGenericShiftPlaceholder(cleanFull)) continue

            val perShift = LinkedHashMap<String, Pair<String, Int>>()

            fun register(rawPart: String, isSingleWord: Boolean) {
                val trimmed = rawPart
                    .replace(LEADING_NUMS_REGEX, "")
                    .trim()
                    .trim('-', '–', '—', '.', ',', ':', ';', '(', ')', '/')
                    .replace(MULTI_SPACE_REGEX, " ")
                    .trim()
                val norm = normalizeUnitToken(trimmed)
                if (trimmed.length < 2 || norm.length < 2) return
                if (FinnishMunicipalities.isMunicipality(trimmed)) return
                if (isSingleWord) {
                    if (norm in UNIT_STOP_WORDS) return
                    if (norm.length < 3 && norm.none { it.isDigit() }) return
                }
                val wordCount = norm.split(' ').count { it.isNotEmpty() }
                if (!perShift.containsKey(norm)) {
                    perShift[norm] = trimmed to wordCount
                }
            }

            register(cleanFull, isSingleWord = false)
            for (seg in cleanFull.split(UNIT_SEGMENT_SPLIT_REGEX)) {
                val s = seg.trim()
                if (s.isEmpty()) continue
                val segIsSingle = !s.contains(' ') && !s.contains('_')
                register(s, isSingleWord = segIsSingle)
                for (w in s.split(UNIT_WORD_SPLIT_REGEX)) {
                    if (w.isNotEmpty()) {
                        register(w, isSingleWord = true)
                    }
                }
            }

            for ((norm, pair) in perShift) {
                val prev = counts[norm]
                counts[norm] = if (prev == null) {
                    Triple(pair.first, 1, pair.second)
                } else {
                    Triple(prev.first, prev.second + 1, prev.third)
                }
            }
        }

        return counts.values
            .sortedWith(
                compareByDescending<Triple<String, Int, Int>> { it.second }
                    .thenBy { it.third > 1 }
                    .thenBy { it.first.length }
                    .thenBy { it.first.lowercase() }
            )
            .map { it.first }
            .take(maxCount)
    }

    @Volatile
    var unitMergeVersion: Int = 0
        private set

    private val unitMergeCacheLock = Any()
    private var cachedUnitMergeDemo: Boolean? = null
    private var cachedUnitMergeRaw: String? = null
    private var cachedUnitMergeMap: Map<String, String> = emptyMap()

    fun invalidateUnitMergeCache() {
        synchronized(unitMergeCacheLock) {
            cachedUnitMergeDemo = null
            cachedUnitMergeRaw = null
            cachedUnitMergeMap = emptyMap()
        }
        cachedInferredHomeKey = ""
        cachedInferredHomeAtMs = 0L
        unitMergeVersion++
    }

    fun getUnitMergeMap(context: Context): Map<String, String> {
        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val key = demoScopedPrefKey(context, PrefKeys.UNIT_MERGE_MAP_JSON)
        val raw = context.numeronPrefs().getString(key, "").orEmpty().trim()
        synchronized(unitMergeCacheLock) {
            if (cachedUnitMergeDemo == isDemo && cachedUnitMergeRaw == raw) {
                return cachedUnitMergeMap
            }
        }
        val result = if (raw.isEmpty()) {
            emptyMap()
        } else {
            val map = LinkedHashMap<String, String>()
            try {
                val obj = JSONObject(raw)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next().trim()
                    val v = obj.optString(k, "").trim()
                    if (k.isNotEmpty() && v.isNotEmpty() && k != v) {
                        map[k] = v
                    }
                }
            } catch (_: Exception) {
            }
            map
        }
        synchronized(unitMergeCacheLock) {
            cachedUnitMergeDemo = isDemo
            cachedUnitMergeRaw = raw
            cachedUnitMergeMap = result
        }
        return result
    }

    fun resolveMergedUnitName(rawUnit: String, mergeMap: Map<String, String>): String {
        val initial = rawUnit.trim()
        if (initial.isEmpty() || mergeMap.isEmpty()) return initial
        var normLookup: Map<String, String>? = null
        fun findNext(cur: String): String? {
            mergeMap[cur]?.let { return it }
            val stripped = cur.replace(LEADING_NUMS_REGEX, "").trim()
            if (stripped.isNotEmpty() && stripped != cur) {
                mergeMap[stripped]?.let { return it }
            }
            val lookup = normLookup ?: LinkedHashMap<String, String>(mergeMap.size).also { m ->
                for ((k, v) in mergeMap) {
                    val nk = normalizeUnitToken(k)
                    if (nk.isNotEmpty() && nk !in m) m[nk] = v
                }
                normLookup = m
            }
            val curNorm = normalizeUnitToken(cur)
            return if (curNorm.isNotEmpty()) lookup[curNorm] else null
        }
        var cur = initial
        val visited = HashSet<String>()
        var steps = 0
        while (steps < 8 && cur.isNotEmpty()) {
            val curKey = cur.lowercase()
            if (!visited.add(curKey)) break
            val next = findNext(cur) ?: break
            if (next.equals(cur, ignoreCase = true)) break
            cur = next
            steps++
        }
        return cur
    }

    fun resolveMergedUnitName(context: Context, rawUnit: String): String =
        resolveMergedUnitName(rawUnit, getUnitMergeMap(context))

    @Volatile
    private var cachedInferredHomeKey: String = ""
    @Volatile
    private var cachedInferredHomeAtMs: Long = 0L
    @Volatile
    private var cachedInferredHomeMunicipalities: Set<String> = emptySet()

    private fun resolveHomeMunicipalities(context: Context, homeUnitRaw: String): Set<String> {
        val homeTrimmed = homeUnitRaw.trim()
        if (homeTrimmed.isEmpty()) return emptySet()

        val mergeMap = getUnitMergeMap(context)
        val direct = LinkedHashSet<String>()
        direct.addAll(FinnishMunicipalities.extractMunicipalities(homeTrimmed))
        if (mergeMap.isNotEmpty()) {
            for (part in homeTrimmed.split(",", ";", "|")) {
                val resolvedPart = resolveMergedUnitName(part, mergeMap)
                if (resolvedPart.isNotEmpty()) {
                    direct.addAll(FinnishMunicipalities.extractMunicipalities(resolvedPart))
                }
            }
        }
        if (direct.isNotEmpty()) return direct

        val isDemo = DemoModeHelper.isDemoEnabled(context)
        val cacheKey = "$isDemo|$unitMergeVersion|${homeTrimmed.lowercase()}"
        val nowMs = System.currentTimeMillis()
        if (cachedInferredHomeKey == cacheKey && (nowMs - cachedInferredHomeAtMs) < 30_000L) {
            return cachedInferredHomeMunicipalities
        }

        val found = LinkedHashSet<String>()
        try {
            val shifts = loadCachedOrDemoWorkShifts(context)
            for (sh in shifts) {
                if (sh.isAllDayLeave || sh.location.isBlank()) continue
                if (!isOtherLocation(homeTrimmed, mergeMap, sh.location, sh.title)) {
                    val resolvedLoc = resolveMergedUnitName(sh.location, mergeMap)
                    found.addAll(FinnishMunicipalities.extractMunicipalities(resolvedLoc))
                }
            }
            if (!isDemo && found.isEmpty()) {
                val curYm = YearMonth.now()
                for (ym in listOf(curYm.minusMonths(1), curYm, curYm.plusMonths(1))) {
                    val mc = NumeronCacheStore.loadMonthDisplayCache(context, ym.year, ym.monthValue) ?: continue
                    for (day in mc.days.values) {
                        for (sh in day.shifts) {
                            if (sh.location.isBlank()) continue
                            if (!isOtherLocation(homeTrimmed, mergeMap, sh.location, sh.rawTitle)) {
                                val resolvedLoc = resolveMergedUnitName(sh.location, mergeMap)
                                found.addAll(FinnishMunicipalities.extractMunicipalities(resolvedLoc))
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }

        cachedInferredHomeKey = cacheKey
        cachedInferredHomeAtMs = nowMs
        cachedInferredHomeMunicipalities = found
        return found
    }

    fun formatDisplayLocation(
        context: Context,
        locationRaw: String,
        homeUnitRaw: String = DemoModeHelper.resolveHomeUnitName(context)
    ): String {
        val trimmed = locationRaw.trim()
        if (trimmed.isEmpty()) return ""
        val mergeMap = getUnitMergeMap(context)
        val resolved = if (mergeMap.isNotEmpty()) resolveMergedUnitName(trimmed, mergeMap) else trimmed
        val baseLoc = resolved.ifBlank { trimmed }
        val homeTrimmed = homeUnitRaw.trim()
        if (homeTrimmed.isEmpty()) return baseLoc

        val homeMunicipalities = resolveHomeMunicipalities(context, homeTrimmed)
        if (homeMunicipalities.isEmpty()) return baseLoc

        val locMunicipalities = FinnishMunicipalities.extractMunicipalities(baseLoc)
        val matching = locMunicipalities.intersect(homeMunicipalities)
        if (matching.isEmpty()) return baseLoc

        return FinnishMunicipalities.stripMunicipalities(baseLoc, matching)
    }

    fun isOtherLocation(
        homeUnitRaw: String,
        mergeMap: Map<String, String>,
        vararg candidatesRaw: String
    ): Boolean {
        val rawHomeParts = homeUnitRaw
            .split(",", ";", "|")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val homeTokens = LinkedHashSet<String>()
        for (part in rawHomeParts) {
            val normOrig = normalizeUnitToken(part)
            if (normOrig.length >= 2) homeTokens.add(normOrig)
            if (mergeMap.isNotEmpty()) {
                val mergedPart = resolveMergedUnitName(part, mergeMap)
                val normMerged = normalizeUnitToken(mergedPart)
                if (normMerged.length >= 2) homeTokens.add(normMerged)
            }
        }
        if (homeTokens.isEmpty()) return false

        val candidates = ArrayList<String>(candidatesRaw.size)
        for (raw in candidatesRaw) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            val merged = if (mergeMap.isNotEmpty()) resolveMergedUnitName(trimmed, mergeMap) else trimmed
            val wasMerged = !merged.equals(trimmed, ignoreCase = true)
            if (!wasMerged && isGenericShiftPlaceholder(trimmed)) continue
            val norm = normalizeUnitToken(merged)
            if (norm.isNotEmpty() && (wasMerged || !isGenericShiftPlaceholder(norm))) {
                candidates.add(norm)
            }
        }
        if (candidates.isEmpty()) return false

        val matchesHome = candidates.any { cand ->
            homeTokens.any { h ->
                cand.contains(h) || (cand.length >= 3 && h.contains(cand))
            }
        }
        return !matchesHome
    }

    fun isOtherLocation(homeUnitRaw: String, vararg candidatesRaw: String): Boolean =
        isOtherLocation(homeUnitRaw, emptyMap(), *candidatesRaw)

    fun isOtherLocation(context: Context, vararg candidatesRaw: String): Boolean {
        if (!DemoModeHelper.isHighlightOtherLocationEnabled(context)) return false
        val homeUnitRaw = DemoModeHelper.resolveHomeUnitName(context)
        return isOtherLocation(homeUnitRaw, getUnitMergeMap(context), *candidatesRaw)
    }

    fun resolvePeriodAnchorMonday(context: Context): LocalDate {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rawAnchor = prefs.getString(PrefKeys.SHIFT_PERIOD_ANCHOR_ISO, "2026-12-28").orEmpty().trim()
        val parsedAnchor = try {
            LocalDate.parse(rawAnchor)
        } catch (_: Exception) {
            LocalDate.of(2026, 12, 28)
        }
        return parsedAnchor.with(DayOfWeek.MONDAY)
    }

    fun resolvePeriodRange(date: LocalDate, anchorMonday: LocalDate): PeriodRange {
        val monday = date.with(DayOfWeek.MONDAY)
        val idx = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, monday), PERIOD_DAYS)
        val start = anchorMonday.plusDays(idx * PERIOD_DAYS)
        return PeriodRange(idx, start, start.plusDays(PERIOD_DAYS - 1L))
    }

    fun resolvePeriodRange(context: Context, date: LocalDate): PeriodRange =
        resolvePeriodRange(date, resolvePeriodAnchorMonday(context))

    private fun normalizeBulletinCombinedText(item: BulletinItem): String {
        val plainBody = item.htmlBody
            .replace("&nbsp;", " ", ignoreCase = true)
            .replace("&ndash;", "-", ignoreCase = true)
            .replace("&mdash;", "-", ignoreCase = true)
            .replace(HTML_TAG_REGEX, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
        return "${item.title} $plainBody".trim()
    }

    fun parseRequestDeadlineFromBulletin(item: BulletinItem): PeriodRequestDeadline? {
        val combined = normalizeBulletinCombinedText(item)
        val lower = combined.lowercase()
        if (!lower.contains("toive") && !lower.contains("request") && !lower.contains("lukit") && !lower.contains("lock")) return null

        val rangeMatch = BULLETIN_RANGE_REGEX.find(combined) ?: return null
        val sDay = rangeMatch.groupValues[1].toIntOrNull() ?: return null
        val sMonth = rangeMatch.groupValues[2].toIntOrNull() ?: return null
        val sYearRaw = rangeMatch.groupValues[3].toIntOrNull()
        val eDay = rangeMatch.groupValues[4].toIntOrNull() ?: return null
        val eMonth = rangeMatch.groupValues[5].toIntOrNull() ?: return null
        val eYear = rangeMatch.groupValues[6].toIntOrNull() ?: return null
        val sYear = sYearRaw ?: if (sMonth > eMonth) eYear - 1 else eYear

        val periodStart = try { LocalDate.of(sYear, sMonth, sDay) } catch (_: Exception) { return null }
        val periodEnd = try { LocalDate.of(eYear, eMonth, eDay) } catch (_: Exception) { return null }
        val spanDays = ChronoUnit.DAYS.between(periodStart, periodEnd) + 1L
        if (spanDays !in 7L..60L) return null

        val withoutRange = combined.substring(0, rangeMatch.range.first) + " " +
            combined.substring(rangeMatch.range.last + 1)
        val dlMatch = BULLETIN_DEADLINE_BEFORE_REGEX.find(withoutRange)
            ?: BULLETIN_DEADLINE_AFTER_REGEX.find(withoutRange)
            ?: return null
        val dDay = dlMatch.groupValues[1].toIntOrNull() ?: return null
        val dMonth = dlMatch.groupValues[2].toIntOrNull() ?: return null
        val dYearRaw = dlMatch.groupValues[3].toIntOrNull()
        val deadlineDate = try {
            if (dYearRaw != null) {
                LocalDate.of(dYearRaw, dMonth, dDay)
            } else {
                val cand = LocalDate.of(periodStart.year, dMonth, dDay)
                if (!cand.isBefore(periodStart)) LocalDate.of(periodStart.year - 1, dMonth, dDay) else cand
            }
        } catch (_: Exception) {
            return null
        }

        val daysBeforeStart = ChronoUnit.DAYS.between(deadlineDate, periodStart)
        if (daysBeforeStart !in 1L..180L) return null

        val periodLabel = BULLETIN_PERIOD_LABEL_REGEX.find(combined)?.groupValues?.getOrNull(1).orEmpty()
        return PeriodRequestDeadline(
            periodStart = periodStart,
            periodEnd = periodEnd,
            deadlineDate = deadlineDate,
            periodLabel = periodLabel
        )
    }

    fun formatCompactRequestBulletinHeadline(context: Context, item: BulletinItem): String? {
        val dl = parseRequestDeadlineFromBulletin(item)
        if (dl != null) {
            val ddmm = dl.deadlineDate.format(FMT_SHORT_DATE)
            return if (dl.periodLabel.isNotBlank()) {
                DemoModeHelper.str(context, R.string.req_deadline_compact, dl.periodLabel, ddmm)
            } else {
                DemoModeHelper.str(context, R.string.req_deadline_compact_no_label, ddmm)
            }
        }

        // Varapolku: tiedotteessa on toive-maininta, jaksonumero ja jättöpäivä, mutta ei suluissa olevaa aikaväliä
        val combined = normalizeBulletinCombinedText(item)
        val lower = combined.lowercase()
        if (!lower.contains("toive") && !lower.contains("request") && !lower.contains("lukit") && !lower.contains("lock")) return null

        val periodLabel = BULLETIN_PERIOD_LABEL_REGEX.find(combined)?.groupValues?.getOrNull(1).orEmpty()
        if (periodLabel.isBlank()) return null

        val rangeMatch = BULLETIN_RANGE_REGEX.find(combined)
        val searchText = if (rangeMatch != null) {
            combined.substring(0, rangeMatch.range.first) + " " + combined.substring(rangeMatch.range.last + 1)
        } else {
            combined
        }
        val dlMatch = BULLETIN_DEADLINE_BEFORE_REGEX.find(searchText)
            ?: BULLETIN_DEADLINE_AFTER_REGEX.find(searchText)
            ?: return null
        val dDay = dlMatch.groupValues[1].toIntOrNull() ?: return null
        val dMonth = dlMatch.groupValues[2].toIntOrNull() ?: return null
        if (dDay !in 1..31 || dMonth !in 1..12) return null

        val ddmm = "$dDay.$dMonth."
        return DemoModeHelper.str(context, R.string.req_deadline_compact, periodLabel, ddmm)
    }

    fun parseRequestDeadlinesFromBulletins(items: List<BulletinItem>): List<PeriodRequestDeadline> {
        if (items.isEmpty()) return emptyList()
        val byStart = LinkedHashMap<LocalDate, PeriodRequestDeadline>()
        for (item in items) {
            val parsed = parseRequestDeadlineFromBulletin(item) ?: continue
            // Uusin tiedote (listan alkupäässä) jää voimaan samalle jaksolle
            byStart.putIfAbsent(parsed.periodStart, parsed)
        }
        return byStart.values.sortedBy { it.periodStart }
    }

    private fun findRawBulletinDeadlineForDate(context: Context, targetDate: LocalDate): PeriodRequestDeadline? {
        val deadlines = if (DemoModeHelper.isDemoEnabled(context)) {
            parseRequestDeadlinesFromBulletins(DemoModeHelper.generateDemoBulletins(context))
        } else {
            NumeronCacheStore.getCurrentBulletinDeadlines(context)
        }
        return deadlines.firstOrNull { d ->
            !targetDate.isBefore(d.periodStart) && !targetDate.isAfter(d.periodEnd)
        }
    }

    fun findRequestDeadlineForDate(context: Context, targetDate: LocalDate): PeriodRequestDeadline? {
        val today = LocalDate.now()
        return findRawBulletinDeadlineForDate(context, targetDate)
            ?.takeIf { !today.isAfter(it.deadlineDate) }
    }

    fun getNewRequestBlockReason(context: Context, targetDate: LocalDate): String? {
        val today = LocalDate.now()
        val anchorMonday = resolvePeriodAnchorMonday(context)
        val targetIdx = resolvePeriodRange(targetDate, anchorMonday).index
        val currentIdx = resolvePeriodRange(today, anchorMonday).index
        if (targetIdx < currentIdx) {
            return DemoModeHelper.str(context, R.string.req_block_past_list)
        }
        if (targetIdx == currentIdx) {
            return DemoModeHelper.str(context, R.string.req_block_current_list)
        }

        val bulletinDeadline = findRawBulletinDeadlineForDate(context, targetDate)
        if (bulletinDeadline != null) {
            return if (today.isAfter(bulletinDeadline.deadlineDate)) {
                DemoModeHelper.str(context, R.string.req_block_deadline_ended)
            } else {
                null
            }
        }

        return if (targetIdx == currentIdx + 1L || targetIdx == currentIdx + 2L) {
            DemoModeHelper.str(context, R.string.req_block_deadline_ended)
        } else {
            null
        }
    }

    fun isNewRequestBlockedForPeriod(context: Context, targetDate: LocalDate): Boolean =
        getNewRequestBlockReason(context, targetDate) != null

    private fun resolveFirstAllowedNewRequestDateWithDeadlines(
        context: Context,
        deadlines: List<PeriodRequestDeadline>
    ): LocalDate {
        val today = LocalDate.now()
        val anchorMonday = resolvePeriodAnchorMonday(context)
        val currentRange = resolvePeriodRange(today, anchorMonday)
        val currentIdx = currentRange.index
        var candidate = currentRange.end.plusDays(1L)
        if (!candidate.isAfter(today)) {
            candidate = today.plusDays(1L)
        }
        for (i in 0 until 366) {
            val targetIdx = resolvePeriodRange(candidate, anchorMonday).index
            if (targetIdx > currentIdx) {
                val dl = deadlines.firstOrNull { d ->
                    !candidate.isBefore(d.periodStart) && !candidate.isAfter(d.periodEnd)
                }
                val blocked = if (dl != null) {
                    today.isAfter(dl.deadlineDate)
                } else {
                    targetIdx == currentIdx + 1L || targetIdx == currentIdx + 2L
                }
                if (!blocked) {
                    return candidate
                }
            }
            candidate = candidate.plusDays(1L)
        }
        return currentRange.start.plusDays(3L * PERIOD_DAYS)
    }

    fun resolveFirstAllowedNewRequestDateFromMemory(context: Context): LocalDate? {
        val deadlines = if (DemoModeHelper.isDemoEnabled(context)) {
            parseRequestDeadlinesFromBulletins(DemoModeHelper.generateDemoBulletins(context))
        } else {
            NumeronCacheStore.getMemoryCachedBulletinDeadlines() ?: return null
        }
        return resolveFirstAllowedNewRequestDateWithDeadlines(context, deadlines)
    }

    fun resolveFirstAllowedNewRequestDate(context: Context): LocalDate {
        val deadlines = if (DemoModeHelper.isDemoEnabled(context)) {
            parseRequestDeadlinesFromBulletins(DemoModeHelper.generateDemoBulletins(context))
        } else {
            NumeronCacheStore.getCurrentBulletinDeadlines(context)
        }
        return resolveFirstAllowedNewRequestDateWithDeadlines(context, deadlines)
    }

    fun isOvernightShift(shift: CalendarDisplayShift): Boolean =
        shift.endMinutes in 1 until shift.startMinutes

    fun parsePositiveDecimal(raw: String?): Double? =
        raw.orEmpty().trim().replace(" ", "").replace(",", ".")
            .toDoubleOrNull()
            ?.takeIf { it > 0.0 && it.isFinite() }

    fun parseNonNegativeDecimal(raw: String?, maxValue: Double = Double.MAX_VALUE): Double? =
        raw.orEmpty().trim().replace(" ", "").replace(",", ".")
            .toDoubleOrNull()
            ?.takeIf { it.isFinite() && it >= 0.0 && it <= maxValue }

    fun sharedSchedulesDir(context: Context): File =
        File(context.applicationContext.cacheDir, "shared_schedules").apply { mkdirs() }

    fun fileProviderUri(context: Context, file: File): Uri {
        val appCtx = context.applicationContext
        return FileProvider.getUriForFile(appCtx, "${appCtx.packageName}.fileprovider", file)
    }

    fun shareFileViaProvider(
        context: Context,
        file: File,
        mimeType: String,
        subject: String = file.name,
        chooserTitle: String = file.name
    ) {
        val appCtx = context.applicationContext
        val uri = fileProviderUri(appCtx, file)
        val clip = ClipData.newUri(appCtx.contentResolver, subject, uri)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TITLE, subject)
            clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val hostAct = context as? Activity
        val chooser = Intent.createChooser(intent, chooserTitle).apply {
            clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (hostAct == null) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        (hostAct ?: appCtx).startActivity(chooser)
    }

    data class ParsedAbsenceTime(
        val startText: String,
        val endText: String,
        val startMinutes: Int,
        val endMinutes: Int,
        val cleanTitle: String
    )

    private val ABSENCE_TIME_CAPTURE_REGEX =
        Regex("^(\\d{1,2}):(\\d{2})\\s*[–—-]\\s*(\\d{1,2}):(\\d{2})(?:\\s+(.*))?$")
    private val ABSENCE_VERBOSE_SUFFIX_REGEX =
        Regex(",\\s*(?:yllättävä|ennalta\\s+tiedetty|sudden|unexpected|planned)\\b", RegexOption.IGNORE_CASE)

    fun parseAbsenceTimeRange(rawTitle: String): ParsedAbsenceTime? {
        val m = ABSENCE_TIME_CAPTURE_REGEX.matchEntire(rawTitle.trim()) ?: return null
        val sH = m.groupValues[1].toIntOrNull() ?: return null
        val sM = m.groupValues[2].toIntOrNull() ?: return null
        val eH = m.groupValues[3].toIntOrNull() ?: return null
        val eM = m.groupValues[4].toIntOrNull() ?: return null
        if (sH !in 0..23 || eH !in 0..23 || sM !in 0..59 || eM !in 0..59) return null
        val sMin = sH * 60 + sM
        val eMin = eH * 60 + eM
        if (sMin == eMin) return null
        val startText = "$sH:${sM.toString().padStart(2, '0')}"
        val endText = "$eH:${eM.toString().padStart(2, '0')}"
        return ParsedAbsenceTime(
            startText = startText,
            endText = endText,
            startMinutes = sMin,
            endMinutes = eMin,
            cleanTitle = m.groupValues[5].trim()
        )
    }

    fun stripZeroAbsenceTimePrefix(rawTitle: String): String {
        val trimmed = rawTitle.trim()
        val m = ABSENCE_TIME_CAPTURE_REGEX.matchEntire(trimmed) ?: return trimmed
        val sH = m.groupValues[1].toIntOrNull() ?: return trimmed
        val sM = m.groupValues[2].toIntOrNull() ?: return trimmed
        val eH = m.groupValues[3].toIntOrNull() ?: return trimmed
        val eM = m.groupValues[4].toIntOrNull() ?: return trimmed
        return if (sH * 60 + sM == eH * 60 + eM) {
            m.groupValues[5].trim().ifEmpty { trimmed }
        } else {
            trimmed
        }
    }

    fun stripAnyAbsenceTimePrefix(rawTitle: String): String {
        val trimmed = rawTitle.trim()
        val m = ABSENCE_TIME_CAPTURE_REGEX.matchEntire(trimmed) ?: return trimmed
        return m.groupValues[5].trim().ifEmpty { trimmed }
    }

    fun isPartialAbsence(rawTitle: String): Boolean {
        val lower = rawTitle.trim().lowercase()
        return lower.contains("osapoissa") || lower.contains("partial absence")
    }

    fun isVacationLeave(rawTitle: String, isAllDayLeave: Boolean = true): Boolean {
        if (!isAllDayLeave) return false
        val t = rawTitle.trim().lowercase()
        if (t.isEmpty()) return false
        if (t.contains("sair") ||
            t.contains("sick") ||
            t.contains("hoitovapaa") ||
            t.contains("care leave") ||
            t.contains("osapoissa") ||
            t.contains("partial") ||
            t.contains("koulutus") ||
            t.contains("training") ||
            t.contains("palkaton") ||
            t.contains("unpaid")
        ) {
            return false
        }
        return t.contains("loma") ||
            t.contains("säästövapaa") ||
            t.contains("lomarahavapaa") ||
            t.contains("annual leave") ||
            t.contains("summer leave") ||
            t.contains("winter leave") ||
            t.contains("saved leave") ||
            t.contains("vacation")
    }

    fun isVacationLeave(shift: WorkShift): Boolean =
        isVacationLeave(shift.title, shift.isAllDayLeave)

    fun classifyAbsenceKind(rawTitle: String): String {
        val lower = rawTitle.trim().lowercase()
        return when {
            lower.contains("sair") ||
                lower.contains("hoitovapaa") ||
                lower.contains("sick") ||
                lower.contains("care leave") -> "sick"
            isVacationLeave(rawTitle, isAllDayLeave = true) -> "vacation"
            else -> "other"
        }
    }

    fun demoScopedPrefKey(context: Context, baseKey: String): String =
        if (DemoModeHelper.isDemoEnabled(context)) "demo_$baseKey" else baseKey

    fun loadCachedOrDemoWorkShifts(context: Context): List<WorkShift> {
        return if (DemoModeHelper.isDemoEnabled(context)) {
            DemoModeHelper.generateDemoWorkShifts(context)
        } else {
            CalendarSyncHelper.loadCachedShifts(context).orEmpty()
        }
    }

    fun isSickStyledAbsence(kind: String, rawTitle: String): Boolean {
        if (kind == "sick") return true
        val lower = rawTitle.trim().lowercase()
        return lower.contains("yllättäv") ||
            lower.contains("osapoissa") ||
            lower.contains("sairaus") ||
            lower.contains("sairas") ||
            lower.contains("hoitovapaa") ||
            lower.contains("sudden") ||
            lower.contains("unexpected") ||
            lower.contains("partial absence") ||
            lower.contains("sick")
    }

    fun compactAbsenceCellLabel(
        context: Context,
        rawTitle: String,
        hasTimeRange: Boolean = false,
        isSpan: Boolean = false
    ): String {
        val base = stripAnyAbsenceTimePrefix(rawTitle)
            .replace(ABSENCE_VERBOSE_SUFFIX_REGEX, "")
            .trim()
            .trimEnd(',', ';', '-', '–')
            .trim()
        if (base.isEmpty()) return rawTitle.trim()
        val lower = base.lowercase()
        val en = DemoModeHelper.isEnglish(context)
        if (isSpan) {
            if (!en) return base
            return when {
                lower.startsWith("vuosiloma") -> DemoModeHelper.str(context, R.string.absence_span_annual_leave)
                lower.startsWith("talviloma") -> DemoModeHelper.str(context, R.string.absence_span_winter_leave)
                lower.startsWith("kesäloma") -> DemoModeHelper.str(context, R.string.absence_span_summer_leave)
                lower.startsWith("säästövapaa") -> DemoModeHelper.str(context, R.string.absence_span_saved_leave)
                lower.startsWith("saldovapaa") -> DemoModeHelper.str(context, R.string.absence_span_flex_leave)
                lower.startsWith("isyysvapaa") -> DemoModeHelper.str(context, R.string.absence_span_paternity_leave)
                lower.startsWith("vanhempainvapaa") -> DemoModeHelper.str(context, R.string.absence_span_parental_leave)
                lower.startsWith("hoitovapaa") -> DemoModeHelper.str(context, R.string.absence_span_care_leave)
                lower.startsWith("sairaus") -> DemoModeHelper.str(context, R.string.archive_absence_sick)
                lower.startsWith("osapoissa") -> DemoModeHelper.str(context, R.string.absence_span_partial)
                lower.startsWith("muu poissa") -> DemoModeHelper.str(context, R.string.absence_span_other)
                lower.startsWith("koulutus") -> DemoModeHelper.str(context, R.string.absence_short_training)
                lower.startsWith("loma") -> DemoModeHelper.str(context, R.string.cal_sync_leave_default)
                else -> base
            }
        }
        return when {
            lower.startsWith("osapoissa") || lower.startsWith("partial") -> DemoModeHelper.str(context, R.string.absence_short_partial)
            lower.startsWith("sairaus") || lower.startsWith("sick") -> DemoModeHelper.str(context, R.string.absence_short_sick)
            lower.startsWith("muu poissa") || lower.startsWith("other absence") -> DemoModeHelper.str(context, R.string.archive_absence_other)
            lower.startsWith("vuosiloma") || lower.startsWith("annual leave") -> DemoModeHelper.str(context, R.string.absence_short_annual_leave)
            lower.startsWith("talviloma") || lower.startsWith("kesäloma") -> if (en) DemoModeHelper.str(context, R.string.cal_sync_leave_default) else base.substringBefore(",").trim()
            lower.startsWith("koulutus") -> DemoModeHelper.str(context, R.string.absence_short_training)
            lower.startsWith("loma") || lower.startsWith("vacation") || lower.startsWith("leave") -> DemoModeHelper.str(context, R.string.cal_sync_leave_default)
            base.contains(",") -> base.substringBefore(",").trim().ifEmpty { base }
            else -> if (hasTimeRange && base.length > 10) base.take(9) + "…" else base
        }
    }

    fun compactAbsenceCellLabel(
        rawTitle: String,
        hasTimeRange: Boolean = false,
        isSpan: Boolean = false,
        en: Boolean = false
    ): String {
        val base = stripAnyAbsenceTimePrefix(rawTitle)
            .replace(ABSENCE_VERBOSE_SUFFIX_REGEX, "")
            .trim()
            .trimEnd(',', ';', '-', '–')
            .trim()
        if (base.isEmpty()) return rawTitle.trim()
        val lower = base.lowercase()
        if (isSpan) {
            if (!en) return base
            return when {
                lower.startsWith("vuosiloma") -> "Annual leave"
                lower.startsWith("talviloma") -> "Winter leave"
                lower.startsWith("kesäloma") -> "Summer leave"
                lower.startsWith("säästövapaa") -> "Saved leave"
                lower.startsWith("saldovapaa") -> "Flex leave"
                lower.startsWith("isyysvapaa") -> "Paternity leave"
                lower.startsWith("vanhempainvapaa") -> "Parental leave"
                lower.startsWith("hoitovapaa") -> "Care leave"
                lower.startsWith("sairaus") -> "Sick leave"
                lower.startsWith("osapoissa") -> "Partial absence"
                lower.startsWith("muu poissa") -> "Other absence"
                lower.startsWith("koulutus") -> "Training"
                lower.startsWith("loma") -> "Leave"
                else -> base
            }
        }
        return when {
            lower.startsWith("osapoissa") || lower.startsWith("partial") -> if (en) "Part." else "Osap."
            lower.startsWith("sairaus") || lower.startsWith("sick") -> if (en) "Sick" else "Sairaus"
            lower.startsWith("muu poissa") || lower.startsWith("other absence") -> if (en) "Absence" else "Poissaolo"
            lower.startsWith("vuosiloma") || lower.startsWith("annual leave") -> if (en) "Leave" else "Vuosiloma"
            lower.startsWith("talviloma") || lower.startsWith("kesäloma") -> if (en) "Leave" else base.substringBefore(",").trim()
            lower.startsWith("koulutus") -> if (en) "Training" else "Koulutus"
            lower.startsWith("loma") || lower.startsWith("vacation") || lower.startsWith("leave") -> if (en) "Leave" else "Loma"
            base.contains(",") -> base.substringBefore(",").trim().ifEmpty { base }
            else -> if (hasTimeRange && base.length > 10) base.take(9) + "…" else base
        }
    }

    fun writeFileAtomically(file: File, content: String) {
        synchronized(fileIoLock) {
            val tmp = File(file.parentFile, "${file.name}.tmp")
            try {
                tmp.writeText(content, Charsets.UTF_8)
                if (!tmp.renameTo(file)) {
                    file.writeText(content, Charsets.UTF_8)
                    tmp.delete()
                }
            } catch (_: Exception) {
                tmp.delete()
                try {
                    file.writeText(content, Charsets.UTF_8)
                } catch (_: Exception) {
                }
            }
        }
    }
}

internal fun Context.numeronPrefs(): SharedPreferences =
    getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)
