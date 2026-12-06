#!/usr/bin/env python3
# Numeron Vuorovahti - Osa 2: Optimoinnit & kirjoitusvain-kenttien poisto (patch.py)
#
# 1. UiStyleHelper.kt, SettingsDialogHelper.kt & SettingsSystemHelper.kt:
#    - Lisää @Volatile-välimuistin teema-asetukselle (cachedThemeMode) sekä setThemeMode()- ja
#      invalidateThemeCache()-metodit (poistaa kymmenet toistuvat SharedPreferences-haut per piirto)
#    - Tallentaa teeman SettingsDialogHelper.kt:ssä UiStyleHelper.setThemeMode()-kutsulla ja
#      nollaa välimuistin SettingsSystemHelper.wipeLocalAppData()-metodissa
# 2. PeriodBalanceManager.kt:
#    - Keskitetään pääsäiketurvallinen levytallennus schedulePersistLocked()-apumetodiin ja
#      otetaan se käyttöön myös saveManualBaseline()- ja removeBaseline()-metodeissa
#    - Poistaa kirjoitusvain-kentät DayBalanceInfo.relatedMoveTimes ja PeriodBalanceResult.baseline
# 3. NativeRequestsFormSheet.kt:
#    - Optimoi monipäiväisen toiveen estotarkistuksen hyppäämään suoraan 3 viikon jakson rajan yli
#      (jopa 366 tarkistuksen sijaan 1–20 jakson tarkistusta)
# 4. NumeronParser.kt, NumeronApiClient.kt & NativeShiftsWeekListSheet.kt:
#    - Poistaa kirjoitusvain-kentän DayListEntry.weekLabel, sen HTML-parsinnan (currentWeekLabel /
#      .schedule-week-separator) ja buildDemoWeekEntries-laskennan
# 5. ShiftSyncCoordinator.kt & ShiftReminderReceiver.kt:
#    - Poistaa kirjoitusvain-kentän SyncResult.extendedIncluded ja sen viittaukset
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


def strip_comments_keep_tpl(code: str) -> str:
    out = []
    i = 0
    n = len(code)
    in_s = in_t = in_lc = in_bc = False
    while i < n:
        if in_lc:
            if code[i] == "\n":
                in_lc = False
                out.append("\n")
            i += 1
            continue
        if in_bc:
            if code[i : i + 2] == "*/":
                in_bc = False
                i += 2
                continue
            if code[i] == "\n":
                out.append("\n")
            i += 1
            continue
        if in_t:
            if code[i : i + 3] == '"""':
                in_t = False
                i += 3
                out.append(" ")
                continue
            if code[i] == "$":
                if i + 1 < n and code[i + 1] == "{":
                    depth = 1
                    j = i + 2
                    while j < n and depth > 0:
                        if code[j] == "{":
                            depth += 1
                        elif code[j] == "}":
                            depth -= 1
                        j += 1
                    out.append(" " + code[i + 2 : j - 1] + " ")
                    i = j
                    continue
                m = re.match(r"\$([A-Za-z_][A-Za-z0-9_]*)", code[i:])
                if m:
                    out.append(" " + m.group(1) + " ")
                    i += len(m.group(0))
                    continue
            if code[i] == "\n":
                out.append("\n")
            i += 1
            continue
        if in_s:
            if code[i] == "\\" and i + 1 < n:
                i += 2
                continue
            if code[i] == '"':
                in_s = False
                i += 1
                out.append(" ")
                continue
            if code[i] == "$":
                if i + 1 < n and code[i + 1] == "{":
                    depth = 1
                    j = i + 2
                    while j < n and depth > 0:
                        if code[j] == "{":
                            depth += 1
                        elif code[j] == "}":
                            depth -= 1
                        j += 1
                    out.append(" " + code[i + 2 : j - 1] + " ")
                    i = j
                    continue
                m = re.match(r"\$([A-Za-z_][A-Za-z0-9_]*)", code[i:])
                if m:
                    out.append(" " + m.group(1) + " ")
                    i += len(m.group(0))
                    continue
            i += 1
            continue
        if code[i : i + 2] == "//":
            in_lc = True
            i += 2
            continue
        if code[i : i + 2] == "/*":
            in_bc = True
            i += 2
            continue
        if code[i : i + 3] == '"""':
            in_t = True
            i += 3
            continue
        if code[i] == '"':
            in_s = True
            i += 1
            continue
        out.append(code[i])
        i += 1
    return "".join(out)


def remove_unused_imports_in_text(text: str) -> str:
    body = strip_comments_keep_tpl(
        "\n".join(
            l for l in text.splitlines()
            if not l.strip().startswith(("import ", "package "))
        )
    )
    out_lines = []
    for l in text.splitlines(keepends=True):
        ls = l.strip()
        if ls.startswith("import ") and not ls.endswith(".*"):
            sym = ls.split(".")[-1].strip()
            if " as " in sym:
                sym = sym.split(" as ")[-1].strip()
            if not re.search(r"\b" + re.escape(sym) + r"\b", body):
                continue
        out_lines.append(l)
    return "".join(out_lines)


# 1. UiStyleHelper.kt
def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_theme = """    fun getThemeMode(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(PREF_THEME_MODE, null)?.trim()
        if (saved == THEME_SYSTEM || saved == THEME_LIGHT || saved == THEME_DARK || saved == THEME_AMOLED) {
            return saved
        }
        return if (prefs.getBoolean("amoled_black_theme", false)) THEME_AMOLED else THEME_SYSTEM
    }"""

    new_theme = """    @Volatile
    private var cachedThemeMode: String? = null

    fun invalidateThemeCache() {
        cachedThemeMode = null
    }

    fun setThemeMode(context: Context, mode: String) {
        val normalized = when (mode.trim()) {
            THEME_LIGHT -> THEME_LIGHT
            THEME_DARK -> THEME_DARK
            THEME_AMOLED -> THEME_AMOLED
            else -> THEME_SYSTEM
        }
        cachedThemeMode = normalized
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(PREF_THEME_MODE, normalized)
            .putBoolean("amoled_black_theme", normalized == THEME_AMOLED)
            .apply()
    }

    fun getThemeMode(context: Context): String {
        cachedThemeMode?.let { return it }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(PREF_THEME_MODE, null)?.trim()
        val resolved = if (saved == THEME_SYSTEM || saved == THEME_LIGHT || saved == THEME_DARK || saved == THEME_AMOLED) {
            saved
        } else if (prefs.getBoolean("amoled_black_theme", false)) {
            THEME_AMOLED
        } else {
            THEME_SYSTEM
        }
        cachedThemeMode = resolved
        return resolved
    }"""

    if "private var cachedThemeMode:" not in text and old_theme in text:
        text = text.replace(old_theme, new_theme, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] UiStyleHelper.kt: @Volatile-teemavälimuisti, setThemeMode() & invalidateThemeCache()")
        return True
    print("  [OK - jo sovellettu] UiStyleHelper.kt")
    return False


# 2. SettingsDialogHelper.kt & SettingsSystemHelper.kt
def patch_settings_theme_cache(pkg: Path) -> list[Path]:
    touched: list[Path] = []

    sdh = pkg / "SettingsDialogHelper.kt"
    text, nl = read_text_keep_nl(sdh)
    orig = text
    text = text.replace("            val newAmoledTheme = (selectedThemeMode == UiStyleHelper.THEME_AMOLED)\n", "")
    old_prefs_theme = (
        "                    .putString(UiStyleHelper.PREF_THEME_MODE, selectedThemeMode)\n"
        '                    .putBoolean("amoled_black_theme", newAmoledTheme)\n'
    )
    if old_prefs_theme in text:
        text = text.replace(old_prefs_theme, "", 1)
    old_lang_call = "                DemoModeHelper.setAppLanguage(appCtxForSave, selectedAppLanguage)"
    new_lang_call = (
        "                UiStyleHelper.setThemeMode(appCtxForSave, selectedThemeMode)\n"
        "                DemoModeHelper.setAppLanguage(appCtxForSave, selectedAppLanguage)"
    )
    if "UiStyleHelper.setThemeMode(appCtxForSave, selectedThemeMode)" not in text and old_lang_call in text:
        text = text.replace(old_lang_call, new_lang_call, 1)
    if text != orig:
        write_text_keep_nl(sdh, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: teematallennus UiStyleHelper.setThemeMode()-kutsulla")
        touched.append(sdh)
    else:
        print("  [OK - jo sovellettu] SettingsDialogHelper.kt")

    ssh = pkg / "SettingsSystemHelper.kt"
    text, nl = read_text_keep_nl(ssh)
    orig = text
    old_inv = "        DemoModeHelper.invalidateLanguageCache()"
    new_inv = (
        "        DemoModeHelper.invalidateLanguageCache()\n"
        "        UiStyleHelper.invalidateThemeCache()"
    )
    if "UiStyleHelper.invalidateThemeCache()" not in text and old_inv in text:
        text = text.replace(old_inv, new_inv, 1)
    if text != orig:
        write_text_keep_nl(ssh, text, nl)
        print("  [PÄIVITETTY] SettingsSystemHelper.kt: UiStyleHelper.invalidateThemeCache() tietojen poistoon")
        touched.append(ssh)
    else:
        print("  [OK - jo sovellettu] SettingsSystemHelper.kt")

    return touched


# 3. PeriodBalanceManager.kt
def patch_period_balance_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_day_dc = """    val actualEndText: String = "",
    val relatedMoveDate: LocalDate? = null,
    val relatedMoveTimes: String = ""
)"""
    new_day_dc = """    val actualEndText: String = "",
    val relatedMoveDate: LocalDate? = null
)"""
    if old_day_dc in text:
        text = text.replace(old_day_dc, new_day_dc, 1)

    text = text.replace("    val baseline: PeriodBaseline,\n", "", 1)
    text = text.replace("            baseline = baseline,\n", "")

    old_persist_calls = """            version++
            persistLocked(context)
        }
        return true
    }

    fun removeBaseline(context: Context, periodStart: LocalDate) {
        synchronized(lock) {
            ensureLoadedLocked(context)
            if (baselines.remove(periodStart) != null) {
                version++
                persistLocked(context)
            }
        }
    }

    private fun updateCachedOutcomeIfChanged(
        context: Context,
        periodStart: LocalDate,
        plannedMinutes: Int,
        effectiveMinutes: Int,
        diffMinutes: Int,
        creditedSickDays: Int,
        creditedSickMinutes: Int
    ) {
        val today = LocalDate.now()
        synchronized(lock) {
            ensureLoadedLocked(context)
            val existing = baselines[periodStart] ?: return
            if (existing.isFrozen) return
            val shouldFreezeNow = existing.periodEnd.isBefore(today.minusDays(DAILY_DETAIL_RETENTION_DAYS))
            val sameStats = existing.lastEffectiveMinutes == effectiveMinutes &&
                existing.lastDiffMinutes == diffMinutes &&
                existing.lastCreditedSickDays == creditedSickDays &&
                existing.lastCreditedSickMinutes == creditedSickMinutes
            if (!sameStats || shouldFreezeNow) {
                baselines[periodStart] = existing.copy(
                    plannedDays = if (shouldFreezeNow) emptyMap() else existing.plannedDays,
                    isFrozen = shouldFreezeNow,
                    frozenPlannedMinutes = if (shouldFreezeNow) plannedMinutes else existing.frozenPlannedMinutes,
                    lastEffectiveMinutes = effectiveMinutes,
                    lastDiffMinutes = diffMinutes,
                    lastCreditedSickDays = creditedSickDays,
                    lastCreditedSickMinutes = creditedSickMinutes
                )
                if (shouldFreezeNow) version++
                val appCtx = context.applicationContext
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    AppCoroutines.launchIo {
                        synchronized(lock) {
                            persistLocked(appCtx)
                        }
                    }
                } else {
                    persistLocked(appCtx)
                }
            }
        }
    }"""

    new_persist_calls = """            version++
            schedulePersistLocked(context)
        }
        return true
    }

    fun removeBaseline(context: Context, periodStart: LocalDate) {
        synchronized(lock) {
            ensureLoadedLocked(context)
            if (baselines.remove(periodStart) != null) {
                version++
                schedulePersistLocked(context)
            }
        }
    }

    private fun schedulePersistLocked(context: Context) {
        val appCtx = context.applicationContext
        if (Looper.myLooper() == Looper.getMainLooper()) {
            AppCoroutines.launchIo {
                synchronized(lock) {
                    persistLocked(appCtx)
                }
            }
        } else {
            persistLocked(appCtx)
        }
    }

    private fun updateCachedOutcomeIfChanged(
        context: Context,
        periodStart: LocalDate,
        plannedMinutes: Int,
        effectiveMinutes: Int,
        diffMinutes: Int,
        creditedSickDays: Int,
        creditedSickMinutes: Int
    ) {
        val today = LocalDate.now()
        synchronized(lock) {
            ensureLoadedLocked(context)
            val existing = baselines[periodStart] ?: return
            if (existing.isFrozen) return
            val shouldFreezeNow = existing.periodEnd.isBefore(today.minusDays(DAILY_DETAIL_RETENTION_DAYS))
            val sameStats = existing.lastEffectiveMinutes == effectiveMinutes &&
                existing.lastDiffMinutes == diffMinutes &&
                existing.lastCreditedSickDays == creditedSickDays &&
                existing.lastCreditedSickMinutes == creditedSickMinutes
            if (!sameStats || shouldFreezeNow) {
                baselines[periodStart] = existing.copy(
                    plannedDays = if (shouldFreezeNow) emptyMap() else existing.plannedDays,
                    isFrozen = shouldFreezeNow,
                    frozenPlannedMinutes = if (shouldFreezeNow) plannedMinutes else existing.frozenPlannedMinutes,
                    lastEffectiveMinutes = effectiveMinutes,
                    lastDiffMinutes = diffMinutes,
                    lastCreditedSickDays = creditedSickDays,
                    lastCreditedSickMinutes = creditedSickMinutes
                )
                if (shouldFreezeNow) version++
                schedulePersistLocked(context)
            }
        }
    }"""

    if "private fun schedulePersistLocked(" not in text and old_persist_calls in text:
        text = text.replace(old_persist_calls, new_persist_calls, 1)

    old_move_assign = """            val addedTimes = if (aInfo.actualStartText.isNotEmpty() && aInfo.actualEndText.isNotEmpty()) {
                "${aInfo.actualStartText}–${aInfo.actualEndText}"
            } else {
                ""
            }
            val removedTimes = if (rInfo.plannedStartText.isNotEmpty() && rInfo.plannedEndText.isNotEmpty()) {
                "${rInfo.plannedStartText}–${rInfo.plannedEndText}"
            } else {
                ""
            }
            dayDetails[cand.removedDate] = rInfo.copy(
                relatedMoveDate = cand.addedDate,
                relatedMoveTimes = addedTimes
            )
            dayDetails[cand.addedDate] = aInfo.copy(
                relatedMoveDate = cand.removedDate,
                relatedMoveTimes = removedTimes
            )"""

    new_move_assign = """            dayDetails[cand.removedDate] = rInfo.copy(relatedMoveDate = cand.addedDate)
            dayDetails[cand.addedDate] = aInfo.copy(relatedMoveDate = cand.removedDate)"""

    if old_move_assign in text:
        text = text.replace(old_move_assign, new_move_assign, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] PeriodBalanceManager.kt: schedulePersistLocked() & relatedMoveTimes/baseline poistettu")
        return True
    print("  [OK - jo sovellettu] PeriodBalanceManager.kt")
    return False


# 4. NativeRequestsFormSheet.kt
def patch_requests_form_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_loop = """            if (!isEdit) {
                var blockMsg = getNewRequestBlockReason(dateFrom)
                if (blockMsg == null && effectiveEnd.isAfter(dateFrom)) {
                    var cursor = dateFrom.plusDays(1)
                    var guardDays = 0
                    while (!cursor.isAfter(effectiveEnd) && guardDays < 366) {
                        blockMsg = getNewRequestBlockReason(cursor)
                        if (blockMsg != null) break
                        cursor = cursor.plusDays(1)
                        guardDays++
                    }
                    if (blockMsg == null) {
                        blockMsg = getNewRequestBlockReason(effectiveEnd)
                    }
                }
                if (blockMsg != null) {"""

    new_loop = """            if (!isEdit) {
                val anchorMonday = ShiftDomainUtils.resolvePeriodAnchorMonday(context)
                var blockMsg: String? = null
                var cursor = dateFrom
                var guardPeriods = 0
                while (!cursor.isAfter(effectiveEnd) && guardPeriods < 24) {
                    blockMsg = getNewRequestBlockReason(cursor)
                    if (blockMsg != null) break
                    cursor = ShiftDomainUtils.resolvePeriodRange(cursor, anchorMonday).end.plusDays(1)
                    guardPeriods++
                }
                if (blockMsg == null) {
                    blockMsg = getNewRequestBlockReason(effectiveEnd)
                }
                if (blockMsg != null) {"""

    if old_loop in text:
        text = text.replace(old_loop, new_loop, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsFormSheet.kt: jaksokohtainen estotarkistus (hyppää 3 vk jaksojen yli)")
        return True
    print("  [OK - jo sovellettu] NativeRequestsFormSheet.kt")
    return False


# 5. DayListEntry.weekLabel & SyncResult.extendedIncluded poisto
SIMPLE_CLEANUPS: list[tuple[str, list[tuple[str, str]]]] = [
    (
        "NumeronParser.kt",
        [
            ("    val weekLabel: String,\n", ""),
            (
                """        val entries = mutableListOf<DayListEntry>()
        var currentWeekLabel = ""

        for (el in doc.select(".schedule-week-separator, div.schedule-day-container[date]")) {
            if (el.hasClass("schedule-week-separator")) {
                currentWeekLabel = el.selectFirst(".schedule-week-separator-text")
                    ?.text()
                    ?.replace(WHITESPACE_REGEX, " ")
                    ?.trim()
                    .orEmpty()
                continue
            }""",
                """        val entries = mutableListOf<DayListEntry>()

        for (el in doc.select("div.schedule-day-container[date]")) {""",
            ),
            ("                    weekLabel = currentWeekLabel,\n", ""),
        ],
    ),
    (
        "NumeronApiClient.kt",
        [
            ('                            weekLabel = "",\n', ""),
            ('                    weekLabel = "",\n', ""),
        ],
    ),
    (
        "NativeShiftsWeekListSheet.kt",
        [
            ('    val weekLabel = "${wkMon.format(FMT_SHORT_DATE)}–${wkMon.plusDays(6).format(FMT_DATE_SINGLE)}"\n', ""),
            ("                weekLabel = weekLabel,\n", ""),
        ],
    ),
    (
        "ShiftSyncCoordinator.kt",
        [
            (
                """    data class SyncResult(
        val shifts: List<WorkShift>,
        val fetchedMonths: Set<YearMonth>,
        val extendedIncluded: Boolean
    )""",
                """    data class SyncResult(
        val shifts: List<WorkShift>,
        val fetchedMonths: Set<YearMonth>
    )""",
            ),
            (
                """        SyncResult(
            shifts = merged,
            fetchedMonths = fetchedMonths,
            extendedIncluded = allExtendedSucceeded
        )""",
                """        SyncResult(
            shifts = merged,
            fetchedMonths = fetchedMonths
        )""",
            ),
        ],
    ),
    (
        "ShiftReminderReceiver.kt",
        [
            (
                "ShiftSyncCoordinator.SyncResult(emptyList(), emptySet(), extendedIncluded = false)",
                "ShiftSyncCoordinator.SyncResult(emptyList(), emptySet())",
            ),
        ],
    ),
]


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, fn in [
        ("UiStyleHelper.kt", patch_ui_style_helper),
        ("PeriodBalanceManager.kt", patch_period_balance_manager),
        ("NativeRequestsFormSheet.kt", patch_requests_form_sheet),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    changed += len(patch_settings_theme_cache(pkg))

    for fname, pairs in SIMPLE_CLEANUPS:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        text, nl = read_text_keep_nl(p)
        orig = text
        for old_s, new_s in pairs:
            if old_s in text:
                text = text.replace(old_s, new_s)
        text = remove_unused_imports_in_text(text)
        if text != orig:
            write_text_keep_nl(p, text, nl)
            print(f"  [PÄIVITETTY] {fname}")
            changed += 1
        else:
            print(f"  [OK - jo sovellettu] {fname}")

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
