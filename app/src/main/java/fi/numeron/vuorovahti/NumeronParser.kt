package fi.numeron.vuorovahti

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger

data class WorkShift(
    val title: String,
    val start: LocalDateTime,
    val end: LocalDateTime,
    val isAllDayLeave: Boolean = false,
    val location: String = "",
    val description: String = ""
)

data class CalendarDisplayShift(
    val startText: String,
    val endText: String,
    val startMinutes: Int,
    val endMinutes: Int,
    val location: String,
    val shiftName: String,
    val role: String,
    val rawTitle: String
)

data class CalendarDisplayAbsence(
    val title: String,
    val kind: String,
    val spanDays: Int = 1
)

data class CalendarDisplayRequest(
    val title: String
)

data class CalendarDisplayDay(
    val date: LocalDate,
    val shifts: List<CalendarDisplayShift>,
    val absences: List<CalendarDisplayAbsence>,
    val requests: List<CalendarDisplayRequest>,
    val hasCommentCircle: Boolean = false
)

data class OtherEmployeeRequestCount(
    val typeName: String,
    val count: Int,
    val requestTypeId: Int? = null
)

data class DayListEntry(
    val date: LocalDate,
    val shifts: List<CalendarDisplayShift>,
    val absences: List<CalendarDisplayAbsence>,
    val comments: List<String>,
    val otherDepartmentTitle: String,
    val otherRequests: List<OtherEmployeeRequestCount>
)

data class MonthDisplayData(
    val year: Int,
    val month: Int,
    val days: Map<LocalDate, CalendarDisplayDay>
)

data class PeriodOtherRequestDay(
    val date: LocalDate,
    val totalCount: Int
)

data class PeriodOtherRequestsSummary(
    val departmentTitle: String,
    val days: List<PeriodOtherRequestDay>
)

data class PeriodDayListResult(
    val summary: PeriodOtherRequestsSummary,
    val entriesByWeekMonday: Map<LocalDate, List<DayListEntry>>
)


object NumeronParser {

    private val FMT_TIME_H_MM: DateTimeFormatter = ShiftDomainUtils.FMT_TIME_H_MM
    private val LEADING_DIGITS_REGEX = ShiftDomainUtils.LEADING_NUMS_REGEX
    private val WHITESPACE_REGEX = ShiftDomainUtils.MULTI_SPACE_REGEX
    private val TIME_DASH_REGEX = Regex("[-–—]")
    private val STYLE_WIDTH_PCT_REGEX = Regex("width\\s*:\\s*(\\d+(?:\\.\\d+)?)%", RegexOption.IGNORE_CASE)
    private val NO_WORK_REGEX = Regex(
        "^(ei\\s+suunniteltuja\\s+töitä|ei\\s+(työ)?vuoroa|no\\s+planned\\s+work|no\\s+scheduled\\s+work|no\\s+shift|vapaa|vapaapäivä|arkipyhävapaa|arkipyhä|viikkolepo|viikkovapaa|tasausvapaa|saldovapaa|pekkanen|pekkaspäivä|vuosiloma|sairaus|hoitovapaa|poissaolo)",
        RegexOption.IGNORE_CASE
    )
    private val SHIFT_KEYWORDS = setOf(
        "aamu", "aamuvuoro",
        "ilta", "iltavuoro",
        "yö", "yövuoro",
        "päivä", "päivävuoro",
        "väli", "välivuoro"
    )

    private val finnishMonths = mapOf(
        "tammikuu" to 1, "helmikuu" to 2, "maaliskuu" to 3, "huhtikuu" to 4,
        "toukokuu" to 5, "kesäkuu" to 6, "heinäkuu" to 7, "elokuu" to 8,
        "syyskuu" to 9, "lokakuu" to 10, "marraskuu" to 11, "joulukuu" to 12,
        "january" to 1, "february" to 2, "march" to 3, "april" to 4,
        "may" to 5, "june" to 6, "july" to 7, "august" to 8,
        "september" to 9, "october" to 10, "november" to 11, "december" to 12,
        "januari" to 1, "februari" to 2, "mars" to 3, "maj" to 5,
        "juni" to 6, "juli" to 7, "augusti" to 8, "oktober" to 10
    )

    private data class ParsedShiftText(
        val location: String,
        val shiftName: String,
        val role: String
    )

    private fun parseMonthHeader(doc: Document): Pair<Int, Int>? {
        val monthHeader = doc.selectFirst("#monthText")?.text()?.trim()?.lowercase() ?: return null
        val parts = monthHeader.split(WHITESPACE_REGEX)
        if (parts.size < 2) return null
        val month = finnishMonths[parts[0]] ?: return null
        val year = parts[1].toIntOrNull() ?: return null
        return year to month
    }

    private fun buildListUrl(baseUrl: String, date: LocalDate): String {
        val cleanBase = baseUrl.trimEnd('/')
        return "$cleanBase/Calendar/List?date=${date.monthValue}%2F${date.dayOfMonth}%2F${date.year}%2000%3A00%3A00"
    }

    private fun parseShiftTimeRange(timesText: String): Pair<LocalTime, LocalTime>? {
        val timeParts = timesText.split(TIME_DASH_REGEX).map { it.trim() }
        if (timeParts.size != 2) return null
        return try {
            val startTime = LocalTime.parse(timeParts[0], FMT_TIME_H_MM)
            val endRaw = timeParts[1]
            val endTime = if (endRaw == "24:00") LocalTime.MIDNIGHT else LocalTime.parse(endRaw, FMT_TIME_H_MM)
            startTime to endTime
        } catch (_: Exception) {
            null
        }
    }

    private fun parseShiftText(rawName: String): ParsedShiftText {
        if (ShiftDomainUtils.isGenericShiftPlaceholder(rawName)) {
            return ParsedShiftText(location = "", shiftName = "", role = "")
        }
        val cleaned = rawName.trim().replace(LEADING_DIGITS_REGEX, "").trim()
        if (cleaned.isEmpty() || ShiftDomainUtils.isGenericShiftPlaceholder(cleaned)) {
            return ParsedShiftText(location = "", shiftName = "", role = "")
        }
        if (NO_WORK_REGEX.containsMatchIn(cleaned)) {
            val formatted = cleaned.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            return ParsedShiftText(location = formatted, shiftName = "", role = "")
        }
        val tokens = cleaned.split(WHITESPACE_REGEX).filter { it.isNotBlank() }
        if (tokens.isEmpty()) {
            return ParsedShiftText(location = "", shiftName = "", role = "")
        }

        val kShiftIdx = tokens.indexOfFirst { it.equals("k-vuoro", ignoreCase = true) }
        if (kShiftIdx != -1) {
            val location = tokens.filterIndexed { index, _ -> index != kShiftIdx }.joinToString(" ")
            return ParsedShiftText(location = location, shiftName = "", role = "K-vuoro")
        }

        val firstKwIdx = tokens.indexOfFirst { it.lowercase() in SHIFT_KEYWORDS }
        return if (firstKwIdx != -1) {
            val location = tokens.subList(0, firstKwIdx).joinToString(" ")
            val remainder = tokens.subList(firstKwIdx, tokens.size)
            val lastKwOffset = remainder.indexOfLast { it.lowercase() in SHIFT_KEYWORDS }
            val shiftName = remainder.subList(0, lastKwOffset + 1).joinToString(" ")
                .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            val role = remainder.subList(lastKwOffset + 1, remainder.size).joinToString(" ")
                .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            ParsedShiftText(location = location, shiftName = shiftName, role = role)
        } else if (tokens.size >= 2) {
            val role = tokens.last().replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            val location = tokens.dropLast(1).joinToString(" ")
            ParsedShiftText(location = location, shiftName = "", role = role)
        } else {
            ParsedShiftText(location = cleaned, shiftName = "", role = "")
        }
    }

    private fun parseAbsenceSpanDays(styleAttr: String): Int {
        val match = STYLE_WIDTH_PCT_REGEX.find(styleAttr)
        val pct = match?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: return 1
        return (pct / 100.0).roundToInt().coerceAtLeast(1)
    }

    private fun isDisplayIgnoredAbsence(nameText: String): Boolean {
        val lower = nameText.trim().lowercase()
        return lower == "vapaa" ||
            lower.startsWith("vapaapäivä") ||
            lower.startsWith("arkipyhä") ||
            lower.startsWith("viikkolepo") ||
            lower.startsWith("viikkovapaa") ||
            lower.startsWith("tasausvapaa") ||
            lower.startsWith("saldovapaa") ||
            lower.startsWith("pekkanen") ||
            lower.startsWith("pekkaspäivä") ||
            lower.startsWith("ei suunniteltuja töitä") ||
            lower == "ei työvuoroa" ||
            lower == "ei vuoroa" ||
            lower.startsWith("no planned work") ||
            lower.startsWith("no scheduled work") ||
            lower == "no shift"
    }

    private fun isIgnoredDayOffOrSick(nameText: String): Boolean {
        return isDisplayIgnoredAbsence(nameText) || nameText.contains("sairaus", ignoreCase = true)
    }

    private fun isTrainingAbsence(nameText: String): Boolean {
        return nameText.contains("koulutus", ignoreCase = true)
    }

    fun parseCalendarDoc(doc: Document): List<WorkShift>? {
        val (currentYear, currentMonth) = parseMonthHeader(doc) ?: return null
        val dayCells = doc.select("table.month-table td.month-day")
        if (dayCells.isEmpty()) return null

        val shifts = mutableListOf<WorkShift>()
        val now = LocalDateTime.now()
        val today = now.toLocalDate()

        val trainingTitleByDate = mutableMapOf<LocalDate, String>()
        val matchedTrainingDates = mutableSetOf<LocalDate>()

        for (cell in dayCells) {
            if (cell.hasClass("day-different-month")) continue

            val dayNum = cell.selectFirst(".dayNum")?.text()?.trim()?.toIntOrNull() ?: continue
            val date = try {
                LocalDate.of(currentYear, currentMonth, dayNum)
            } catch (_: Exception) {
                continue
            }

            cell.select(".month-item.absence").forEach { item ->
                val nameText = item.selectFirst(".itemName")?.text()?.trim() ?: return@forEach
                if (nameText.isEmpty() || isIgnoredDayOffOrSick(nameText)) return@forEach

                val normalizedTitle = if (
                    nameText.trim().equals("vuosiloma, ennalta tiedetty", ignoreCase = true) ||
                        nameText.trim().startsWith("vuosiloma, ennalta tiedetty", ignoreCase = true)
                ) {
                    "Loma"
                } else {
                    nameText
                }
                val spanDays = parseAbsenceSpanDays(item.attr("style"))

                if (isTrainingAbsence(normalizedTitle)) {
                    for (offset in 0 until spanDays) {
                        val targetDate = date.plusDays(offset.toLong())
                        if (targetDate.monthValue == currentMonth && targetDate.year == currentYear) {
                            trainingTitleByDate[targetDate] = nameText
                        }
                    }
                } else {
                    val leaveStart = date.atStartOfDay()
                    val leaveEnd = date.plusDays(spanDays.toLong()).atStartOfDay()
                    if (!leaveEnd.isAfter(now)) return@forEach

                    shifts.add(
                        WorkShift(
                            title = normalizedTitle,
                            start = leaveStart,
                            end = leaveEnd,
                            isAllDayLeave = true,
                            location = "",
                            description = ""
                        )
                    )
                }
            }
        }

        val yesterday = today.minusDays(1)
        val allowPrevMonthOverflow = today.dayOfMonth == 1 &&
            currentYear == today.year &&
            currentMonth == today.monthValue
        val prevMonthYm = YearMonth.of(currentYear, currentMonth).minusMonths(1)

        for (cell in dayCells) {
            val dayNum = cell.selectFirst(".dayNum")?.text()?.trim()?.toIntOrNull() ?: continue
            val date = if (cell.hasClass("day-different-month")) {
                if (!allowPrevMonthOverflow || dayNum < 20 || dayNum > prevMonthYm.lengthOfMonth()) continue
                val overflowDate = prevMonthYm.atDay(dayNum)
                if (overflowDate != yesterday) continue
                overflowDate
            } else {
                try {
                    LocalDate.of(currentYear, currentMonth, dayNum)
                } catch (_: Exception) {
                    continue
                }
            }

            // Sallitaan eilinen yövuorojen varalta, jotka päättyvät tänään nykyhetken jälkeen
            if (date.isBefore(yesterday)) continue

            val trainingTitle = trainingTitleByDate[date]

            cell.select(".month-item.work").forEach { item ->
                val timesText = item.selectFirst(".itemTimes")?.text()?.trim().orEmpty()
                val rawNameText = item.selectFirst(".itemName")?.text()?.trim().orEmpty()
                val (startTime, endTime) = parseShiftTimeRange(timesText) ?: return@forEach

                val startDateTime = LocalDateTime.of(date, startTime)
                val endDate = if (endTime.isBefore(startTime)) date.plusDays(1) else date
                val endDateTime = LocalDateTime.of(endDate, endTime)

                if (trainingTitle != null) {
                    matchedTrainingDates.add(date)
                }

                // Huomioidaan tulevat sekä parhaillaan meneillään olevat työvuorot
                if (!endDateTime.isAfter(now)) return@forEach

                val (location, comment) = formatShiftBannerLines(rawNameText)
                shifts.add(
                    WorkShift(
                        title = trainingTitle ?: "Työvuoro",
                        start = startDateTime,
                        end = endDateTime,
                        isAllDayLeave = false,
                        location = location,
                        description = comment
                    )
                )
            }
        }

        for ((date, trainingTitle) in trainingTitleByDate) {
            if (date in matchedTrainingDates) continue
            val leaveStart = date.atStartOfDay()
            val leaveEnd = date.plusDays(1).atStartOfDay()
            if (!leaveEnd.isAfter(now)) continue

            shifts.add(
                WorkShift(
                    title = trainingTitle,
                    start = leaveStart,
                    end = leaveEnd,
                    isAllDayLeave = true,
                    location = "",
                    description = ""
                )
            )
        }

        return shifts
    }

    fun extractCircleDatesFromDoc(doc: Document): Set<LocalDate> {
        val (currentYear, currentMonth) = parseMonthHeader(doc) ?: return emptySet()

        val result = mutableSetOf<LocalDate>()
        for (cell in doc.select("table.month-table td.month-day")) {
            if (cell.hasClass("day-different-month")) continue
            if (cell.selectFirst(".circle") == null) continue
            val dayNum = cell.selectFirst(".dayNum")?.text()?.trim()?.toIntOrNull() ?: continue
            try {
                result.add(LocalDate.of(currentYear, currentMonth, dayNum))
            } catch (_: Exception) {
            }
        }
        return result
    }

    private fun parseScheduleContainerDate(rawDate: String): LocalDate? {
        val dateParts = rawDate.trim().split("-")
        if (dateParts.size != 3) return null
        val month = dateParts[0].toIntOrNull() ?: return null
        val day = dateParts[1].toIntOrNull() ?: return null
        val year = dateParts[2].toIntOrNull() ?: return null
        return try {
            LocalDate.of(year, month, day)
        } catch (_: Exception) {
            null
        }
    }

    fun parseListCommentsHtml(listHtml: String): Map<Pair<LocalDate, LocalTime?>, String> {
        val doc = Jsoup.parse(listHtml)
        val comments = mutableMapOf<Pair<LocalDate, LocalTime?>, String>()

        for (dayContainer in doc.select("div.schedule-day-container[date]")) {
            val date = parseScheduleContainerDate(dayContainer.attr("date")) ?: continue

            val workItems = dayContainer.select(".schedule-item-container.schedule-item-work")
            for (workItem in workItems) {
                val commentParts = workItem.select(".schedule-item-comment")
                    .map { it.text().replace(WHITESPACE_REGEX, " ").trim() }
                    .filter { it.isNotEmpty() }
                if (commentParts.isEmpty()) continue

                val commentText = commentParts.joinToString("; ")
                val timesText = workItem.selectFirst(".schedule-item-times")?.text()?.trim().orEmpty()
                val startToken = timesText.split(TIME_DASH_REGEX).firstOrNull()?.trim().orEmpty()
                val startTime = try {
                    if (startToken.isNotEmpty()) LocalTime.parse(startToken, FMT_TIME_H_MM) else null
                } catch (_: Exception) {
                    null
                }

                if (startTime != null) {
                    comments[date to startTime] = commentText
                }
                if (workItems.size == 1) {
                    comments[date to null] = commentText
                }
            }
        }
        return comments
    }

    data class DayListEnrichmentResult(
        val commentsByShift: Map<Pair<LocalDate, LocalTime?>, String> = emptyMap(),
        val shiftsByDate: Map<LocalDate, List<CalendarDisplayShift>> = emptyMap()
    )

    internal fun findDatesNeedingShiftUnitEnrichment(data: MonthDisplayData): Set<LocalDate> {
        val out = LinkedHashSet<LocalDate>()
        for ((date, day) in data.days) {
            if (day.shifts.isNotEmpty() && day.shifts.any {
                    it.location.isBlank() || ShiftDomainUtils.isGenericShiftPlaceholder(it.location)
                }
            ) {
                out.add(date)
            }
        }
        return out
    }

    internal fun applyEnrichedShiftsToMonthDisplay(
        data: MonthDisplayData,
        enrichedShiftsByDate: Map<LocalDate, List<CalendarDisplayShift>>
    ): MonthDisplayData {
        if (enrichedShiftsByDate.isEmpty()) return data
        var changed = false
        val newDays = LinkedHashMap<LocalDate, CalendarDisplayDay>(data.days)
        for ((date, day) in data.days) {
            val replacement = enrichedShiftsByDate[date] ?: continue
            val hasMissing = day.shifts.isNotEmpty() && day.shifts.any {
                it.location.isBlank() || ShiftDomainUtils.isGenericShiftPlaceholder(it.location)
            }
            if (hasMissing && replacement.isNotEmpty()) {
                newDays[date] = day.copy(shifts = replacement)
                changed = true
            }
        }
        return if (changed) data.copy(days = newDays) else data
    }

    internal fun applyEnrichedListShiftsToWorkShifts(
        rawShifts: List<WorkShift>,
        enrichedShiftsByDate: Map<LocalDate, List<CalendarDisplayShift>>
    ): List<WorkShift> {
        if (rawShifts.isEmpty() || enrichedShiftsByDate.isEmpty()) return rawShifts
        val out = ArrayList<WorkShift>(rawShifts.size)
        val replacedDates = HashSet<LocalDate>()
        for (sh in rawShifts) {
            if (sh.isAllDayLeave) {
                out.add(sh)
                continue
            }
            val d = sh.start.toLocalDate()
            val listShifts = enrichedShiftsByDate[d]
            val needsReplace = listShifts != null &&
                (sh.location.isBlank() || ShiftDomainUtils.isGenericShiftPlaceholder(sh.location))
            if (!needsReplace) {
                out.add(sh)
                continue
            }
            if (!replacedDates.add(d)) {
                continue
            }
            val preservedTitle = sh.title.trim().takeIf { it.isNotEmpty() && it != "Työvuoro" } ?: "Työvuoro"
            for (disp in listShifts.orEmpty()) {
                val sMin = disp.startMinutes.coerceIn(0, 24 * 60 - 1)
                val eMin = disp.endMinutes.coerceIn(0, 24 * 60)
                val startDt = LocalDateTime.of(d, LocalTime.of(sMin / 60, sMin % 60))
                val endDate = if (eMin < sMin || eMin == 24 * 60) d.plusDays(1) else d
                val endTime = if (eMin == 24 * 60) LocalTime.MIDNIGHT else LocalTime.of(eMin / 60, eMin % 60)
                val endDt = LocalDateTime.of(endDate, endTime)
                val desc = listOf(disp.shiftName, disp.role)
                    .filter { it.isNotBlank() }
                    .joinToString(" • ")
                out.add(
                    WorkShift(
                        title = preservedTitle,
                        start = startDt,
                        end = endDt,
                        isAllDayLeave = false,
                        location = disp.location.trim(),
                        description = desc
                    )
                )
            }
        }
        return out
    }

    internal fun applyCommentsToWorkShifts(
        shifts: List<WorkShift>,
        commentsMap: Map<Pair<LocalDate, LocalTime?>, String>
    ): List<WorkShift> {
        if (shifts.isEmpty() || commentsMap.isEmpty()) return shifts
        return shifts.map { shift ->
            if (shift.isAllDayLeave) {
                shift
            } else {
                val shiftDate = shift.start.toLocalDate()
                val shiftTime = shift.start.toLocalTime()
                val comment = commentsMap[shiftDate to shiftTime] ?: commentsMap[shiftDate to null]
                if (!comment.isNullOrBlank() && !shift.description.contains(comment, ignoreCase = true)) {
                    val newDesc = if (shift.description.isNotBlank()) {
                        "${shift.description}\n$comment"
                    } else {
                        comment
                    }
                    shift.copy(description = newDesc)
                } else {
                    shift
                }
            }
        }
    }

    /**
     * Hakee `/Calendar/List`-näkymästä viikkokohtaisesti (yksi pyyntö per viikko) sekä kommentit
     * että monivuoropäivien ("2 työtä") todelliset vuoropätkät ja työpisteet.
     */
    suspend fun fetchListEnrichmentForDates(
        context: Context,
        baseUrl: String,
        commentDates: Set<LocalDate>,
        missingUnitDates: Set<LocalDate>,
        maxConcurrency: Int = 6,
        onProgress: ((done: Int, total: Int) -> Unit)? = null
    ): DayListEnrichmentResult {
        val allDates = LinkedHashSet<LocalDate>(commentDates.size + missingUnitDates.size).apply {
            addAll(commentDates)
            addAll(missingUnitDates)
        }
        if (baseUrl.isBlank() || allDates.isEmpty()) return DayListEnrichmentResult()

        val weekSampleDates = allDates
            .groupBy { it.with(DayOfWeek.MONDAY) }
            .values
            .map { it.first() }
            .sorted()
        if (weekSampleDates.isEmpty()) return DayListEnrichmentResult()

        val urls = weekSampleDates.map { buildListUrl(baseUrl, it) }
        val total = urls.size
        val commentsMap = LinkedHashMap<Pair<LocalDate, LocalTime?>, String>()
        val shiftsByDate = LinkedHashMap<LocalDate, List<CalendarDisplayShift>>()
        val safeConcurrency = maxConcurrency.coerceIn(1, 8)
        val wantComments = commentDates.isNotEmpty()
        val wantUnits = missingUnitDates.isNotEmpty()

        fun parseSingleListHtml(html: String): Pair<Map<Pair<LocalDate, LocalTime?>, String>, Map<LocalDate, List<CalendarDisplayShift>>> {
            val localComments = if (wantComments) parseListCommentsHtml(html) else emptyMap()
            val localShifts = LinkedHashMap<LocalDate, List<CalendarDisplayShift>>()
            if (wantUnits) {
                for (entry in parseDayListRangeHtml(html)) {
                    if (entry.date !in missingUnitDates) continue
                    val hasRealUnit = entry.shifts.any {
                        it.location.isNotBlank() && !ShiftDomainUtils.isGenericShiftPlaceholder(it.location)
                    }
                    if (hasRealUnit) {
                        localShifts[entry.date] = entry.shifts
                    }
                }
            }
            return localComments to localShifts
        }

        if (total <= safeConcurrency) {
            onProgress?.invoke(0, total)
            val pages = BackgroundAuthHelper.fetchAuthenticatedPagesAllowPartial(context, urls).orEmpty()
            for (listHtml in pages) {
                if (!listHtml.isNullOrBlank()) {
                    val (cMap, sMap) = parseSingleListHtml(listHtml)
                    commentsMap.putAll(cMap)
                    shiftsByDate.putAll(sMap)
                }
            }
            onProgress?.invoke(total, total)
        } else {
            onProgress?.invoke(0, total)
            val semaphore = Semaphore(safeConcurrency)
            val doneCounter = AtomicInteger(0)
            val perWeekResults = coroutineScope {
                urls.map { url ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            try {
                                val html = BackgroundAuthHelper
                                    .fetchAuthenticatedPagesAllowPartial(context, listOf(url))
                                    ?.firstOrNull()
                                if (!html.isNullOrBlank()) {
                                    parseSingleListHtml(html)
                                } else {
                                    emptyMap<Pair<LocalDate, LocalTime?>, String>() to emptyMap<LocalDate, List<CalendarDisplayShift>>()
                                }
                            } catch (ce: kotlinx.coroutines.CancellationException) {
                                throw ce
                            } catch (_: Throwable) {
                                emptyMap<Pair<LocalDate, LocalTime?>, String>() to emptyMap<LocalDate, List<CalendarDisplayShift>>()
                            } finally {
                                onProgress?.invoke(doneCounter.incrementAndGet(), total)
                            }
                        }
                    }
                }.awaitAll()
            }
            for ((cMap, sMap) in perWeekResults) {
                commentsMap.putAll(cMap)
                shiftsByDate.putAll(sMap)
            }
        }

        if (commentsMap.isNotEmpty()) {
            val byDate = LinkedHashMap<LocalDate, MutableList<String>>()
            for ((dateKey, txt) in commentsMap) {
                val cleaned = txt.trim()
                if (cleaned.isNotEmpty()) {
                    val list = byDate.getOrPut(dateKey.first) { mutableListOf() }
                    if (cleaned !in list) list.add(cleaned)
                }
            }
            if (byDate.isNotEmpty()) {
                NumeronCacheStore.saveNumeronCommentStrings(context, byDate)
            }
        }

        return DayListEnrichmentResult(
            commentsByShift = commentsMap,
            shiftsByDate = shiftsByDate
        )
    }

    suspend fun fetchAndCacheListCommentsFromCircleDates(
        context: Context,
        baseUrl: String,
        circleDates: Set<LocalDate>,
        maxConcurrency: Int = 6,
        onProgress: ((done: Int, total: Int) -> Unit)? = null
    ): Map<Pair<LocalDate, LocalTime?>, String> {
        if (baseUrl.isBlank() || circleDates.isEmpty()) return emptyMap()

        val weekSampleDates = circleDates
            .groupBy { it.with(DayOfWeek.MONDAY) }
            .values
            .map { it.first() }
            .sorted()
        if (weekSampleDates.isEmpty()) return emptyMap()

        val urls = weekSampleDates.map { buildListUrl(baseUrl, it) }
        val total = urls.size
        val commentsMap = mutableMapOf<Pair<LocalDate, LocalTime?>, String>()
        val safeConcurrency = maxConcurrency.coerceIn(1, 8)

        if (total <= safeConcurrency) {
            onProgress?.invoke(0, total)
            val pages = BackgroundAuthHelper.fetchAuthenticatedPagesAllowPartial(context, urls).orEmpty()
            for (listHtml in pages) {
                if (!listHtml.isNullOrBlank()) {
                    commentsMap.putAll(parseListCommentsHtml(listHtml))
                }
            }
            onProgress?.invoke(total, total)
        } else {
            onProgress?.invoke(0, total)
            val semaphore = Semaphore(safeConcurrency)
            val doneCounter = AtomicInteger(0)
            val perWeekMaps = coroutineScope {
                urls.map { url ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            try {
                                val html = BackgroundAuthHelper
                                    .fetchAuthenticatedPagesAllowPartial(context, listOf(url))
                                    ?.firstOrNull()
                                if (!html.isNullOrBlank()) parseListCommentsHtml(html) else emptyMap()
                            } catch (ce: kotlinx.coroutines.CancellationException) {
                                throw ce
                            } catch (_: Throwable) {
                                emptyMap()
                            } finally {
                                onProgress?.invoke(doneCounter.incrementAndGet(), total)
                            }
                        }
                    }
                }.awaitAll()
            }
            for (m in perWeekMaps) {
                commentsMap.putAll(m)
            }
        }

        if (commentsMap.isNotEmpty()) {
            val byDate = LinkedHashMap<LocalDate, MutableList<String>>()
            for ((dateKey, txt) in commentsMap) {
                val cleaned = txt.trim()
                if (cleaned.isNotEmpty()) {
                    val list = byDate.getOrPut(dateKey.first) { mutableListOf() }
                    if (cleaned !in list) list.add(cleaned)
                }
            }
            if (byDate.isNotEmpty()) {
                NumeronCacheStore.saveNumeronCommentStrings(context, byDate)
            }
        }

        return commentsMap
    }

    suspend fun enrichShiftsWithListCommentsFromCircleDates(
        context: Context,
        baseUrl: String,
        circleDates: Set<LocalDate>,
        shifts: List<WorkShift>,
        maxConcurrency: Int = 6,
        onProgress: ((done: Int, total: Int) -> Unit)? = null
    ): List<WorkShift> {
        if (baseUrl.isBlank() || shifts.isEmpty() || circleDates.isEmpty()) return shifts

        val relevantDates = shifts
            .filter { !it.isAllDayLeave && it.start.toLocalDate() in circleDates }
            .mapTo(mutableSetOf()) { it.start.toLocalDate() }
        if (relevantDates.isEmpty()) return shifts

        val commentsMap = fetchAndCacheListCommentsFromCircleDates(
            context = context,
            baseUrl = baseUrl,
            circleDates = relevantDates,
            maxConcurrency = maxConcurrency,
            onProgress = onProgress
        )
        if (commentsMap.isEmpty()) return shifts

        return shifts.map { shift ->
            if (shift.isAllDayLeave) {
                shift
            } else {
                val shiftDate = shift.start.toLocalDate()
                val shiftTime = shift.start.toLocalTime()
                val comment = commentsMap[shiftDate to shiftTime] ?: commentsMap[shiftDate to null]
                if (!comment.isNullOrBlank() && !shift.description.contains(comment, ignoreCase = true)) {
                    val newDesc = if (shift.description.isNotBlank()) {
                        "${shift.description}\n$comment"
                    } else {
                        comment
                    }
                    shift.copy(description = newDesc)
                } else {
                    shift
                }
            }
        }
    }

    fun mergeConsecutiveWorkShifts(
        rawWorkShifts: List<WorkShift>,
        maxGapMinutes: Long = 15L
    ): List<WorkShift> {
        if (rawWorkShifts.size <= 1) return rawWorkShifts
        val sorted = rawWorkShifts.sortedWith(compareBy<WorkShift> { it.start }.thenBy { it.end })
        val merged = ArrayList<WorkShift>(sorted.size)
        var chain = mutableListOf(sorted.first())
        var chainEnd = sorted.first().end

        fun flushChain() {
            if (chain.size == 1) {
                merged.add(chain.first())
                return
            }
            val first = chain.first()
            val rawBaseTitle = first.title.trim()
                .removeSuffix("(!)")
                .trim()
                .ifEmpty { "Työvuoro" }
            val bundledTitle = "$rawBaseTitle (!)"
            val uniqueLocations = chain.map { it.location.trim() }.filter { it.isNotEmpty() }.distinct()
            val mergedLocation = uniqueLocations.joinToString(" • ")

            val detailLines = ArrayList<String>(chain.size)
            for (part in chain) {
                val timeRange = "${part.start.format(FMT_TIME_H_MM)}–${part.end.format(FMT_TIME_H_MM)}"
                val locText = part.location.trim()
                val descFirst = part.description.lineSequence()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .joinToString(" • ")
                val lineParts = listOf(timeRange, locText, descFirst).filter { it.isNotEmpty() }
                detailLines.add(lineParts.joinToString(" • "))
            }
            merged.add(
                WorkShift(
                    title = bundledTitle,
                    start = first.start,
                    end = chainEnd,
                    isAllDayLeave = false,
                    location = mergedLocation,
                    description = detailLines.joinToString("\n")
                )
            )
        }

        for (i in 1 until sorted.size) {
            val next = sorted[i]
            val gapMins = Duration.between(chainEnd, next.start).toMinutes()
            if (gapMins in (-maxGapMinutes)..maxGapMinutes) {
                chain.add(next)
                if (next.end.isAfter(chainEnd)) {
                    chainEnd = next.end
                }
            } else {
                flushChain()
                chain = mutableListOf(next)
                chainEnd = next.end
            }
        }
        flushChain()
        return merged
    }

    fun mergeConsecutiveLeaves(rawShifts: List<WorkShift>): List<WorkShift> {
        val workShifts = mergeConsecutiveWorkShifts(rawShifts.filter { !it.isAllDayLeave }).toMutableList()
        val leaves = rawShifts.filter { it.isAllDayLeave }
            .sortedWith(compareBy<WorkShift> { it.title.trim().lowercase() }.thenBy { it.start })

        if (leaves.isEmpty()) return workShifts

        var currentLeave = leaves.first()
        for (i in 1 until leaves.size) {
            val next = leaves[i]
            if (next.title.trim().equals(currentLeave.title.trim(), ignoreCase = true) &&
                !next.start.toLocalDate().isAfter(currentLeave.end.toLocalDate())
            ) {
                val mergedEnd = if (next.end.isAfter(currentLeave.end)) next.end else currentLeave.end
                currentLeave = currentLeave.copy(end = mergedEnd)
            } else {
                workShifts.add(currentLeave)
                currentLeave = next
            }
        }
        workShifts.add(currentLeave)
        return workShifts.sortedBy { it.start }
    }

    private fun normalizeDisplayAbsenceTitle(rawTitle: String): String {
        val trimmed = rawTitle.trim()
        return if (trimmed.startsWith("vuosiloma, ennalta tiedetty", ignoreCase = true)) {
            "Vuosiloma"
        } else {
            trimmed
        }
    }

    private fun classifyDisplayAbsence(nameText: String): String {
        val lower = nameText.trim().lowercase()
        return when {
            lower.contains("sairaus") || lower.contains("hoitovapaa") -> "sick"
            lower.contains("loma") || lower.contains("säästövapaa") || lower.contains("lomarahavapaa") -> "vacation"
            else -> "other"
        }
    }

    fun parseMonthForDisplay(html: String): MonthDisplayData? = parseMonthForDisplayDoc(Jsoup.parse(html))

    fun parseMonthForDisplayDoc(doc: Document): MonthDisplayData? {
        val (currentYear, currentMonth) = parseMonthHeader(doc) ?: return null
        val dayCells = doc.select("table.month-table td.month-day")
        if (dayCells.isEmpty()) return null

        val shiftsByDate = mutableMapOf<LocalDate, MutableList<CalendarDisplayShift>>()
        val absencesByDate = mutableMapOf<LocalDate, MutableList<CalendarDisplayAbsence>>()
        val requestsByDate = mutableMapOf<LocalDate, MutableList<CalendarDisplayRequest>>()
        val circleDates = mutableSetOf<LocalDate>()

        for (cell in dayCells) {
            if (cell.hasClass("day-different-month")) continue
            val dayNum = cell.selectFirst(".dayNum")?.text()?.trim()?.toIntOrNull() ?: continue
            val date = try {
                LocalDate.of(currentYear, currentMonth, dayNum)
            } catch (_: Exception) {
                continue
            }

            if (cell.selectFirst(".circle") != null) {
                circleDates.add(date)
            }

            // Poissaolot (säilyttää lomat, sairauslomat ja koulutukset/muut)
            cell.select(".month-item.absence").forEach { item ->
                val nameText = item.selectFirst(".itemName")?.text()?.trim() ?: return@forEach
                if (nameText.isEmpty() || isDisplayIgnoredAbsence(nameText)) return@forEach
                val timesRaw = item.selectFirst(".itemTimes")?.text()?.replace(WHITESPACE_REGEX, " ")?.trim().orEmpty()
                val parsedTimes = if (timesRaw.isNotEmpty()) parseShiftTimeRange(timesRaw) else null
                val timePrefix = if (parsedTimes != null && parsedTimes.first != parsedTimes.second) {
                    val (st, et) = parsedTimes
                    String.format(Locale.US, "%d:%02d–%d:%02d ", st.hour, st.minute, et.hour, et.minute)
                } else {
                    ""
                }
                val displayTitle = "$timePrefix${normalizeDisplayAbsenceTitle(nameText)}"
                val kind = classifyDisplayAbsence(nameText)
                val spanDays = parseAbsenceSpanDays(item.attr("style"))
                for (offset in 0 until spanDays) {
                    val targetDate = date.plusDays(offset.toLong())
                    val targetYm = YearMonth.from(targetDate)
                    val curYm = YearMonth.of(currentYear, currentMonth)
                    if (targetYm == curYm || targetYm == curYm.minusMonths(1) || targetYm == curYm.plusMonths(1)) {
                        val list = absencesByDate.getOrPut(targetDate) { mutableListOf() }
                        if (list.none { it.title.equals(displayTitle, ignoreCase = true) }) {
                            list.add(CalendarDisplayAbsence(displayTitle, kind, if (offset == 0) spanDays else 1))
                        }
                    }
                }
            }

            // Työvuorot (sekä menneet että tulevat koko kuukaudelta)
            cell.select(".month-item.work").forEach { item ->
                val timesText = item.selectFirst(".itemTimes")?.text()?.trim().orEmpty()
                val rawNameText = item.selectFirst(".itemName")?.text()?.trim().orEmpty()
                val (startTime, endTime) = parseShiftTimeRange(timesText) ?: return@forEach

                val parsed = parseShiftText(rawNameText)
                val list = shiftsByDate.getOrPut(date) { mutableListOf() }
                list.add(
                    CalendarDisplayShift(
                        startText = String.format(Locale.US, "%d:%02d", startTime.hour, startTime.minute),
                        endText = String.format(Locale.US, "%d:%02d", endTime.hour, endTime.minute),
                        startMinutes = startTime.hour * 60 + startTime.minute,
                        endMinutes = endTime.hour * 60 + endTime.minute,
                        location = parsed.location,
                        shiftName = parsed.shiftName,
                        role = parsed.role,
                        rawTitle = rawNameText
                    )
                )
            }

            // Toiveet kalenterissa
            cell.select(".month-item.request").forEach { item ->
                val title = (item.selectFirst(".itemName")?.text() ?: item.text()).replace(WHITESPACE_REGEX, " ").trim()
                if (title.isNotEmpty()) {
                    val list = requestsByDate.getOrPut(date) { mutableListOf() }
                    if (list.none { it.title.equals(title, ignoreCase = true) }) {
                        list.add(CalendarDisplayRequest(title))
                    }
                }
            }
        }

        val allDates = (shiftsByDate.keys + absencesByDate.keys + requestsByDate.keys + circleDates)
        val dayMap = mutableMapOf<LocalDate, CalendarDisplayDay>()
        for (d in allDates) {
            dayMap[d] = CalendarDisplayDay(
                date = d,
                shifts = shiftsByDate[d].orEmpty(),
                absences = absencesByDate[d].orEmpty(),
                requests = requestsByDate[d].orEmpty(),
                hasCommentCircle = d in circleDates
            )
        }
        return MonthDisplayData(year = currentYear, month = currentMonth, days = dayMap)
    }

    private val REQ_TYPE_ID_PARAM_REGEX = Regex("requestTypeId=(\\d+)", RegexOption.IGNORE_CASE)
    private val DEPT_CODE_CLEAN_REGEX = Regex("(osastolla|in\\s+unit|på\\s+avdelning)\\s+\\d+\\s+", RegexOption.IGNORE_CASE)

    fun parseDayListRangeHtml(listHtml: String): List<DayListEntry> {
        val doc = Jsoup.parse(listHtml)
        val entries = mutableListOf<DayListEntry>()

        for (el in doc.select("div.schedule-day-container[date]")) {
            val date = parseScheduleContainerDate(el.attr("date")) ?: continue

            val shifts = mutableListOf<CalendarDisplayShift>()
            el.select(".schedule-item-container.schedule-item-work").forEach { wItem ->
                val timesText = wItem.selectFirst(".schedule-item-times")?.text()?.trim().orEmpty()
                val parsedTimes = parseShiftTimeRange(timesText)
                val rawHeading = wItem.selectFirst(".schedule-item-description-heading")
                    ?.text()
                    ?.replace(WHITESPACE_REGEX, " ")
                    ?.trim()
                    .orEmpty()
                val subHeading = wItem.selectFirst(".schedule-item-description-subheading")
                    ?.text()
                    ?.replace(WHITESPACE_REGEX, " ")
                    ?.trim()
                    .orEmpty()
                val parsedText = parseShiftText(rawHeading)
                val resolvedLocation = parsedText.location.ifBlank {
                    subHeading.replace(LEADING_DIGITS_REGEX, "").trim()
                }

                val (sText, eText, sMin, eMin) = if (parsedTimes != null) {
                    val (st, et) = parsedTimes
                    listOf(
                        String.format(Locale.US, "%d:%02d", st.hour, st.minute),
                        String.format(Locale.US, "%d:%02d", et.hour, et.minute),
                        st.hour * 60 + st.minute,
                        et.hour * 60 + et.minute
                    )
                } else {
                    listOf(timesText, "", 0, 0)
                }
                shifts.add(
                    CalendarDisplayShift(
                        startText = sText as String,
                        endText = eText as String,
                        startMinutes = sMin as Int,
                        endMinutes = eMin as Int,
                        location = resolvedLocation,
                        shiftName = parsedText.shiftName,
                        role = parsedText.role,
                        rawTitle = rawHeading
                    )
                )
            }

            val absences = mutableListOf<CalendarDisplayAbsence>()
            el.select(".schedule-item-container.schedule-item-absence").forEach { aItem ->
                val rawTitle = aItem.selectFirst(".schedule-item-description-heading")
                    ?.text()
                    ?.replace(LEADING_DIGITS_REGEX, "")
                    ?.replace(WHITESPACE_REGEX, " ")
                    ?.trim()
                    .orEmpty()
                if (rawTitle.isNotEmpty() && !isDisplayIgnoredAbsence(rawTitle)) {
                    val timesRaw = aItem.selectFirst(".schedule-item-times")?.text()?.replace(WHITESPACE_REGEX, " ")?.trim().orEmpty()
                    val parsedTimes = if (timesRaw.isNotEmpty()) parseShiftTimeRange(timesRaw) else null
                    val timePrefix = if (parsedTimes != null && parsedTimes.first != parsedTimes.second) {
                        val (st, et) = parsedTimes
                        String.format(Locale.US, "%d:%02d–%d:%02d ", st.hour, st.minute, et.hour, et.minute)
                    } else {
                        ""
                    }
                    val displayTitle = "$timePrefix${normalizeDisplayAbsenceTitle(rawTitle)}"
                    val kind = classifyDisplayAbsence(rawTitle)
                    if (absences.none { it.title.equals(displayTitle, ignoreCase = true) }) {
                        absences.add(CalendarDisplayAbsence(displayTitle, kind, 1))
                    }
                }
            }

            val comments = mutableListOf<String>()
            el.select(".schedule-item-container.schedule-item-work .schedule-item-comment").forEach { cEl ->
                val cTxt = cEl.text().replace(WHITESPACE_REGEX, " ").trim()
                if (cTxt.isNotEmpty() && cTxt !in comments) {
                    comments.add(cTxt)
                }
            }

            var otherDeptTitle = ""
            val otherList = mutableListOf<OtherEmployeeRequestCount>()
            val summaryEl = el.selectFirst(".schedule-requests-summary")
            if (summaryEl != null) {
                val rawTitle = summaryEl.selectFirst(".requests-summary-title-text")
                    ?.text()
                    ?.replace(WHITESPACE_REGEX, " ")
                    ?.trim()
                    .orEmpty()
                otherDeptTitle = rawTitle.replace(DEPT_CODE_CLEAN_REGEX, "$1 ").trim()

                summaryEl.select(".request-summary-reqtype-container").forEach { rowEl ->
                    val typeName = rowEl.selectFirst(".request-summary-reqtype")
                        ?.text()
                        ?.replace(WHITESPACE_REGEX, " ")
                        ?.trim()
                        .orEmpty()
                    val countStr = rowEl.selectFirst(".request-summary-reqcount")
                        ?.text()
                        ?.replace(WHITESPACE_REGEX, "")
                        ?.trim()
                        .orEmpty()
                    val count = countStr.toIntOrNull() ?: 0
                    if (typeName.isNotEmpty() && count > 0) {
                        val btnOnclick = rowEl.selectFirst("button, a")?.attr("onclick").orEmpty()
                        val typeId = REQ_TYPE_ID_PARAM_REGEX.find(btnOnclick)?.groupValues?.getOrNull(1)?.toIntOrNull()
                        otherList.add(
                            OtherEmployeeRequestCount(
                                typeName = typeName,
                                count = count,
                                requestTypeId = typeId
                            )
                        )
                    }
                }
            }

            entries.add(
                DayListEntry(
                    date = date,
                    shifts = shifts,
                    absences = absences,
                    comments = comments,
                    otherDepartmentTitle = otherDeptTitle,
                    otherRequests = otherList
                )
            )
        }

        return entries.sortedBy { it.date }
    }

    suspend fun fetchDayListRange(context: Context, baseUrl: String, anchorDate: LocalDate): List<DayListEntry> {
        if (baseUrl.isBlank()) return emptyList()
        val weekMonday = anchorDate.with(DayOfWeek.MONDAY)
        val weekSunday = weekMonday.plusDays(6)
        val listHtml = BackgroundAuthHelper.fetchAuthenticatedPages(
            context,
            listOf(buildListUrl(baseUrl, weekMonday))
        )?.firstOrNull() ?: return emptyList()
        return parseDayListRangeHtml(listHtml)
            .filter { !it.date.isBefore(weekMonday) && !it.date.isAfter(weekSunday) }
            .sortedBy { it.date }
    }

    suspend fun fetchPeriodDayListWithOtherRequests(
        context: Context,
        baseUrl: String,
        periodStart: LocalDate,
        periodEnd: LocalDate
    ): PeriodDayListResult? {
        if (baseUrl.isBlank()) return null
        val mondays = ArrayList<LocalDate>(4)
        var mon = periodStart.with(DayOfWeek.MONDAY)
        while (!mon.isAfter(periodEnd)) {
            mondays.add(mon)
            mon = mon.plusWeeks(1)
        }
        val urls = mondays.map { buildListUrl(baseUrl, it) }
        val pages = BackgroundAuthHelper.fetchAuthenticatedPagesAllowPartial(context, urls)
            ?: return null

        val countsByDate = LinkedHashMap<LocalDate, Int>()
        val entriesByWeekMonday = LinkedHashMap<LocalDate, List<DayListEntry>>()
        var deptTitle = ""
        pages.forEachIndexed { idx, html ->
            if (html.isNullOrBlank()) return@forEachIndexed
            val wkMon = mondays.getOrNull(idx) ?: return@forEachIndexed
            val wkSun = wkMon.plusDays(6)
            val parsed = parseDayListRangeHtml(html)
            val weekEntries = parsed
                .filter { !it.date.isBefore(wkMon) && !it.date.isAfter(wkSun) }
                .sortedBy { it.date }
            if (weekEntries.isNotEmpty()) {
                entriesByWeekMonday[wkMon] = weekEntries
            }
            for (entry in parsed) {
                if (entry.date.isBefore(periodStart) || entry.date.isAfter(periodEnd)) continue
                if (deptTitle.isEmpty() && entry.otherDepartmentTitle.isNotBlank()) {
                    deptTitle = entry.otherDepartmentTitle
                }
                val sum = entry.otherRequests.sumOf { it.count }
                if (sum > 0) {
                    countsByDate[entry.date] = maxOf(countsByDate[entry.date] ?: 0, sum)
                }
            }
        }
        val sortedDays = countsByDate.entries
            .sortedBy { it.key }
            .map { PeriodOtherRequestDay(date = it.key, totalCount = it.value) }
        return PeriodDayListResult(
            summary = PeriodOtherRequestsSummary(
                departmentTitle = deptTitle,
                days = sortedDays
            ),
            entriesByWeekMonday = entriesByWeekMonday
        )
    }

    suspend fun fetchPeriodOtherRequests(
        context: Context,
        baseUrl: String,
        periodStart: LocalDate,
        periodEnd: LocalDate
    ): PeriodOtherRequestsSummary? =
        fetchPeriodDayListWithOtherRequests(context, baseUrl, periodStart, periodEnd)?.summary

    fun formatShiftBannerLines(rawName: String): Pair<String, String> {
        val parsed = parseShiftText(rawName)
        val details = listOf(parsed.shiftName, parsed.role)
            .filter { it.isNotBlank() }
            .joinToString(" • ")
        return parsed.location to details
    }
}
