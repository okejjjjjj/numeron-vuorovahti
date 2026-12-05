#!/usr/bin/env python3
# Numeron Vuorovahti - Idempotentti päivitys toiveiden takarajan käsittelyyn (patch.py)
# - NumeronCacheStore.kt:
#   * Poistaa toivetakarajojen pysyvän tallennuksen (bulletin_request_deadlines_json) SharedPreferencesista
#   * Poistaa mahdollisen vanhan bulletin_request_deadlines_json-avaimen kertaluonteisesti
#   * Parsii aktiiviset takarajat suoraan muistissa olevista tiedotteista (getCurrentBulletinDeadlines)
# - ShiftDomainUtils.kt:
#   * Näyttää päättyneen takarajan ja suljettujen tulevien listojen (+1/+2) estoviestinä vain
#     "Toiveiden jättöaika on päättynyt" (en: "Request deadline has ended") ilman päivämäärää
#   * findRequestDeadlineForDate() palauttaa vain voimassa olevan takarajan (tänään <= takaraja)
#   * Poistaa tarpeettomaksi jääneen FMT_DEADLINE_FULL-vakion ja DateTimeFormatter-importin
# - NativeShiftsView.kt & NativeShiftsDialogs.kt:
#   * Näyttää jakso-otsikossa ja jakson yhteenvedossa vain voimassa olevan takarajan (ei päättynyttä päivämäärää)
# - NumeronApiClient.kt & MainActivity.kt:
#   * Poistaa tarpeettoman loadKnownRequestDeadlines()-kutsun ja wrapperin
# - Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa sen.

import re
import sys
from pathlib import Path


def find_pkg_dir() -> Path | None:
    for c in [
        Path("app/src/main/java/fi/numeron/vuorovahti"),
        Path("src/main/java/fi/numeron/vuorovahti"),
    ]:
        if c.exists() and c.is_dir():
            return c
    for p in Path(".").rglob("MainActivity.kt"):
        if ".git" not in p.parts and "build" not in p.parts:
            return p.parent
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


# 1. NumeronCacheStore.kt
def patch_numeron_cache_store(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_fields_a = """    private const val PREFS_NAME = "NumeronPrefs"
    private const val KEY_BULLETIN_DEADLINES = "bulletin_request_deadlines_json"
    private val deadlinesLock = Any()
    @Volatile
    private var cachedBulletinsModMs: Long = -1L
    @Volatile
    private var cachedBulletinsFileLen: Long = -1L
    @Volatile
    private var cachedBulletinsList: List<BulletinItem>? = null
    @Volatile
    private var deadlinesLoaded: Boolean = false
    @Volatile
    private var cachedDeadlinesList: List<PeriodRequestDeadline> = emptyList()
    @Volatile
    var requestDeadlinesVersion: Long = 0L
        private set"""

    new_fields = """    private const val PREFS_NAME = "NumeronPrefs"
    private const val LEGACY_KEY_BULLETIN_DEADLINES = "bulletin_request_deadlines_json"
    private val deadlinesLock = Any()
    @Volatile
    private var legacyDeadlinesCleaned: Boolean = false
    @Volatile
    private var cachedBulletinsModMs: Long = -1L
    @Volatile
    private var cachedBulletinsFileLen: Long = -1L
    @Volatile
    private var cachedBulletinsList: List<BulletinItem>? = null
    @Volatile
    private var cachedDeadlinesSource: List<BulletinItem>? = null
    @Volatile
    private var cachedDeadlinesList: List<PeriodRequestDeadline> = emptyList()
    @Volatile
    var requestDeadlinesVersion: Long = 0L
        private set"""

    if "LEGACY_KEY_BULLETIN_DEADLINES" not in text and old_fields_a in text:
        text = text.replace(old_fields_a, new_fields, 1)

    old_clear = """        synchronized(deadlinesLock) {
            deadlinesLoaded = false
            cachedDeadlinesList = emptyList()
            requestDeadlinesVersion++
        }"""
    new_clear = """        synchronized(deadlinesLock) {
            cachedDeadlinesSource = null
            cachedDeadlinesList = emptyList()
            requestDeadlinesVersion++
        }"""
    if "cachedDeadlinesSource = null" not in text and old_clear in text:
        text = text.replace(old_clear, new_clear, 1)

    # Korvaa parseDeadlinesPrefsJson .. loadKnownRequestDeadlines -> cleanupLegacyDeadlinesPref + getCurrentBulletinDeadlines
    start_marker = "    private fun parseDeadlinesPrefsJson(raw: String): List<PeriodRequestDeadline> {"
    end_marker = "    fun saveCachedBulletins(context: Context, items: List<BulletinItem>) {"
    if start_marker in text and end_marker in text:
        s_idx = text.index(start_marker)
        e_idx = text.index(end_marker)
        replacement = """    private fun cleanupLegacyDeadlinesPrefIfNeeded(context: Context) {
        if (legacyDeadlinesCleaned) return
        legacyDeadlinesCleaned = true
        try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (prefs.contains(LEGACY_KEY_BULLETIN_DEADLINES)) {
                prefs.edit().remove(LEGACY_KEY_BULLETIN_DEADLINES).apply()
            }
        } catch (_: Exception) {
        }
    }

    fun getCurrentBulletinDeadlines(context: Context): List<PeriodRequestDeadline> {
        cleanupLegacyDeadlinesPrefIfNeeded(context)
        val bulletins = loadCachedBulletins(context) ?: return emptyList()
        synchronized(deadlinesLock) {
            if (cachedDeadlinesSource === bulletins) {
                return cachedDeadlinesList
            }
            val parsed = ShiftDomainUtils.parseRequestDeadlinesFromBulletins(bulletins)
            cachedDeadlinesSource = bulletins
            cachedDeadlinesList = parsed
            return parsed
        }
    }

"""
        text = text[:s_idx] + replacement + text[e_idx:]

    old_save_call = """            cachedBulletinsList = items.toList()
            cachedBulletinsModMs = file.lastModified()
            cachedBulletinsFileLen = file.length()
            mergeAndSaveRequestDeadlines(
                context,
                ShiftDomainUtils.parseRequestDeadlinesFromBulletins(items)
            )"""
    new_save_call = """            val snapshot = items.toList()
            cachedBulletinsList = snapshot
            cachedBulletinsModMs = file.lastModified()
            cachedBulletinsFileLen = file.length()
            cleanupLegacyDeadlinesPrefIfNeeded(context)
            val parsedDeadlines = ShiftDomainUtils.parseRequestDeadlinesFromBulletins(snapshot)
            synchronized(deadlinesLock) {
                cachedDeadlinesSource = snapshot
                cachedDeadlinesList = parsedDeadlines
                requestDeadlinesVersion++
            }"""
    if "cachedDeadlinesSource = snapshot" not in text and old_save_call in text:
        text = text.replace(old_save_call, new_save_call, 1)

    old_load_end = """            cachedBulletinsList = list
            cachedBulletinsModMs = modMs
            cachedBulletinsFileLen = fileLen
            list"""
    new_load_end = """            cachedBulletinsList = list
            cachedBulletinsModMs = modMs
            cachedBulletinsFileLen = fileLen
            synchronized(deadlinesLock) {
                cachedDeadlinesSource = null
                requestDeadlinesVersion++
            }
            list"""
    if "cachedBulletinsFileLen = fileLen\n            synchronized(deadlinesLock)" not in text and old_load_end in text:
        text = text.replace(old_load_end, new_load_end, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronCacheStore.kt: poistettu takarajojen levytallennus ja siirrytty muistipohjaiseen lukuun")
        return True
    print("  [OK - jo sovellettu] NumeronCacheStore.kt")
    return False


# 2. ShiftDomainUtils.kt
def patch_shift_domain_utils(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace("import java.time.format.DateTimeFormatter\n", "")
    text = text.replace('    private val FMT_DEADLINE_FULL: DateTimeFormatter = DateTimeFormatter.ofPattern("d.M.yyyy")\n', "")

    old_block = """    fun findRequestDeadlineForDate(context: Context, targetDate: LocalDate): PeriodRequestDeadline? {
        val deadlines = if (DemoModeHelper.isDemoEnabled(context)) {
            parseRequestDeadlinesFromBulletins(DemoModeHelper.generateDemoBulletins(context))
        } else {
            NumeronCacheStore.loadKnownRequestDeadlines(context)
        }
        return deadlines.firstOrNull { d ->
            !targetDate.isBefore(d.periodStart) && !targetDate.isAfter(d.periodEnd)
        }
    }

    fun getNewRequestBlockReason(context: Context, targetDate: LocalDate, en: Boolean): String? {
        val today = LocalDate.now()
        val anchorMonday = resolvePeriodAnchorMonday(context)
        val targetIdx = resolvePeriodRange(targetDate, anchorMonday).index
        val currentIdx = resolvePeriodRange(today, anchorMonday).index
        if (targetIdx < currentIdx) {
            return if (en) {
                "You cannot submit requests for a past list"
            } else {
                "Et voi esittää toiveita menneelle listalle"
            }
        }
        if (targetIdx == currentIdx) {
            return if (en) {
                "You cannot submit requests for the current list"
            } else {
                "Et voi esittää toiveita meneillään olevalle listalle"
            }
        }

        val bulletinDeadline = findRequestDeadlineForDate(context, targetDate)
        if (bulletinDeadline != null) {
            return if (today.isAfter(bulletinDeadline.deadlineDate)) {
                val dlStr = bulletinDeadline.deadlineDate.format(FMT_DEADLINE_FULL)
                val lbl = bulletinDeadline.periodLabel
                if (en) {
                    if (lbl.isNotEmpty()) "Request deadline for period $lbl ended on $dlStr"
                    else "Request deadline for this period ended on $dlStr"
                } else {
                    if (lbl.isNotEmpty()) "Jakson $lbl toiveiden jättöaika päättyi $dlStr"
                    else "Toiveiden jättöaika tälle jaksolle päättyi $dlStr"
                }
            } else {
                null
            }
        }

        return when (targetIdx) {
            currentIdx + 1L -> if (en) {
                "You cannot submit requests for the next list"
            } else {
                "Et voi esittää toiveita seuraavalle listalle"
            }
            currentIdx + 2L -> if (en) {
                "You cannot submit requests for the next two lists"
            } else {
                "Et voi esittää toiveita kahdelle seuraavalle listalle"
            }
            else -> null
        }
    }"""

    new_block = """    private fun findRawBulletinDeadlineForDate(context: Context, targetDate: LocalDate): PeriodRequestDeadline? {
        val deadlines = if (DemoModeHelper.isDemoEnabled(context)) {
            parseRequestDeadlinesFromBulletins(DemoModeHelper.generateDemoBulletins(context))
        } else {
            NumeronCacheStore.getCurrentBulletinDeadlines(context)
        }
        return deadlines.firstOrNull { d ->
            !targetDate.isBefore(d.periodStart) && !targetDate.isAfter(d.periodEnd)
        }
    }

    fun findRequestDeadlineForDate(context: Context, targetDate: LocalDate): PeriodRequestDeadline? {
        val today = LocalDate.now()
        return findRawBulletinDeadlineForDate(context, targetDate)
            ?.takeIf { !today.isAfter(it.deadlineDate) }
    }

    fun getNewRequestBlockReason(context: Context, targetDate: LocalDate, en: Boolean): String? {
        val today = LocalDate.now()
        val anchorMonday = resolvePeriodAnchorMonday(context)
        val targetIdx = resolvePeriodRange(targetDate, anchorMonday).index
        val currentIdx = resolvePeriodRange(today, anchorMonday).index
        if (targetIdx < currentIdx) {
            return if (en) {
                "You cannot submit requests for a past list"
            } else {
                "Et voi esittää toiveita menneelle listalle"
            }
        }
        if (targetIdx == currentIdx) {
            return if (en) {
                "You cannot submit requests for the current list"
            } else {
                "Et voi esittää toiveita meneillään olevalle listalle"
            }
        }

        val bulletinDeadline = findRawBulletinDeadlineForDate(context, targetDate)
        if (bulletinDeadline != null) {
            return if (today.isAfter(bulletinDeadline.deadlineDate)) {
                if (en) "Request deadline has ended" else "Toiveiden jättöaika on päättynyt"
            } else {
                null
            }
        }

        return if (targetIdx == currentIdx + 1L || targetIdx == currentIdx + 2L) {
            if (en) "Request deadline has ended" else "Toiveiden jättöaika on päättynyt"
        } else {
            null
        }
    }"""

    if "private fun findRawBulletinDeadlineForDate(" not in text and old_block in text:
        text = text.replace(old_block, new_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftDomainUtils.kt: pelkistetty 'Toiveiden jättöaika on päättynyt' ja vain aktiiviset takarajat")
        return True
    print("  [OK - jo sovellettu] ShiftDomainUtils.kt")
    return False


# 3. NativeShiftsView.kt
def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_hdr = """                    val periodDeadline = ShiftDomainUtils.findRequestDeadlineForDate(context, periodStart)
                    if (periodDeadline != null) {
                        val dlShort = periodDeadline.deadlineDate.format(FMT_SHORT_DATE)
                        val isClosed = today.isAfter(periodDeadline.deadlineDate)
                        val daysLeft = ChronoUnit.DAYS.between(today, periodDeadline.deadlineDate)
                        val dlLabel = if (isClosed) {
                            if (en) "Requests closed $dlShort" else "Toiveet suljettu $dlShort"
                        } else {
                            if (en) "Requests by $dlShort" else "Toiveet $dlShort asti"
                        }
                        val dlColor = when {
                            isClosed -> textMutedColor
                            daysLeft <= 3L -> Color.parseColor(UiStyleHelper.warningIconHex(context))
                            else -> periodAccentColor
                        }
                        val dlTv = TextView(context).apply {
                            text = dlLabel
                            gravity = Gravity.END
                            setTextColor(dlColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                            setTypeface(null, if (isClosed) Typeface.NORMAL else Typeface.BOLD)
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            UiStyleHelper.applyTabularNums(this)
                        }
                        topLine.addView(
                            dlTv,
                            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                                marginStart = dp(6)
                            }
                        )
                    }"""

    new_hdr = """                    val periodDeadline = ShiftDomainUtils.findRequestDeadlineForDate(context, periodStart)
                    if (periodDeadline != null && !today.isAfter(periodDeadline.deadlineDate)) {
                        val dlShort = periodDeadline.deadlineDate.format(FMT_SHORT_DATE)
                        val daysLeft = ChronoUnit.DAYS.between(today, periodDeadline.deadlineDate)
                        val dlLabel = if (en) "Requests by $dlShort" else "Toiveet $dlShort asti"
                        val dlColor = if (daysLeft <= 3L) {
                            Color.parseColor(UiStyleHelper.warningIconHex(context))
                        } else {
                            periodAccentColor
                        }
                        val dlTv = TextView(context).apply {
                            text = dlLabel
                            gravity = Gravity.END
                            setTextColor(dlColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                            setTypeface(null, Typeface.BOLD)
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            UiStyleHelper.applyTabularNums(this)
                        }
                        topLine.addView(
                            dlTv,
                            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                                marginStart = dp(6)
                            }
                        )
                    }"""

    if old_hdr in text:
        text = text.replace(old_hdr, new_hdr, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt: jakso-otsikko näyttää vain voimassa olevan takarajan")
        return True
    print("  [OK - jo sovellettu] NativeShiftsView.kt")
    return False


# 4. NativeShiftsDialogs.kt
def patch_native_shifts_dialogs(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_sum = """    val periodDeadline = ShiftDomainUtils.findRequestDeadlineForDate(context, periodStart)
    if (periodDeadline != null) {
        val today = LocalDate.now()
        val dlDateStr = periodDeadline.deadlineDate.format(FMT_DATE_SINGLE)
        val isClosed = today.isAfter(periodDeadline.deadlineDate)
        val daysLeft = ChronoUnit.DAYS.between(today, periodDeadline.deadlineDate)
        val dlText = when {
            isClosed -> if (en) {
                "Request deadline ended on $dlDateStr"
            } else {
                "Toiveiden jättöaika päättyi $dlDateStr"
            }
            daysLeft == 0L -> if (en) {
                "Request deadline: today ($dlDateStr)"
            } else {
                "Toiveiden jättöaika: tänään ($dlDateStr)"
            }
            else -> if (en) {
                "Request deadline: $dlDateStr ($daysLeft d left)"
            } else {
                "Toiveiden jättöaika: $dlDateStr mennessä ($daysLeft pv jäljellä)"
            }
        }
        val dlColorHex = when {
            isClosed -> UiStyleHelper.textMutedHex(context)
            daysLeft <= 3L -> UiStyleHelper.warningIconHex(context)
            else -> UiStyleHelper.accentHex(context)
        }
        summaryBox.addView(
            TextView(context).apply {
                text = dlText
                setTextColor(Color.parseColor(dlColorHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTypeface(null, if (isClosed) Typeface.NORMAL else Typeface.BOLD)
                setPadding(0, dp(6), 0, 0)
                UiStyleHelper.applyTabularNums(this)
            }
        )
    }"""

    new_sum = """    val periodDeadline = ShiftDomainUtils.findRequestDeadlineForDate(context, periodStart)
    if (periodDeadline != null) {
        val today = LocalDate.now()
        if (!today.isAfter(periodDeadline.deadlineDate)) {
            val dlDateStr = periodDeadline.deadlineDate.format(FMT_DATE_SINGLE)
            val daysLeft = ChronoUnit.DAYS.between(today, periodDeadline.deadlineDate)
            val dlText = if (daysLeft == 0L) {
                if (en) "Request deadline: today ($dlDateStr)"
                else "Toiveiden jättöaika: tänään ($dlDateStr)"
            } else {
                if (en) "Request deadline: $dlDateStr ($daysLeft d left)"
                else "Toiveiden jättöaika: $dlDateStr mennessä ($daysLeft pv jäljellä)"
            }
            val dlColorHex = if (daysLeft <= 3L) {
                UiStyleHelper.warningIconHex(context)
            } else {
                UiStyleHelper.accentHex(context)
            }
            summaryBox.addView(
                TextView(context).apply {
                    text = dlText
                    setTextColor(Color.parseColor(dlColorHex))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTypeface(null, Typeface.BOLD)
                    setPadding(0, dp(6), 0, 0)
                    UiStyleHelper.applyTabularNums(this)
                }
            )
        }
    }"""

    if old_sum in text:
        text = text.replace(old_sum, new_sum, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsDialogs.kt: jakson yhteenveto näyttää vain voimassa olevan takarajan")
        return True
    print("  [OK - jo sovellettu] NativeShiftsDialogs.kt")
    return False


# 5. NumeronApiClient.kt
def patch_numeron_api_client(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_wrapper = """    fun loadKnownRequestDeadlines(context: Context): List<PeriodRequestDeadline> =
        NumeronCacheStore.loadKnownRequestDeadlines(context)

"""
    if old_wrapper in text:
        text = text.replace(old_wrapper, "", 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronApiClient.kt: poistettu tarpeeton loadKnownRequestDeadlines()")
        return True
    print("  [OK - jo sovellettu] NumeronApiClient.kt")
    return False


# 6. MainActivity.kt
def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_line = "            NumeronApiClient.loadKnownRequestDeadlines(this@MainActivity)\n"
    if old_line in text:
        text = text.replace(old_line, "", 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt: poistettu loadKnownRequestDeadlines()-esilataus")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


def main() -> int:
    pkg = find_pkg_dir()
    if pkg is None:
        print("[VIRHE] Paketinhakemistoa fi/numeron/vuorovahti ei löytynyt.")
        return 1

    changed = 0
    tasks = [
        ("NumeronCacheStore.kt", patch_numeron_cache_store),
        ("ShiftDomainUtils.kt", patch_shift_domain_utils),
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("NativeShiftsDialogs.kt", patch_native_shifts_dialogs),
        ("NumeronApiClient.kt", patch_numeron_api_client),
        ("MainActivity.kt", patch_main_activity),
    ]

    for fname, fn in tasks:
        p = pkg / fname
        if p.exists():
            print(f"Käsitellään: {p}")
            if fn(p):
                changed += 1
        else:
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
