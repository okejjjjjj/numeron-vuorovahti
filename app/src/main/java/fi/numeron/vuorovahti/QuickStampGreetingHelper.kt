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
        val en = DemoModeHelper.isEnglish(context)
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
                val todayHoliday = if (showHolidays) FinnishHolidays.getHolidayName(today, en) else null
                val tomorrowHoliday = if (showHolidays) FinnishHolidays.getHolidayName(tomorrow, en) else null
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

        fun combine(part1: List<String>, part2: List<String>, prefix: String = ""): String {
            return "$prefix${part1.random()} ${part2.random()}"
        }

        val inTimeOpenersFi = when (hour) {
            in 4..9 -> listOf("Hyvää huomenta!", "Huomenta!", "Pirteää aamua!", "Uusi päivä käyntiin!")
            in 10..13 -> listOf("Hyvää päivää!", "Mukavaa päivää!", "Hyvää keskipäivää!", "Hommat rullaamaan!")
            in 14..17 -> listOf("Hyvää iltapäivää!", "Mukavaa iltapäivää!", "Hyvää alkuiltaa!", "Tästä iltavuoroon!")
            in 18..21 -> listOf("Hyvää iltaa!", "Rauhallista iltaa!", "Ilta käyntiin!", "Tsemppiä vuoroon!")
            else -> listOf("Hyvää yötä!", "Rauhallista yötä!", "Tsemppiä yöhön!", "Yövuoroon!")
        }
        val inTimeOpenersEn = when (hour) {
            in 4..9 -> listOf("Good morning!", "Morning!", "Fresh start!", "Ready for the morning!")
            in 10..13 -> listOf("Good day!", "Have a great day!", "Midday shift ahead!", "Let's get rolling!")
            in 14..17 -> listOf("Good afternoon!", "Afternoon!", "Evening shift ahead!", "Ready for the afternoon!")
            in 18..21 -> listOf("Good evening!", "Peaceful evening!", "Evening shift time!", "Here we go!")
            else -> listOf("Good night!", "Calm night ahead!", "Night shift time!", "Steady night ahead!")
        }

        return when (ctx) {
            GreetingContext.VACATION_START -> {
                val text = if (en) {
                    combine(
                        listOf("Shift complete!", "Thanks for your shift!", "Work is done for now!", "Time to switch off!"),
                        listOf(
                            "Have a wonderful, relaxing holiday!",
                            "Enjoy your well-earned time off!",
                            "Wishing you a refreshing vacation!",
                            "Holiday mode starts now — enjoy every day!"
                        ),
                        prefix = "☀️ "
                    )
                } else {
                    combine(
                        listOf("Vuoro paketissa!", "Kiitos työvuorosta!", "Työt tehty tältä erää!", "Nyt saa hengähtää!"),
                        listOf(
                            "Ihanaa ja rentouttavaa lomaa!",
                            "Nauti ansaitusta lomasta täysillä!",
                            "Hyvää lomaa ja akkujen latausta!",
                            "Loma alkaa nyt — nauti joka päivästä!"
                        ),
                        prefix = "☀️ "
                    )
                }
                GreetingPayload(text, GreetingTone.SPECIAL, extendedReadTime = true)
            }

            GreetingContext.LONG_BREAK -> {
                val text = if (en) {
                    combine(
                        listOf("Great job!", "Thanks for your shift!", "Shift wrapped up!", "Work all done!"),
                        listOf(
                            "Enjoy your well-deserved stretch of days off!",
                            "Plenty of free days ahead — take it easy!",
                            "Have a restful extended break!",
                            "Time to recharge over the next few days!"
                        ),
                        prefix = "✨ "
                    )
                } else {
                    combine(
                        listOf("Hieno puristus!", "Kiitos työvuorosta!", "Vuoro hoidettu!", "Työt taputeltu!"),
                        listOf(
                            "Nauti useamman päivän vapaaputkesta!",
                            "Edessä reilusti vapaata — ota rennosti!",
                            "Hyvää pitkää vapaata ja lepoa!",
                            "Nyt ehtii kunnolla palautua vapailla!"
                        ),
                        prefix = "✨ "
                    )
                }
                GreetingPayload(text, GreetingTone.POSITIVE, extendedReadTime = true)
            }

            GreetingContext.FREE_WEEKEND -> {
                val text = if (en) {
                    combine(
                        listOf("Shift wrapped up!", "Thanks for your work this week!", "All done!", "Great effort!"),
                        listOf(
                            "Have a relaxing free weekend!",
                            "Enjoy your weekend off!",
                            "Wishing you a peaceful weekend!",
                            "Time to unwind this weekend!"
                        ),
                        prefix = "✨ "
                    )
                } else {
                    combine(
                        listOf("Vuoro pulkassa!", "Kiitos tästä viikosta!", "Työt tehty!", "Hienoa työtä!"),
                        listOf(
                            "Rentouttavaa viikonloppuvapaata!",
                            "Nauti vapaasta viikonlopusta!",
                            "Mukavaa ja leppoisaa viikonloppua!",
                            "Hyvää vapaaviikonloppua!"
                        ),
                        prefix = "✨ "
                    )
                }
                GreetingPayload(text, GreetingTone.POSITIVE, extendedReadTime = true)
            }

            GreetingContext.HOLIDAY_TOMORROW -> {
                val hLow = holidayName.orEmpty().lowercase()
                val text = when {
                    hLow.contains("joulu") || hLow.contains("christmas") -> {
                        if (en) {
                            combine(
                                listOf("Shift complete!", "Thanks for your shift!"),
                                listOf("Wishing you a peaceful and warm Christmas!", "Enjoy a relaxing Christmas holiday!"),
                                prefix = "🎄 "
                            )
                        } else {
                            combine(
                                listOf("Vuoro hoidettu!", "Kiitos työvuorosta!"),
                                listOf("Rauhallista ja tunnelmallista joulun aikaa!", "Ihanaa ja leppoisaa joulua!"),
                                prefix = "🎄 "
                            )
                        }
                    }
                    hLow.contains("juhannus") || hLow.contains("midsummer") -> {
                        if (en) {
                            combine(
                                listOf("Shift complete!", "Thanks for your shift!"),
                                listOf("Have a wonderful and relaxing Midsummer!", "Enjoy a bright Midsummer holiday!"),
                                prefix = "☀️ "
                            )
                        } else {
                            combine(
                                listOf("Vuoro paketissa!", "Kiitos työvuorosta!"),
                                listOf("Hyvää ja rentouttavaa juhannusta!", "Nauti kesäisestä juhannusvapaasta!"),
                                prefix = "☀️ "
                            )
                        }
                    }
                    else -> {
                        val hTag = holidayName?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                        if (en) {
                            combine(
                                listOf("Shift complete!", "Thanks for your shift!", "Work wrapped up!"),
                                listOf(
                                    "Enjoy your holiday off$hTag!",
                                    "Have a peaceful public holiday!",
                                    "Relax and enjoy the holiday!"
                                ),
                                prefix = "✨ "
                            )
                        } else {
                            combine(
                                listOf("Vuoro hoidettu!", "Kiitos työvuorosta!", "Työt tehty!"),
                                listOf(
                                    "Hyvää vapaata pyhäpäivää$hTag!",
                                    "Nauti vapaasta pyhäpäivästä!",
                                    "Rauhallista pyhäpäivän jatkoa!"
                                ),
                                prefix = "✨ "
                            )
                        }
                    }
                }
                GreetingPayload(text, GreetingTone.POSITIVE, extendedReadTime = true)
            }

            GreetingContext.DAY_OFF_TOMORROW -> {
                val p1 = if (en) {
                    when (hour) {
                        in 11..16 -> listOf("Thanks for your shift!", "Shift wrapped up!", "Good afternoon!")
                        in 17..21 -> listOf("Good evening!", "Thanks for your shift!", "Evening shift done!")
                        else -> listOf("Good night!", "Thanks for your shift!", "All done for today!")
                    }
                } else {
                    when (hour) {
                        in 11..16 -> listOf("Kiitos työvuorosta!", "Vuoro paketissa!", "Hyvää iltapäivää!")
                        in 17..21 -> listOf("Hyvää iltaa!", "Kiitos työvuorosta!", "Iltavuoro takana!")
                        else -> listOf("Hyvää yötä!", "Kiitos työvuorosta!", "Työpäivä taputeltu!")
                    }
                }
                val p2 = if (en) {
                    listOf(
                        "Enjoy your day off tomorrow!",
                        "Take it easy — tomorrow is yours to rest!",
                        "Have a relaxing day off ahead!",
                        "Rest well and enjoy tomorrow off!"
                    )
                } else {
                    listOf(
                        "Nauti huomisen vapaapäivästä!",
                        "Mukavaa vapaapäivää huomiselle!",
                        "Ota rennosti — huomenna saa levätä!",
                        "Hyvää palautumista vapaapäivään!"
                    )
                }
                GreetingPayload(combine(p1, p2), GreetingTone.POSITIVE, extendedReadTime = false)
            }

            GreetingContext.NIGHT_SHIFT_END -> {
                val text = if (en) {
                    combine(
                        listOf("Good morning!", "Morning has arrived!", "Thanks for the night shift!", "Night shift complete!"),
                        listOf(
                            "Get some well-earned sleep and rest!",
                            "Have a peaceful, restful day ahead.",
                            "Sleep well and recharge.",
                            "Time for some much-deserved rest!"
                        ),
                        prefix = "🌙 "
                    )
                } else {
                    combine(
                        listOf("Hyvää huomenta!", "Aamu valkenee!", "Kiitos yövuorosta!", "Yövuoro takana!"),
                        listOf(
                            "Nyt ansaituille unille ja hyvää lepoa.",
                            "Rentouttavaa vapaata yövuoron päälle!",
                            "Nuku hyvin ja palaudu rauhassa.",
                            "Kiitos yön uurastuksesta — hyviä unia!"
                        ),
                        prefix = "🌙 "
                    )
                }
                GreetingPayload(text, GreetingTone.DEFAULT, extendedReadTime = false)
            }

            GreetingContext.NORMAL_OUT -> {
                val text = if (en) {
                    when (hour) {
                        in 11..16 -> combine(
                            listOf("Thanks for your shift!", "Shift wrapped up!", "Work done for now!", "Good afternoon!"),
                            listOf(
                                "Enjoy the rest of your day!",
                                "Have a great, relaxing afternoon!",
                                "Take it easy for the rest of the day.",
                                "Wishing you a pleasant afternoon!"
                            )
                        )
                        in 17..21 -> combine(
                            listOf("Good evening!", "Evening shift done!", "Thanks for today's shift!", "Shift complete!"),
                            listOf(
                                "Have a calm and relaxing evening!",
                                "Enjoy your evening off.",
                                "Unwind and have a lovely evening!",
                                "Wishing you a restful evening!"
                            )
                        )
                        else -> combine(
                            listOf("Good night!", "Thanks for the late shift!", "Shift complete!", "All wrapped up!"),
                            listOf(
                                "Sleep well and have a peaceful night!",
                                "Rest up and recharge overnight.",
                                "Wishing you a quiet, restful night!",
                                "Get some good rest!"
                            )
                        )
                    }
                } else {
                    when (hour) {
                        in 11..16 -> combine(
                            listOf("Kiitos työvuorosta!", "Vuoro paketissa!", "Työt tehty tältä erää!", "Hyvää iltapäivää!"),
                            listOf(
                                "Mukavaa ja rentoa loppupäivää!",
                                "Nauti loppupäivästä!",
                                "Hyvää palautumista iltapäivään.",
                                "Ota loppupäivä rennosti!"
                            )
                        )
                        in 17..21 -> combine(
                            listOf("Hyvää iltaa!", "Iltavuoro takana!", "Kiitos tästä vuorosta!", "Vuoro pulkassa!"),
                            listOf(
                                "Mukavaa ja rauhallista iltaa!",
                                "Rentouttavaa iltaa sinulle.",
                                "Nauti rauhallisesta illasta!",
                                "Hyvää lepoa illan päälle."
                            )
                        )
                        else -> combine(
                            listOf("Hyvää yötä!", "Kiitos myöhäisestä vuorosta!", "Työpäivä taputeltu!", "Vuoro paketissa!"),
                            listOf(
                                "Rauhallista yötä ja hyviä unia!",
                                "Mukavaa palautumista ja hyvää yötä.",
                                "Nuku hyvin!",
                                "Leppoisaa yötä sinulle."
                            )
                        )
                    }
                }
                GreetingPayload(text, GreetingTone.DEFAULT, extendedReadTime = false)
            }

            GreetingContext.LAST_BEFORE_VACATION -> {
                val text = if (en) {
                    combine(
                        inTimeOpenersEn,
                        listOf(
                            "Last shift before holiday — you've got this!",
                            "Just this shift left before vacation!",
                            "Have a great final shift before your time off!"
                        ),
                        prefix = "☀️ "
                    )
                } else {
                    combine(
                        inTimeOpenersFi,
                        listOf(
                            "Viimeinen vuoro ennen lomaa — tsemppiä!",
                            "Enää tämä vuoro, sitten alkaa loma!",
                            "Hyvää työvirettä viimeiseen vuoroon ennen lomaa!"
                        ),
                        prefix = "☀️ "
                    )
                }
                GreetingPayload(text, GreetingTone.SPECIAL, extendedReadTime = true)
            }

            GreetingContext.LAST_BEFORE_WEEKEND -> {
                val text = if (en) {
                    combine(
                        inTimeOpenersEn,
                        listOf(
                            "Free weekend waiting right after this shift!",
                            "Have a smooth shift — weekend off ahead!",
                            "Great shift ahead, then enjoy your weekend off!"
                        ),
                        prefix = "✨ "
                    )
                } else {
                    combine(
                        inTimeOpenersFi,
                        listOf(
                            "Tämän jälkeen kohti vapaata viikonloppua!",
                            "Hyvää työvirettä — viikonloppuvapaa häämöttää!",
                            "Sujuvaa vuoroa ja sitten viikonlopun viettoon!"
                        ),
                        prefix = "✨ "
                    )
                }
                GreetingPayload(text, GreetingTone.POSITIVE, extendedReadTime = false)
            }

            GreetingContext.NORMAL_IN -> {
                val text = if (en) {
                    val p2 = when (hour) {
                        in 4..9 -> listOf(
                            "Wishing you a smooth and steady morning shift.",
                            "Have a pleasant and productive shift!",
                            "Great energy for the morning ahead!",
                            "Have a calm and easy morning shift."
                        )
                        in 10..13 -> listOf(
                            "Have a smooth and steady day shift.",
                            "Wishing you a productive shift today!",
                            "Great energy for the day ahead!",
                            "Have a pleasant shift today!"
                        )
                        in 14..17 -> listOf(
                            "Wishing you a smooth evening shift!",
                            "Have a pleasant afternoon and evening shift.",
                            "Steady pace and great focus ahead!",
                            "Have a great shift today!"
                        )
                        in 18..21 -> listOf(
                            "Wishing you a calm and steady evening.",
                            "Have a great shift tonight!",
                            "Smooth sailing for the shift ahead!",
                            "Have a pleasant evening shift."
                        )
                        else -> listOf(
                            "Wishing you a calm and steady night shift!",
                            "Have a smooth night shift ahead.",
                            "Steady pace and peaceful hours tonight!",
                            "Have a great night shift!"
                        )
                    }
                    combine(inTimeOpenersEn, p2)
                } else {
                    val p2 = when (hour) {
                        in 4..9 -> listOf(
                            "Virkeää mieltä ja sujuvaa aamuvuoroa.",
                            "Mukavaa ja tasaista työvuoroa!",
                            "Hyvää työvirettä päivään!",
                            "Sujuvaa ja mukavaa aamuvuoroa."
                        )
                        in 10..13 -> listOf(
                            "Sujuvaa ja mukavaa työvuoroa.",
                            "Tsemppiä päivän vuoroon!",
                            "Hyvää työvirettä ja rauhallista tahtia.",
                            "Mukavaa ja sujuvaa vuoroa!"
                        )
                        in 14..17 -> listOf(
                            "Tsemppiä iltavuoroon ja hyvää työvirettä!",
                            "Sujuvaa ja mukavaa iltavuoroa.",
                            "Rauhallista ja tasaista iltavuoroa!",
                            "Hyvää virettä loppupäivän vuoroon."
                        )
                        in 18..21 -> listOf(
                            "Sujuvaa ja rauhallista vuoroa.",
                            "Hyvää virettä alkavaan vuoroon!",
                            "Tasaista ja mukavaa iltavuoroa.",
                            "Sujuvaa työtä iltaan!"
                        )
                        else -> listOf(
                            "Rauhallista yövuoroa ja hyvää virettä!",
                            "Sujuvaa ja tasaista yötä töihin.",
                            "Kyllä se siitä rullaa — mukavaa yövuoroa!",
                            "Tasaista ja leppoisaa yövuoroa."
                        )
                    }
                    combine(inTimeOpenersFi, p2)
                }
                GreetingPayload(text, GreetingTone.DEFAULT, extendedReadTime = false)
            }
        }
    }
}
