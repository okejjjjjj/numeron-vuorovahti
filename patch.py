#!/usr/bin/env python3
# Numeron Vuorovahti - Bugikorjaukset, optimoinnit, turhan koodin ja toiston poisto (patch.py)
#
# 1. Bugit & varmuus:
#    - MainActivity.kt: ajaa asetusten tallennuksen taustatehtävät AppCoroutines.launchIo-skoopissa
#      ennen mahdollista recreate()-kutsua ja palaa heti onSaved:sta jos teema vaihtui
#    - NativeShiftsView.kt: poistaa tupla-SharedPreferences-haun ja siirtää saldolaskennan IO-säikeeseen
#      openTargetFromRequest()-polussa kun päivä ladataan levyltä
#
# 2. Optimoinnit:
#    - DemoModeHelper.kt: DemoModeHelper.str() käyttää suoraan context.resources-oliota jos locale täsmää
#      ja välimuistittaa lokalisoidun Resources-olion kielikohtaisesti (0 turhaa Configuration-allokaatiota)
#    - NumeronCacheStore.kt: poistaa päällekkäisen cacheIoLock-lukon (ShiftDomainUtils.writeFileAtomically on jo synkronoitu)
#
# 3. Turhan koodin poisto:
#    - Poistaa käyttämättömät `val en = DemoModeHelper.isEnglish(...)` -muuttujat
#    - Poistaa NativeStampView.kt:n turhan recordDemoStamp()-kääreen
#
# 4. Toiston poisto (duplikaatit):
#    - ShiftDomainUtils.kt: keskittää jaetut DateTimeFormatter-vakiot (FMT_TIME, FMT_TIME_H_MM,
#      FMT_DATE_PADDED, FMT_SHORT_DATE, FMT_DATE_SINGLE), regex-vakiot (MULTI_SPACE_REGEX, LEADING_NUMS_REGEX)
#      sekä parseStampRowDateTime() / parseStampRowEpochMs() -funktiot
#    - NativeStampShiftLogic.kt, ShiftReminderReceiver.kt & NativeStampView.kt: käyttävät keskitettyä
#      leimausrivin parsijaa (duplikaattikoodi ja regex-kopiot poistettu)
#    - UiStyleHelper.kt + NativeRequestsFormSheet.kt & NativeStampFormSheet.kt: keskittää lomakkeiden
#      merkkilaskurin (UiStyleHelper.attachCharCounter) ja siirtää tekstin strings.xml:ään (chars_left)
#    - Siirtää loput turvalliset staattiset `if (en)`-tekstit QuickStampActivity.kt-, NumeronApiClient.kt-,
#      NumeronRequestsApi.kt-, ShiftReminderReceiver.kt-, ShiftWidgetProvider.kt- ja MainActivity.kt-tiedostoista
#      res/values/strings.xml & res/values-fi/strings.xml -resursseihin
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import hashlib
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


def write_if_changed(path: Path, content: str, nl: str = "\n") -> bool:
    if path.exists():
        cur, existing_nl = read_text_keep_nl(path)
        if cur == content.replace("\r\n", "\n"):
            return False
        nl = existing_nl
    path.parent.mkdir(parents=True, exist_ok=True)
    write_text_keep_nl(path, content, nl)
    return True


def ensure_import_exact(text: str, import_line: str) -> str:
    if re.search(r"^" + re.escape(import_line) + r"\s*$", text, flags=re.MULTILINE):
        return text
    matches = list(re.finditer(r"^import [^\n]+$", text, flags=re.MULTILINE))
    if matches:
        last = matches[-1]
        return text[: last.end()] + "\n" + import_line + text[last.end() :]
    return import_line + "\n" + text


def remove_unused_imports(text: str, candidates: list[str]) -> str:
    body = "\n".join(
        l for l in text.splitlines()
        if not l.strip().startswith("import ") and not l.strip().startswith("package ")
    )
    for imp in candidates:
        sym = imp.split(".")[-1].strip()
        if not re.search(r"\b" + re.escape(sym) + r"\b", body):
            text = re.sub(r"^" + re.escape(imp) + r"\s*\n", "", text, flags=re.MULTILINE)
    return text


# 1. MainActivity.kt (recreate()-kilpatilanteen korjaus onSaved:ssa)
def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_apply_sig = """    private fun applyAppThemeColors() {
        val isLight = UiStyleHelper.isLight(this)
        if (lastAppliedThemeKey.isNotEmpty() && isLight != appliedLightTheme) {
            recreate()
            return
        }"""
    new_apply_sig = """    private fun applyAppThemeColors(): Boolean {
        val isLight = UiStyleHelper.isLight(this)
        if (lastAppliedThemeKey.isNotEmpty() && isLight != appliedLightTheme) {
            recreate()
            return true
        }"""

    if "private fun applyAppThemeColors(): Boolean {" not in text and old_apply_sig in text:
        text = text.replace(old_apply_sig, new_apply_sig, 1)
        old_apply_end = """        nativeStampView?.applyThemeColors()
        nativeShiftsView?.applyThemeColors()
        nativeRequestsView?.applyThemeColors()
    }"""
        new_apply_end = """        nativeStampView?.applyThemeColors()
        nativeShiftsView?.applyThemeColors()
        nativeRequestsView?.applyThemeColors()
        return false
    }"""
        if old_apply_end in text:
            text = text.replace(old_apply_end, new_apply_end, 1)

    old_on_saved = """                onSaved = {
                    applyAppThemeColors()
                    navigateToTab(currentTab)
                    requestNeededPermissionsForSettings()
                    scope.launch(Dispatchers.IO) {
                        CalendarSyncHelper.scheduleShiftReminders(this@MainActivity)
                        ShiftReminderReceiver.ensureBackgroundSyncScheduled(this@MainActivity)
                        ShiftWidgetProvider.updateAllWidgets(this@MainActivity)
                        QuickStampTileService.requestTileUpdate(this@MainActivity)
                    }
                }"""

    new_on_saved = """                onSaved = {
                    val appCtx = applicationContext
                    AppCoroutines.launchIo {
                        CalendarSyncHelper.scheduleShiftReminders(appCtx)
                        ShiftReminderReceiver.ensureBackgroundSyncScheduled(appCtx)
                        ShiftWidgetProvider.updateAllWidgets(appCtx)
                        QuickStampTileService.requestTileUpdate(appCtx)
                    }
                    if (applyAppThemeColors()) {
                        return@showSettingsDialog
                    }
                    navigateToTab(currentTab)
                    requestNeededPermissionsForSettings()
                }"""

    if "if (applyAppThemeColors()) {" not in text and old_on_saved in text:
        text = text.replace(old_on_saved, new_on_saved, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt: recreate()-turvallinen taustapäivitys onSaved:ssa")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


# 2. DemoModeHelper.kt (Resources-välimuisti + pikapolku str()-metodissa)
def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import android.content.res.Resources")

    old_str = """    fun str(context: Context, @StringRes resId: Int, vararg formatArgs: Any): String {
        val targetLocale = if (isEnglish(context)) Locale.ENGLISH else Locale("fi")
        val cfg = Configuration(context.resources.configuration)
        cfg.setLocale(targetLocale)
        val localizedRes = context.createConfigurationContext(cfg).resources
        return if (formatArgs.isEmpty()) {
            localizedRes.getString(resId)
        } else {
            localizedRes.getString(resId, *formatArgs)
        }
    }"""

    new_str = """    @Volatile
    private var cachedEnResources: Resources? = null
    @Volatile
    private var cachedFiResources: Resources? = null

    private fun getLocalizedResources(context: Context, en: Boolean): Resources {
        val locales = context.resources.configuration.locales
        val currentLang = if (!locales.isEmpty) locales.get(0)?.language else null
        val currentIsEn = currentLang != null && !currentLang.equals("fi", ignoreCase = true)
        if (currentIsEn == en) {
            return context.resources
        }
        val cached = if (en) cachedEnResources else cachedFiResources
        if (cached != null) return cached
        val appCtx = context.applicationContext
        val cfg = Configuration(appCtx.resources.configuration)
        cfg.setLocale(if (en) Locale.ENGLISH else Locale("fi"))
        val created = appCtx.createConfigurationContext(cfg).resources
        if (en) cachedEnResources = created else cachedFiResources = created
        return created
    }

    fun str(context: Context, @StringRes resId: Int, vararg formatArgs: Any): String {
        val localizedRes = getLocalizedResources(context, isEnglish(context))
        return if (formatArgs.isEmpty()) {
            localizedRes.getString(resId)
        } else {
            localizedRes.getString(resId, *formatArgs)
        }
    }"""

    if "private fun getLocalizedResources(" not in text and old_str in text:
        text = text.replace(old_str, new_str, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt: välimuistitettu str()-resurssihaku")
        return True
    print("  [OK - jo sovellettu] DemoModeHelper.kt")
    return False


# 3. NumeronCacheStore.kt (poista päällekkäinen cacheIoLock-lukko)
def patch_numeron_cache_store(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace("    private val cacheIoLock = Any()\n", "")
    old_wr = """    private fun writeFileAtomically(file: File, content: String) {
        synchronized(cacheIoLock) {
            ShiftDomainUtils.writeFileAtomically(file, content)
        }
    }"""
    new_wr = """    private fun writeFileAtomically(file: File, content: String) {
        ShiftDomainUtils.writeFileAtomically(file, content)
    }"""
    if old_wr in text:
        text = text.replace(old_wr, new_wr, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronCacheStore.kt: poistettu päällekkäinen cacheIoLock")
        return True
    print("  [OK - jo sovellettu] NumeronCacheStore.kt")
    return False


# 4. ShiftDomainUtils.kt (keskitetyt formatterit, regex-vakiot & parseStampRowDateTime/EpochMs)
def patch_shift_domain_utils(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import java.time.format.DateTimeFormatter")

    old_regexes = """    private val LEADING_NUMS_REGEX = Regex("^\\\\d+\\\\s*")
    private val NON_ALNUM_REGEX = Regex("[^a-zåäö0-9]+")
    private val MULTI_SPACE_REGEX = Regex("\\\\s+")"""

    new_regexes = """    val FMT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    val FMT_TIME_H_MM: DateTimeFormatter = DateTimeFormatter.ofPattern("H:mm")
    val FMT_DATE_PADDED: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")
    val FMT_SHORT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d.M.")
    val FMT_DATE_SINGLE: DateTimeFormatter = DateTimeFormatter.ofPattern("d.M.yyyy")

    val LEADING_NUMS_REGEX = Regex("^\\\\d+\\\\s*")
    private val NON_ALNUM_REGEX = Regex("[^a-zåäö0-9]+")
    val MULTI_SPACE_REGEX = Regex("\\\\s+")
    private val STAMP_TIME_REGEX = Regex("(\\\\d{1,2}):(\\\\d{2})")
    private val STAMP_DATE_DMY_REGEX = Regex("(\\\\d{1,2})\\\\.(\\\\d{1,2})\\\\.(\\\\d{4})")"""

    if "val FMT_TIME: DateTimeFormatter" not in text and old_regexes in text:
        text = text.replace(old_regexes, new_regexes, 1)

    old_norm_fn = "    fun normalizeRequestFilter(filter: String): String = when (filter) {"
    parse_stamp_fns = """    fun parseStampRowDateTime(row: StampHistoryRow): LocalDateTime? {
        val timeMatch = STAMP_TIME_REGEX.find(row.timeText.trim()) ?: return null
        val hh = timeMatch.groupValues[1].toIntOrNull() ?: return null
        val mm = timeMatch.groupValues[2].toIntOrNull() ?: return null
        val time = try {
            LocalTime.of(hh, mm)
        } catch (_: Exception) {
            return null
        }
        val dayClean = row.dayText.trim().lowercase()
        val today = LocalDate.now()
        val date = when {
            dayClean == "tänään" || dayClean == "today" || dayClean == "idag" -> today
            dayClean == "eilen" || dayClean == "yesterday" || dayClean == "igår" -> today.minusDays(1)
            else -> {
                val m = STAMP_DATE_DMY_REGEX.find(dayClean)
                if (m != null) {
                    try {
                        LocalDate.of(m.groupValues[3].toInt(), m.groupValues[2].toInt(), m.groupValues[1].toInt())
                    } catch (_: Exception) {
                        null
                    }
                } else {
                    null
                }
            }
        } ?: return null
        return LocalDateTime.of(date, time)
    }

    fun parseStampRowEpochMs(row: StampHistoryRow, zone: ZoneId = ZoneId.systemDefault()): Long? =
        parseStampRowDateTime(row)?.atZone(zone)?.toInstant()?.toEpochMilli()

"""
    if "fun parseStampRowDateTime(row: StampHistoryRow)" not in text and old_norm_fn in text:
        text = text.replace(old_norm_fn, parse_stamp_fns + old_norm_fn, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftDomainUtils.kt: keskitetyt formatterit, regexit & parseStampRowDateTime/EpochMs")
        return True
    print("  [OK - jo sovellettu] ShiftDomainUtils.kt")
    return False


# 5. Deduplicate parseStampRowDateTime & parseStampRowEpochMs + duplicate regexes
def patch_dedup_stamp_parsers(pkg: Path) -> int:
    changed = 0

    # 5a. NativeStampShiftLogic.kt
    nssl = pkg / "NativeStampShiftLogic.kt"
    text, nl = read_text_keep_nl(nssl)
    orig = text
    old_fn = """internal fun NativeStampView.parseStampRowDateTime(row: StampHistoryRow): LocalDateTime? {
    val timeMatch = NativeStampView.TIME_REGEX.find(row.timeText.trim()) ?: return null
    val hh = timeMatch.groupValues[1].toIntOrNull() ?: return null
    val mm = timeMatch.groupValues[2].toIntOrNull() ?: return null
    val time = try {
        LocalTime.of(hh, mm)
    } catch (_: Exception) {
        return null
    }

    val dayClean = row.dayText.trim().lowercase()
    val today = LocalDate.now()
    val date = when {
        dayClean == "tänään" || dayClean == "today" || dayClean == "idag" -> today
        dayClean == "eilen" || dayClean == "yesterday" || dayClean == "igår" -> today.minusDays(1)
        else -> {
            val m = NativeStampView.DATE_DMY_REGEX.find(dayClean)
            if (m != null) {
                try {
                    LocalDate.of(m.groupValues[3].toInt(), m.groupValues[2].toInt(), m.groupValues[1].toInt())
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }
        }
    } ?: return null

    return LocalDateTime.of(date, time)
}"""
    new_fn = """internal fun NativeStampView.parseStampRowDateTime(row: StampHistoryRow): LocalDateTime? =
    ShiftDomainUtils.parseStampRowDateTime(row)"""
    if old_fn in text:
        text = text.replace(old_fn, new_fn, 1)
    if text != orig:
        write_text_keep_nl(nssl, text, nl)
        print("  [PÄIVITETTY] NativeStampShiftLogic.kt: käyttää ShiftDomainUtils.parseStampRowDateTime()")
        changed += 1

    # 5b. NativeStampView.kt: poista nyt käyttämättömät TIME_REGEX, DATE_DMY_REGEX ja recordDemoStamp()-kääre
    nsv = pkg / "NativeStampView.kt"
    text, nl = read_text_keep_nl(nsv)
    orig = text
    text = text.replace('        internal val TIME_REGEX = Regex("(\\\\d{1,2}):(\\\\d{2})")\n', "")
    text = text.replace('        internal val DATE_DMY_REGEX = Regex("(\\\\d{1,2})\\\\.(\\\\d{1,2})\\\\.(\\\\d{4})")\n', "")
    text = text.replace("recordDemoStamp(wantIn)", "DemoModeHelper.recordDemoStamp(context, wantIn)")
    text = text.replace(
        """    private fun recordDemoStamp(wantIn: Boolean) {
        DemoModeHelper.recordDemoStamp(context, wantIn)
    }

""",
        "",
    )
    if text != orig:
        write_text_keep_nl(nsv, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt: poistettu duplikaattiregexit & recordDemoStamp()-kääre")
        changed += 1

    # 5c. ShiftReminderReceiver.kt: käyttää ShiftDomainUtils.parseStampRowEpochMs()
    srr = pkg / "ShiftReminderReceiver.kt"
    text, nl = read_text_keep_nl(srr)
    orig = text
    text = text.replace('        private val STAMP_TIME_REGEX = Regex("(\\\\d{1,2}):(\\\\d{2})")\n', "")
    text = text.replace('        private val STAMP_DATE_DMY_REGEX = Regex("(\\\\d{1,2})\\\\.(\\\\d{1,2})\\\\.(\\\\d{4})")\n', "")
    old_epoch = """        private fun parseStampRowEpochMs(row: StampHistoryRow): Long? {
            val timeMatch = STAMP_TIME_REGEX.find(row.timeText.trim()) ?: return null
            val hh = timeMatch.groupValues[1].toIntOrNull() ?: return null
            val mm = timeMatch.groupValues[2].toIntOrNull() ?: return null
            val time = try { LocalTime.of(hh, mm) } catch (_: Exception) { return null }
            val dayClean = row.dayText.trim().lowercase()
            val today = LocalDate.now()
            val date = when {
                dayClean == "tänään" || dayClean == "today" || dayClean == "idag" -> today
                dayClean == "eilen" || dayClean == "yesterday" || dayClean == "igår" -> today.minusDays(1)
                else -> {
                    val m = STAMP_DATE_DMY_REGEX.find(dayClean)
                    if (m != null) {
                        try {
                            LocalDate.of(m.groupValues[3].toInt(), m.groupValues[2].toInt(), m.groupValues[1].toInt())
                        } catch (_: Exception) {
                            null
                        }
                    } else {
                        null
                    }
                }
            } ?: return null
            return LocalDateTime.of(date, time).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }"""
    new_epoch = """        private fun parseStampRowEpochMs(row: StampHistoryRow): Long? =
            ShiftDomainUtils.parseStampRowEpochMs(row)"""
    if old_epoch in text:
        text = text.replace(old_epoch, new_epoch, 1)
    text = remove_unused_imports(text, ["import java.time.LocalDateTime", "import java.time.LocalTime"])
    if text != orig:
        write_text_keep_nl(srr, text, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt: käyttää ShiftDomainUtils.parseStampRowEpochMs()")
        changed += 1

    return changed


# 6. Deduplicate DateTimeFormatters & shared Regexes across codebase
def patch_dedup_formatters_and_regexes(pkg: Path) -> int:
    changed = 0
    repls_by_file = {
        "CalendarChangeTracker.kt": [
            ('DateTimeFormatter.ofPattern("dd.MM.yyyy")', "ShiftDomainUtils.FMT_DATE_PADDED"),
            ('DateTimeFormatter.ofPattern("HH:mm")', "ShiftDomainUtils.FMT_TIME"),
        ],
        "DemoModeHelper.kt": [
            ('DateTimeFormatter.ofPattern("dd.MM.yyyy")', "ShiftDomainUtils.FMT_DATE_PADDED"),
            ('DateTimeFormatter.ofPattern("HH:mm")', "ShiftDomainUtils.FMT_TIME"),
        ],
        "MainActivity.kt": [
            ('DateTimeFormatter.ofPattern("HH:mm")', "ShiftDomainUtils.FMT_TIME"),
        ],
        "NativeRequestsView.kt": [
            ('DateTimeFormatter.ofPattern("dd.MM.yyyy")', "ShiftDomainUtils.FMT_DATE_PADDED"),
            ('DateTimeFormatter.ofPattern("HH:mm")', "ShiftDomainUtils.FMT_TIME"),
        ],
        "NativeShiftsView.kt": [
            ('DateTimeFormatter.ofPattern("d.M.")', "ShiftDomainUtils.FMT_SHORT_DATE"),
            ('DateTimeFormatter.ofPattern("d.M.yyyy")', "ShiftDomainUtils.FMT_DATE_SINGLE"),
            ('DateTimeFormatter.ofPattern("dd.MM.yyyy")', "ShiftDomainUtils.FMT_DATE_PADDED"),
            ('DateTimeFormatter.ofPattern("HH:mm")', "ShiftDomainUtils.FMT_TIME"),
            ('Regex("^\\\\d+\\\\s*")', "ShiftDomainUtils.LEADING_NUMS_REGEX"),
            ('Regex("\\\\s+")', "ShiftDomainUtils.MULTI_SPACE_REGEX"),
        ],
        "NativeStampView.kt": [
            ('DateTimeFormatter.ofPattern("HH:mm")', "ShiftDomainUtils.FMT_TIME"),
            ('DateTimeFormatter.ofPattern("d.M.")', "ShiftDomainUtils.FMT_SHORT_DATE"),
            ('DateTimeFormatter.ofPattern("dd.MM.yyyy")', "ShiftDomainUtils.FMT_DATE_PADDED"),
        ],
        "NumeronParser.kt": [
            ('DateTimeFormatter.ofPattern("H:mm")', "ShiftDomainUtils.FMT_TIME_H_MM"),
            ('Regex("^\\\\d+\\\\s*")', "ShiftDomainUtils.LEADING_NUMS_REGEX"),
            ('Regex("\\\\s+")', "ShiftDomainUtils.MULTI_SPACE_REGEX"),
        ],
        "PeriodBalanceManager.kt": [
            ('DateTimeFormatter.ofPattern("H:mm")', "ShiftDomainUtils.FMT_TIME_H_MM"),
        ],
        "QuickStampActivity.kt": [
            ('DateTimeFormatter.ofPattern("HH:mm")', "ShiftDomainUtils.FMT_TIME"),
        ],
        "ScheduleShareHelper.kt": [
            ('DateTimeFormatter.ofPattern("d.M.")', "ShiftDomainUtils.FMT_SHORT_DATE"),
            ('DateTimeFormatter.ofPattern("d.M.yyyy")', "ShiftDomainUtils.FMT_DATE_SINGLE"),
        ],
        "ShiftReminderReceiver.kt": [
            ('DateTimeFormatter.ofPattern("dd.MM.yyyy")', "ShiftDomainUtils.FMT_DATE_PADDED"),
        ],
        "ShiftReminderScheduler.kt": [
            ('DateTimeFormatter.ofPattern("HH:mm")', "ShiftDomainUtils.FMT_TIME"),
        ],
        "ShiftSummaryCardsHelper.kt": [
            ('DateTimeFormatter.ofPattern("d.M.")', "ShiftDomainUtils.FMT_SHORT_DATE"),
        ],
        "ShiftWidgetProvider.kt": [
            ('DateTimeFormatter.ofPattern("HH:mm")', "ShiftDomainUtils.FMT_TIME"),
            ('DateTimeFormatter.ofPattern("d.M.")', "ShiftDomainUtils.FMT_SHORT_DATE"),
        ],
        "UiStyleHelper.kt": [
            ('DateTimeFormatter.ofPattern("HH:mm")', "ShiftDomainUtils.FMT_TIME"),
        ],
        "NativeBulletinsSheet.kt": [
            ('Regex("\\\\s+")', "ShiftDomainUtils.MULTI_SPACE_REGEX"),
        ],
        "NumeronApiClient.kt": [
            ('Regex("\\\\s+")', "ShiftDomainUtils.MULTI_SPACE_REGEX"),
        ],
        "UrlNormalizer.kt": [
            ('Regex("\\\\s+")', "ShiftDomainUtils.MULTI_SPACE_REGEX"),
        ],
    }
    for fname, repls in repls_by_file.items():
        p = pkg / fname
        if not p.exists():
            continue
        text, nl = read_text_keep_nl(p)
        orig = text
        for old_s, new_s in repls:
            if old_s in text:
                text = text.replace(old_s, new_s)
        if text != orig:
            write_text_keep_nl(p, text, nl)
            print(f"  [PÄIVITETTY] {fname}: keskitetyt formatterit/regexit")
            changed += 1
    return changed


# 7. NativeShiftsView.kt: openTargetFromRequest() -> 1 prefs-haku + IO-saldolaskenta
def patch_native_shifts_view_open_req(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_block = """        val holidayName = if (context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE).getBoolean("show_finnish_holidays", true)) {
            FinnishHolidays.getHolidayName(reqStart, DemoModeHelper.isEnglish(context))
        } else {
            null
        }
        val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
        val showShortRest = prefs.getBoolean("show_short_rest_warning", true)"""

    new_block = """        val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)
        val holidayName = if (prefs.getBoolean("show_finnish_holidays", true)) {
            FinnishHolidays.getHolidayName(reqStart, DemoModeHelper.isEnglish(context))
        } else {
            null
        }
        val showShortRest = prefs.getBoolean("show_short_rest_warning", true)"""

    if old_block in text:
        text = text.replace(old_block, new_block, 1)

    old_async = """        scope.launch {
            val loadedDay = withContext(Dispatchers.IO) {
                NumeronApiClient.loadMonthDisplayCache(context, targetYm.year, targetYm.monthValue)?.also { loaded ->
                    val savedAt = NumeronApiClient.getMonthCacheSavedAtMs(context, targetYm.year, targetYm.monthValue)
                    storeMemoryMonth(targetYm, loaded, savedAt)
                }?.days?.get(reqStart)
            }
            val hostAct = context as? Activity
            if (!isAttachedToWindow || (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed))) {
                return@launch
            }
            val freshCombined = buildCombinedDayMap()
            val (restMins, balInfo) = resolveDetailsMeta(freshCombined)
            showDayDetailsDialog(
                date = reqStart,
                dayData = loadedDay ?: freshCombined[reqStart],
                holidayName = holidayName,
                shortRestMins = restMins,
                dayBalance = balInfo,
                onDismissReturn = onReturnToParent
            )
        }"""

    new_async = """        scope.launch {
            val (loadedDay, restMins, balInfo) = withContext(Dispatchers.IO) {
                val loaded = NumeronApiClient.loadMonthDisplayCache(context, targetYm.year, targetYm.monthValue)?.also { m ->
                    val savedAt = NumeronApiClient.getMonthCacheSavedAtMs(context, targetYm.year, targetYm.monthValue)
                    storeMemoryMonth(targetYm, m, savedAt)
                }
                val freshCombined = buildCombinedDayMap()
                val (rMins, bInfo) = resolveDetailsMeta(freshCombined)
                Triple(loaded?.days?.get(reqStart) ?: freshCombined[reqStart], rMins, bInfo)
            }
            val hostAct = context as? Activity
            if (!isAttachedToWindow || (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed))) {
                return@launch
            }
            showDayDetailsDialog(
                date = reqStart,
                dayData = loadedDay,
                holidayName = holidayName,
                shortRestMins = restMins,
                dayBalance = balInfo,
                onDismissReturn = onReturnToParent
            )
        }"""

    if old_async in text:
        text = text.replace(old_async, new_async, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt: yhdistetty prefs-haku & IO-saldolaskenta")
        return True
    print("  [OK - jo sovellettu] NativeShiftsView.kt")
    return False


# 8. Shared char counter in UiStyleHelper + NativeRequestsFormSheet + NativeStampFormSheet
def patch_shared_char_counter(pkg: Path) -> int:
    changed = 0

    ui_path = pkg / "UiStyleHelper.kt"
    text, nl = read_text_keep_nl(ui_path)
    orig = text
    text = ensure_import_exact(text, "import android.text.Editable")
    text = ensure_import_exact(text, "import android.text.InputFilter")
    text = ensure_import_exact(text, "import android.text.TextWatcher")
    text = ensure_import_exact(text, "import android.widget.EditText")

    anchor = """    fun applyCappedTextSize(tv: TextView, spValue: Float, maxFontScale: Float = 1.15f) {
        val fontScale = tv.resources.configuration.fontScale.coerceIn(0.85f, maxFontScale)
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, spValue * fontScale)
    }"""
    helper = """    fun applyCappedTextSize(tv: TextView, spValue: Float, maxFontScale: Float = 1.15f) {
        val fontScale = tv.resources.configuration.fontScale.coerceIn(0.85f, maxFontScale)
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, spValue * fontScale)
    }

    fun attachCharCounter(editText: EditText, counterTv: TextView, maxLength: Int = 255) {
        fun update(len: Int) {
            val rem = (maxLength - len).coerceAtLeast(0)
            counterTv.text = DemoModeHelper.str(editText.context, R.string.chars_left, rem)
        }
        editText.filters = arrayOf(InputFilter.LengthFilter(maxLength))
        update(editText.text?.length ?: 0)
        editText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                update(s?.length ?: 0)
            }
        })
    }"""
    if "fun attachCharCounter(" not in text and anchor in text:
        text = text.replace(anchor, helper, 1)
    if text != orig:
        write_text_keep_nl(ui_path, text, nl)
        print("  [PÄIVITETTY] UiStyleHelper.kt: lisätty jaettu attachCharCounter()")
        changed += 1

    # NativeRequestsFormSheet.kt
    nrf = pkg / "NativeRequestsFormSheet.kt"
    text, nl = read_text_keep_nl(nrf)
    orig = text
    old_nrf = """        fun updateCounter(len: Int) {
            val rem = (255 - len).coerceAtLeast(0)
            txtCounter.text = if (en) "Characters left: $rem" else "Merkkejä jäljellä: $rem"
        }
        val editInfo = EditText(context).apply {
            setText(activeState.infoText)
            hint = DemoModeHelper.str(context, R.string.ui_1bfe065f)
            setTextColor(if (activeState.canSave) primaryColor else mutedColor)
            setHintTextColor(Color.parseColor(UiStyleHelper.textHintHex(context)))
            textSize = 14f
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
            background = UiStyleHelper.hairlineBg(context, altBg, 12f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            isEnabled = activeState.canSave
            filters = arrayOf(InputFilter.LengthFilter(255))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    updateCounter(s?.length ?: 0)
                }
            })
        }
        updateCounter(activeState.infoText.length)"""
    new_nrf = """        val editInfo = EditText(context).apply {
            setText(activeState.infoText)
            hint = DemoModeHelper.str(context, R.string.ui_1bfe065f)
            setTextColor(if (activeState.canSave) primaryColor else mutedColor)
            setHintTextColor(Color.parseColor(UiStyleHelper.textHintHex(context)))
            textSize = 14f
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
            background = UiStyleHelper.hairlineBg(context, altBg, 12f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            isEnabled = activeState.canSave
        }
        UiStyleHelper.attachCharCounter(editInfo, txtCounter, 255)"""
    if old_nrf in text:
        text = text.replace(old_nrf, new_nrf, 1)
        text = remove_unused_imports(text, ["import android.text.Editable", "import android.text.InputFilter", "import android.text.TextWatcher"])
    if text != orig:
        write_text_keep_nl(nrf, text, nl)
        print("  [PÄIVITETTY] NativeRequestsFormSheet.kt: käyttää UiStyleHelper.attachCharCounter()")
        changed += 1

    # NativeStampFormSheet.kt
    nsf = pkg / "NativeStampFormSheet.kt"
    text, nl = read_text_keep_nl(nsf)
    orig = text
    old_nsf = """        fun updateCounter(len: Int) {
            val rem = (255 - len).coerceAtLeast(0)
            txtCounter.text = if (en) "Characters left: $rem" else "Merkkejä jäljellä: $rem"
        }

        val editSheetComment = EditText(context).apply {
            setText(panelState.commentText)
            hint = DemoModeHelper.str(context, R.string.ui_949c0083)
            setTextColor(primaryColor)
            setHintTextColor(Color.parseColor(UiStyleHelper.textHintHex(context)))
            textSize = 14f
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
            background = UiStyleHelper.hairlineBg(context, altBg, 12f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            filters = arrayOf(InputFilter.LengthFilter(255))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    updateCounter(s?.length ?: 0)
                }
            })
        }
        updateCounter(panelState.commentText.length)"""
    new_nsf = """        val editSheetComment = EditText(context).apply {
            setText(panelState.commentText)
            hint = DemoModeHelper.str(context, R.string.ui_949c0083)
            setTextColor(primaryColor)
            setHintTextColor(Color.parseColor(UiStyleHelper.textHintHex(context)))
            textSize = 14f
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
            background = UiStyleHelper.hairlineBg(context, altBg, 12f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        UiStyleHelper.attachCharCounter(editSheetComment, txtCounter, 255)"""
    if old_nsf in text:
        text = text.replace(old_nsf, new_nsf, 1)
        text = remove_unused_imports(text, ["import android.text.Editable", "import android.text.InputFilter", "import android.text.TextWatcher"])
    if text != orig:
        write_text_keep_nl(nsf, text, nl)
        print("  [PÄIVITETTY] NativeStampFormSheet.kt: käyttää UiStyleHelper.attachCharCounter()")
        changed += 1

    return changed


# 9. Migrate remaining static if(en) strings + add chars_left key to strings.xml
def xml_escape_android_string(s: str) -> tuple[str, bool]:
    raw = (
        s.replace("\\\\", "\x00BS\x00")
        .replace('\\"', '"')
        .replace("\\n", "\n")
        .replace("\\t", "\t")
    ).replace("\x00BS\x00", "\\")
    needs_formatted_false = "%" in raw
    esc = (
        raw.replace("\\", "\\\\")
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("'", "\\'")
        .replace('"', '\\"')
        .replace("\n", "\\n")
        .replace("\t", "\\t")
    )
    if esc.startswith("@") or esc.startswith("?"):
        esc = "\\" + esc
    if esc.startswith(" ") or esc.endswith(" "):
        esc = f'"{esc}"'
    return esc, needs_formatted_false


def parse_existing_strings(xml_path: Path) -> dict[str, tuple[str, bool]]:
    if not xml_path.exists():
        return {}
    text, _ = read_text_keep_nl(xml_path)
    out: dict[str, tuple[str, bool]] = {}
    for m in re.finditer(r'<string\s+name="([^"]+)"(\s+formatted="false")?>(.*?)</string>', text, flags=re.DOTALL):
        out[m.group(1)] = (m.group(3), m.group(2) is not None)
    return out


def write_strings_xml(xml_path: Path, entries: dict[str, tuple[str, bool]]) -> bool:
    lines = ['<?xml version="1.0" encoding="utf-8"?>', "<resources>"]
    for name, (val, fmt_false) in entries.items():
        attr = ' formatted="false"' if fmt_false else ""
        lines.append(f'    <string name="{name}"{attr}>{val}</string>')
    lines.append("</resources>")
    return write_if_changed(xml_path, "\n".join(lines) + "\n")


def migrate_remaining_strings(root: Path) -> int:
    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    en_xml_path = root / "app/src/main/res/values/strings.xml"
    fi_xml_path = root / "app/src/main/res/values-fi/strings.xml"
    en_entries = parse_existing_strings(en_xml_path)
    fi_entries = parse_existing_strings(fi_xml_path)

    if "chars_left" not in en_entries:
        en_entries["chars_left"] = ("Characters left: %1$d", False)
        fi_entries["chars_left"] = ("Merkkejä jäljellä: %1$d", False)

    pat_braced = re.compile(
        r'if\s*\(\s*en\s*\)\s*\{\s*"([^"\\$]*(?:\\.[^"\\$]*)*)"\s*\}\s*else\s*\{\s*"([^"\\$]*(?:\\.[^"\\$]*)*)"\s*\}',
        flags=re.DOTALL,
    )
    pat_plain = re.compile(
        r'if\s*\(\s*en\s*\)\s*"([^"\\$]*(?:\\.[^"\\$]*)*)"\s*else\s*"([^"\\$]*(?:\\.[^"\\$]*)*)"',
        flags=re.DOTALL,
    )

    # (filename, ctx_expr, always_has_ctx)
    targets = [
        ("QuickStampActivity.kt", "this@QuickStampActivity", True),
        ("MainActivity.kt", "this@MainActivity", True),
        ("NumeronApiClient.kt", "context", False),
        ("NumeronRequestsApi.kt", "context", False),
        ("ShiftReminderReceiver.kt", "context", False),
        ("ShiftWidgetProvider.kt", "context", False),
    ]

    changed = 0
    migrated = 0

    for fname, ctx_expr, always_has_ctx in targets:
        fpath = pkg / fname
        if not fpath.exists():
            continue
        text, nl = read_text_keep_nl(fpath)
        orig = text

        def build_no_ctx_ranges(src: str) -> list[tuple[int, int]]:
            ranges: list[tuple[int, int]] = []
            if always_has_ctx:
                # Protect companion object in Activity classes
                cm = re.search(r"^\s{4}companion object\s*\{", src, flags=re.MULTILINE)
                if cm:
                    end_c = src.find("\n    }", cm.end())
                    if end_c != -1:
                        ranges.append((cm.start(), end_c + 6))
                return ranges
            for fm in re.finditer(
                r"^\s{4,8}(?:(?:private|internal|public|override)\s+)?(?:suspend\s+)?fun\s+([A-Za-z0-9_<>]+\.)?[A-Za-z_][A-Za-z0-9_]*\s*\(([^)]*)\)",
                src,
                flags=re.MULTILINE,
            ):
                params = fm.group(2)
                if "context: Context" not in params:
                    start_pos = fm.start()
                    nxt = re.search(
                        r"^\s{4,8}(?:(?:private|internal|public|override)\s+)?(?:suspend\s+)?fun\s+",
                        src[fm.end():],
                        flags=re.MULTILINE,
                    )
                    end_pos = fm.end() + nxt.start() if nxt else len(src)
                    ranges.append((start_pos, end_pos))
            return ranges

        for pat in (pat_braced, pat_plain):
            no_ctx_ranges = build_no_ctx_ranges(text)

            def repl(m: re.Match) -> str:
                nonlocal migrated
                if any(a <= m.start() < b for a, b in no_ctx_ranges):
                    return m.group(0)
                en_lit = m.group(1)
                fi_lit = m.group(2)
                if not en_lit.strip() or not fi_lit.strip():
                    return m.group(0)
                en_esc, en_fmt = xml_escape_android_string(en_lit)
                fi_esc, fi_fmt = xml_escape_android_string(fi_lit)
                fmt_false = en_fmt or fi_fmt
                digest = hashlib.sha1(f"{en_lit}\x1f{fi_lit}".encode("utf-8")).hexdigest()[:8]
                key = f"ui_{digest}"
                if key not in en_entries:
                    en_entries[key] = (en_esc, fmt_false)
                    fi_entries[key] = (fi_esc, fmt_false)
                migrated += 1
                return f"DemoModeHelper.str({ctx_expr}, R.string.{key})"

            text = pat.sub(repl, text)

        if text != orig:
            write_text_keep_nl(fpath, text, nl)
            print(f"  [PÄIVITETTY] {fname}: loput staattiset tekstit siirretty strings.xml:ään")
            changed += 1

    if write_strings_xml(en_xml_path, en_entries):
        print(f"  [PÄIVITETTY] res/values/strings.xml ({len(en_entries)} avainta)")
        changed += 1
    if write_strings_xml(fi_xml_path, fi_entries):
        print(f"  [PÄIVITETTY] res/values-fi/strings.xml ({len(fi_entries)} avainta)")
        changed += 1
    if migrated > 0:
        print(f"  [INFO] Siirretty {migrated} lisämerkkijonoa resursseihin.")
    return changed


# 10. Remove unused `val en = DemoModeHelper.isEnglish(...)` variables across all .kt files
def cleanup_unused_en_vars(pkg: Path) -> int:
    changed = 0
    for fpath in sorted(pkg.glob("*.kt")):
        text, nl = read_text_keep_nl(fpath)
        orig = text
        lines = text.splitlines()
        to_drop: set[int] = set()
        for i, l in enumerate(lines):
            if re.match(r"^\s+val\s+en\s*=\s*DemoModeHelper\.isEnglish\([^)]+\)\s*$", l):
                indent = len(l) - len(l.lstrip())
                scope_lines = []
                for j in range(i + 1, len(lines)):
                    lj = lines[j]
                    if lj.strip() and (len(lj) - len(lj.lstrip())) < indent and (
                        lj.strip().startswith("fun ")
                        or lj.strip().startswith("internal fun ")
                        or lj.strip().startswith("private fun ")
                        or lj.strip().startswith("override fun ")
                        or lj.strip() == "}"
                    ):
                        break
                    scope_lines.append(lj)
                if not re.search(r"\ben\b", "\n".join(scope_lines)):
                    to_drop.add(i)
        if to_drop:
            new_lines = [l for idx, l in enumerate(lines) if idx not in to_drop]
            new_text = "\n".join(new_lines) + ("\n" if text.endswith("\n") else "")
            if new_text != orig:
                write_text_keep_nl(fpath, new_text, nl)
                print(f"  [PÄIVITETTY] {fpath.name}: poistettu {len(to_drop)} käyttämätöntä `val en` -muuttujaa")
                changed += 1
    return changed


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    if patch_main_activity(pkg / "MainActivity.kt"):
        changed += 1
    if patch_demo_mode_helper(pkg / "DemoModeHelper.kt"):
        changed += 1
    if patch_numeron_cache_store(pkg / "NumeronCacheStore.kt"):
        changed += 1
    if patch_shift_domain_utils(pkg / "ShiftDomainUtils.kt"):
        changed += 1
    changed += patch_dedup_stamp_parsers(pkg)
    changed += patch_dedup_formatters_and_regexes(pkg)
    if patch_native_shifts_view_open_req(pkg / "NativeShiftsView.kt"):
        changed += 1
    changed += patch_shared_char_counter(pkg)
    changed += migrate_remaining_strings(root)
    changed += cleanup_unused_en_vars(pkg)

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
