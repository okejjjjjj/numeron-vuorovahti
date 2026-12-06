package fi.numeron.vuorovahti

import android.content.Context
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit

internal enum class GreetingTone { DEFAULT, POSITIVE, SPECIAL }

internal enum class GreetingContext {
    VACATION_START,
    LONG_BREAK,
    FREE_WEEKEND,
    HOLIDAY_TOMORROW,
    DAY_OFF_TOMORROW,
    NIGHT_SHIFT_END,
    NORMAL_OUT,
    LAST_BEFORE_VACATION,
    LAST_BEFORE_WEEKEND,
    NORMAL_IN
}

internal data class GreetingPayload(
    val text: String,
    val tone: GreetingTone,
    val extendedReadTime: Boolean
)

internal object QuickStampGreetingHelper {

    private fun isVacationLeave(shift: WorkShift): Boolean {
        if (!shift.isAllDayLeave) return false
        val t = shift.title.lowercase()
        if (t.contains("sairaus") || t.contains("sick")) return false
        return t.contains("loma") ||
            t.contains("säästövapaa") ||
            t.contains("lomarahavapaa") ||
            t.contains("vacation") ||
            t.contains("leave") ||
            t.contains("holiday")
    }

    private fun detectGreetingContext(context: Context, isEnding: Boolean): Pair<GreetingContext, String?> {
        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        val tomorrow = today.plusDays(1)
        val hour = now.hour

        val shifts = try {
            if (DemoModeHelper.isDemoEnabled(context)) {
                DemoModeHelper.generateDemoWorkShifts(context)
            } else {
                CalendarSyncHelper.loadCachedShifts(context).orEmpty()
            }
        } catch (_: Exception) {
            emptyList()
        }

        fun hasWorkOn(date: LocalDate): Boolean =
            shifts.any { !it.isAllDayLeave && it.start.toLocalDate() == date }

        fun hasVacationOn(date: LocalDate): Boolean =
            shifts.any {
                isVacationLeave(it) &&
                    !date.isBefore(it.start.toLocalDate()) &&
                    date.isBefore(it.end.toLocalDate())
            }

        if (isEnding) {
            if (shifts.isNotEmpty()) {
                // 1. Lomalle jäänti (heti tänään yövuorosta, huomenna tai välivapaan jälkeen 3 pv sisällä)
                if (hour in 4..10 && hasVacationOn(today)) {
                    return GreetingContext.VACATION_START to null
                }
                for (offset in 1L..3L) {
                    val d = today.plusDays(offset)
                    if (hasVacationOn(d)) {
                        val anyWorkBefore = (1L until offset).any { hasWorkOn(today.plusDays(it)) }
                        if (!anyWorkBefore) return GreetingContext.VACATION_START to null
                    }
                    if (hasWorkOn(d)) break
                }

                // 2. Pitkä vapaaputki (>= 3 kokonaista vapaapäivää ennen seuraavaa vuoroa)
                val nextWork = shifts
                    .filter { !it.isAllDayLeave && it.start.isAfter(now.plusHours(2)) }
                    .minByOrNull { it.start }
                if (nextWork != null) {
                    val gapDays = ChronoUnit.DAYS.between(today, nextWork.start.toLocalDate())
                    val fullOffDays = if (hour in 4..10) gapDays else (gapDays - 1L)
                    if (fullOffDays >= 3L) {
                        return GreetingContext.LONG_BREAK to null
                    }
                }

                // 3. Viikonloppuvapaa (perjantai-ilta/iltapäivä tai lauantaiaamun yövuoron loppu)
                val isFreeWeekend = when {
                    today.dayOfWeek == DayOfWeek.FRIDAY &&
                        !hasWorkOn(today.plusDays(1)) &&
                        !hasWorkOn(today.plusDays(2)) -> true
                    today.dayOfWeek == DayOfWeek.SATURDAY &&
                        hour in 4..10 &&
                        !hasWorkOn(today) &&
                        !hasWorkOn(today.plusDays(1)) -> true
                    else -> false
                }
                if (isFreeWeekend) {
                    return GreetingContext.FREE_WEEKEND to null
                }

                // 4. Arkipyhävapaa tänään (aatto) tai huomenna
                val showHolidays = context.getSharedPreferences(ShiftDomainUtils.PREFS_NAME, Context.MODE_PRIVATE)
                    .getBoolean("show_finnish_holidays", true)
                val todayHoliday = if (showHolidays) FinnishHolidays.getHolidayName(context, today) else null
                val tomorrowHoliday = if (showHolidays) FinnishHolidays.getHolidayName(context, tomorrow) else null
                if (tomorrowHoliday != null && !hasWorkOn(tomorrow)) {
                    return GreetingContext.HOLIDAY_TOMORROW to tomorrowHoliday
                }
                if (todayHoliday != null && !hasWorkOn(tomorrow)) {
                    return GreetingContext.HOLIDAY_TOMORROW to todayHoliday
                }

                // 5. Yksittäinen vapaapäivä huomenna (muu kuin yövuoron lopetus)
                if (hour !in 5..10 && nextWork != null && !hasWorkOn(tomorrow)) {
                    return GreetingContext.DAY_OFF_TOMORROW to null
                }
            }

            if (hour in 5..10) {
                return GreetingContext.NIGHT_SHIFT_END to null
            }
            return GreetingContext.NORMAL_OUT to null
        } else {
            if (shifts.isNotEmpty()) {
                val vacationSoon = hasVacationOn(tomorrow) || (!hasWorkOn(tomorrow) && hasVacationOn(today.plusDays(2)))
                if (vacationSoon) {
                    return GreetingContext.LAST_BEFORE_VACATION to null
                }
                if (today.dayOfWeek == DayOfWeek.FRIDAY &&
                    !hasWorkOn(today.plusDays(1)) &&
                    !hasWorkOn(today.plusDays(2))
                ) {
                    return GreetingContext.LAST_BEFORE_WEEKEND to null
                }
            }
            return GreetingContext.NORMAL_IN to null
        }
    }

    fun buildGreeting(
        context: Context,
        isEnding: Boolean,
        forcedContext: GreetingContext? = null,
        forcedHolidayName: String? = null
    ): GreetingPayload {
        val en = DemoModeHelper.isEnglish(context)
        val hour = LocalTime.now().hour
        val (ctx, detectedHoliday) = if (forcedContext != null) {
            forcedContext to forcedHolidayName
        } else {
            detectGreetingContext(context, isEnding)
        }
        val holidayName = forcedHolidayName ?: detectedHoliday

        fun pick(@androidx.annotation.ArrayRes resId: Int): String =
            DemoModeHelper.strArrayByLang(context, en, resId).random()

        fun combine(
            @androidx.annotation.ArrayRes part1Res: Int,
            @androidx.annotation.ArrayRes part2Res: Int,
            prefix: String = ""
        ): String = "$prefix${pick(part1Res)} ${pick(part2Res)}"

        val inTimeOpenersRes = when (hour) {
            in 4..9 -> R.array.greeting_in_open_morning
            in 10..13 -> R.array.greeting_in_open_midday
            in 14..17 -> R.array.greeting_in_open_afternoon
            in 18..21 -> R.array.greeting_in_open_evening
            else -> R.array.greeting_in_open_night
        }

        return when (ctx) {
            GreetingContext.VACATION_START -> GreetingPayload(
                combine(R.array.greeting_vac_open, R.array.greeting_vac_close, prefix = "☀️ "),
                GreetingTone.SPECIAL,
                extendedReadTime = true
            )

            GreetingContext.LONG_BREAK -> GreetingPayload(
                combine(R.array.greeting_long_break_open, R.array.greeting_long_break_close, prefix = "✨ "),
                GreetingTone.POSITIVE,
                extendedReadTime = true
            )

            GreetingContext.FREE_WEEKEND -> GreetingPayload(
                combine(R.array.greeting_free_wknd_open, R.array.greeting_free_wknd_close, prefix = "✨ "),
                GreetingTone.POSITIVE,
                extendedReadTime = true
            )

            GreetingContext.HOLIDAY_TOMORROW -> {
                val hLow = holidayName.orEmpty().lowercase()
                val text = when {
                    hLow.contains("joulu") || hLow.contains("christmas") || hLow.contains("xmas") ->
                        combine(R.array.greeting_xmas_open, R.array.greeting_xmas_close, prefix = "🎄 ")
                    hLow.contains("juhannus") || hLow.contains("midsum") ->
                        combine(R.array.greeting_midsummer_open, R.array.greeting_midsummer_close, prefix = "☀️ ")
                    else -> {
                        val hTag = holidayName?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                        val open = pick(R.array.greeting_holiday_open)
                        val closeRaw = pick(R.array.greeting_holiday_close)
                        val close = if (closeRaw.contains("%1\$s")) String.format(closeRaw, hTag) else closeRaw
                        "✨ $open $close"
                    }
                }
                GreetingPayload(text, GreetingTone.POSITIVE, extendedReadTime = true)
            }

            GreetingContext.DAY_OFF_TOMORROW -> {
                val p1Res = when (hour) {
                    in 11..16 -> R.array.greeting_dayoff_open_afternoon
                    in 17..21 -> R.array.greeting_dayoff_open_evening
                    else -> R.array.greeting_dayoff_open_night
                }
                GreetingPayload(
                    combine(p1Res, R.array.greeting_dayoff_close),
                    GreetingTone.POSITIVE,
                    extendedReadTime = false
                )
            }

            GreetingContext.NIGHT_SHIFT_END -> GreetingPayload(
                combine(R.array.greeting_night_end_open, R.array.greeting_night_end_close, prefix = "🌙 "),
                GreetingTone.DEFAULT,
                extendedReadTime = false
            )

            GreetingContext.NORMAL_OUT -> {
                val text = when (hour) {
                    in 11..16 -> combine(R.array.greeting_out_open_afternoon, R.array.greeting_out_close_afternoon)
                    in 17..21 -> combine(R.array.greeting_out_open_evening, R.array.greeting_out_close_evening)
                    else -> combine(R.array.greeting_out_open_night, R.array.greeting_out_close_night)
                }
                GreetingPayload(text, GreetingTone.DEFAULT, extendedReadTime = false)
            }

            GreetingContext.LAST_BEFORE_VACATION -> GreetingPayload(
                combine(inTimeOpenersRes, R.array.greeting_last_vac_close, prefix = "☀️ "),
                GreetingTone.SPECIAL,
                extendedReadTime = true
            )

            GreetingContext.LAST_BEFORE_WEEKEND -> GreetingPayload(
                combine(inTimeOpenersRes, R.array.greeting_last_wknd_close, prefix = "✨ "),
                GreetingTone.POSITIVE,
                extendedReadTime = false
            )

            GreetingContext.NORMAL_IN -> {
                val p2Res = when (hour) {
                    in 4..9 -> R.array.greeting_in_close_morning
                    in 10..13 -> R.array.greeting_in_close_midday
                    in 14..17 -> R.array.greeting_in_close_afternoon
                    in 18..21 -> R.array.greeting_in_close_evening
                    else -> R.array.greeting_in_close_night
                }
                GreetingPayload(combine(inTimeOpenersRes, p2Res), GreetingTone.DEFAULT, extendedReadTime = false)
            }
        }
    }
}
