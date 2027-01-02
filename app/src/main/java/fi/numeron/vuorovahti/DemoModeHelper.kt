package fi.numeron.vuorovahti

import android.content.Context
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.util.Locale
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.content.res.Configuration
import androidx.annotation.StringRes
import android.content.res.Resources
import androidx.annotation.ArrayRes
import android.os.LocaleList
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.ZoneId
import java.util.UUID
import java.util.Random
import android.app.NotificationManager
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.math.abs

object DemoModeHelper {

    const val PREF_APP_LANGUAGE = PrefKeys.APP_LANGUAGE
    const val LANG_SYSTEM = "system"
    const val LANG_FI = "fi"
    const val LANG_EN = "en"
    private const val MAX_DEMO_HISTORY_ROWS = 20
    private val FMT_FULL_DATE: DateTimeFormatter = ShiftDomainUtils.FMT_DATE_PADDED
    private val FMT_TIME: DateTimeFormatter = ShiftDomainUtils.FMT_TIME

    fun isDemoCredentials(org: String, user: String, pass: String): Boolean {
        return UrlNormalizer.isDemoInput(org) &&
            user.trim().equals("demo", ignoreCase = true) &&
            pass.trim().equals("demo", ignoreCase = true)
    }

    fun isDemoEnabled(context: Context): Boolean {
        val prefs = context.numeronPrefs()
        val org = prefs.getString(PrefKeys.ORG_RAW_INPUT, "").orEmpty().trim()
        val serverUrl = prefs.getString(PrefKeys.SERVER_URL, "").orEmpty().trim()

        if (org.isEmpty() && serverUrl.isEmpty()) {
            return true
        }
        if (UrlNormalizer.isDemoInput(org) || UrlNormalizer.isDemoInput(serverUrl)) {
            return true
        }
        if (prefs.contains(PrefKeys.DEMO_MODE)) {
            return prefs.getBoolean(PrefKeys.DEMO_MODE, true)
        }
        val user = SecureCredentialManager.getUsername(context).orEmpty().trim()
        val pass = SecureCredentialManager.getPassword(context).orEmpty()
        val demo = user.isEmpty() || pass.isEmpty() || isDemoCredentials(org.ifEmpty { serverUrl }, user, pass)
        prefs.edit().putBoolean(PrefKeys.DEMO_MODE, demo).apply()
        return demo
    }

    @Volatile
    private var cachedAppLanguage: String? = null

    fun invalidateLanguageCache() {
        cachedAppLanguage = null
        clearDemoHistoryMemoryCache()
    }

    fun getAppLanguage(context: Context): String {
        cachedAppLanguage?.let { return it }
        val prefs = context.numeronPrefs()
        val saved = prefs.getString(PREF_APP_LANGUAGE, null)?.trim()?.lowercase()
        val resolved = if (saved == LANG_SYSTEM || saved == LANG_FI || saved == LANG_EN) {
            saved
        } else {
            LANG_SYSTEM
        }
        cachedAppLanguage = resolved
        return resolved
    }

    fun setAppLanguage(context: Context, lang: String) {
        val normalized = when (lang.trim().lowercase()) {
            LANG_EN -> LANG_EN
            LANG_FI -> LANG_FI
            else -> LANG_SYSTEM
        }
        cachedAppLanguage = normalized
        context.numeronPrefs()
            .edit()
            .putString(PREF_APP_LANGUAGE, normalized)
            .apply()
    }

    fun wrapLocalizedContext(base: Context): Context {
        val lang = getAppLanguage(base)
        if (lang == LANG_SYSTEM) return base
        val locale = if (lang == LANG_EN) Locale.forLanguageTag("en-GB") else Locale.forLanguageTag("fi-FI")
        val cfg = Configuration(base.resources.configuration)
        cfg.setLocale(locale)
        cfg.setLocales(LocaleList(locale))
        return base.createConfigurationContext(cfg)
    }

    fun isEnglish(context: Context): Boolean {
        when (getAppLanguage(context)) {
            LANG_EN -> return true
            LANG_FI -> return false
        }
        val sysLocales = Resources.getSystem().configuration.locales
        val sysLang = if (!sysLocales.isEmpty) {
            sysLocales.get(0)?.language ?: Locale.getDefault().language
        } else {
            Locale.getDefault().language
        }
        return !sysLang.equals("fi", ignoreCase = true)
    }

    fun appLocale(context: Context): Locale =
        if (isEnglish(context)) Locale.forLanguageTag("en-GB") else Locale.forLanguageTag("fi-FI")


    @Volatile
    private var cachedEnResources: Pair<String, Resources>? = null
    @Volatile
    private var cachedFiResources: Pair<String, Resources>? = null

    private fun getLocalizedResources(context: Context, en: Boolean): Resources {
        val ctxCfg = context.resources.configuration
        val locales = ctxCfg.locales
        val currentLang = if (!locales.isEmpty) locales.get(0)?.language else null
        val currentIsEn = currentLang != null && !currentLang.equals("fi", ignoreCase = true)
        if (currentIsEn == en) {
            return context.resources
        }
        val appCtx = context.applicationContext
        val baseCfg = appCtx.resources.configuration
        val cfgKey = "${baseCfg.fontScale}|${baseCfg.densityDpi}|${baseCfg.uiMode}|${baseCfg.screenWidthDp}x${baseCfg.screenHeightDp}"
        val cached = if (en) cachedEnResources else cachedFiResources
        if (cached != null && cached.first == cfgKey) return cached.second
        val cfg = Configuration(baseCfg)
        cfg.setLocale(if (en) Locale.forLanguageTag("en-GB") else Locale.forLanguageTag("fi-FI"))
        val created = appCtx.createConfigurationContext(cfg).resources
        if (en) cachedEnResources = cfgKey to created else cachedFiResources = cfgKey to created
        return created
    }

    fun str(context: Context, @StringRes resId: Int, vararg formatArgs: Any): String =
        strByLang(context, isEnglish(context), resId, *formatArgs)

    fun strByLang(context: Context, en: Boolean, @StringRes resId: Int, vararg formatArgs: Any): String {
        val localizedRes = getLocalizedResources(context, en)
        return if (formatArgs.isEmpty()) {
            localizedRes.getString(resId)
        } else {
            localizedRes.getString(resId, *formatArgs)
        }
    }

    fun strArray(context: Context, @ArrayRes resId: Int): Array<String> =
        getLocalizedResources(context, isEnglish(context)).getStringArray(resId)

    fun strArrayByLang(context: Context, en: Boolean, @ArrayRes resId: Int): Array<String> =
        getLocalizedResources(context, en).getStringArray(resId)

    private const val KEY_DEMO_HISTORY_SEED = "demo_history_seed"
    private val demoHistoryLock = Any()
    private var cachedDemoHistoryKey: String? = null
    private var cachedDemoHistoryShifts: List<WorkShift>? = null
    private var cachedUnmodifiedDemoKey: String? = null
    private var cachedUnmodifiedDemoShifts: List<WorkShift>? = null
    private var cachedFullDemoKey: String? = null
    private var cachedFullDemoShifts: List<WorkShift>? = null

    private fun clearDemoHistoryMemoryCache() {
        synchronized(demoHistoryLock) {
            cachedDemoHistoryKey = null
            cachedDemoHistoryShifts = null
            cachedUnmodifiedDemoKey = null
            cachedUnmodifiedDemoShifts = null
            cachedFullDemoKey = null
            cachedFullDemoShifts = null
        }
    }

    private fun getOrCreateDemoHistorySeed(context: Context): Long {
        val prefs = context.numeronPrefs()
        val existing = prefs.getLong(KEY_DEMO_HISTORY_SEED, 0L)
        if (existing != 0L) return existing
        val generated = (System.nanoTime() xor UUID.randomUUID().mostSignificantBits).let { raw ->
            if (raw == 0L) 0x5EED1234L else raw
        }
        prefs.edit().putLong(KEY_DEMO_HISTORY_SEED, generated).apply()
        return generated
    }

    private fun seedDemoCommuteKmIfNeeded(context: Context, seed: Long) {
        val prefs = context.numeronPrefs()
        if (!prefs.getString(PrefKeys.DEMO_UNIT_COMMUTE_KM_JSON, "").isNullOrBlank()) return
        val rnd = Random(seed xor 0x434F4D4DL)
        val homeKm = 3.5 + rnd.nextInt(19) * 0.5        // 3.5 .. 12.5 km
        val otherKm = 8.0 + rnd.nextInt(29) * 0.5       // 8.0 .. 22.0 km
        val extra1Km = 5.0 + rnd.nextInt(23) * 0.5      // 5.0 .. 16.0 km
        val extra2Km = 10.0 + rnd.nextInt(37) * 0.5     // 10.0 .. 28.0 km

        val entries = listOf(
            R.string.ui_121a8b54 to homeKm,
            R.string.demo_other_unit_name to otherKm,
            R.string.demo_extra_unit_1 to extra1Km,
            R.string.demo_extra_unit_2 to extra2Km
        )
        val obj = JSONObject()
        for ((resId, km) in entries) {
            obj.put(strByLang(context, false, resId), km)
            obj.put(strByLang(context, true, resId), km)
        }
        prefs.edit().putString(PrefKeys.DEMO_UNIT_COMMUTE_KM_JSON, obj.toString()).apply()
    }

    private fun getOrGenerateDemoHistoryShifts(
        context: Context,
        today: LocalDate,
        shiftTitle: String,
        unitName: String,
        otherUnitName: String,
        morningDesc: String,
        eveningDesc: String,
        nightDesc: String,
        leaveTitle: String
    ): List<WorkShift> {
        val seed = getOrCreateDemoHistorySeed(context)
        val en = isEnglish(context)
        val cacheKey = "$seed|$today|$en"
        synchronized(demoHistoryLock) {
            if (cachedDemoHistoryKey == cacheKey) {
                cachedDemoHistoryShifts?.let { return it }
            }
        }

        val rnd = Random(seed)
        val extraUnit1 = str(context, R.string.demo_extra_unit_1)
        val extraUnit2 = str(context, R.string.demo_extra_unit_2)
        val sickTitle = str(context, R.string.ui_6f95e6ef)
        val sickDesc = str(context, R.string.ui_0b6cfdee)
        val leaveDesc = str(context, R.string.ui_db9d273d)
        val shortDesc = str(context, R.string.ui_4274953f)

        // Kokeilijakohtainen profiilipainotus (vaihtelee eri kokeilijoilla):
        // 0 = Aamuvirkku, 1 = Iltavirkku, 2 = Yökyöpeli, 3 = Kiertävä / tasainen
        val profileArchetype = abs((seed % 4L).toInt())

        val historyStart = LocalDate.of(today.year - 1, 1, 1)
        val historyEnd = today.minusDays(13)
        if (historyEnd.isBefore(historyStart)) return emptyList()

        // Suunnitellaan vuosittaiset lomat ja satunnaiset lyhyet sairauslomajaksot
        val vacationDays = HashSet<LocalDate>()
        val sickDays = HashSet<LocalDate>()
        val result = ArrayList<WorkShift>(420)

        for (yr in historyStart.year..historyEnd.year) {
            // Talviloma helmi-maaliskuussa (5–7 pv)
            val winterStart = LocalDate.of(yr, 2, 10).plusDays(rnd.nextInt(32).toLong())
            val winterLen = 5 + rnd.nextInt(3)
            val winterEndExcl = winterStart.plusDays(winterLen.toLong())
            if (!winterStart.isBefore(historyStart) && !winterEndExcl.minusDays(1).isAfter(historyEnd)) {
                result.add(
                    WorkShift(
                        title = leaveTitle,
                        start = winterStart.atStartOfDay(),
                        end = winterEndExcl.atStartOfDay(),
                        isAllDayLeave = true,
                        location = unitName,
                        description = leaveDesc
                    )
                )
                var d = winterStart
                while (d.isBefore(winterEndExcl)) {
                    vacationDays.add(d)
                    d = d.plusDays(1)
                }
            }

            // Kesäloma kesä-elokuussa (14–21 pv)
            val summerStart = LocalDate.of(yr, 6, 8).plusDays(rnd.nextInt(48).toLong())
            val summerLen = 14 + rnd.nextInt(8)
            val summerEndExcl = summerStart.plusDays(summerLen.toLong())
            val clampedSummerStart = if (summerStart.isBefore(historyStart)) historyStart else summerStart
            val clampedSummerEnd = if (summerEndExcl.isAfter(historyEnd.plusDays(1))) historyEnd.plusDays(1) else summerEndExcl
            if (clampedSummerEnd.isAfter(clampedSummerStart.plusDays(4))) {
                result.add(
                    WorkShift(
                        title = leaveTitle,
                        start = clampedSummerStart.atStartOfDay(),
                        end = clampedSummerEnd.atStartOfDay(),
                        isAllDayLeave = true,
                        location = unitName,
                        description = leaveDesc
                    )
                )
                var d = clampedSummerStart
                while (d.isBefore(clampedSummerEnd)) {
                    vacationDays.add(d)
                    d = d.plusDays(1)
                }
            }

            // 1–2 lyhyttä 1–3 pv sairauslomaa per vuosi (ei lomien päälle)
            val sickCount = 1 + rnd.nextInt(2)
            for (sIdx in 0 until sickCount) {
                val baseMonth = if (sIdx == 0) 3 + rnd.nextInt(3) else 9 + rnd.nextInt(3)
                val sStart = LocalDate.of(yr, baseMonth, 3 + rnd.nextInt(22))
                val sLen = 1 + rnd.nextInt(3)
                val sEndExcl = sStart.plusDays(sLen.toLong())
                if (sStart.isBefore(historyStart) || sEndExcl.minusDays(1).isAfter(historyEnd)) continue
                var overlaps = false
                var chk = sStart
                while (chk.isBefore(sEndExcl)) {
                    if (chk in vacationDays || chk in sickDays) {
                        overlaps = true
                        break
                    }
                    chk = chk.plusDays(1)
                }
                if (!overlaps) {
                    result.add(
                        WorkShift(
                            title = sickTitle,
                            start = sStart.atStartOfDay(),
                            end = sEndExcl.atStartOfDay(),
                            isAllDayLeave = true,
                            location = unitName,
                            description = sickDesc
                        )
                    )
                    var d = sStart
                    while (d.isBefore(sEndExcl)) {
                        sickDays.add(d)
                        d = d.plusDays(1)
                    }
                }
            }
        }

        // Realistiset kellonajat (alkuH, alkuM, loppuH, loppuM)
        val morningSlots = arrayOf(
            intArrayOf(7, 0, 15, 0),
            intArrayOf(7, 0, 14, 30),
            intArrayOf(7, 30, 15, 30),
            intArrayOf(6, 45, 14, 45)
        )
        val eveningSlots = arrayOf(
            intArrayOf(13, 0, 21, 0),
            intArrayOf(12, 30, 20, 30),
            intArrayOf(13, 15, 21, 15),
            intArrayOf(14, 0, 21, 30)
        )
        val nightSlots = arrayOf(
            intArrayOf(21, 0, 7, 0),
            intArrayOf(21, 15, 7, 15)
        )

        fun pickLocation(): String {
            val roll = rnd.nextInt(100)
            return when (profileArchetype) {
                3 -> when {
                    roll < 58 -> unitName
                    roll < 74 -> otherUnitName
                    roll < 88 -> extraUnit1
                    else -> extraUnit2
                }
                else -> when {
                    roll < 78 -> unitName
                    roll < 92 -> otherUnitName
                    else -> extraUnit1
                }
            }
        }

        // Kulkee päivä päivältä uskottavilla 2–5 pv työputkilla ja 1–3 pv vapaaputkilla
        var cursor = historyStart
        var workingPhase = rnd.nextBoolean()
        var phaseDaysLeft = if (workingPhase) 2 + rnd.nextInt(3) else 1 + rnd.nextInt(2)
        var lastKind = 0 // 0=vapaa, 1=aamu, 2=ilta, 3=yö
        var nightStreak = 0

        while (!cursor.isAfter(historyEnd)) {
            if (cursor in vacationDays || cursor in sickDays) {
                lastKind = 0
                nightStreak = 0
                workingPhase = true
                phaseDaysLeft = 2 + rnd.nextInt(3)
                cursor = cursor.plusDays(1)
                continue
            }

            if (phaseDaysLeft <= 0) {
                workingPhase = !workingPhase
                phaseDaysLeft = if (workingPhase) {
                    2 + rnd.nextInt(4) // 2..5 työpäivää putkeen
                } else {
                    1 + rnd.nextInt(3) // 1..3 vapaapäivää
                }
                if (!workingPhase) {
                    lastKind = 0
                    nightStreak = 0
                }
            }

            if (!workingPhase) {
                phaseDaysLeft--
                lastKind = 0
                nightStreak = 0
                cursor = cursor.plusDays(1)
                continue
            }

            // Valitaan vuorotyyppi (ei koskaan aamu/ilta suoraan yövuoron perään)
            val kind: Int = if (lastKind == 3) {
                if (nightStreak < 3 && phaseDaysLeft > 1 && rnd.nextInt(100) < 62) {
                    3
                } else {
                    // Yöputki päättyy -> pakollinen 2–3 pv palautumisvapaa
                    workingPhase = false
                    phaseDaysLeft = 2 + rnd.nextInt(2)
                    lastKind = 0
                    nightStreak = 0
                    cursor = cursor.plusDays(1)
                    continue
                }
            } else if (lastKind == 2) {
                val r = rnd.nextInt(100)
                when {
                    r < 16 -> 1 // realistinen ilta->aamu-kääntö (<11 h lepo)
                    r < 84 -> 2
                    profileArchetype == 2 -> 3
                    else -> 2
                }
            } else {
                val r = rnd.nextInt(100)
                when (profileArchetype) {
                    0 -> when { // Aamuvirkku
                        r < 70 -> 1
                        r < 93 -> 2
                        else -> 3
                    }
                    1 -> when { // Iltavirkku
                        r < 24 -> 1
                        r < 92 -> 2
                        else -> 3
                    }
                    2 -> when { // Yökyöpeli
                        r < 34 -> 1
                        r < 64 -> 2
                        else -> 3
                    }
                    else -> when { // Tasainen / kiertävä
                        r < 45 -> 1
                        r < 86 -> 2
                        else -> 3
                    }
                }
            }

            val loc = pickLocation()
            when (kind) {
                1 -> {
                    val specialRoll = rnd.nextInt(100)
                    val ws = when {
                        specialRoll < 2 -> WorkShift(
                            title = shiftTitle,
                            start = LocalDateTime.of(cursor, LocalTime.of(8, 0)),
                            end = LocalDateTime.of(cursor, LocalTime.of(12, 0)),
                            isAllDayLeave = false,
                            location = loc,
                            description = shortDesc
                        )
                        specialRoll == 2 -> WorkShift(
                            title = shiftTitle,
                            start = LocalDateTime.of(cursor, LocalTime.of(7, 0)),
                            end = LocalDateTime.of(cursor, LocalTime.of(19, 0)),
                            isAllDayLeave = false,
                            location = loc,
                            description = morningDesc
                        )
                        else -> {
                            val sl = morningSlots[rnd.nextInt(morningSlots.size)]
                            WorkShift(
                                title = shiftTitle,
                                start = LocalDateTime.of(cursor, LocalTime.of(sl[0], sl[1])),
                                end = LocalDateTime.of(cursor, LocalTime.of(sl[2], sl[3])),
                                isAllDayLeave = false,
                                location = loc,
                                description = morningDesc
                            )
                        }
                    }
                    result.add(ws)
                    nightStreak = 0
                }
                2 -> {
                    val sl = eveningSlots[rnd.nextInt(eveningSlots.size)]
                    result.add(
                        WorkShift(
                            title = shiftTitle,
                            start = LocalDateTime.of(cursor, LocalTime.of(sl[0], sl[1])),
                            end = LocalDateTime.of(cursor, LocalTime.of(sl[2], sl[3])),
                            isAllDayLeave = false,
                            location = loc,
                            description = eveningDesc
                        )
                    )
                    nightStreak = 0
                }
                else -> {
                    // Varmistetaan ettei yövuoro vuoda kiinteään -12 pv lähijaksoon
                    if (!cursor.plusDays(1).isAfter(historyEnd)) {
                        val sl = nightSlots[rnd.nextInt(nightSlots.size)]
                        result.add(
                            WorkShift(
                                title = shiftTitle,
                                start = LocalDateTime.of(cursor, LocalTime.of(sl[0], sl[1])),
                                end = LocalDateTime.of(cursor.plusDays(1), LocalTime.of(sl[2], sl[3])),
                                isAllDayLeave = false,
                                location = loc,
                                description = nightDesc
                            )
                        )
                        nightStreak++
                    } else {
                        val sl = eveningSlots[0]
                        result.add(
                            WorkShift(
                                title = shiftTitle,
                                start = LocalDateTime.of(cursor, LocalTime.of(sl[0], sl[1])),
                                end = LocalDateTime.of(cursor, LocalTime.of(sl[2], sl[3])),
                                isAllDayLeave = false,
                                location = loc,
                                description = eveningDesc
                            )
                        )
                        nightStreak = 0
                    }
                }
            }

            lastKind = kind
            phaseDaysLeft--
            cursor = cursor.plusDays(1)
        }

        val sorted = result.sortedBy { it.start }
        synchronized(demoHistoryLock) {
            cachedDemoHistoryKey = cacheKey
            cachedDemoHistoryShifts = sorted
        }
        return sorted
    }

    /**
     * Generoi deterministiset jatkovuorot päivästä `futureStart` (`anchorDate + 28 pv`)
     * eteenpäin päivään `futureEnd` saakka. Kulkee puhtaasti kronologisesti kiinteällä
     * siemenluvulla ilman riippuvuutta `futureEnd`-rajasta, joten aiemmin luodut vuorot
     * pysyvät täsmälleen samoina horisontin siirtyessä eteenpäin.
     */
    internal fun generateDemoFutureShiftsPure(
        seed: Long,
        futureStart: LocalDate,
        futureEnd: LocalDate,
        shiftTitle: String,
        unitName: String,
        otherUnitName: String,
        morningDesc: String,
        eveningDesc: String,
        nightDesc: String
    ): List<WorkShift> {
        if (futureEnd.isBefore(futureStart)) return emptyList()
        val rnd = Random(seed xor 0x46555455L)
        val profileArchetype = abs((seed % 4L).toInt())
        val morningSlots = arrayOf(
            intArrayOf(7, 0, 15, 0),
            intArrayOf(7, 0, 14, 30),
            intArrayOf(7, 30, 15, 30)
        )
        val eveningSlots = arrayOf(
            intArrayOf(13, 0, 21, 0),
            intArrayOf(12, 30, 20, 30),
            intArrayOf(13, 15, 21, 15)
        )
        val nightSlots = arrayOf(
            intArrayOf(21, 0, 7, 0),
            intArrayOf(21, 15, 7, 15)
        )
        val result = ArrayList<WorkShift>()
        var cursor = futureStart
        var workingPhase = false
        var phaseDaysLeft = 1 + rnd.nextInt(2)
        var lastKind = 0
        var nightStreak = 0

        while (!cursor.isAfter(futureEnd)) {
            if (phaseDaysLeft <= 0) {
                workingPhase = !workingPhase
                phaseDaysLeft = if (workingPhase) 2 + rnd.nextInt(4) else 1 + rnd.nextInt(3)
                if (!workingPhase) {
                    lastKind = 0
                    nightStreak = 0
                }
            }
            if (!workingPhase) {
                phaseDaysLeft--
                lastKind = 0
                nightStreak = 0
                cursor = cursor.plusDays(1)
                continue
            }
            val kind: Int = if (lastKind == 3) {
                if (nightStreak < 3 && phaseDaysLeft > 1 && rnd.nextInt(100) < 60) {
                    3
                } else {
                    workingPhase = false
                    phaseDaysLeft = 2 + rnd.nextInt(2)
                    lastKind = 0
                    nightStreak = 0
                    cursor = cursor.plusDays(1)
                    continue
                }
            } else if (lastKind == 2) {
                val r = rnd.nextInt(100)
                when {
                    r < 14 -> 1
                    r < 84 -> 2
                    profileArchetype == 2 -> 3
                    else -> 2
                }
            } else {
                val r = rnd.nextInt(100)
                when (profileArchetype) {
                    0 -> when {
                        r < 70 -> 1
                        r < 93 -> 2
                        else -> 3
                    }
                    1 -> when {
                        r < 24 -> 1
                        r < 92 -> 2
                        else -> 3
                    }
                    2 -> when {
                        r < 34 -> 1
                        r < 64 -> 2
                        else -> 3
                    }
                    else -> when {
                        r < 45 -> 1
                        r < 86 -> 2
                        else -> 3
                    }
                }
            }
            val loc = if (rnd.nextInt(100) < 82) unitName else otherUnitName
            when (kind) {
                1 -> {
                    val sl = morningSlots[rnd.nextInt(morningSlots.size)]
                    result.add(
                        WorkShift(
                            title = shiftTitle,
                            start = LocalDateTime.of(cursor, LocalTime.of(sl[0], sl[1])),
                            end = LocalDateTime.of(cursor, LocalTime.of(sl[2], sl[3])),
                            isAllDayLeave = false,
                            location = loc,
                            description = morningDesc
                        )
                    )
                    nightStreak = 0
                }
                2 -> {
                    val sl = eveningSlots[rnd.nextInt(eveningSlots.size)]
                    result.add(
                        WorkShift(
                            title = shiftTitle,
                            start = LocalDateTime.of(cursor, LocalTime.of(sl[0], sl[1])),
                            end = LocalDateTime.of(cursor, LocalTime.of(sl[2], sl[3])),
                            isAllDayLeave = false,
                            location = loc,
                            description = eveningDesc
                        )
                    )
                    nightStreak = 0
                }
                else -> {
                    val sl = nightSlots[rnd.nextInt(nightSlots.size)]
                    result.add(
                        WorkShift(
                            title = shiftTitle,
                            start = LocalDateTime.of(cursor, LocalTime.of(sl[0], sl[1])),
                            end = LocalDateTime.of(cursor.plusDays(1), LocalTime.of(sl[2], sl[3])),
                            isAllDayLeave = false,
                            location = loc,
                            description = nightDesc
                        )
                    )
                    nightStreak++
                }
            }
            lastKind = kind
            phaseDaysLeft--
            cursor = cursor.plusDays(1)
        }
        return result
    }

    internal fun resolveDemoAnchorDate(context: Context): LocalDate {
        val startMs = ensureDemoSessionInitialized(context)
        return Instant.ofEpochMilli(startMs).atZone(ZoneId.systemDefault()).toLocalDate()
    }

    fun generateDemoWorkShifts(context: Context): List<WorkShift> {
        val prefs = context.numeronPrefs()
        val anchorDate = resolveDemoAnchorDate(context)
        val nowDate = LocalDate.now()
        val futureHorizon = maxOf(anchorDate, nowDate).plusDays(42)
        val cacheKey = buildString {
            append(prefs.getInt(PrefKeys.DEMO_SHIFT_VARIANT, 0))
            append('|').append(anchorDate)
            append('|').append(futureHorizon)
            append('|').append(isEnglish(context))
            append('|').append(prefs.getLong(KEY_DEMO_HISTORY_SEED, 0L))
            append('|').append(prefs.getString(KEY_DEMO_SHIFT_OVERRIDES, "").orEmpty())
            append('|').append(prefs.getString(PrefKeys.DEMO_STAMP_HISTORY, "").orEmpty().hashCode())
            append('|').append(getDemoTodayShiftStart(context))
        }
        synchronized(demoHistoryLock) {
            val cached = cachedFullDemoShifts
            if (cached != null && cachedFullDemoKey == cacheKey) {
                return cached
            }
        }
        val base = generateBaseDemoWorkShifts(context)
        val built = applyDemoStampOverridesToShifts(context, base)
        synchronized(demoHistoryLock) {
            cachedFullDemoKey = cacheKey
            cachedFullDemoShifts = built
        }
        return built
    }

    private fun generateUnmodifiedDemoWorkShifts(context: Context): List<WorkShift> {
        val prefs = context.numeronPrefs()
        val variant = prefs.getInt(PrefKeys.DEMO_SHIFT_VARIANT, 0)
        val today = resolveDemoAnchorDate(context)
        val unmodKey = "$variant|$today|${LocalDate.now()}|${isEnglish(context)}|${prefs.getLong(KEY_DEMO_HISTORY_SEED, 0L)}|${getDemoTodayShiftStart(context)}"
        synchronized(demoHistoryLock) {
            val cached = cachedUnmodifiedDemoShifts
            if (cached != null && cachedUnmodifiedDemoKey == unmodKey) {
                return cached
            }
        }

        val shiftTitle = str(context, R.string.notif_default_shift_title)
        val unitName = str(context, R.string.ui_121a8b54)
        val otherUnitName = str(context, R.string.demo_other_unit_name)
        val morningDesc = str(context, R.string.ui_386c8914)
        val eveningDesc = str(context, R.string.ui_f50d4143)
        val nightDesc = str(context, R.string.ui_86486bfe)
        val leaveTitle = str(context, R.string.ui_7682b2ff)

        fun demoShift(
            startDayOffset: Long,
            startHour: Int,
            endDayOffset: Long,
            endHour: Int,
            desc: String,
            loc: String = unitName
        ): WorkShift =
            WorkShift(
                title = shiftTitle,
                start = LocalDateTime.of(today.plusDays(startDayOffset), LocalTime.of(startHour, 0)),
                end = LocalDateTime.of(today.plusDays(endDayOffset), LocalTime.of(endHour, 0)),
                isAllDayLeave = false,
                location = loc,
                description = desc
            )

        val pastSickLeave = WorkShift(
            title = str(context, R.string.ui_6f95e6ef),
            start = today.minusDays(4).atStartOfDay(),
            end = today.minusDays(3).atStartOfDay(),
            isAllDayLeave = true,
            location = unitName,
            description = str(context, R.string.ui_0b6cfdee)
        )
        val todayStart = getDemoTodayShiftStart(context)
        val todayDesc = when {
            todayStart.hour < 13 -> morningDesc
            todayStart.hour < 21 -> eveningDesc
            else -> nightDesc
        }
        val todayShift = WorkShift(
            title = shiftTitle,
            start = todayStart,
            end = todayStart.plusHours(8),
            isAllDayLeave = false,
            location = unitName,
            description = todayDesc
        )
        val pastMorning = demoShift(-2, 7, -2, 15, morningDesc)
        val partialShift = demoShift(
            1,
            8,
            1,
            12,
            str(context, R.string.ui_4274953f)
        )
        val sharedEvening = demoShift(2, 13, 2, 21, eveningDesc)
        val sharedLeave = WorkShift(
            leaveTitle,
            today.plusDays(6).atStartOfDay(),
            today.plusDays(9).atStartOfDay(),
            true,
            unitName,
            str(context, R.string.ui_db9d273d)
        )

        val baseList = if ((variant and 1) == 0) {
            listOf(
                demoShift(-12, 21, -11, 7, nightDesc),
                demoShift(-10, 13, -10, 21, eveningDesc),
                demoShift(-9, 7, -9, 15, morningDesc),
                demoShift(-7, 7, -7, 15, morningDesc),
                demoShift(-6, 13, -6, 21, eveningDesc, otherUnitName),
                pastSickLeave,
                pastMorning,
                todayShift,
                partialShift,
                sharedEvening,
                demoShift(3, 21, 4, 7, nightDesc),
                sharedLeave,
                demoShift(10, 7, 10, 15, morningDesc),
                demoShift(11, 13, 11, 21, eveningDesc, otherUnitName),
                demoShift(12, 7, 12, 15, morningDesc),
                demoShift(15, 13, 15, 21, eveningDesc),
                demoShift(16, 7, 16, 15, morningDesc),
                demoShift(17, 21, 18, 7, nightDesc),
                demoShift(18, 21, 19, 7, nightDesc),
                demoShift(19, 21, 20, 7, nightDesc),
                demoShift(22, 7, 22, 15, morningDesc),
                demoShift(23, 13, 23, 21, eveningDesc),
                demoShift(24, 7, 24, 15, morningDesc),
                demoShift(26, 13, 26, 21, eveningDesc),
                demoShift(27, 7, 27, 15, morningDesc)
            )
        } else {
            listOf(
                demoShift(-12, 21, -11, 7, nightDesc),
                demoShift(-10, 7, -10, 15, morningDesc),
                demoShift(-9, 13, -9, 21, eveningDesc),
                demoShift(-7, 13, -7, 21, eveningDesc),
                demoShift(-6, 7, -6, 15, morningDesc, otherUnitName),
                pastSickLeave,
                demoShift(-3, 13, -3, 21, eveningDesc),
                todayShift,
                partialShift,
                sharedEvening,
                demoShift(4, 7, 4, 15, morningDesc),
                sharedLeave,
                demoShift(10, 21, 11, 7, nightDesc),
                demoShift(13, 7, 13, 15, morningDesc, otherUnitName),
                demoShift(14, 13, 14, 21, eveningDesc),
                demoShift(17, 7, 17, 15, morningDesc),
                demoShift(18, 13, 18, 21, eveningDesc),
                demoShift(21, 7, 21, 15, morningDesc),
                demoShift(22, 21, 23, 7, nightDesc),
                demoShift(23, 21, 24, 7, nightDesc),
                demoShift(24, 21, 25, 7, nightDesc),
                demoShift(26, 7, 26, 15, morningDesc),
                demoShift(27, 13, 27, 21, eveningDesc)
            )
        }
        val historyList = getOrGenerateDemoHistoryShifts(
            context = context,
            today = today,
            shiftTitle = shiftTitle,
            unitName = unitName,
            otherUnitName = otherUnitName,
            morningDesc = morningDesc,
            eveningDesc = eveningDesc,
            nightDesc = nightDesc,
            leaveTitle = leaveTitle
        )
        val futureStart = today.plusDays(28)
        val futureEnd = maxOf(today, LocalDate.now()).plusDays(42)
        val futureList = generateDemoFutureShiftsPure(
            seed = getOrCreateDemoHistorySeed(context),
            futureStart = futureStart,
            futureEnd = futureEnd,
            shiftTitle = shiftTitle,
            unitName = unitName,
            otherUnitName = otherUnitName,
            morningDesc = morningDesc,
            eveningDesc = eveningDesc,
            nightDesc = nightDesc
        )
        val combinedList = ArrayList<WorkShift>(historyList.size + baseList.size + futureList.size).apply {
            addAll(historyList)
            addAll(baseList)
            addAll(futureList)
        }
        synchronized(demoHistoryLock) {
            cachedUnmodifiedDemoKey = unmodKey
            cachedUnmodifiedDemoShifts = combinedList
        }
        return combinedList
    }

    private fun generateBaseDemoWorkShifts(context: Context): List<WorkShift> {
        val unmodified = generateUnmodifiedDemoWorkShifts(context)
        return applyDemoShiftOverrides(
            context = context,
            baseList = unmodified,
            shiftTitle = str(context, R.string.notif_default_shift_title),
            defaultUnit = str(context, R.string.ui_121a8b54)
        )
    }

    fun defaultDemoStampHistory(context: Context): String {
        val today = LocalDate.now()
        val recentCutoff = today.minusDays(14)
        val pastWorks = generateBaseDemoWorkShifts(context)
            .filter {
                val d = it.start.toLocalDate()
                !it.isAllDayLeave && !d.isBefore(recentCutoff) && d.isBefore(today)
            }
            .sortedByDescending { it.start }
        if (pastWorks.isEmpty()) {
            val prev = today.minusDays(2).format(FMT_FULL_DATE)
            return "$prev | 15:00 | OUT\n$prev | 07:00 | IN"
        }
        val rows = ArrayList<String>(pastWorks.size * 2)
        for (ws in pastWorks) {
            val startDateStr = ws.start.toLocalDate().format(FMT_FULL_DATE)
            val endDateStr = ws.end.toLocalDate().format(FMT_FULL_DATE)
            val sStr = ws.start.toLocalTime().format(FMT_TIME)
            val eStr = ws.end.toLocalTime().format(FMT_TIME)
            rows.add("$endDateStr | $eStr | OUT")
            rows.add("$startDateStr | $sStr | IN")
        }
        return rows.take(MAX_DEMO_HISTORY_ROWS).joinToString("\n")
    }

    private fun applyDemoStampOverridesToShifts(
        context: Context,
        baseShifts: List<WorkShift>
    ): List<WorkShift> = applyDemoStampEntriesPure(baseShifts, readDemoStampEntries(context))

    internal fun applyDemoStampEntriesPure(
        baseShifts: List<WorkShift>,
        entries: List<Triple<LocalDate, LocalTime, Boolean>>
    ): List<WorkShift> {
        if (entries.isEmpty()) return baseShifts
        val stampsByDate = entries.groupBy { it.first }
        return baseShifts.map { ws ->
            if (ws.isAllDayLeave) return@map ws
            val d = ws.start.toLocalDate()
            val dayStamps = stampsByDate[d] ?: return@map ws
            val inTime = dayStamps.filter { it.third }.minOfOrNull { it.second } ?: return@map ws
            val isOvernightBase = ws.end.toLocalDate().isAfter(d)
            val sameDayOut = dayStamps.filter { !it.third && it.second.isAfter(inTime) }.maxOfOrNull { it.second }
            val (endDate, outTime) = if (isOvernightBase) {
                val nextDayMorningOut = stampsByDate[d.plusDays(1)]
                    ?.filter { !it.third && it.second.isBefore(LocalTime.NOON) }
                    ?.minOfOrNull { it.second }
                when {
                    nextDayMorningOut != null -> d.plusDays(1) to nextDayMorningOut
                    sameDayOut != null -> d to sameDayOut
                    else -> return@map ws
                }
            } else {
                val out = sameDayOut ?: return@map ws
                d to out
            }
            ws.copy(
                start = LocalDateTime.of(d, inTime),
                end = LocalDateTime.of(endDate, outTime)
            )
        }
    }

    fun getDemoPlannedShiftMinutes(context: Context, inDt: LocalDateTime): Long? {
        if (!isDemoEnabled(context)) return null
        val matched = generateBaseDemoWorkShifts(context)
            .filter { !it.isAllDayLeave }
            .map { it to abs(ChronoUnit.MINUTES.between(it.start, inDt)) }
            .filter { it.second <= 4L * 60L }
            .minByOrNull { it.second }
            ?.first
            ?: return null
        return ChronoUnit.MINUTES.between(matched.start, matched.end).takeIf { it > 0L }
    }

    internal fun getDemoShiftChangeKey(context: Context): String {
        if (!isDemoEnabled(context)) return ""
        val prefs = context.numeronPrefs()
        val ovHash = prefs.getString(KEY_DEMO_SHIFT_OVERRIDES, "").orEmpty().hashCode()
        val stHash = prefs.getString(PrefKeys.DEMO_STAMP_HISTORY, "").orEmpty().hashCode()
        val variant = prefs.getInt(PrefKeys.DEMO_SHIFT_VARIANT, 0)
        return "$variant:$ovHash:$stHash"
    }

    internal fun computeDemoPeriodBalance(
        context: Context,
        periodStart: LocalDate,
        periodEnd: LocalDate,
        combinedDayMap: Map<LocalDate, CalendarDisplayDay>
    ): PeriodBalanceResult? {
        if (!isDemoEnabled(context)) return null
        val unmodified = generateUnmodifiedDemoWorkShifts(context)
        val plannedDays = LinkedHashMap<LocalDate, PlannedDayBaseline>()
        val timeFmt = ShiftDomainUtils.FMT_TIME_H_MM
        for (ws in unmodified) {
            if (ws.isAllDayLeave) continue
            val d = ws.start.toLocalDate()
            if (d.isBefore(periodStart) || d.isAfter(periodEnd)) continue
            val mins = ChronoUnit.MINUTES.between(ws.start, ws.end).toInt()
            if (mins <= 0) continue
            val startTxt = ws.start.toLocalTime().format(timeFmt)
            val endTxt = ws.end.toLocalTime().format(timeFmt)
            val prev = plannedDays[d]
            if (prev == null) {
                plannedDays[d] = PlannedDayBaseline(mins, startTxt, endTxt)
            } else {
                plannedDays[d] = PlannedDayBaseline(prev.minutes + mins, prev.startText, endTxt)
            }
        }
        if (plannedDays.isEmpty()) return null
        val reqMonths = linkedSetOf(
            YearMonth.from(periodStart).toString(),
            YearMonth.from(periodEnd).toString()
        )
        val baseline = PeriodBaseline(
            periodStart = periodStart,
            periodEnd = periodEnd,
            plannedDays = plannedDays,
            capturedMonths = reqMonths,
            manualOverride = false,
            updatedAtMs = 0L
        )
        return PeriodBalanceManager.evaluatePeriodBalancePure(
            periodStart = periodStart,
            periodEnd = periodEnd,
            baseline = baseline,
            combinedDayMap = combinedDayMap
        )
    }

    fun recordDemoStamp(context: Context, wantIn: Boolean): String {
        val prefs = context.numeronPrefs()
        val nowDate = LocalDate.now().format(FMT_FULL_DATE)
        val nowTime = LocalTime.now().format(FMT_TIME)
        val defaultHistory = defaultDemoStampHistory(context)
        val oldHistory = prefs.getString(PrefKeys.DEMO_STAMP_HISTORY, defaultHistory) ?: defaultHistory
        val dirToken = if (wantIn) "IN" else "OUT"
        val newHistory = ("$nowDate | $nowTime | $dirToken\n$oldHistory")
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(MAX_DEMO_HISTORY_ROWS)
            .joinToString("\n")
        prefs.edit()
            .putBoolean(PrefKeys.DEMO_STAMPED_IN, wantIn)
            .putString(PrefKeys.DEMO_STAMP_HISTORY, newHistory)
            .apply()
        return nowTime
    }

    const val DEMO_REQUEST_DECISION_DELAY_MS = 30_000L
    private const val KEY_DEMO_CUSTOM_REQUESTS = "demo_custom_requests_json"
    private const val KEY_DEMO_DELETED_REQUESTS = "demo_deleted_request_ids"
    private const val KEY_DEMO_REQ_SEQ = "demo_request_submit_seq"
    private const val KEY_DEMO_SHIFT_OVERRIDES = "demo_shift_overrides_json"
    private const val KEY_DEMO_HIGHLIGHT_OTHER = "demo_highlight_other_location_shifts"
    private const val KEY_DEMO_HOME_UNIT = "demo_home_unit_name"
    private const val KEY_DEMO_SESSION_START_MS = "demo_session_start_ms"
    private const val KEY_DEMO_WELCOME_DISMISSED = "demo_welcome_dismissed"
    private const val KEY_DEMO_INITIAL_NOTIF_POSTED = "demo_initial_notif_posted"
    private const val KEY_DEMO_SHIFT_REMINDERS = "demo_shift_reminders_enabled"
    private const val KEY_DEMO_REQUESTS_REV = "demo_requests_rev"
    private const val KEY_DEMO_EXTRAS_SEED_VERSION = "demo_extras_seed_version"
    private const val KEY_DEMO_EXTRAS_SEED_DATE = "demo_extras_seed_date"
    private const val CURRENT_DEMO_EXTRAS_SEED_VERSION = 2
    private const val DEMO_INITIAL_SHIFT_LEAD_MS = 5L * 60_000L
    private const val DEMO_INITIAL_REQUEST_DECISION_DELAY_MS = 3L * 60_000L

    fun isShiftRemindersEnabled(context: Context): Boolean {
        val prefs = context.numeronPrefs()
        return if (isDemoEnabled(context)) {
            prefs.getBoolean(KEY_DEMO_SHIFT_REMINDERS, true)
        } else {
            prefs.getBoolean(PrefKeys.SHIFT_REMINDERS_ENABLED, true)
        }
    }

    fun getDemoRequestsRevision(context: Context): Long =
        context.numeronPrefs().getLong(KEY_DEMO_REQUESTS_REV, 1L)

    private fun bumpDemoRequestsRevision(context: Context) {
        val prefs = context.numeronPrefs()
        val next = prefs.getLong(KEY_DEMO_REQUESTS_REV, 1L) + 1L
        prefs.edit().putLong(KEY_DEMO_REQUESTS_REV, next).apply()
    }

    fun ensureDemoSessionInitialized(context: Context): Long {
        val prefs = context.numeronPrefs()
        val nowMs = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        var startMs = prefs.getLong(KEY_DEMO_SESSION_START_MS, 0L)
        if (startMs <= 0L) {
            startMs = nowMs
            prefs.edit()
                .putLong(KEY_DEMO_SESSION_START_MS, startMs)
                .putBoolean(KEY_DEMO_INITIAL_NOTIF_POSTED, false)
                .apply()
        }
        val anchorDate = Instant.ofEpochMilli(startMs).atZone(zone).toLocalDate()

        if (isDemoEnabled(context)) {
            val deletedIds = prefs.getStringSet(KEY_DEMO_DELETED_REQUESTS, emptySet()).orEmpty()
            if ("2" !in deletedIds) {
                val arr = try {
                    JSONArray(prefs.getString(KEY_DEMO_CUSTOM_REQUESTS, "[]") ?: "[]")
                } catch (_: Exception) {
                    JSONArray()
                }
                var hasDefaultPending = false
                for (i in 0 until arr.length()) {
                    if (arr.optJSONObject(i)?.optInt("id", 0) == 2) {
                        hasDefaultPending = true
                        break
                    }
                }
                if (!hasDefaultPending) {
                    val decisionAtMs = startMs + DEMO_INITIAL_REQUEST_DECISION_DELAY_MS
                    val reqDate = anchorDate.plusDays(14)
                    val pendingObj = JSONObject().apply {
                        put("id", 2)
                        put("typeId", 2)
                        put("dateFrom", reqDate.toString())
                        put("dateTo", reqDate.toString())
                        put("timeFrom", "")
                        put("timeTo", "")
                        put("info", "")
                        put("statusCode", 10)
                        put("targetStatusCode", 50)
                        put("decisionAtMs", decisionAtMs)
                        put("approvedDateMs", 0L)
                        put("notified", false)
                    }
                    arr.put(pendingObj)
                    prefs.edit().putString(KEY_DEMO_CUSTOM_REQUESTS, arr.toString()).apply()
                    bumpDemoRequestsRevision(context)
                    ShiftReminderReceiver.scheduleDemoRequestDecisionAlarm(context, 2, decisionAtMs)
                }
            }
            seedDemoExtrasIfNeeded(context, anchorDate)
        }
        return startMs
    }

    private fun seedDemoExtrasIfNeeded(
        context: Context,
        today: LocalDate
    ) {
        val prefs = context.numeronPrefs()
        val seededVer = prefs.getInt(KEY_DEMO_EXTRAS_SEED_VERSION, 0)
        if (seededVer >= CURRENT_DEMO_EXTRAS_SEED_VERSION) return

        // Esimerkkimuistiinpanot realistisille demovuoropäiville (tänään, -2 pv, +2 pv)
        val demoNotes = listOf(
            today to str(context, R.string.demo_note_today),
            today.minusDays(2) to str(context, R.string.demo_note_past),
            today.plusDays(2) to str(context, R.string.demo_note_upcoming)
        )
        for ((d, noteText) in demoNotes) {
            if (!DayNotesManager.hasNote(context, d)) {
                DayNotesManager.setNote(context, d, noteText)
            }
        }

        // Esimerkkikertakorvaukset (-6 pv toisen yksikön iltavuoroon hälytysraha, +1 pv vuoronvaihto)
        val demoComps = listOf(
            Triple(today.minusDays(6), 130.0, str(context, R.string.day_comp_preset_callout)),
            Triple(today.plusDays(1), 60.0, str(context, R.string.day_comp_preset_swap))
        )
        for ((d, amount, label) in demoComps) {
            if (!DayNotesManager.hasCompensation(context, d)) {
                DayNotesManager.setCompensation(context, d, amount, label)
            }
        }

        // Esimerkkipalkka lisien euroarvioon (2 950 €/kk ÷ 163), jos käyttäjä ei ole poistanut/kytkenyt sitä pois
        val demoSalToggleKey = "demo_${PrefKeys.ALLOWANCE_ESTIMATES_ENABLED}"
        if (!prefs.contains(demoSalToggleKey) && ShiftAllowanceHelper.getSalaryValue(context) <= 0.0) {
            ShiftAllowanceHelper.saveSalarySettings(
                context = context,
                mode = ShiftAllowanceHelper.SALARY_MODE_MONTHLY,
                value = 2950.0,
                monthlyDivisor = ShiftAllowanceHelper.DEFAULT_MONTHLY_DIVISOR,
                applyToOlder = true
            )
            if (ShiftAllowanceHelper.getTaxPercent(context) == null) {
                ShiftAllowanceHelper.saveTaxSettings(
                    context = context,
                    taxPercent = 19.5,
                    includeStatutory = true,
                    statutoryPercent = ShiftAllowanceHelper.DEFAULT_STATUTORY_DEDUCTIONS_PERCENT,
                    unionFeePercent = 0.0,
                    effectiveFrom = LocalDate.of(today.year, 1, 1),
                    replaceYear = true
                )
                ShiftAllowanceHelper.saveTaxIncomeLimitEuros(context, 42000.0)
            }
        }

        seedDemoCommuteKmIfNeeded(context, getOrCreateDemoHistorySeed(context))

        prefs.edit()
            .putInt(KEY_DEMO_EXTRAS_SEED_VERSION, CURRENT_DEMO_EXTRAS_SEED_VERSION)
            .putString(KEY_DEMO_EXTRAS_SEED_DATE, today.toString())
            .apply()
    }

    fun getDemoTodayShiftStart(context: Context): LocalDateTime {
        val startMs = ensureDemoSessionInitialized(context)
        val zone = ZoneId.systemDefault()
        return Instant.ofEpochMilli(startMs + DEMO_INITIAL_SHIFT_LEAD_MS)
            .atZone(zone)
            .toLocalDateTime()
            .withSecond(0)
            .withNano(0)
    }

    fun shouldShowDemoWelcome(context: Context): Boolean {
        if (!isDemoEnabled(context)) return false
        return !context.numeronPrefs()
            .getBoolean(KEY_DEMO_WELCOME_DISMISSED, false)
    }

    fun markDemoWelcomeDismissed(context: Context) {
        context.numeronPrefs()
            .edit()
            .putBoolean(KEY_DEMO_WELCOME_DISMISSED, true)
            .apply()
    }

    fun triggerDemoUpcomingShiftNotificationIfReady(context: Context): Boolean {
        if (!isDemoEnabled(context)) return false
        if (!ShiftReminderReceiver.canPostNotifications(context)) return false
        val prefs = context.numeronPrefs()
        if (prefs.getBoolean(KEY_DEMO_INITIAL_NOTIF_POSTED, false)) return false
        if (prefs.getBoolean(PrefKeys.DEMO_STAMPED_IN, false)) return false

        val startDt = getDemoTodayShiftStart(context)
        val zone = ZoneId.systemDefault()
        val targetMs = startDt.atZone(zone).toInstant().toEpochMilli()
        val remainingMs = targetMs - System.currentTimeMillis()
        if (remainingMs !in 15_000L..(10L * 60_000L)) return false

        prefs.edit().putBoolean(KEY_DEMO_INITIAL_NOTIF_POSTED, true).apply()
        ShiftReminderReceiver().showReminderNotification(
            context = context,
            shiftTitle = str(context, R.string.ui_121a8b54),
            timeStr = startDt.toLocalTime().format(FMT_TIME),
            isEnding = false,
            isTest = false,
            rescheduleNext = false,
            targetTimeMs = targetMs,
            overrideLivePill = true
        )
        return true
    }

    fun revertDemoCalendarChange(context: Context, item: CalendarChangeItem): Boolean {
        val prefs = context.numeronPrefs()
        val overrides = try {
            JSONObject(prefs.getString(KEY_DEMO_SHIFT_OVERRIDES, "{}") ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        val zone = ZoneId.systemDefault()
        val targetDate = Instant.ofEpochMilli(item.startMs).atZone(zone).toLocalDate()
        val dateKey = targetDate.toString()
        when (item.type) {
            ChangeType.ADDED -> {
                overrides.remove(dateKey)
            }
            ChangeType.MODIFIED, ChangeType.REMOVED -> {
                val prevStart = item.prevStartMs
                val prevEnd = item.prevEndMs
                if (prevStart != null && prevEnd != null && prevStart > 0L && prevEnd > 0L) {
                    val ps = Instant.ofEpochMilli(prevStart).atZone(zone).toLocalDateTime()
                    val pe = Instant.ofEpochMilli(prevEnd).atZone(zone).toLocalDateTime()
                    val origShift = generateUnmodifiedDemoWorkShifts(context).firstOrNull {
                        !it.isAllDayLeave && it.start.toLocalDate() == targetDate
                    }
                    val endOff = if (pe.toLocalDate().isAfter(ps.toLocalDate())) 1 else 0
                    val origEndOff = if (origShift != null && origShift.end.toLocalDate().isAfter(origShift.start.toLocalDate())) 1 else 0
                    if (origShift != null &&
                        origShift.start.hour == ps.hour &&
                        origShift.start.minute == ps.minute &&
                        origShift.end.hour == pe.hour &&
                        origShift.end.minute == pe.minute &&
                        origEndOff == endOff
                    ) {
                        overrides.remove(dateKey)
                    } else {
                        overrides.put(
                            dateKey,
                            JSONObject()
                                .put("startHour", ps.hour)
                                .put("startMin", ps.minute)
                                .put("endHour", pe.hour)
                                .put("endMin", pe.minute)
                                .put("endDayOffset", endOff)
                                .put("desc", item.prevDescription ?: item.description)
                                .put("loc", item.prevLocation ?: item.location)
                        )
                    }
                } else {
                    overrides.remove(dateKey)
                }
            }
        }
        prefs.edit().putString(KEY_DEMO_SHIFT_OVERRIDES, overrides.toString()).apply()
        clearDemoHistoryMemoryCache()
        return true
    }

    fun isHighlightOtherLocationEnabled(context: Context): Boolean {
        val prefs = context.numeronPrefs()
        return if (isDemoEnabled(context)) {
            prefs.getBoolean(KEY_DEMO_HIGHLIGHT_OTHER, true)
        } else {
            prefs.getBoolean(PrefKeys.HIGHLIGHT_OTHER_LOCATION_SHIFTS, false)
        }
    }

    fun resolveHomeUnitName(context: Context): String {
        val prefs = context.numeronPrefs()
        return if (isDemoEnabled(context)) {
            val saved = prefs.getString(KEY_DEMO_HOME_UNIT, null)?.trim().orEmpty()
            val defaultFi = strByLang(context, false, R.string.ui_121a8b54)
            val defaultEn = strByLang(context, true, R.string.ui_121a8b54)
            if (saved.isEmpty() || saved.equals(defaultFi, ignoreCase = true) || saved.equals(defaultEn, ignoreCase = true)) {
                str(context, R.string.ui_121a8b54)
            } else {
                saved
            }
        } else {
            prefs.getString(PrefKeys.HOME_UNIT_NAME, "").orEmpty()
        }
    }

    fun saveHighlightOtherLocationSetting(context: Context, enabled: Boolean, homeUnit: String) {
        val prefs = context.numeronPrefs()
        if (isDemoEnabled(context)) {
            prefs.edit()
                .putBoolean(KEY_DEMO_HIGHLIGHT_OTHER, enabled)
                .putString(KEY_DEMO_HOME_UNIT, homeUnit)
                .apply()
        } else {
            prefs.edit()
                .putBoolean(PrefKeys.HIGHLIGHT_OTHER_LOCATION_SHIFTS, enabled)
                .putString(PrefKeys.HOME_UNIT_NAME, homeUnit)
                .apply()
        }
    }

    private fun applyDemoShiftOverrides(
        context: Context,
        baseList: List<WorkShift>,
        shiftTitle: String,
        defaultUnit: String
    ): List<WorkShift> {
        val prefs = context.numeronPrefs()
        val raw = prefs.getString(KEY_DEMO_SHIFT_OVERRIDES, null) ?: return baseList
        val rootObj = try { JSONObject(raw) } catch (_: Exception) { return baseList }
        if (rootObj.length() == 0) return baseList

        val result = mutableListOf<WorkShift>()
        val handledDates = HashSet<String>()
        for (ws in baseList) {
            if (ws.isAllDayLeave) {
                result.add(ws)
                continue
            }
            val dateKey = ws.start.toLocalDate().toString()
            val ov = rootObj.optJSONObject(dateKey)
            if (ov == null) {
                result.add(ws)
            } else {
                handledDates.add(dateKey)
                if (!ov.optBoolean("removed", false)) {
                    val d = ws.start.toLocalDate()
                    val sh = ov.optInt("startHour", ws.start.hour).coerceIn(0, 23)
                    val sm = ov.optInt("startMin", 0).coerceIn(0, 59)
                    val eh = ov.optInt("endHour", ws.end.hour).coerceIn(0, 23)
                    val em = ov.optInt("endMin", 0).coerceIn(0, 59)
                    val endOff = ov.optInt("endDayOffset", 0).coerceIn(0, 1)
                    val desc = ov.optString("desc", ws.description)
                    val loc = ov.optString("loc", ws.location).ifBlank { defaultUnit }
                    result.add(
                        WorkShift(
                            title = shiftTitle,
                            start = LocalDateTime.of(d, LocalTime.of(sh, sm)),
                            end = LocalDateTime.of(d.plusDays(endOff.toLong()), LocalTime.of(eh, em)),
                            isAllDayLeave = false,
                            location = loc,
                            description = desc
                        )
                    )
                }
            }
        }
        val keysIter = rootObj.keys()
        while (keysIter.hasNext()) {
            val dateKey = keysIter.next()
            if (dateKey in handledDates) continue
            val ov = rootObj.optJSONObject(dateKey) ?: continue
            if (ov.optBoolean("removed", false)) continue
            val d = try { LocalDate.parse(dateKey) } catch (_: Exception) { null } ?: continue
            val sh = ov.optInt("startHour", 7).coerceIn(0, 23)
            val sm = ov.optInt("startMin", 0).coerceIn(0, 59)
            val eh = ov.optInt("endHour", 15).coerceIn(0, 23)
            val em = ov.optInt("endMin", 0).coerceIn(0, 59)
            val endOff = ov.optInt("endDayOffset", 0).coerceIn(0, 1)
            val desc = ov.optString("desc", str(context, R.string.ui_386c8914))
            val loc = ov.optString("loc", defaultUnit).ifBlank { defaultUnit }
            result.add(
                WorkShift(
                    title = shiftTitle,
                    start = LocalDateTime.of(d, LocalTime.of(sh, sm)),
                    end = LocalDateTime.of(d.plusDays(endOff.toLong()), LocalTime.of(eh, em)),
                    isAllDayLeave = false,
                    location = loc,
                    description = desc
                )
            )
        }
        return result.sortedBy { it.start }
    }

    private fun applyApprovedDemoRequestToCalendar(context: Context, item: PersonRequestItem, typeId: Int) {
        if (item.statusCode != 50) return
        val startDate = item.dateFrom ?: return
        val endDate = item.dateTo ?: startDate
        val prefs = context.numeronPrefs()
        val overrides = try {
            JSONObject(prefs.getString(KEY_DEMO_SHIFT_OVERRIDES, "{}") ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        val currentShifts = generateDemoWorkShifts(context).toMutableList()
        val zone = ZoneId.systemDefault()
        val anchorMonday = ShiftDomainUtils.resolvePeriodAnchorMonday(context)
        val today = LocalDate.now()
        val shiftTitle = str(context, R.string.notif_default_shift_title)
        val unitName = str(context, R.string.ui_121a8b54)
        val morningDesc = str(context, R.string.ui_386c8914)
        val eveningDesc = str(context, R.string.ui_f50d4143)
        val nightDesc = str(context, R.string.ui_86486bfe)
        val changes = mutableListOf<CalendarChangeItem>()

        fun toMs(ldt: LocalDateTime): Long = ldt.atZone(zone).toInstant().toEpochMilli()

        fun isDayOccupied(d: LocalDate): Boolean = currentShifts.any { ws ->
            if (ws.isAllDayLeave) {
                val s = ws.start.toLocalDate()
                val e = ws.end.toLocalDate().minusDays(1).coerceAtLeast(s)
                !d.isBefore(s) && !d.isAfter(e)
            } else {
                ws.start.toLocalDate() == d
            }
        }

        fun findNearestFreeDayInPeriod(refDate: LocalDate): LocalDate? {
            val period = ShiftDomainUtils.resolvePeriodRange(refDate, anchorMonday)
            val candidates = mutableListOf<LocalDate>()
            var cur = period.start
            while (!cur.isAfter(period.end)) {
                if (cur != refDate && !cur.isBefore(today) && !isDayOccupied(cur)) {
                    candidates.add(cur)
                }
                cur = cur.plusDays(1)
            }
            return candidates.minByOrNull { abs(ChronoUnit.DAYS.between(refDate, it)) }
        }

        fun findNearestDonorShiftInPeriod(refDate: LocalDate): WorkShift? {
            val period = ShiftDomainUtils.resolvePeriodRange(refDate, anchorMonday)
            return currentShifts
                .filter { ws ->
                    !ws.isAllDayLeave &&
                        ws.start.toLocalDate() != refDate &&
                        !ws.start.toLocalDate().isBefore(today) &&
                        !ws.start.toLocalDate().isBefore(period.start) &&
                        !ws.start.toLocalDate().isAfter(period.end)
                }
                .minByOrNull { abs(ChronoUnit.DAYS.between(refDate, it.start.toLocalDate())) }
        }

        var cursor = startDate
        var guard = 0
        while (!cursor.isAfter(endDate) && guard < 14) {
            guard++
            val d = cursor
            cursor = cursor.plusDays(1)
            val existingShift = currentShifts.firstOrNull { !it.isAllDayLeave && it.start.toLocalDate() == d }

            if (typeId == 1) {
                // Vapaapäivätoive työvuoron päälle -> siirretään vuoro lähimmälle vapaalle päivälle samassa jaksossa
                if (existingShift != null) {
                    val targetFree = findNearestFreeDayInPeriod(d)
                    overrides.put(d.toString(), JSONObject().put("removed", true))
                    currentShifts.remove(existingShift)
                    changes.add(
                        CalendarChangeItem(
                            id = "demo_${UUID.randomUUID()}",
                            type = ChangeType.REMOVED,
                            calendarId = -1L,
                            eventId = null,
                            title = existingShift.title,
                            startMs = toMs(existingShift.start),
                            endMs = toMs(existingShift.end),
                            isAllDay = false,
                            location = existingShift.location,
                            description = existingShift.description,
                            prevTitle = existingShift.title,
                            prevStartMs = toMs(existingShift.start),
                            prevEndMs = toMs(existingShift.end),
                            prevLocation = existingShift.location,
                            prevDescription = existingShift.description
                        )
                    )
                    if (targetFree != null) {
                        val sh = existingShift.start.hour
                        val sm = existingShift.start.minute
                        val eh = existingShift.end.hour
                        val em = existingShift.end.minute
                        val endOff = if (existingShift.end.toLocalDate().isAfter(existingShift.start.toLocalDate())) 1 else 0
                        val moved = WorkShift(
                            title = shiftTitle,
                            start = LocalDateTime.of(targetFree, LocalTime.of(sh, sm)),
                            end = LocalDateTime.of(targetFree.plusDays(endOff.toLong()), LocalTime.of(eh, em)),
                            isAllDayLeave = false,
                            location = existingShift.location,
                            description = existingShift.description
                        )
                        overrides.put(
                            targetFree.toString(),
                            JSONObject()
                                .put("startHour", sh)
                                .put("startMin", sm)
                                .put("endHour", eh)
                                .put("endMin", em)
                                .put("endDayOffset", endOff)
                                .put("desc", existingShift.description)
                                .put("loc", existingShift.location)
                        )
                        currentShifts.add(moved)
                        changes.add(
                            CalendarChangeItem(
                                id = "demo_${UUID.randomUUID()}",
                                type = ChangeType.ADDED,
                                calendarId = -1L,
                                eventId = null,
                                title = moved.title,
                                startMs = toMs(moved.start),
                                endMs = toMs(moved.end),
                                isAllDay = false,
                                location = moved.location,
                                description = moved.description
                            )
                        )
                    }
                }
            } else {
                // Vuorotoive (2=Aamu, 3=Ilta, 4=Yö)
                val (wantStartH, defaultDurH, wantDesc) = when (typeId) {
                    2 -> Triple(7, 8, morningDesc)
                    3 -> Triple(13, 8, eveningDesc)
                    else -> Triple(21, 10, nightDesc)
                }
                if (existingShift != null) {
                    if (existingShift.start.hour != wantStartH) {
                        val durH = Duration.between(existingShift.start, existingShift.end).toHours().toInt().coerceIn(4, 12)
                        val endTotal = wantStartH + durH
                        val eh = endTotal % 24
                        val endOff = if (endTotal >= 24) 1 else 0
                        val modified = WorkShift(
                            title = shiftTitle,
                            start = LocalDateTime.of(d, LocalTime.of(wantStartH, 0)),
                            end = LocalDateTime.of(d.plusDays(endOff.toLong()), LocalTime.of(eh, 0)),
                            isAllDayLeave = false,
                            location = existingShift.location,
                            description = wantDesc
                        )
                        overrides.put(
                            d.toString(),
                            JSONObject()
                                .put("startHour", wantStartH)
                                .put("endHour", eh)
                                .put("endDayOffset", endOff)
                                .put("desc", wantDesc)
                                .put("loc", existingShift.location)
                        )
                        currentShifts.remove(existingShift)
                        currentShifts.add(modified)
                        changes.add(
                            CalendarChangeItem(
                                id = "demo_${UUID.randomUUID()}",
                                type = ChangeType.MODIFIED,
                                calendarId = -1L,
                                eventId = null,
                                title = modified.title,
                                startMs = toMs(modified.start),
                                endMs = toMs(modified.end),
                                isAllDay = false,
                                location = modified.location,
                                description = modified.description,
                                prevTitle = existingShift.title,
                                prevStartMs = toMs(existingShift.start),
                                prevEndMs = toMs(existingShift.end),
                                prevLocation = existingShift.location,
                                prevDescription = existingShift.description
                            )
                        )
                    }
                } else if (!isDayOccupied(d)) {
                    // Vapaapäivälle toivottu vuoro -> lisätään vuoro ja siirretään toinen vuoro pois samasta jaksosta
                    val donor = findNearestDonorShiftInPeriod(d)
                    val durH = if (donor != null) {
                        Duration.between(donor.start, donor.end).toHours().toInt().coerceIn(4, 12)
                    } else {
                        defaultDurH
                    }
                    val endTotal = wantStartH + durH
                    val eh = endTotal % 24
                    val endOff = if (endTotal >= 24) 1 else 0
                    val added = WorkShift(
                        title = shiftTitle,
                        start = LocalDateTime.of(d, LocalTime.of(wantStartH, 0)),
                        end = LocalDateTime.of(d.plusDays(endOff.toLong()), LocalTime.of(eh, 0)),
                        isAllDayLeave = false,
                        location = unitName,
                        description = wantDesc
                    )
                    overrides.put(
                        d.toString(),
                        JSONObject()
                            .put("startHour", wantStartH)
                            .put("endHour", eh)
                            .put("endDayOffset", endOff)
                            .put("desc", wantDesc)
                            .put("loc", unitName)
                    )
                    currentShifts.add(added)
                    changes.add(
                        CalendarChangeItem(
                            id = "demo_${UUID.randomUUID()}",
                            type = ChangeType.ADDED,
                            calendarId = -1L,
                            eventId = null,
                            title = added.title,
                            startMs = toMs(added.start),
                            endMs = toMs(added.end),
                            isAllDay = false,
                            location = added.location,
                            description = added.description
                        )
                    )
                    if (donor != null) {
                        val donorDate = donor.start.toLocalDate()
                        overrides.put(donorDate.toString(), JSONObject().put("removed", true))
                        currentShifts.remove(donor)
                        changes.add(
                            CalendarChangeItem(
                                id = "demo_${UUID.randomUUID()}",
                                type = ChangeType.REMOVED,
                                calendarId = -1L,
                                eventId = null,
                                title = donor.title,
                                startMs = toMs(donor.start),
                                endMs = toMs(donor.end),
                                isAllDay = false,
                                location = donor.location,
                                description = donor.description,
                                prevTitle = donor.title,
                                prevStartMs = toMs(donor.start),
                                prevEndMs = toMs(donor.end),
                                prevLocation = donor.location,
                                prevDescription = donor.description
                            )
                        )
                    }
                }
            }
        }

        if (changes.isNotEmpty()) {
            prefs.edit().putString(KEY_DEMO_SHIFT_OVERRIDES, overrides.toString()).apply()
            CalendarChangeTracker.mergeChanges(context, changes)
        }
    }

    fun getDemoRequestTypes(context: Context): List<RequestTypeOption> = listOf(
        RequestTypeOption(1, str(context, R.string.ui_165e7136)),
        RequestTypeOption(2, str(context, R.string.notif_default_subtitle)),
        RequestTypeOption(3, str(context, R.string.demo_req_type_evening)),
        RequestTypeOption(4, str(context, R.string.demo_req_type_night))
    )

    private fun resolveDemoRequestTypeLabel(context: Context, typeId: Int): String =
        getDemoRequestTypes(context).firstOrNull { it.id == typeId }?.label
            ?: str(context, R.string.ui_165e7136)

    private fun resolveDemoStatusDescription(context: Context, statusCode: Int): String = when (statusCode) {
        50 -> str(context, R.string.req_status_approved)
        80 -> str(context, R.string.req_status_rejected)
        else -> str(context, R.string.req_status_pending)
    }

    private fun demoRequestFromJson(context: Context, obj: JSONObject): PersonRequestItem? {
        val id = obj.optInt("id", 0)
        if (id <= 0) return null
        val typeId = obj.optInt("typeId", 1)
        val df = try { LocalDate.parse(obj.optString("dateFrom", "")) } catch (_: Exception) { null } ?: return null
        val dt = try { LocalDate.parse(obj.optString("dateTo", "")) } catch (_: Exception) { df }
        val statusCode = obj.optInt("statusCode", 10)
        val approvedMs = obj.optLong("approvedDateMs", 0L).takeIf { it > 0L }
        val approvedBy = if (statusCode == 50 || statusCode == 80) "esimies@organisaatio.fi" else ""
        return PersonRequestItem(
            id = id,
            type = resolveDemoRequestTypeLabel(context, typeId),
            dateFrom = df,
            dateTo = dt,
            timeFromText = obj.optString("timeFrom", ""),
            timeToText = obj.optString("timeTo", ""),
            info = obj.optString("info", ""),
            statusCode = statusCode,
            statusDescription = resolveDemoStatusDescription(context, statusCode),
            belongsToSeries = false,
            approvedBy = approvedBy,
            approvedDateMs = approvedMs
        )
    }

    fun generateDemoRequests(context: Context): List<PersonRequestItem> {
        val anchorMs = ensureDemoSessionInitialized(context)
        val prefs = context.numeronPrefs()
        val today = Instant.ofEpochMilli(anchorMs).atZone(ZoneId.systemDefault()).toLocalDate()
        val nowMs = System.currentTimeMillis()
        val deletedIds = prefs.getStringSet(KEY_DEMO_DELETED_REQUESTS, emptySet()).orEmpty()
            .mapNotNull { it.toIntOrNull() }
            .toSet()

        val customList = mutableListOf<PersonRequestItem>()
        val customIds = HashSet<Int>()
        val rawJson = prefs.getString(KEY_DEMO_CUSTOM_REQUESTS, null)
        if (!rawJson.isNullOrBlank()) {
            try {
                val arr = JSONArray(rawJson)
                var mutated = false
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val status = obj.optInt("statusCode", 10)
                    val decisionAt = obj.optLong("decisionAtMs", 0L)
                    if (status == 10 && decisionAt in 1L..nowMs) {
                        val target = obj.optInt("targetStatusCode", 50)
                        obj.put("statusCode", target)
                        obj.put("approvedDateMs", nowMs)
                        if (target == 50 && !obj.optBoolean("calendarApplied", false)) {
                            obj.put("calendarApplied", true)
                            demoRequestFromJson(context, obj)?.let { approvedItem ->
                                applyApprovedDemoRequestToCalendar(context, approvedItem, obj.optInt("typeId", 1))
                            }
                        }
                        mutated = true
                    }
                    demoRequestFromJson(context, obj)?.let { item ->
                        if (item.id !in deletedIds) {
                            customList.add(item)
                            customIds.add(item.id)
                        }
                    }
                }
                if (mutated) {
                    prefs.edit().putString(KEY_DEMO_CUSTOM_REQUESTS, arr.toString()).apply()
                    bumpDemoRequestsRevision(context)
                }
            } catch (_: Exception) {
            }
        }

        val defaults = listOf(
            PersonRequestItem(
                id = 1,
                type = str(context, R.string.ui_165e7136),
                dateFrom = today.plusDays(10),
                dateTo = today.plusDays(10),
                timeFromText = "",
                timeToText = "",
                info = str(context, R.string.ui_552d6a06),
                statusCode = 50,
                statusDescription = str(context, R.string.req_status_approved),
                belongsToSeries = false,
                approvedBy = "esimies@organisaatio.fi",
                approvedDateMs = anchorMs - 3600_000L * 5
            ),
            PersonRequestItem(
                id = 2,
                type = str(context, R.string.notif_default_subtitle),
                dateFrom = today.plusDays(14),
                dateTo = today.plusDays(14),
                timeFromText = "",
                timeToText = "",
                info = "",
                statusCode = 10,
                statusDescription = str(context, R.string.req_status_pending),
                belongsToSeries = false,
                approvedBy = "",
                approvedDateMs = null
            ),
            PersonRequestItem(
                id = 3,
                type = str(context, R.string.ui_165e7136),
                dateFrom = today.minusDays(8),
                dateTo = today.minusDays(8),
                timeFromText = "",
                timeToText = "",
                info = "",
                statusCode = 50,
                statusDescription = str(context, R.string.req_status_approved),
                belongsToSeries = false,
                approvedBy = "esimies@organisaatio.fi",
                approvedDateMs = anchorMs - 86_400_000L * 14
            ),
            PersonRequestItem(
                id = 4,
                type = str(context, R.string.demo_req_type_evening),
                dateFrom = today.minusDays(16),
                dateTo = today.minusDays(16),
                timeFromText = "",
                timeToText = "",
                info = "",
                statusCode = 80,
                statusDescription = str(context, R.string.req_status_rejected),
                belongsToSeries = false,
                approvedBy = "esimies@organisaatio.fi",
                approvedDateMs = anchorMs - 86_400_000L * 21
            ),
            PersonRequestItem(
                id = 5,
                type = str(context, R.string.notif_default_subtitle),
                dateFrom = today.minusDays(22),
                dateTo = today.minusDays(22),
                timeFromText = "",
                timeToText = "",
                info = "",
                statusCode = 50,
                statusDescription = str(context, R.string.req_status_approved),
                belongsToSeries = false,
                approvedBy = "esimies@organisaatio.fi",
                approvedDateMs = anchorMs - 86_400_000L * 28
            ),
            PersonRequestItem(
                id = 6,
                type = str(context, R.string.demo_req_type_night),
                dateFrom = today.minusDays(29),
                dateTo = today.minusDays(29),
                timeFromText = "",
                timeToText = "",
                info = "",
                statusCode = 80,
                statusDescription = str(context, R.string.req_status_rejected),
                belongsToSeries = false,
                approvedBy = "esimies@organisaatio.fi",
                approvedDateMs = anchorMs - 86_400_000L * 35
            ),
            PersonRequestItem(
                id = 7,
                type = ShiftRequestsHelper.translateRequestTypeLabel(context, "Koulutus"),
                dateFrom = today.minusDays(36),
                dateTo = today.minusDays(36),
                timeFromText = "08:00",
                timeToText = "16:00",
                info = "",
                statusCode = 50,
                statusDescription = str(context, R.string.req_status_approved),
                belongsToSeries = false,
                approvedBy = "esimies@organisaatio.fi",
                approvedDateMs = anchorMs - 86_400_000L * 42
            )
        ).filter { it.id !in deletedIds && it.id !in customIds }

        return (defaults + customList).sortedBy { it.dateFrom ?: LocalDate.MAX }
    }

    fun buildDemoRequestFormState(
        context: Context,
        requestId: Int?,
        preselectedDate: LocalDate?,
        preselectedTypeId: Int?
    ): RequestFormState {
        val types = getDemoRequestTypes(context)
        val existing = requestId?.takeIf { it > 0 }?.let { id ->
            generateDemoRequests(context).firstOrNull { it.id == id }
        }
        val isEdit = existing != null
        val selectedType = when {
            existing != null -> types.firstOrNull { it.label.equals(existing.type, ignoreCase = true) }?.id ?: 1
            preselectedTypeId != null && types.any { it.id == preselectedTypeId } -> preselectedTypeId
            else -> types.first().id
        }
        val df = existing?.dateFrom ?: preselectedDate ?: LocalDate.now().plusDays(1)
        val dt = existing?.dateTo ?: df
        val isFullDay = existing == null || (existing.timeFromText.isBlank() && existing.timeToText.isBlank())
        val statusCode = existing?.statusCode ?: 10
        return RequestFormState(
            actionUrl = "",
            hiddenFields = emptyMap(),
            rowId = existing?.id ?: 0,
            statusCode = statusCode,
            statusText = resolveDemoStatusDescription(context, statusCode),
            requestTypes = types,
            selectedTypeId = selectedType,
            isTypeReadOnly = false,
            isFullDay = isFullDay,
            showFullDaySwitch = true,
            isFullDayOnly = false,
            isOneDayOnly = false,
            isDateToReadOnly = false,
            isTimeFromReadOnly = false,
            isTimeToReadOnly = false,
            dateFromText = df.format(FMT_FULL_DATE),
            timeFromText = existing?.timeFromText?.ifBlank { "07:00" } ?: "07:00",
            dateToText = dt.format(FMT_FULL_DATE),
            timeToText = existing?.timeToText?.ifBlank { "15:00" } ?: "15:00",
            infoText = existing?.info.orEmpty(),
            setupMessage = str(context, R.string.demo_req_setup_note),
            paymentLockMessage = "",
            canSave = true,
            canDelete = isEdit
        )
    }

    fun saveDemoRequest(
        context: Context,
        existingId: Int,
        typeId: Int,
        isFullDay: Boolean,
        dateFrom: LocalDate,
        timeFrom: String,
        dateTo: LocalDate,
        timeTo: String,
        info: String
    ): PersonRequestItem {
        val prefs = context.numeronPrefs()
        val arr = try {
            JSONArray(prefs.getString(KEY_DEMO_CUSTOM_REQUESTS, "[]") ?: "[]")
        } catch (_: Exception) {
            JSONArray()
        }
        val nowMs = System.currentTimeMillis()
        val seq = prefs.getInt(KEY_DEMO_REQ_SEQ, 0) + 1
        val assignedId = if (existingId > 0) {
            existingId
        } else {
            var maxId = 1000
            for (i in 0 until arr.length()) {
                val oid = arr.optJSONObject(i)?.optInt("id", 0) ?: 0
                if (oid > maxId) maxId = oid
            }
            maxId + 1
        }
        val targetStatus = if (seq % 3 == 0) 80 else 50
        val decisionAtMs = nowMs + DEMO_REQUEST_DECISION_DELAY_MS
        val newObj = JSONObject().apply {
            put("id", assignedId)
            put("typeId", typeId)
            put("dateFrom", dateFrom.toString())
            put("dateTo", dateTo.toString())
            put("timeFrom", if (isFullDay) "" else timeFrom)
            put("timeTo", if (isFullDay) "" else timeTo)
            put("info", info)
            put("statusCode", 10)
            put("targetStatusCode", targetStatus)
            put("decisionAtMs", decisionAtMs)
            put("approvedDateMs", 0L)
            put("notified", false)
        }
        val updatedArr = JSONArray()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optInt("id", 0) != assignedId) {
                updatedArr.put(obj)
            }
        }
        updatedArr.put(newObj)

        val deletedSet = prefs.getStringSet(KEY_DEMO_DELETED_REQUESTS, emptySet())?.toMutableSet() ?: mutableSetOf()
        deletedSet.remove(assignedId.toString())

        prefs.edit()
            .putInt(KEY_DEMO_REQ_SEQ, seq)
            .putString(KEY_DEMO_CUSTOM_REQUESTS, updatedArr.toString())
            .putStringSet(KEY_DEMO_DELETED_REQUESTS, deletedSet)
            .apply()

        bumpDemoRequestsRevision(context)
        ShiftReminderReceiver.scheduleDemoRequestDecisionAlarm(context, assignedId, decisionAtMs)
        return demoRequestFromJson(context, newObj) ?: PersonRequestItem(
            id = assignedId,
            type = resolveDemoRequestTypeLabel(context, typeId),
            dateFrom = dateFrom,
            dateTo = dateTo,
            timeFromText = if (isFullDay) "" else timeFrom,
            timeToText = if (isFullDay) "" else timeTo,
            info = info,
            statusCode = 10,
            statusDescription = resolveDemoStatusDescription(context, 10),
            belongsToSeries = false,
            approvedBy = "",
            approvedDateMs = null
        )
    }

    fun deleteDemoRequest(context: Context, requestId: Int): Boolean {
        if (requestId <= 0) return false
        val prefs = context.numeronPrefs()
        val arr = try {
            JSONArray(prefs.getString(KEY_DEMO_CUSTOM_REQUESTS, "[]") ?: "[]")
        } catch (_: Exception) {
            JSONArray()
        }
        val kept = JSONArray()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optInt("id", 0) != requestId) {
                kept.put(obj)
            }
        }
        val deletedSet = prefs.getStringSet(KEY_DEMO_DELETED_REQUESTS, emptySet())?.toMutableSet() ?: mutableSetOf()
        deletedSet.add(requestId.toString())
        prefs.edit()
            .putString(KEY_DEMO_CUSTOM_REQUESTS, kept.toString())
            .putStringSet(KEY_DEMO_DELETED_REQUESTS, deletedSet)
            .apply()
        bumpDemoRequestsRevision(context)
        ShiftReminderReceiver.cancelDemoRequestDecisionAlarm(context, requestId)
        return true
    }

    fun processPendingDemoRequestDecision(context: Context, requestId: Int): PersonRequestItem? {
        if (requestId <= 0 || !isDemoEnabled(context)) return null
        val prefs = context.numeronPrefs()
        val raw = prefs.getString(KEY_DEMO_CUSTOM_REQUESTS, null) ?: return null
        val arr = try { JSONArray(raw) } catch (_: Exception) { return null }
        val nowMs = System.currentTimeMillis()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optInt("id", 0) != requestId) continue
            if (obj.optBoolean("notified", false)) return null
            val target = obj.optInt("targetStatusCode", 50)
            obj.put("statusCode", target)
            obj.put("approvedDateMs", nowMs)
            obj.put("notified", true)
            val shouldApplyCal = target == 50 && !obj.optBoolean("calendarApplied", false)
            if (shouldApplyCal) {
                obj.put("calendarApplied", true)
            }
            prefs.edit().putString(KEY_DEMO_CUSTOM_REQUESTS, arr.toString()).apply()
            bumpDemoRequestsRevision(context)
            val item = demoRequestFromJson(context, obj)
            if (shouldApplyCal && item != null) {
                applyApprovedDemoRequestToCalendar(context, item, obj.optInt("typeId", 1))
            }
            return item
        }
        return null
    }

    private fun readDemoStampEntries(context: Context): MutableList<Triple<LocalDate, LocalTime, Boolean>> {
        val prefs = context.numeronPrefs()
        val defaultHist = defaultDemoStampHistory(context)
        val rawHist = prefs.getString(PrefKeys.DEMO_STAMP_HISTORY, defaultHist) ?: defaultHist
        val out = mutableListOf<Triple<LocalDate, LocalTime, Boolean>>()
        rawHist.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { line ->
                val parts = line.split("|").map { it.trim() }
                if (parts.size < 3) return@forEach
                val d = try { LocalDate.parse(parts[0], FMT_FULL_DATE) } catch (_: Exception) { null } ?: return@forEach
                val t = try { LocalTime.parse(parts[1], FMT_TIME) } catch (_: Exception) { null } ?: return@forEach
                val isIn = parts[2].equals("IN", true) || parts[2].equals("Sisään", true)
                out.add(Triple(d, t, isIn))
            }
        return out
    }

    private fun writeDemoStampEntries(context: Context, entries: List<Triple<LocalDate, LocalTime, Boolean>>) {
        val sorted = entries
            .sortedByDescending { LocalDateTime.of(it.first, it.second) }
            .take(MAX_DEMO_HISTORY_ROWS)
        val raw = sorted.joinToString("\n") { (d, t, isIn) ->
            "${d.format(FMT_FULL_DATE)} | ${t.format(FMT_TIME)} | ${if (isIn) "IN" else "OUT"}"
        }
        val latestIn = sorted.firstOrNull()?.third ?: false
        context.numeronPrefs()
            .edit()
            .putString(PrefKeys.DEMO_STAMP_HISTORY, raw)
            .putBoolean(PrefKeys.DEMO_STAMPED_IN, latestIn)
            .apply()
    }

    fun getDemoStampHistoryRows(context: Context): List<StampHistoryRow> {
        val today = LocalDate.now()
        return readDemoStampEntries(context).mapIndexed { idx, (d, t, isIn) ->
            val dayDisplay = if (d == today) str(context, R.string.ui_0f2d125f) else d.format(ShiftDomainUtils.FMT_DATE_SINGLE)
            val dirLabel = str(context, if (isIn) R.string.stamp_dir_in else R.string.stamp_dir_out)
            StampHistoryRow(
                rowId = (idx + 1).toString(),
                dayText = dayDisplay,
                timeText = t.format(FMT_TIME),
                directionText = dirLabel,
                isIn = isIn,
                typeText = ""
            )
        }
    }

    fun buildDemoStampEditPanelState(context: Context, stampId: Long): StampEditPanelState {
        val entries = readDemoStampEntries(context)
        val idx = (stampId - 1L).toInt()
        val existing = if (stampId > 0L && idx in entries.indices) entries[idx] else null
        val isInNext = !context.numeronPrefs()
            .getBoolean(PrefKeys.DEMO_STAMPED_IN, false)
        val dir = existing?.let { if (it.third) "IN" else "OUT" } ?: if (isInNext) "IN" else "OUT"
        val date = existing?.first ?: LocalDate.now()
        val time = existing?.second ?: LocalTime.now().withSecond(0).withNano(0)
        val summary = existing?.let {
            val dirLabel = str(context, if (it.third) R.string.stamp_dir_in else R.string.stamp_dir_out)
            "${it.first.format(FMT_FULL_DATE)} ${it.second.format(FMT_TIME)} • $dirLabel"
        }.orEmpty()
        return StampEditPanelState(
            stampId = if (existing != null) stampId else 0L,
            currentSummary = summary,
            direction = dir,
            reasonCodes = listOf(
                StampReasonCode(0, str(context, R.string.ui_079a731b)),
                StampReasonCode(7, str(context, R.string.ui_3ad5a658))
            ),
            selectedReasonCodeId = 0,
            dateText = date.format(FMT_FULL_DATE),
            isDateLocked = false,
            timeText = time.format(FMT_TIME),
            commentText = "",
            timeWindowHint = str(context, R.string.demo_stamp_hint),
            canDelete = existing != null,
            verificationToken = ""
        )
    }

    fun saveDemoEditedOrMissingStamp(
        context: Context,
        stampId: Long,
        direction: String,
        date: LocalDate,
        time: LocalTime
    ) {
        val entries = readDemoStampEntries(context)
        val isIn = !direction.equals("OUT", ignoreCase = true)
        val idx = (stampId - 1L).toInt()
        if (stampId > 0L && idx in entries.indices) {
            entries[idx] = Triple(date, time, isIn)
        } else {
            entries.add(0, Triple(date, time, isIn))
        }
        writeDemoStampEntries(context, entries)
    }

    fun deleteDemoStamp(context: Context, stampId: Long) {
        val entries = readDemoStampEntries(context)
        val idx = (stampId - 1L).toInt()
        if (stampId > 0L && idx in entries.indices) {
            entries.removeAt(idx)
            writeDemoStampEntries(context, entries)
        }
    }

    fun generateDemoBulletins(context: Context): List<BulletinItem> {
        val today = resolveDemoAnchorDate(context)
        val futureRange = ShiftDomainUtils.resolvePeriodRange(context, today.plusDays(42))
        val deadlineDate = today.plusDays(5)
        val rangeStr = "${futureRange.start.dayOfMonth}.${futureRange.start.monthValue}.-${futureRange.end.dayOfMonth}.${futureRange.end.monthValue}.${futureRange.end.year}"
        val dlStr = "${deadlineDate.dayOfMonth}.${deadlineDate.monthValue}.${deadlineDate.year}"
        return listOf(
            BulletinItem(
                title = str(context, R.string.ui_bf7c0a81),
                dateText = today.minusDays(1).format(FMT_FULL_DATE),
                htmlBody = str(context, R.string.demo_bulletin_req_html, rangeStr, dlStr)
            ),
            BulletinItem(
                title = str(context, R.string.demo_bulletin_tips_1_title),
                dateText = today.minusDays(2).format(FMT_FULL_DATE),
                htmlBody = str(context, R.string.demo_bulletin_tips_1_html)
            ),
            BulletinItem(
                title = str(context, R.string.demo_bulletin_tips_2_title),
                dateText = today.minusDays(4).format(FMT_FULL_DATE),
                htmlBody = str(context, R.string.demo_bulletin_tips_2_html)
            )
        )
    }

    fun clearDemoDataOnExit(context: Context, onCleared: (() -> Unit)? = null) {
        val appCtx = context.applicationContext
        ShiftReminderScheduler.cancelAllShiftReminders(appCtx)
        CalendarSyncHelper.clearCachedShifts(appCtx)
        clearDemoHistoryMemoryCache()
        NativeBulletinsSheet.clearDemoState()
        AppAnnouncementsHelper.clearDemoState()
        HolidayMedalHelper.invalidateCache()
        DayNotesManager.clearDemoData(appCtx)
        ShiftAllowanceHelper.clearDemoSalarySettings(appCtx)
        val prefs = appCtx.numeronPrefs()
        try {
            ShiftReminderReceiver.cancelDemoRequestDecisionAlarm(appCtx, 2)
            val rawReqs = prefs.getString(KEY_DEMO_CUSTOM_REQUESTS, null)
            if (!rawReqs.isNullOrBlank()) {
                val arr = JSONArray(rawReqs)
                for (i in 0 until arr.length()) {
                    val rid = arr.optJSONObject(i)?.optInt("id", 0) ?: 0
                    if (rid > 0) ShiftReminderReceiver.cancelDemoRequestDecisionAlarm(appCtx, rid)
                }
            }
            val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(ShiftReminderReceiver.NOTIF_ID_REMINDER_IN)
            nm?.cancel(ShiftReminderReceiver.NOTIF_ID_REMINDER_OUT)
            ShiftReminderReceiver.cancelLivePillUpdateAlarm(appCtx, ShiftReminderReceiver.NOTIF_ID_REMINDER_IN)
            ShiftReminderReceiver.cancelLivePillUpdateAlarm(appCtx, ShiftReminderReceiver.NOTIF_ID_REMINDER_OUT)
        } catch (_: Exception) {
        }
        prefs.edit()
            .remove(PrefKeys.LAST_CALENDAR_SYNC_MS)
            .remove(PrefKeys.SCHEDULED_ALARM_REQ_CODES)
            .remove(PrefKeys.SCHEDULED_GUARD_REQ_CODES)
            .remove("next_reminder_ms")
            .remove("next_reminder_label")
            .remove(PrefKeys.DEMO_STAMPED_IN)
            .remove(PrefKeys.DEMO_STAMP_HISTORY)
            .remove(PrefKeys.DEMO_SHIFT_VARIANT)
            .remove(KEY_DEMO_HISTORY_SEED)
            .remove(KEY_DEMO_CUSTOM_REQUESTS)
            .remove(KEY_DEMO_DELETED_REQUESTS)
            .remove(KEY_DEMO_REQ_SEQ)
            .remove(KEY_DEMO_SHIFT_OVERRIDES)
            .remove(KEY_DEMO_HIGHLIGHT_OTHER)
            .remove(KEY_DEMO_HOME_UNIT)
            .remove(KEY_DEMO_SESSION_START_MS)
            .remove(KEY_DEMO_WELCOME_DISMISSED)
            .remove(KEY_DEMO_INITIAL_NOTIF_POSTED)
            .remove(KEY_DEMO_SHIFT_REMINDERS)
            .remove(KEY_DEMO_REQUESTS_REV)
            .remove(KEY_DEMO_EXTRAS_SEED_VERSION)
            .remove(KEY_DEMO_EXTRAS_SEED_DATE)
            .remove(PrefKeys.DEMO_UNIT_COMMUTE_KM_JSON)
            .remove("demo_unit_merge_map_json")
            .remove("demo_${PrefKeys.REQUEST_TEMPLATES_JSON}")
            .apply()
        AppCoroutines.launchIo {
            try {
                appCtx.cacheDir?.listFiles()?.forEach { f ->
                    if (f.isFile && (f.name.endsWith(".json") || f.name.endsWith(".tmp"))) {
                        try { f.delete() } catch (_: Exception) {}
                    }
                }
            } catch (_: Exception) {
            }
            try {
                NumeronCacheStore.clearMemoryCaches()
                NumeronApiClient.clearStampPanelCaches(appCtx)
                NumeronRequestsApi.clearFormTemplateCache(appCtx)
            } catch (_: Exception) {
            }
            try {
                CalendarChangeTracker.clearChanges(appCtx)
            } catch (_: Exception) {
            }
            try {
                val calId = CalendarSyncHelper.getTargetCalendarId(appCtx)
                if (calId != null) {
                    CalendarSyncHelper.deleteDemoSyncedEvents(appCtx, calId)
                }
            } catch (_: Exception) {
            }
            try {
                ShiftWidgetProvider.updateAllWidgets(appCtx)
            } catch (_: Exception) {
            }
            if (onCleared != null) {
                withContext(Dispatchers.Main) {
                    onCleared.invoke()
                }
            }
        }
    }
}
