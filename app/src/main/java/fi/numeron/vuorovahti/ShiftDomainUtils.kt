package fi.numeron.vuorovahti

import android.content.Context
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit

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

    val FI_WEEKDAYS = arrayOf("Ma", "Ti", "Ke", "To", "Pe", "La", "Su")
    val EN_WEEKDAYS = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

    private val LEADING_NUMS_REGEX = Regex("^\\d+\\s*")
    private val NON_ALNUM_REGEX = Regex("[^a-zåäö0-9]+")
    private val MULTI_SPACE_REGEX = Regex("\\s+")
    private val fileIoLock = Any()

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

    fun normalizeUnitToken(raw: String): String {
        val noLeadingNums = raw.replace(LEADING_NUMS_REGEX, " ")
        return noLeadingNums.lowercase()
            .replace(NON_ALNUM_REGEX, " ")
            .trim()
            .replace(MULTI_SPACE_REGEX, " ")
    }

    fun isOtherLocation(homeUnitRaw: String, vararg candidatesRaw: String): Boolean {
        val homeTokens = homeUnitRaw
            .split(",", ";", "|")
            .map { normalizeUnitToken(it) }
            .filter { it.length >= 2 }
        if (homeTokens.isEmpty()) return false

        val candidates = candidatesRaw
            .map { normalizeUnitToken(it) }
            .filter { it.isNotEmpty() }
        if (candidates.isEmpty()) return false

        val matchesHome = candidates.any { cand ->
            homeTokens.any { h ->
                cand.contains(h) || (cand.length >= 3 && h.contains(cand))
            }
        }
        return !matchesHome
    }

    fun isOtherLocation(context: Context, vararg candidatesRaw: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("highlight_other_location_shifts", true)) return false
        val homeUnitRaw = prefs.getString("home_unit_name", "").orEmpty()
        return isOtherLocation(homeUnitRaw, *candidatesRaw)
    }

    fun resolvePeriodAnchorMonday(context: Context): LocalDate {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rawAnchor = prefs.getString("shift_period_anchor_iso", "2026-12-28").orEmpty().trim()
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

    fun getNewRequestBlockReason(context: Context, targetDate: LocalDate, en: Boolean): String? {
        val anchorMonday = resolvePeriodAnchorMonday(context)
        val targetIdx = resolvePeriodRange(targetDate, anchorMonday).index
        val currentIdx = resolvePeriodRange(LocalDate.now(), anchorMonday).index
        return when {
            targetIdx < currentIdx -> if (en) {
                "You cannot submit requests for a past list"
            } else {
                "Et voi esittää toiveita menneelle listalle"
            }
            targetIdx == currentIdx -> if (en) {
                "You cannot submit requests for the current list"
            } else {
                "Et voi esittää toiveita meneillään olevalle listalle"
            }
            targetIdx == currentIdx + 1L -> if (en) {
                "You cannot submit requests for the next list"
            } else {
                "Et voi esittää toiveita seuraavalle listalle"
            }
            else -> null
        }
    }

    fun isNewRequestBlockedForPeriod(context: Context, targetDate: LocalDate): Boolean {
        val anchorMonday = resolvePeriodAnchorMonday(context)
        val targetIdx = resolvePeriodRange(targetDate, anchorMonday).index
        val currentIdx = resolvePeriodRange(LocalDate.now(), anchorMonday).index
        return targetIdx < currentIdx + 2L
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
