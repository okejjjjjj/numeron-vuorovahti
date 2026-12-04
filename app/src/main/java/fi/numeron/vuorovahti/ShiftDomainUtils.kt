package fi.numeron.vuorovahti

import android.content.Context
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Keskitetty domain-logiikka vuorojen kestoille, kotiosastotarkistukselle,
 * 3 viikon toiverajoille, suodattimille ja yhtenäiselle HTTP User-Agentille.
 */
internal object ShiftDomainUtils {

    const val PREFS_NAME = "NumeronPrefs"
    const val PERIOD_DAYS = 21L
    const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    private val LEADING_NUMS_REGEX = Regex("^\\d+\\s*")
    private val NON_ALNUM_REGEX = Regex("[^a-zåäö0-9]+")
    private val MULTI_SPACE_REGEX = Regex("\\s+")

    fun normalizeRequestFilter(filter: String): String = when (filter) {
        "old", "removed" -> filter
        else -> "active"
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

    fun getNewRequestBlockReason(context: Context, targetDate: LocalDate, en: Boolean): String? {
        val anchorMonday = resolvePeriodAnchorMonday(context)
        val targetMonday = targetDate.with(DayOfWeek.MONDAY)
        val todayMonday = LocalDate.now().with(DayOfWeek.MONDAY)
        val targetIdx = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, targetMonday), PERIOD_DAYS)
        val currentIdx = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, todayMonday), PERIOD_DAYS)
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
        val targetMonday = targetDate.with(DayOfWeek.MONDAY)
        val todayMonday = LocalDate.now().with(DayOfWeek.MONDAY)
        val targetIdx = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, targetMonday), PERIOD_DAYS)
        val currentIdx = Math.floorDiv(ChronoUnit.DAYS.between(anchorMonday, todayMonday), PERIOD_DAYS)
        return targetIdx < currentIdx + 2L
    }
}
