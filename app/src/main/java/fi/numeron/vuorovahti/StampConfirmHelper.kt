package fi.numeron.vuorovahti

import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs

/**
 * Yhteinen vahvistus- ja vuororajalogiikka leimausnäkymälle (NativeStampView)
 * sekä pikaleimaukselle (QuickStampActivity).
 * Estää vahinkotuplaleimaukset, vapaapäiväleimaukset ja ennenaikaiset leimaukset.
 */
internal object StampConfirmHelper {

    val SHIFT_BOUNDS_REGEX = Regex("(\\d{1,2}):(\\d{2})\\s*[-–—]\\s*(\\d{1,2}):(\\d{2})")

    fun isStampingCacheShiftTimesFresh(
        cacheSavedAtMs: Long,
        wantIn: Boolean,
        referenceInDt: LocalDateTime?,
        now: LocalDateTime = LocalDateTime.now(),
        zone: ZoneId = ZoneId.systemDefault()
    ): Boolean {
        if (cacheSavedAtMs <= 0L) return false
        val savedDt = Instant.ofEpochMilli(cacheSavedAtMs).atZone(zone).toLocalDateTime()
        if (savedDt.toLocalDate() == now.toLocalDate()) return true
        // Yövuorosta ulos leimatessa edellisen illan välimuisti on yhä validi saman vuoron aikana
        if (!wantIn && referenceInDt != null) {
            val ageHours = Duration.between(savedDt, now).toHours()
            if (ageHours in 0L..16L) return true
        }
        return false
    }

    fun parseShiftBounds(
        shiftTimes: String,
        referenceInDt: LocalDateTime?,
        now: LocalDateTime = LocalDateTime.now()
    ): Pair<LocalDateTime, LocalDateTime>? {
        val m = SHIFT_BOUNDS_REGEX.find(shiftTimes) ?: return null
        val sTime = try {
            LocalTime.of(m.groupValues[1].toInt(), m.groupValues[2].toInt())
        } catch (_: Exception) {
            return null
        }
        val eTime = try {
            LocalTime.of(m.groupValues[3].toInt(), m.groupValues[4].toInt())
        } catch (_: Exception) {
            return null
        }
        val baseDate = referenceInDt?.toLocalDate() ?: now.toLocalDate()
        var startDt = LocalDateTime.of(baseDate, sTime)
        var endDt = LocalDateTime.of(if (eTime.isBefore(sTime)) baseDate.plusDays(1) else baseDate, eTime)
        if (eTime.isBefore(sTime)) {
            val refTime = referenceInDt?.toLocalTime() ?: now.toLocalTime()
            val refMin = refTime.hour * 60 + refTime.minute
            val startMin = sTime.hour * 60 + sTime.minute
            val endPlus2Min = eTime.hour * 60 + eTime.minute + 120
            if (refMin < endPlus2Min && refMin < startMin - 60) {
                startDt = startDt.minusDays(1)
                endDt = endDt.minusDays(1)
            }
        }
        return startDt to endDt
    }

    fun detectRecentStampTime(
        latestStamp: StampHistoryRow?,
        lastSuccessfulStampMs: Long = 0L,
        nowMs: Long = System.currentTimeMillis(),
        now: LocalDateTime = LocalDateTime.now(),
        zone: ZoneId = ZoneId.systemDefault()
    ): LocalTime? {
        if (lastSuccessfulStampMs > 0L && (nowMs - lastSuccessfulStampMs) in 0L..(4L * 60_000L)) {
            return Instant.ofEpochMilli(lastSuccessfulStampMs).atZone(zone).toLocalTime()
        }
        val dt = latestStamp?.let { ShiftDomainUtils.parseStampRowDateTime(it) } ?: return null
        val diffMins = Duration.between(dt, now).toMinutes()
        return if (diffMins in 0L..4L) dt.toLocalTime() else null
    }

    fun findCompletedShiftOutTimeToday(
        latestStamps: List<StampHistoryRow>,
        shifts: List<WorkShift>,
        now: LocalDateTime = LocalDateTime.now(),
        zone: ZoneId = ZoneId.systemDefault()
    ): LocalDateTime? {
        if (latestStamps.size < 2) return null
        val s0 = latestStamps[0]
        val s1 = latestStamps[1]
        if (s0.isIn || !s1.isIn) return null
        val outDt = ShiftDomainUtils.parseStampRowDateTime(s0) ?: return null
        val inDt = ShiftDomainUtils.parseStampRowDateTime(s1) ?: return null
        val today = now.toLocalDate()
        if (outDt.toLocalDate() != today || outDt.isAfter(now.plusMinutes(5))) return null
        val actualMins = Duration.between(inDt.atZone(zone), outDt.atZone(zone)).toMinutes()
        if (actualMins !in 15L..(20L * 60L)) return null
        val nextStart = shifts
            .filter { !it.isAllDayLeave && it.start.isAfter(outDt.plusMinutes(30)) && it.start.isAfter(now.minusMinutes(30)) }
            .minOfOrNull { it.start }
        return if (nextStart == null || Duration.between(now, nextStart).toMinutes() > 120L) outDt else null
    }

    fun findUpcomingShiftStartForClockIn(
        shiftTimes: String?,
        shifts: List<WorkShift>,
        now: LocalDateTime = LocalDateTime.now()
    ): LocalDateTime? {
        val today = now.toLocalDate()
        if (!shiftTimes.isNullOrBlank()) {
            val bounds = parseShiftBounds(shiftTimes, null, now)
            if (bounds != null && now.isBefore(bounds.second)) {
                return bounds.first
            }
        }
        for (s in shifts) {
            if (s.isAllDayLeave) continue
            if ((s.start.toLocalDate() == today || (!now.isBefore(s.start.minusHours(4)) && now.isBefore(s.end))) &&
                now.isBefore(s.end)
            ) {
                return s.start
            }
        }
        return null
    }

    fun findActiveShiftEndForClockOut(
        shiftTimes: String?,
        latestInDt: LocalDateTime?,
        shifts: List<WorkShift>,
        now: LocalDateTime = LocalDateTime.now()
    ): LocalDateTime? {
        var bounds = if (!shiftTimes.isNullOrBlank()) {
            parseShiftBounds(shiftTimes, latestInDt, now)
        } else {
            null
        }
        if (bounds == null) {
            val matched = shifts
                .filter { !it.isAllDayLeave }
                .firstOrNull { s ->
                    if (latestInDt != null) {
                        abs(Duration.between(s.start, latestInDt).toMinutes()) <= 4L * 60L
                    } else {
                        !now.isBefore(s.start.minusHours(1)) && now.isBefore(s.end.plusHours(2))
                    }
                }
            if (matched != null) {
                bounds = matched.start to matched.end
            }
        }
        return bounds?.second
    }

    fun detectEarlyClockOut(
        shiftEnd: LocalDateTime?,
        now: LocalDateTime = LocalDateTime.now(),
        zone: ZoneId = ZoneId.systemDefault()
    ): Pair<Long, LocalDateTime>? {
        if (shiftEnd == null) return null
        val remainingMins = Duration.between(now.atZone(zone), shiftEnd.atZone(zone)).toMinutes()
        return if (remainingMins in 30L..(16L * 60L)) {
            remainingMins to shiftEnd
        } else {
            null
        }
    }
}
