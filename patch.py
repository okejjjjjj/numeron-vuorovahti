#!/usr/bin/env python3
# Numeron Vuorovahti - Demotilan kokeilijakohtainen 1–2 vuoden satunnaishistoria vuosikoostetta varten (patch.py)
#
# 1. DemoModeHelper.kt:
#    - Arpoo jokaiselle demokokeilijalle (ja uudelle demokerralle) oman pysyvän `demo_history_seed`-siemenluvun,
#      jonka pohjalta generoidaan uskottava 1–2 vuoden työvuorohistoria (edellisen vuoden tammikuusta
#      nykyhetkeen -13 pv) nykyisen käsikirjoitetun lähijakson (`-12..+27` pv) taakse.
#    - Sisältää 4 profiilipainotusta (aamuvirkku, iltavirkku, yökyöpeli, kiertävä/tasainen), realistiset
#      2–5 pv työputket ja 1–3 pv vapaaputket, yöputkien jälkeiset lepovapaat, satunnaiset <11 h
#      ilta–aamu-käännöt, talvi- ja kesälomat, sairauslomapätkät sekä 2–4 toimipistettä.
#    - Välimuistittaa generoidun historian muistiin avaimella `(seed, today, en)` suorituskyvyn takaamiseksi
#      ja nollaa välimuistin kielenvaihdossa sekä demotilasta poistuttaessa.
#    - Alustaa demotilaan valmiiksi realistiset työmatkakilometrit (`demo_unit_commute_km_json`, FI & EN)
#      vuosikoosteen työmatkaosiota ja Suomen karttaa varten.
#    - Rajaa `defaultDemoStampHistory`-leimaushistorian viimeiseen 14 päivään, jotta leimauslista pysyy siistinä.
# 2. NativeShiftsSearchSheet.kt:
#    - Nostaa demotilan kalenterihaun kuukausi-ikkunan `-6L..5L` -> `-24L..5L`.
# 3. NumeronCacheStore.kt:
#    - Tunnistaa myös englanninkieliset lomat ja sairauslomat (`sick`, `annual leave`, `vacation`)
#      `buildMonthDisplayFromCachedShifts`-metodissa, jotta englanninkielinen demokalenteri ja
#      vuosikooste luokittelevat ne oikein.
# 4. values/strings.xml & values-fi/strings.xml:
#    - Lisää kaksi lisätoimipistettä demotilaan (`demo_extra_unit_1`, `demo_extra_unit_2`).
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path


def find_repo_root() -> Path | None:
    for c in [Path("."), Path("numeron-vuorovahti-2-with-light-theme")]:
        if (c / "app/src/main/java/fi/numeron/vuorovahti").is_dir():
            return c
    for p in Path(".").rglob("MainActivity.kt"):
        if ".git" not in p.parts and "build" not in p.parts:
            for parent in p.parents:
                if (parent / "app/src/main/AndroidManifest.xml").exists():
                    return parent
    return None


def read_text_keep_nl(path: Path) -> tuple[str, str]:
    raw = path.read_bytes().decode("utf-8")
    nl = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), nl


def write_text_keep_nl(path: Path, content: str, nl: str) -> None:
    out = content.replace("\r\n", "\n")
    if nl == "\r\n":
        out = out.replace("\n", "\r\n")
    path.write_bytes(out.encode("utf-8"))


DEMO_HISTORY_METHODS_KT = r'''    private const val KEY_DEMO_HISTORY_SEED = "demo_history_seed"
    private val demoHistoryLock = Any()
    private var cachedDemoHistoryKey: String? = null
    private var cachedDemoHistoryShifts: List<WorkShift>? = null

    private fun clearDemoHistoryMemoryCache() {
        synchronized(demoHistoryLock) {
            cachedDemoHistoryKey = null
            cachedDemoHistoryShifts = null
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
        if (!prefs.getString("demo_unit_commute_km_json", "").isNullOrBlank()) return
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
        prefs.edit().putString("demo_unit_commute_km_json", obj.toString()).apply()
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
'''

EN_STRINGS = [
    ("demo_extra_unit_1", "Service Home Koivula"),
    ("demo_extra_unit_2", "Rehab Ward Kuusi"),
]

FI_STRINGS = [
    ("demo_extra_unit_1", "Palvelutalo Koivula"),
    ("demo_extra_unit_2", "Kuntoutusosasto Kuusi"),
]


def patch_strings_xml(path: Path, entries: list[tuple[str, str]], label: str) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    to_append = []
    for k, v in entries:
        line = f'    <string name="{k}">{v}</string>'
        pat = re.compile(rf'^[ \t]*<string name="{re.escape(k)}"[^>]*>.*?</string>[ \t]*$', re.MULTILINE | re.DOTALL)
        if pat.search(text):
            text = pat.sub(lambda _m, rep=line: rep, text, count=1)
        else:
            to_append.append(line + "\n")
    if to_append:
        if "</resources>" not in text:
            print(f"  [VIRHE] </resources> ei löytynyt: {label}")
            return False
        text = text.replace("</resources>", "".join(to_append) + "</resources>", 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {label}")
        return True
    print(f"  [OK - jo sovellettu] {label}")
    return False


def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if "KEY_DEMO_HISTORY_SEED" in text and "getOrGenerateDemoHistoryShifts(" in text:
        print("  [OK - jo sovellettu] DemoModeHelper.kt")
        return False

    # 1. Import java.util.Random
    if "import java.util.Random" not in text:
        anchor_imp = "import java.util.UUID\n"
        if anchor_imp not in text:
            print("  [VIRHE] import java.util.UUID ei löytynyt: DemoModeHelper.kt")
            return False
        text = text.replace(anchor_imp, anchor_imp + "import java.util.Random\n", 1)

    # 2. Clear history cache in invalidateLanguageCache()
    old_inv = """    fun invalidateLanguageCache() {
        cachedAppLanguage = null
    }"""
    new_inv = """    fun invalidateLanguageCache() {
        cachedAppLanguage = null
        clearDemoHistoryMemoryCache()
    }"""
    if old_inv not in text:
        print("  [VIRHE] invalidateLanguageCache-ankkuria ei löytynyt: DemoModeHelper.kt")
        return False
    text = text.replace(old_inv, new_inv, 1)

    # 3. Insert history generator methods right before generateDemoWorkShifts
    anchor_gen = "    fun generateDemoWorkShifts(context: Context): List<WorkShift> {"
    if anchor_gen not in text:
        print("  [VIRHE] generateDemoWorkShifts-ankkuria ei löytynyt: DemoModeHelper.kt")
        return False
    text = text.replace(anchor_gen, DEMO_HISTORY_METHODS_KT + "\n" + anchor_gen, 1)

    # 4. Combine generated 1–2 year history with scripted near-term window
    old_ret = "        return applyDemoShiftOverrides(context, baseList, shiftTitle, unitName)"
    new_ret = """        val historyList = getOrGenerateDemoHistoryShifts(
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
        val combinedList = ArrayList<WorkShift>(historyList.size + baseList.size).apply {
            addAll(historyList)
            addAll(baseList)
        }
        return applyDemoShiftOverrides(context, combinedList, shiftTitle, unitName)"""
    if old_ret not in text:
        print("  [VIRHE] applyDemoShiftOverrides return-ankkuria ei löytynyt: DemoModeHelper.kt")
        return False
    text = text.replace(old_ret, new_ret, 1)

    # 5. Keep defaultDemoStampHistory focused on recent 14 days
    old_stamp_hist = """        val pastWorks = generateBaseDemoWorkShifts(context)
            .filter { !it.isAllDayLeave && it.start.toLocalDate().isBefore(today) }
            .sortedByDescending { it.start }"""
    new_stamp_hist = """        val recentCutoff = today.minusDays(14)
        val pastWorks = generateBaseDemoWorkShifts(context)
            .filter {
                val d = it.start.toLocalDate()
                !it.isAllDayLeave && !d.isBefore(recentCutoff) && d.isBefore(today)
            }
            .sortedByDescending { it.start }"""
    if old_stamp_hist not in text:
        print("  [VIRHE] defaultDemoStampHistory-ankkuria ei löytynyt: DemoModeHelper.kt")
        return False
    text = text.replace(old_stamp_hist, new_stamp_hist, 1)

    # 6. Bump demo extras seed version & seed commute km for yearly report & map
    text = text.replace(
        "private const val CURRENT_DEMO_EXTRAS_SEED_VERSION = 1",
        "private const val CURRENT_DEMO_EXTRAS_SEED_VERSION = 2",
        1,
    )
    old_seed_end = """        prefs.edit()
            .putInt(KEY_DEMO_EXTRAS_SEED_VERSION, CURRENT_DEMO_EXTRAS_SEED_VERSION)
            .putString(KEY_DEMO_EXTRAS_SEED_DATE, today.toString())
            .apply()"""
    new_seed_end = """        seedDemoCommuteKmIfNeeded(context, getOrCreateDemoHistorySeed(context))

        prefs.edit()
            .putInt(KEY_DEMO_EXTRAS_SEED_VERSION, CURRENT_DEMO_EXTRAS_SEED_VERSION)
            .putString(KEY_DEMO_EXTRAS_SEED_DATE, today.toString())
            .apply()"""
    if old_seed_end not in text:
        print("  [VIRHE] seedDemoExtrasIfNeeded-ankkuria ei löytynyt: DemoModeHelper.kt")
        return False
    text = text.replace(old_seed_end, new_seed_end, 1)

    # 7. Clear seed & memory cache on demo exit
    old_exit_clear = '            .remove("demo_shift_variant")'
    new_exit_clear = '            .remove("demo_shift_variant")\n            .remove(KEY_DEMO_HISTORY_SEED)'
    if old_exit_clear not in text:
        print("  [VIRHE] clearDemoDataOnExit demo_shift_variant-ankkuria ei löytynyt: DemoModeHelper.kt")
        return False
    text = text.replace(old_exit_clear, new_exit_clear, 1)

    old_exit_start = "        NativeBulletinsSheet.clearDemoState()"
    new_exit_start = "        clearDemoHistoryMemoryCache()\n        NativeBulletinsSheet.clearDemoState()"
    if old_exit_start in text:
        text = text.replace(old_exit_start, new_exit_start, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt")
        return True
    return False


def patch_search_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "for (mOff in -6L..5L)" in text:
        text = text.replace("for (mOff in -6L..5L)", "for (mOff in -24L..5L)", 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsSearchSheet.kt")
        return True
    print("  [OK - jo sovellettu] NativeShiftsSearchSheet.kt")
    return False


def patch_cache_store(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    old_kind = """                val kind = when {
                    shift.title.contains("sairaus", true) || shift.title.contains("hoitovapaa", true) -> "sick"
                    shift.title.contains("loma", true) || shift.title.contains("säästövapaa", true) -> "vacation"
                    else -> "other"
                }"""
    new_kind = """                val kind = when {
                    shift.title.contains("sairaus", true) || shift.title.contains("hoitovapaa", true) || shift.title.contains("sick", true) -> "sick"
                    shift.title.contains("loma", true) || shift.title.contains("säästövapaa", true) || shift.title.contains("annual leave", true) || shift.title.contains("vacation", true) -> "vacation"
                    else -> "other"
                }"""
    if old_kind in text:
        text = text.replace(old_kind, new_kind, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronCacheStore.kt")
        return True
    print("  [OK - jo sovellettu] NumeronCacheStore.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    res = root / "app/src/main/res"
    changed = 0

    for rel, entries in [
        ("values/strings.xml", EN_STRINGS),
        ("values-fi/strings.xml", FI_STRINGS),
    ]:
        p = res / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(p, entries, rel):
            changed += 1

    for fname, fn in [
        ("DemoModeHelper.kt", patch_demo_mode_helper),
        ("NativeShiftsSearchSheet.kt", patch_search_sheet),
        ("NumeronCacheStore.kt", patch_cache_store),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
