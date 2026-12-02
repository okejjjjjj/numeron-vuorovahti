package fi.numeron.vuorovahti

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.net.HttpURLConnection
import java.net.URL
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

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

data class DayListDetails(
    val comments: List<String>,
    val otherDepartmentTitle: String,
    val otherRequests: List<OtherEmployeeRequestCount>
)

data class DayListEntry(
    val date: LocalDate,
    val weekLabel: String,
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


object NumeronParser {

    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    private val FMT_TIME_H_MM: DateTimeFormatter = DateTimeFormatter.ofPattern("H:mm")
    private val LEADING_DIGITS_REGEX = Regex("^\\d+\\s*")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val TIME_DASH_REGEX = Regex("[-–—]")
    private val STYLE_WIDTH_PCT_REGEX = Regex("width\\s*:\\s*(\\d+(?:\\.\\d+)?)%", RegexOption.IGNORE_CASE)
    private val NO_WORK_REGEX = Regex(
        "^(ei\\s+suunniteltuja\\s+töitä|ei\\s+(työ)?vuoroa|vapaa|vapaapäivä|arkipyhävapaa|arkipyhä|viikkolepo|viikkovapaa|tasausvapaa|saldovapaa|pekkanen|pekkaspäivä|vuosiloma|sairaus|hoitovapaa|poissaolo)",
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

    private val commentFetchPool = ThreadPoolExecutor(
        4,
        4,
        60L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue()
    ).apply {
        allowCoreThreadTimeOut(true)
    }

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
            val endTime = LocalTime.parse(timeParts[1], FMT_TIME_H_MM)
            startTime to endTime
        } catch (_: Exception) {
            null
        }
    }

    private fun parseShiftText(rawName: String): ParsedShiftText {
        val cleaned = rawName.trim().replace(LEADING_DIGITS_REGEX, "").trim()
        if (cleaned.isEmpty()) {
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
            lower == "ei vuoroa"
    }

    private fun isIgnoredDayOffOrSick(nameText: String): Boolean {
        return isDisplayIgnoredAbsence(nameText) || nameText.contains("sairaus", ignoreCase = true)
    }

    private fun isTrainingAbsence(nameText: String): Boolean {
        return nameText.contains("koulutus", ignoreCase = true)
    }

    fun parseCalendarHtml(html: String): List<WorkShift>? = parseCalendarDoc(Jsoup.parse(html))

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

                val spanDays = parseAbsenceSpanDays(item.attr("style"))

                if (isTrainingAbsence(nameText)) {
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
                            title = nameText,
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

    fun extractCircleDates(html: String): Set<LocalDate> = extractCircleDatesFromDoc(Jsoup.parse(html))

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

    fun parseListCommentsHtml(listHtml: String): Map<Pair<LocalDate, LocalTime?>, String> {
        val doc = Jsoup.parse(listHtml)
        val comments = mutableMapOf<Pair<LocalDate, LocalTime?>, String>()

        for (dayContainer in doc.select("div.schedule-day-container[date]")) {
            val dateAttr = dayContainer.attr("date").trim()
            val dateParts = dateAttr.split("-")
            if (dateParts.size != 3) continue
            val month = dateParts[0].toIntOrNull() ?: continue
            val day = dateParts[1].toIntOrNull() ?: continue
            val year = dateParts[2].toIntOrNull() ?: continue
            val date = try {
                LocalDate.of(year, month, day)
            } catch (_: Exception) {
                continue
            }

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

    private fun fetchHtmlWithCookies(targetUrl: String, cookieHeader: String?): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                instanceFollowRedirects = true
                if (!cookieHeader.isNullOrBlank()) {
                    setRequestProperty("Cookie", cookieHeader)
                }
                setRequestProperty("User-Agent", MOBILE_UA)
            }
            val code = conn.responseCode
            if (code !in 200..299 || conn.url.toString().contains("/Login", ignoreCase = true)) {
                return null
            }
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    fun enrichShiftsWithListComments(
        baseUrl: String,
        cookieHeader: String?,
        htmlPages: List<String>,
        shifts: List<WorkShift>
    ): List<WorkShift> {
        if (baseUrl.isBlank() || shifts.isEmpty()) return shifts
        val circleDates = htmlPages.flatMapTo(mutableSetOf()) { extractCircleDates(it) }
        return enrichShiftsWithListCommentsFromCircleDates(baseUrl, cookieHeader, circleDates, shifts)
    }

    fun enrichShiftsWithListCommentsFromCircleDates(
        baseUrl: String,
        cookieHeader: String?,
        circleDates: Set<LocalDate>,
        shifts: List<WorkShift>
    ): List<WorkShift> {
        if (baseUrl.isBlank() || shifts.isEmpty() || circleDates.isEmpty()) return shifts

        val relevantDates = shifts
            .filter { !it.isAllDayLeave && it.start.toLocalDate() in circleDates }
            .mapTo(mutableSetOf()) { it.start.toLocalDate() }
        if (relevantDates.isEmpty()) return shifts

        val weekSampleDates = relevantDates
            .groupBy { it.with(DayOfWeek.MONDAY) }
            .values
            .map { it.first() }

        val commentsMap = mutableMapOf<Pair<LocalDate, LocalTime?>, String>()
        if (weekSampleDates.size == 1) {
            val listUrl = buildListUrl(baseUrl, weekSampleDates.first())
            val listHtml = fetchHtmlWithCookies(listUrl, cookieHeader)
            if (listHtml != null) {
                commentsMap.putAll(parseListCommentsHtml(listHtml))
            }
        } else {
            val tasks = weekSampleDates.map { sampleDate ->
                Callable {
                    val listHtml = fetchHtmlWithCookies(buildListUrl(baseUrl, sampleDate), cookieHeader)
                    if (listHtml != null) parseListCommentsHtml(listHtml) else emptyMap()
                }
            }
            for (future in commentFetchPool.invokeAll(tasks)) {
                try {
                    commentsMap.putAll(future.get())
                } catch (_: Exception) {
                }
            }
        }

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

    fun mergeConsecutiveLeaves(rawShifts: List<WorkShift>): List<WorkShift> {
        val workShifts = rawShifts.filter { !it.isAllDayLeave }.toMutableList()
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
                val timePrefix = if (parsedTimes != null) {
                    val (st, et) = parsedTimes
                    String.format(Locale.US, "%d:%02d–%d:%02d ", st.hour, st.minute, et.hour, et.minute)
                } else {
                    ""
                }
                val displayTitle = "$timePrefix$nameText"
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

    fun parseDayListDetailsHtml(listHtml: String, targetDate: LocalDate): DayListDetails {
        val doc = Jsoup.parse(listHtml)
        val comments = mutableListOf<String>()
        var otherDeptTitle = ""
        val otherList = mutableListOf<OtherEmployeeRequestCount>()

        for (dayContainer in doc.select("div.schedule-day-container[date]")) {
            val dateAttr = dayContainer.attr("date").trim()
            val dateParts = dateAttr.split("-")
            if (dateParts.size != 3) continue
            val month = dateParts[0].toIntOrNull() ?: continue
            val day = dateParts[1].toIntOrNull() ?: continue
            val year = dateParts[2].toIntOrNull() ?: continue
            val date = try {
                LocalDate.of(year, month, day)
            } catch (_: Exception) {
                continue
            }
            if (date != targetDate) continue

            dayContainer.select(".schedule-item-container.schedule-item-work .schedule-item-comment").forEach { el ->
                val txt = el.text().replace(WHITESPACE_REGEX, " ").trim()
                if (txt.isNotEmpty() && txt !in comments) {
                    comments.add(txt)
                }
            }

            val summaryEl = dayContainer.selectFirst(".schedule-requests-summary")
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
            break
        }

        return DayListDetails(
            comments = comments,
            otherDepartmentTitle = otherDeptTitle,
            otherRequests = otherList
        )
    }

    fun fetchDayDetails(baseUrl: String, cookieHeader: String?, date: LocalDate): DayListDetails? {
        if (baseUrl.isBlank()) return null
        val html = fetchHtmlWithCookies(buildListUrl(baseUrl, date), cookieHeader) ?: return null
        return parseDayListDetailsHtml(html, date)
    }

    fun fetchDayComments(baseUrl: String, cookieHeader: String?, date: LocalDate): String? {
        val details = fetchDayDetails(baseUrl, cookieHeader, date) ?: return null
        return if (details.comments.isEmpty()) null else details.comments.joinToString("\n")
    }

    fun parseDayListRangeHtml(listHtml: String): List<DayListEntry> {
        val doc = Jsoup.parse(listHtml)
        val entries = mutableListOf<DayListEntry>()
        var currentWeekLabel = ""

        for (el in doc.select(".schedule-week-separator, div.schedule-day-container[date]")) {
            if (el.hasClass("schedule-week-separator")) {
                currentWeekLabel = el.selectFirst(".schedule-week-separator-text")
                    ?.text()
                    ?.replace(WHITESPACE_REGEX, " ")
                    ?.trim()
                    .orEmpty()
                continue
            }

            val dateAttr = el.attr("date").trim()
            val dateParts = dateAttr.split("-")
            if (dateParts.size != 3) continue
            val month = dateParts[0].toIntOrNull() ?: continue
            val day = dateParts[1].toIntOrNull() ?: continue
            val year = dateParts[2].toIntOrNull() ?: continue
            val date = try {
                LocalDate.of(year, month, day)
            } catch (_: Exception) {
                continue
            }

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
                val combinedRole = listOf(parsedText.role, subHeading)
                    .filter { it.isNotBlank() }
                    .distinctBy { it.lowercase() }
                    .joinToString(" • ")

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
                        location = parsedText.location,
                        shiftName = parsedText.shiftName,
                        role = combinedRole,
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
                    val timePrefix = if (parsedTimes != null) {
                        val (st, et) = parsedTimes
                        String.format(Locale.US, "%d:%02d–%d:%02d ", st.hour, st.minute, et.hour, et.minute)
                    } else {
                        ""
                    }
                    val displayTitle = "$timePrefix$rawTitle"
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
                    weekLabel = currentWeekLabel,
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

    fun fetchDayListRange(baseUrl: String, cookieHeader: String?, anchorDate: LocalDate): List<DayListEntry> {
        if (baseUrl.isBlank()) return emptyList()
        val weekMonday = anchorDate.with(DayOfWeek.MONDAY)
        val weekSunday = weekMonday.plusDays(6)
        val listHtml = fetchHtmlWithCookies(buildListUrl(baseUrl, weekMonday), cookieHeader) ?: return emptyList()
        return parseDayListRangeHtml(listHtml)
            .filter { !it.date.isBefore(weekMonday) && !it.date.isAfter(weekSunday) }
            .sortedBy { it.date }
    }

    fun formatShiftBannerLines(rawName: String): Pair<String, String> {
        val parsed = parseShiftText(rawName)
        val details = listOf(parsed.shiftName, parsed.role)
            .filter { it.isNotBlank() }
            .joinToString(" • ")
        return parsed.location to details
    }
}
