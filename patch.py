#!/usr/bin/env python3
# Numeron Vuorovahti - Idempotentti arkkitehtuurin pilkkomispatch (patch.py)
# Tarkoitettu ajettavaksi edellisen korjauspatchin jäljiltä (toimii idempotentisti).
# Pilkkoo 5 suurinta tiedostoa 10 uuteen selkeään tiedostoon muuttamatta julkisia rajapintoja:
#   1. NativeShiftsView.kt      -> NativeShiftsPeriodBar.kt, NativeShiftsDialogs.kt,
#                                  NativeShiftsSearchSheet.kt, NativeShiftsWeekListSheet.kt
#   2. NativeStampView.kt       -> NativeStampFormSheet.kt
#   3. QuickStampActivity.kt    -> QuickStampOverlayViews.kt, QuickStampGreetingHelper.kt
#   4. NumeronApiClient.kt      -> NumeronApiModels.kt, NumeronCacheStore.kt
#   5. SettingsDialogHelper.kt  -> SettingsSystemHelper.kt
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa sen.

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


def write_if_changed(path: Path, content: str, nl: str = "\n") -> bool:
    if path.exists():
        cur, _ = read_text_keep_nl(path)
        if cur == content.replace("\r\n", "\n"):
            return False
    write_text_keep_nl(path, content, nl)
    return True


def _find_delimited_block(lines: list[str], prefix: str, open_ch: str, close_ch: str) -> tuple[int, int] | None:
    start = None
    for i, line in enumerate(lines):
        if line.startswith(prefix):
            start = i
            break
    if start is None:
        return None
    depth = 0
    started = False
    in_str = False
    in_triple = False
    for idx in range(start, len(lines)):
        line = lines[idx]
        j = 0
        while j < len(line):
            if in_triple:
                if line[j : j + 3] == '"""':
                    in_triple = False
                    j += 3
                    continue
                j += 1
                continue
            ch = line[j]
            if not in_str and line[j : j + 3] == '"""':
                in_triple = True
                j += 3
                continue
            if ch == '"' and (j == 0 or line[j - 1] != "\\"):
                in_str = not in_str
            elif not in_str:
                if line[j : j + 2] == "//":
                    break
                if ch == open_ch:
                    depth += 1
                    started = True
                elif ch == close_ch:
                    depth -= 1
                    if started and depth == 0:
                        return start, idx
            j += 1
    raise RuntimeError(f"Sulkematon lohko alkaen riviltä {start + 1}: {prefix}")


def find_brace_block(lines: list[str], prefix: str) -> tuple[int, int] | None:
    return _find_delimited_block(lines, prefix, "{", "}")


def find_paren_block(lines: list[str], prefix: str) -> tuple[int, int] | None:
    return _find_delimited_block(lines, prefix, "(", ")")


def dedent_block(block_lines: list[str], spaces: int = 4) -> str:
    prefix = " " * spaces
    return "\n".join(l[spaces:] if l.startswith(prefix) else l for l in block_lines)


def prune_unused_imports(text: str) -> str:
    lines = text.splitlines()
    body = "\n".join(
        l for l in lines if not l.strip().startswith("import ") and not l.strip().startswith("package ")
    )
    kept = []
    for line in lines:
        m = re.match(r"^import\s+([A-Za-z0-9_.]+)(?:\s+as\s+([A-Za-z0-9_]+))?\s*$", line.strip())
        if m and not m.group(1).endswith(".*"):
            sym = m.group(2) or m.group(1).split(".")[-1]
            if not re.search(r"\b" + re.escape(sym) + r"\b", body):
                continue
        kept.append(line)
    res = "\n".join(kept)
    if text.endswith("\n") and not res.endswith("\n"):
        res += "\n"
    return res


def remove_line_ranges(lines: list[str], ranges: list[tuple[int, int]]) -> list[str]:
    to_remove = set()
    for s, e in ranges:
        to_remove.update(range(s, e + 1))
        if e + 1 < len(lines) and lines[e + 1].strip() == "":
            to_remove.add(e + 1)
    return [l for idx, l in enumerate(lines) if idx not in to_remove]


# =============================================================================
# 1. QuickStampActivity.kt -> QuickStampOverlayViews.kt + QuickStampGreetingHelper.kt
# =============================================================================
def split_quick_stamp_activity(pkg: Path) -> int:
    qsa_path = pkg / "QuickStampActivity.kt"
    views_path = pkg / "QuickStampOverlayViews.kt"
    greet_path = pkg / "QuickStampGreetingHelper.kt"
    if not qsa_path.exists():
        return 0

    text, nl = read_text_keep_nl(qsa_path)
    orig = text
    lines = text.splitlines()
    changed = 0

    glow_r = find_brace_block(lines, "    private class GlowCardView(")
    ind_r = find_brace_block(lines, "    private class QuickStampIndicatorView(")
    if glow_r and ind_r:
        glow_code = dedent_block(lines[glow_r[0] : glow_r[1] + 1], 4).replace(
            "private class GlowCardView(", "internal class GlowCardView(", 1
        )
        ind_code = dedent_block(lines[ind_r[0] : ind_r[1] + 1], 4).replace(
            "private class QuickStampIndicatorView(", "internal class QuickStampIndicatorView(", 1
        )
        views_file = (
            "package fi.numeron.vuorovahti\n\n"
            "import android.animation.ValueAnimator\n"
            "import android.content.Context\n"
            "import android.graphics.Canvas\n"
            "import android.graphics.Color\n"
            "import android.graphics.LinearGradient\n"
            "import android.graphics.Paint\n"
            "import android.graphics.Path\n"
            "import android.graphics.PathMeasure\n"
            "import android.graphics.RadialGradient\n"
            "import android.graphics.RectF\n"
            "import android.graphics.Shader\n"
            "import android.view.Gravity\n"
            "import android.view.View\n"
            "import android.view.animation.DecelerateInterpolator\n"
            "import android.view.animation.LinearInterpolator\n"
            "import android.view.animation.OvershootInterpolator\n"
            "import android.widget.LinearLayout\n"
            "import androidx.core.graphics.ColorUtils\n\n"
            + glow_code
            + "\n\n"
            + ind_code
            + "\n"
        )
        if write_if_changed(views_path, views_file, nl):
            print("  [LUOTU] QuickStampOverlayViews.kt (GlowCardView, QuickStampIndicatorView)")
            changed += 1
        lines = remove_line_ranges(lines, [glow_r, ind_r])

    tone_idx = next((i for i, l in enumerate(lines) if l.startswith("    private enum class GreetingTone")), None)
    ctx_r = find_brace_block(lines, "    private enum class GreetingContext")
    pay_r = find_paren_block(lines, "    private data class GreetingPayload(")
    vac_r = find_brace_block(lines, "    private fun isVacationLeave(")
    det_r = find_brace_block(lines, "    private fun detectGreetingContext(")
    bld_r = find_brace_block(lines, "    private fun buildGreeting(")
    if tone_idx is not None and ctx_r and pay_r and vac_r and det_r and bld_r:
        tone_code = dedent_block([lines[tone_idx]], 4).replace("private enum class ", "internal enum class ", 1)
        ctx_code = dedent_block(lines[ctx_r[0] : ctx_r[1] + 1], 4).replace("private enum class ", "internal enum class ", 1)
        pay_code = dedent_block(lines[pay_r[0] : pay_r[1] + 1], 4).replace("private data class ", "internal data class ", 1)

        vac_code = "\n".join(lines[vac_r[0] : vac_r[1] + 1])
        det_code = "\n".join(lines[det_r[0] : det_r[1] + 1])
        det_code = det_code.replace(
            "    private fun detectGreetingContext(isEnding: Boolean): Pair<GreetingContext, String?> {",
            "    private fun detectGreetingContext(context: Context, isEnding: Boolean): Pair<GreetingContext, String?> {",
            1,
        )
        det_code = (
            det_code.replace("DemoModeHelper.isEnglish(this)", "DemoModeHelper.isEnglish(context)")
            .replace("DemoModeHelper.isDemoEnabled(this)", "DemoModeHelper.isDemoEnabled(context)")
            .replace("DemoModeHelper.generateDemoWorkShifts(this)", "DemoModeHelper.generateDemoWorkShifts(context)")
            .replace("CalendarSyncHelper.loadCachedShifts(this)", "CalendarSyncHelper.loadCachedShifts(context)")
        )

        bld_code = "\n".join(lines[bld_r[0] : bld_r[1] + 1])
        bld_code = bld_code.replace(
            "    private fun buildGreeting(\n        isEnding: Boolean\n    ): GreetingPayload {",
            "    fun buildGreeting(\n        context: Context,\n        isEnding: Boolean\n    ): GreetingPayload {",
            1,
        )
        bld_code = bld_code.replace(
            "val (ctx, holidayName) = detectGreetingContext(isEnding)",
            "val (ctx, holidayName) = detectGreetingContext(context, isEnding)",
            1,
        ).replace(
            "val en = DemoModeHelper.isEnglish(this)",
            "val en = DemoModeHelper.isEnglish(context)",
            1,
        )

        greet_file = (
            "package fi.numeron.vuorovahti\n\n"
            "import android.content.Context\n"
            "import java.time.DayOfWeek\n"
            "import java.time.LocalDate\n"
            "import java.time.LocalDateTime\n"
            "import java.time.LocalTime\n"
            "import java.time.temporal.ChronoUnit\n\n"
            + tone_code
            + "\n\n"
            + ctx_code
            + "\n\n"
            + pay_code
            + "\n\n"
            "internal object QuickStampGreetingHelper {\n\n"
            + vac_code
            + "\n\n"
            + det_code
            + "\n\n"
            + bld_code
            + "\n}\n"
        )
        if write_if_changed(greet_path, greet_file, nl):
            print("  [LUOTU] QuickStampGreetingHelper.kt (tervehdyslogiikka ja mallit)")
            changed += 1

        lines = remove_line_ranges(
            lines,
            [(tone_idx, tone_idx), ctx_r, pay_r, vac_r, det_r, bld_r],
        )

    text = "\n".join(lines) + "\n"
    text = text.replace(
        "val finalGreeting = buildGreeting(isEnding)",
        "val finalGreeting = QuickStampGreetingHelper.buildGreeting(this, isEnding)",
    )
    text = prune_unused_imports(text)

    if text != orig:
        write_text_keep_nl(qsa_path, text, nl)
        print("  [PÄIVITETTY] QuickStampActivity.kt (siirretty näkymät ja tervehdysgeneraattori)")
        changed += 1
    elif changed == 0:
        print("  [OK - jo pilkottu] QuickStampActivity.kt")
    return changed


# =============================================================================
# 2. NumeronApiClient.kt -> NumeronApiModels.kt + NumeronCacheStore.kt
# =============================================================================
def split_numeron_api_client(pkg: Path) -> int:
    nac_path = pkg / "NumeronApiClient.kt"
    models_path = pkg / "NumeronApiModels.kt"
    cache_path = pkg / "NumeronCacheStore.kt"
    if not nac_path.exists():
        return 0

    text, nl = read_text_keep_nl(nac_path)
    orig = text
    changed = 0

    m_models = re.search(
        r"(data class PersonRequestItem\([\s\S]*?sealed class RequestSubmitResult \{[\s\S]*?\n\})\n\nobject NumeronApiClient \{",
        text,
    )
    if m_models:
        models_block = m_models.group(1)
        models_file = (
            "package fi.numeron.vuorovahti\n\n"
            "import java.time.LocalDate\n\n"
            + models_block
            + "\n"
        )
        if write_if_changed(models_path, models_file, nl):
            print("  [LUOTU] NumeronApiModels.kt (API-tietomallit)")
            changed += 1
        text = text[: m_models.start()] + "object NumeronApiClient {" + text[m_models.end() :]

    lines = text.splitlines()
    wfa_r = find_brace_block(lines, "    private fun writeFileAtomically(")
    if wfa_r is not None:
        save_st_r = find_brace_block(lines, "    fun saveCachedStampingState(context: Context, state: StampingPageState) {")
        load_st_r = find_brace_block(lines, "    fun loadCachedStampingState(context: Context): StampingPageState? {")
        req_file_r = find_brace_block(lines, "    private fun requestsCacheFile(")
        save_req_r = find_brace_block(lines, "    private fun saveCachedRequestsJson(")
        load_req_r = find_brace_block(lines, "    fun loadCachedRequests(context: Context, filter: String): List<PersonRequestItem>? {")
        mon_file_r = find_brace_block(lines, "    private fun monthCacheFile(")
        save_mon_r = find_brace_block(lines, "    fun saveMonthDisplayCache(context: Context, data: MonthDisplayData) {")
        load_mon_r = find_brace_block(lines, "    fun loadMonthDisplayCache(context: Context, year: Int, month: Int): MonthDisplayData? {")
        build_mon_r = find_brace_block(lines, "    fun buildMonthDisplayFromCachedShifts(")
        ts_st_r = find_brace_block(lines, "    fun getStampingCacheSavedAtMs(context: Context): Long {")
        ts_req_r = find_brace_block(lines, "    fun getRequestsCacheSavedAtMs(context: Context, filter: String): Long {")
        ts_mon_r = find_brace_block(lines, "    fun getMonthCacheSavedAtMs(context: Context, year: Int, month: Int): Long {")
        st_file_idx = next((i for i, l in enumerate(lines) if l.startswith("    private fun stampingCacheFile(")), None)
        lock_idx = next((i for i, l in enumerate(lines) if l.strip() == "private val cacheIoLock = Any()"), None)

        if all(
            x is not None
            for x in [
                save_st_r,
                load_st_r,
                req_file_r,
                save_req_r,
                load_req_r,
                mon_file_r,
                save_mon_r,
                load_mon_r,
                build_mon_r,
                ts_st_r,
                ts_req_r,
                ts_mon_r,
                st_file_idx,
                lock_idx,
            ]
        ):
            def grab(r: tuple[int, int]) -> str:
                return "\n".join(lines[r[0] : r[1] + 1])

            save_req_code = grab(save_req_r).replace(
                "    private fun saveCachedRequestsJson(", "    fun saveCachedRequestsJson(", 1
            )
            load_req_code = grab(load_req_r).replace(
                "parseRequestsJson(context, file.readText(Charsets.UTF_8))",
                "NumeronApiClient.parseRequestsJson(context, file.readText(Charsets.UTF_8))",
                1,
            )

            cache_file = (
                "package fi.numeron.vuorovahti\n\n"
                "import android.content.Context\n"
                "import org.json.JSONArray\n"
                "import org.json.JSONObject\n"
                "import java.io.File\n"
                "import java.time.LocalDate\n"
                "import java.time.YearMonth\n"
                "import java.util.Locale\n\n"
                "internal object NumeronCacheStore {\n\n"
                "    private val cacheIoLock = Any()\n\n"
                "    private fun normalizeRequestFilter(filter: String): String = when (filter) {\n"
                '        "old", "removed" -> filter\n'
                '        else -> "active"\n'
                "    }\n\n"
                + grab(wfa_r)
                + "\n\n"
                + lines[st_file_idx]
                + "\n\n"
                + grab(save_st_r)
                + "\n\n"
                + grab(load_st_r)
                + "\n\n"
                + grab(req_file_r)
                + "\n\n"
                + save_req_code
                + "\n\n"
                + load_req_code
                + "\n\n"
                + grab(mon_file_r)
                + "\n\n"
                + grab(save_mon_r)
                + "\n\n"
                + grab(load_mon_r)
                + "\n\n"
                + grab(build_mon_r)
                + "\n\n"
                + grab(ts_st_r)
                + "\n\n"
                + grab(ts_req_r)
                + "\n\n"
                + grab(ts_mon_r)
                + "\n}\n"
            )
            if write_if_changed(cache_path, cache_file, nl):
                print("  [LUOTU] NumeronCacheStore.kt (levyvälimuistit ja kuukausimuunnokset)")
                changed += 1

            lines = remove_line_ranges(
                lines,
                [
                    (lock_idx, lock_idx),
                    wfa_r,
                    (st_file_idx, st_file_idx),
                    save_st_r,
                    load_st_r,
                    req_file_r,
                    save_req_r,
                    load_req_r,
                    mon_file_r,
                    save_mon_r,
                    load_mon_r,
                    build_mon_r,
                    ts_st_r,
                    ts_req_r,
                    ts_mon_r,
                ],
            )
            delegates = """
    fun saveCachedStampingState(context: Context, state: StampingPageState) =
        NumeronCacheStore.saveCachedStampingState(context, state)

    fun loadCachedStampingState(context: Context): StampingPageState? =
        NumeronCacheStore.loadCachedStampingState(context)

    fun loadCachedRequests(context: Context, filter: String): List<PersonRequestItem>? =
        NumeronCacheStore.loadCachedRequests(context, filter)

    fun saveMonthDisplayCache(context: Context, data: MonthDisplayData) =
        NumeronCacheStore.saveMonthDisplayCache(context, data)

    fun loadMonthDisplayCache(context: Context, year: Int, month: Int): MonthDisplayData? =
        NumeronCacheStore.loadMonthDisplayCache(context, year, month)

    fun buildMonthDisplayFromCachedShifts(
        shifts: List<WorkShift>,
        year: Int,
        month: Int
    ): MonthDisplayData? = NumeronCacheStore.buildMonthDisplayFromCachedShifts(shifts, year, month)

    fun getStampingCacheSavedAtMs(context: Context): Long =
        NumeronCacheStore.getStampingCacheSavedAtMs(context)

    fun getRequestsCacheSavedAtMs(context: Context, filter: String): Long =
        NumeronCacheStore.getRequestsCacheSavedAtMs(context, filter)

    fun getMonthCacheSavedAtMs(context: Context, year: Int, month: Int): Long =
        NumeronCacheStore.getMonthCacheSavedAtMs(context, year, month)
"""
            text = "\n".join(lines) + "\n"
            text = text.replace(
                "saveCachedRequestsJson(context, filter, json)",
                "NumeronCacheStore.saveCachedRequestsJson(context, filter, json)",
            )
            m_end = re.search(r"\n\}\s*$", text)
            if m_end:
                text = text[: m_end.start()] + "\n" + delegates + "}\n"

    text = prune_unused_imports(text)
    if text != orig:
        write_text_keep_nl(nac_path, text, nl)
        print("  [PÄIVITETTY] NumeronApiClient.kt (delegaatit NumeronCacheStoreen ja siirretyt mallit)")
        changed += 1
    elif changed == 0:
        print("  [OK - jo pilkottu] NumeronApiClient.kt")
    return changed


# =============================================================================
# 3. NativeStampView.kt -> NativeStampFormSheet.kt
# =============================================================================
def split_native_stamp_view(pkg: Path) -> int:
    nsv_path = pkg / "NativeStampView.kt"
    form_path = pkg / "NativeStampFormSheet.kt"
    if not nsv_path.exists():
        return 0

    text, nl = read_text_keep_nl(nsv_path)
    orig = text
    lines = text.splitlines()
    changed = 0

    rc_r = find_brace_block(lines, "    private fun showReasonCodeDialog() {")
    sf_r = find_brace_block(lines, "    private fun showStampFormSheet(stampId: Long?) {")
    cb_r = find_brace_block(lines, "    private fun createSheetCloseButton(")

    if rc_r and sf_r and cb_r:
        rc_code = dedent_block(lines[rc_r[0] : rc_r[1] + 1], 4).replace(
            "private fun showReasonCodeDialog()", "internal fun NativeStampView.showReasonCodeDialog()", 1
        )
        sf_code = dedent_block(lines[sf_r[0] : sf_r[1] + 1], 4).replace(
            "private fun showStampFormSheet(", "internal fun NativeStampView.showStampFormSheet(", 1
        )
        cb_code = dedent_block(lines[cb_r[0] : cb_r[1] + 1], 4).replace(
            "private fun createSheetCloseButton(", "internal fun NativeStampView.createSheetCloseButton(", 1
        )

        form_file = (
            "package fi.numeron.vuorovahti\n\n"
            "import android.content.res.ColorStateList\n"
            "import android.graphics.Color\n"
            "import android.graphics.Typeface\n"
            "import android.graphics.drawable.GradientDrawable\n"
            "import android.text.Editable\n"
            "import android.text.InputFilter\n"
            "import android.text.TextWatcher\n"
            "import android.util.TypedValue\n"
            "import android.view.Gravity\n"
            "import android.view.View\n"
            "import android.widget.Button\n"
            "import android.widget.EditText\n"
            "import android.widget.LinearLayout\n"
            "import android.widget.LinearLayout.HORIZONTAL\n"
            "import android.widget.LinearLayout.LayoutParams\n"
            "import android.widget.LinearLayout.VERTICAL\n"
            "import android.widget.ProgressBar\n"
            "import android.widget.TextView\n"
            "import android.widget.Toast\n"
            "import fi.numeron.vuorovahti.NativeStampView.Companion.FMT_FULL_DATE\n"
            "import fi.numeron.vuorovahti.NativeStampView.Companion.FMT_TIME\n"
            "import kotlinx.coroutines.launch\n"
            "import java.time.LocalDate\n"
            "import java.time.LocalTime\n\n"
            + rc_code
            + "\n\n"
            + sf_code
            + "\n\n"
            + cb_code
            + "\n"
        )
        if write_if_changed(form_path, form_file, nl):
            print("  [LUOTU] NativeStampFormSheet.kt (syykoodivalitsin ja leimauksen muokkaus-/lisäyslomake)")
            changed += 1

        lines = remove_line_ranges(lines, [rc_r, sf_r, cb_r])
        text = "\n".join(lines) + "\n"

        replacements = [
            (
                "class NativeStampView(\n    private val context: Context,\n    private val scope: CoroutineScope,",
                "class NativeStampView(\n    context: Context,\n    internal val scope: CoroutineScope,",
            ),
            (
                "        private val FMT_TIME: DateTimeFormatter =",
                "        internal val FMT_TIME: DateTimeFormatter =",
            ),
            (
                "        private val FMT_FULL_DATE: DateTimeFormatter =",
                "        internal val FMT_FULL_DATE: DateTimeFormatter =",
            ),
            ("    private var currentState: StampingPageState? = null", "    internal var currentState: StampingPageState? = null"),
            ("    private var selectedReasonCodeId: Int = 0", "    internal var selectedReasonCodeId: Int = 0"),
            ("    private var lastNetworkFetchMs: Long = 0L", "    internal var lastNetworkFetchMs: Long = 0L"),
            ("    private fun updateOptionsToggleText() {", "    internal fun updateOptionsToggleText() {"),
            (
                "    private fun renderStateIfChanged(state: StampingPageState, forceRender: Boolean = false) {",
                "    internal fun renderStateIfChanged(state: StampingPageState, forceRender: Boolean = false) {",
            ),
            (
                "    private fun loadState(forceNetwork: Boolean, fromSwipe: Boolean = false) {",
                "    internal fun loadState(forceNetwork: Boolean, fromSwipe: Boolean = false) {",
            ),
            (
                "    private fun dp(value: Int): Int = UiStyleHelper.dp(context, value)",
                "    internal fun dp(value: Int): Int = UiStyleHelper.dp(context, value)",
            ),
        ]
        for old_s, new_s in replacements:
            if old_s in text:
                text = text.replace(old_s, new_s, 1)

    text = prune_unused_imports(text)
    if text != orig:
        write_text_keep_nl(nsv_path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt (lomake- ja syykoodidialogit siirretty)")
        changed += 1
    elif changed == 0:
        print("  [OK - jo pilkottu] NativeStampView.kt")
    return changed


# =============================================================================
# 4. NativeShiftsView.kt -> PeriodBar + Dialogs + SearchSheet + WeekListSheet
# =============================================================================
def split_native_shifts_view(pkg: Path) -> int:
    nsv_path = pkg / "NativeShiftsView.kt"
    pbar_path = pkg / "NativeShiftsPeriodBar.kt"
    dlgs_path = pkg / "NativeShiftsDialogs.kt"
    srch_path = pkg / "NativeShiftsSearchSheet.kt"
    week_path = pkg / "NativeShiftsWeekListSheet.kt"
    if not nsv_path.exists():
        return 0

    text, nl = read_text_keep_nl(nsv_path)
    orig = text
    lines = text.splitlines()
    changed = 0

    pbar_r = find_brace_block(lines, "    private class PeriodAccentGroup(")
    srch_row_r = find_paren_block(lines, "    private data class SearchRow(")
    more_r = find_brace_block(lines, "    private fun showMoreActionsSheet() {")
    psum_r = find_brace_block(lines, "    private fun showPeriodSummaryDialog(")
    reqblk_r = find_brace_block(lines, "    private fun getNewRequestBlockReason(")
    day_r = find_brace_block(lines, "    private fun showDayDetailsDialog(")
    mjump_r = find_brace_block(lines, "    private fun showMonthJumpDialog() {")
    srch_r = find_brace_block(lines, "    private fun showShiftSearchSheet() {")
    demowk_r = find_brace_block(lines, "    private fun buildDemoWeekEntries(")
    reqwk_r = find_brace_block(lines, "    private fun isNewRequestBlockedForPeriod(")
    wklist_r = find_brace_block(lines, "    private fun showSurroundingDaysListSheet(")

    ranges_to_remove: list[tuple[int, int]] = []

    if pbar_r:
        pbar_code = dedent_block(lines[pbar_r[0] : pbar_r[1] + 1], 4).replace(
            "private class PeriodAccentGroup(", "internal class PeriodAccentGroup(", 1
        )
        pbar_file = (
            "package fi.numeron.vuorovahti\n\n"
            "import android.content.Context\n"
            "import android.graphics.Canvas\n"
            "import android.graphics.Color\n"
            "import android.graphics.LinearGradient\n"
            "import android.graphics.Paint\n"
            "import android.graphics.Path\n"
            "import android.graphics.RectF\n"
            "import android.graphics.Shader\n"
            "import android.widget.LinearLayout\n"
            "import kotlin.math.ceil\n\n"
            + pbar_code
            + "\n"
        )
        if write_if_changed(pbar_path, pbar_file, nl):
            print("  [LUOTU] NativeShiftsPeriodBar.kt (PeriodAccentGroup)")
            changed += 1
        ranges_to_remove.append(pbar_r)

    if more_r and psum_r and reqblk_r and day_r and mjump_r:
        more_code = dedent_block(lines[more_r[0] : more_r[1] + 1], 4).replace(
            "private fun showMoreActionsSheet()", "internal fun NativeShiftsView.showMoreActionsSheet()", 1
        )
        psum_code = dedent_block(lines[psum_r[0] : psum_r[1] + 1], 4).replace(
            "private fun showPeriodSummaryDialog(", "internal fun NativeShiftsView.showPeriodSummaryDialog(", 1
        )
        reqblk_code = dedent_block(lines[reqblk_r[0] : reqblk_r[1] + 1], 4).replace(
            "private fun getNewRequestBlockReason(", "internal fun NativeShiftsView.getNewRequestBlockReason(", 1
        )
        day_code = dedent_block(lines[day_r[0] : day_r[1] + 1], 4).replace(
            "private fun showDayDetailsDialog(", "internal fun NativeShiftsView.showDayDetailsDialog(", 1
        )
        mjump_code = dedent_block(lines[mjump_r[0] : mjump_r[1] + 1], 4).replace(
            "private fun showMonthJumpDialog()", "internal fun NativeShiftsView.showMonthJumpDialog()", 1
        )
        dlgs_file = (
            "package fi.numeron.vuorovahti\n\n"
            "import android.content.Context\n"
            "import android.graphics.Color\n"
            "import android.graphics.Typeface\n"
            "import android.util.TypedValue\n"
            "import android.view.Gravity\n"
            "import android.view.View\n"
            "import android.widget.Button\n"
            "import android.widget.ImageButton\n"
            "import android.widget.ImageView\n"
            "import android.widget.LinearLayout\n"
            "import android.widget.LinearLayout.HORIZONTAL\n"
            "import android.widget.LinearLayout.LayoutParams\n"
            "import android.widget.LinearLayout.VERTICAL\n"
            "import android.widget.TextView\n"
            "import android.widget.Toast\n"
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.EN_SHORT_MONTHS\n"
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.EN_WEEKDAYS\n"
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.FI_SHORT_MONTHS\n"
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.FI_WEEKDAYS\n"
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_DATE_PADDED\n"
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_DATE_SINGLE\n"
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_TIME\n"
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.PERIOD_DAYS\n"
            "import fi.numeron.vuorovahti.NativeShiftsView.PeriodStats\n"
            "import kotlinx.coroutines.Dispatchers\n"
            "import kotlinx.coroutines.launch\n"
            "import kotlinx.coroutines.withContext\n"
            "import java.time.DayOfWeek\n"
            "import java.time.Instant\n"
            "import java.time.LocalDate\n"
            "import java.time.YearMonth\n"
            "import java.time.ZoneId\n"
            "import java.time.ZoneOffset\n"
            "import java.time.temporal.ChronoUnit\n\n"
            + more_code
            + "\n\n"
            + psum_code
            + "\n\n"
            + reqblk_code
            + "\n\n"
            + day_code
            + "\n\n"
            + mjump_code
            + "\n"
        )
        if write_if_changed(dlgs_path, dlgs_file, nl):
            print("  [LUOTU] NativeShiftsDialogs.kt (toimintovalikko, jaksokooste, päiväkortti, kuukausivalitsin)")
            changed += 1
        ranges_to_remove.extend([more_r, psum_r, reqblk_r, day_r, mjump_r])

    if srch_row_r and srch_r:
        srch_row_code = dedent_block(lines[srch_row_r[0] : srch_row_r[1] + 1], 4).replace(
            "private data class SearchRow(", "internal data class SearchRow(", 1
        )
        srch_code = dedent_block(lines[srch_r[0] : srch_r[1] + 1], 4).replace(
            "private fun showShiftSearchSheet()", "internal fun NativeShiftsView.showShiftSearchSheet()", 1
        )
        srch_file = (
            "package fi.numeron.vuorovahti\n\n"
            "import android.content.Context\n"
            "import android.graphics.Color\n"
            "import android.graphics.Typeface\n"
            "import android.graphics.drawable.GradientDrawable\n"
            "import android.util.TypedValue\n"
            "import android.view.Gravity\n"
            "import android.view.View\n"
            "import android.widget.Button\n"
            "import android.widget.HorizontalScrollView\n"
            "import android.widget.ImageView\n"
            "import android.widget.LinearLayout\n"
            "import android.widget.LinearLayout.HORIZONTAL\n"
            "import android.widget.LinearLayout.LayoutParams\n"
            "import android.widget.LinearLayout.VERTICAL\n"
            "import android.widget.TextView\n"
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.EN_WEEKDAYS\n"
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.FI_WEEKDAYS\n"
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_DATE_SINGLE\n"
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_SHORT_DATE\n"
            "import fi.numeron.vuorovahti.NativeShiftsView.ShiftKind\n"
            "import kotlinx.coroutines.Dispatchers\n"
            "import kotlinx.coroutines.launch\n"
            "import kotlinx.coroutines.withContext\n"
            "import java.time.DayOfWeek\n"
            "import java.time.LocalDate\n"
            "import java.time.YearMonth\n"
            "import java.time.temporal.TemporalAdjusters\n"
            "import java.time.temporal.WeekFields\n\n"
            + srch_row_code
            + "\n\n"
            + srch_code
            + "\n"
        )
        if write_if_changed(srch_path, srch_file, nl):
            print("  [LUOTU] NativeShiftsSearchSheet.kt (vuorojen ja vapaaviikonloppujen haku)")
            changed += 1
        ranges_to_remove.extend([srch_row_r, srch_r])

    if demowk_r and reqwk_r and wklist_r:
        demowk_code = dedent_block(lines[demowk_r[0] : demowk_r[1] + 1], 4).replace(
            "private fun buildDemoWeekEntries(", "internal fun NativeShiftsView.buildDemoWeekEntries(", 1
        )
        reqwk_code = dedent_block(lines[reqwk_r[0] : reqwk_r[1] + 1], 4).replace(
            "private fun isNewRequestBlockedForPeriod(", "internal fun NativeShiftsView.isNewRequestBlockedForPeriod(", 1
        )
        wklist_code = dedent_block(lines[wklist_r[0] : wklist_r[1] + 1], 4).replace(
            "private fun showSurroundingDaysListSheet(", "internal fun NativeShiftsView.showSurroundingDaysListSheet(", 1
        )
        week_file = (
            "package fi.numeron.vuorovahti\n\n"
            "import android.content.Context\n"
            "import android.content.res.ColorStateList\n"
            "import android.graphics.Color\n"
            "import android.graphics.Typeface\n"
            "import android.util.TypedValue\n"
            "import android.view.Gravity\n"
            "import android.view.MotionEvent\n"
            "import android.view.View\n"
            "import android.widget.Button\n"
            "import android.widget.FrameLayout\n"
            "import android.widget.LinearLayout\n"
            "import android.widget.LinearLayout.HORIZONTAL\n"
            "import android.widget.LinearLayout.LayoutParams\n"
            "import android.widget.LinearLayout.VERTICAL\n"
            "import android.widget.ProgressBar\n"
            "import android.widget.ScrollView\n"
            "import android.widget.TextView\n"
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.EN_WEEKDAYS\n"
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.FI_WEEKDAYS\n"
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_DATE_PADDED\n"
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_DATE_SINGLE\n"
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.FMT_SHORT_DATE\n"
            "import fi.numeron.vuorovahti.NativeShiftsView.Companion.PERIOD_DAYS\n"
            "import kotlinx.coroutines.Job\n"
            "import kotlinx.coroutines.launch\n"
            "import java.time.DayOfWeek\n"
            "import java.time.LocalDate\n"
            "import java.time.YearMonth\n"
            "import java.time.temporal.ChronoUnit\n"
            "import kotlin.math.abs\n\n"
            + demowk_code
            + "\n\n"
            + reqwk_code
            + "\n\n"
            + wklist_code
            + "\n"
        )
        if write_if_changed(week_path, week_file, nl):
            print("  [LUOTU] NativeShiftsWeekListSheet.kt (viikkoluettelo)")
            changed += 1
        ranges_to_remove.extend([demowk_r, reqwk_r, wklist_r])

    if ranges_to_remove:
        lines = remove_line_ranges(lines, ranges_to_remove)
        text = "\n".join(lines) + "\n"

        replacements = [
            (
                "class NativeShiftsView(\n    private val context: Context,\n    private val scope: CoroutineScope,\n    private val onOpenRequestSheet:",
                "class NativeShiftsView(\n    context: Context,\n    internal val scope: CoroutineScope,\n    internal val onOpenRequestSheet:",
            ),
            ("    private enum class ShiftKind {", "    internal enum class ShiftKind {"),
            ("    private data class PeriodRange(", "    internal data class PeriodRange("),
            ("    private data class PeriodStats(", "    internal data class PeriodStats("),
            ("    private data class PeriodNumbering(", "    internal data class PeriodNumbering("),
            ("        private const val PERIOD_DAYS = 21L", "        internal const val PERIOD_DAYS = 21L"),
            ("        private val FMT_SHORT_DATE: DateTimeFormatter =", "        internal val FMT_SHORT_DATE: DateTimeFormatter ="),
            ("        private val FMT_DATE_SINGLE: DateTimeFormatter =", "        internal val FMT_DATE_SINGLE: DateTimeFormatter ="),
            ("        private val FMT_DATE_PADDED: DateTimeFormatter =", "        internal val FMT_DATE_PADDED: DateTimeFormatter ="),
            ("        private val FMT_TIME: DateTimeFormatter =", "        internal val FMT_TIME: DateTimeFormatter ="),
            ("        private val FI_SHORT_MONTHS = arrayOf(", "        internal val FI_SHORT_MONTHS = arrayOf("),
            ("        private val EN_SHORT_MONTHS = arrayOf(", "        internal val EN_SHORT_MONTHS = arrayOf("),
            ("        private val FI_WEEKDAYS = arrayOf(", "        internal val FI_WEEKDAYS = arrayOf("),
            ("        private val EN_WEEKDAYS = arrayOf(", "        internal val EN_WEEKDAYS = arrayOf("),
            ("    private var displayedMonth: YearMonth = YearMonth.now()", "    internal var displayedMonth: YearMonth = YearMonth.now()"),
            ('    private var lastStatusText: String = ""', '    internal var lastStatusText: String = ""'),
            ("    private fun buildCombinedDayMap():", "    internal fun buildCombinedDayMap():"),
            ("    private fun getMemoryMonth(ym: YearMonth):", "    internal fun getMemoryMonth(ym: YearMonth):"),
            ("    private fun storeMemoryMonth(ym: YearMonth,", "    internal fun storeMemoryMonth(ym: YearMonth,"),
            ("    private fun renderCalendarGridIfChanged(", "    internal fun renderCalendarGridIfChanged("),
            ("    private fun loadMonth(forceNetwork: Boolean,", "    internal fun loadMonth(forceNetwork: Boolean,"),
            ("    private fun resolvePeriodNumbering(", "    internal fun resolvePeriodNumbering("),
            ("    private fun resolvePeriodAnchorMonday():", "    internal fun resolvePeriodAnchorMonday():"),
            ("    private fun resolvePeriodRange(", "    internal fun resolvePeriodRange("),
            ("    private fun classifyShift(", "    internal fun classifyShift("),
            ("    private fun formatShiftBreakdown(", "    internal fun formatShiftBreakdown("),
            ("    private fun createDialogCloseButton(", "    internal fun createDialogCloseButton("),
            ("    private fun computeShortRestMinutes(", "    internal fun computeShortRestMinutes("),
            ("    private fun openShareMenu() {", "    internal fun openShareMenu() {"),
            ("    private fun buildAllowanceCardView(", "    internal fun buildAllowanceCardView("),
            ("    private fun isOtherLocationShift(", "    internal fun isOtherLocationShift("),
            ("    private fun wrapOtherLocationDrawable(", "    internal fun wrapOtherLocationDrawable("),
            ("    private fun pickShiftRgb(", "    internal fun pickShiftRgb("),
            ("    private fun hasAnyEntryInWeek(", "    internal fun hasAnyEntryInWeek("),
            ("    private fun buildRequestsSummaryCardView(", "    internal fun buildRequestsSummaryCardView("),
            ("    private fun openTargetFromRequest(", "    internal fun openTargetFromRequest("),
            ("    private fun dp(value: Int): Int =", "    internal fun dp(value: Int): Int ="),
        ]
        for old_s, new_s in replacements:
            if old_s in text:
                text = text.replace(old_s, new_s, 1)

    text = prune_unused_imports(text)
    if text != orig:
        write_text_keep_nl(nsv_path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt (pilkottu PeriodBar, Dialogs, SearchSheet ja WeekListSheet)")
        changed += 1
    elif changed == 0:
        print("  [OK - jo pilkottu] NativeShiftsView.kt")
    return changed


# =============================================================================
# 5. SettingsDialogHelper.kt -> SettingsSystemHelper.kt
# =============================================================================
SETTINGS_SYSTEM_HELPER_KT = """package fi.numeron.vuorovahti

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.CalendarContract
import android.provider.Settings
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class CalendarOption(
    val id: Long,
    val name: String,
    val accountName: String,
    val accountType: String,
    val isEnglish: Boolean = false
) {
    override fun toString(): String {
        val typeTag = if (accountType == "com.google") "Google" else if (isEnglish) "Local" else "Paikallinen"
        return "$name ($accountName) [$typeTag]"
    }
}

data class ShiftColorChoice(
    val name: String,
    val rgb: Int,
    val enName: String = name,
    val isEnglish: Boolean = false
) {
    override fun toString(): String = if (isEnglish) enName else name
}

internal object SettingsSystemHelper {

    private const val PREFS_NAME = "NumeronPrefs"
    private val FMT_TS_FI: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy 'klo' HH:mm")
    private val FMT_TS_EN: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy 'at' HH:mm")

    fun getAvailableCalendars(context: Context): List<CalendarOption> {
        val en = DemoModeHelper.isEnglish(context)
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return emptyList()
        }
        val list = mutableListOf<Pair<CalendarOption, Boolean>>()
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.ACCOUNT_TYPE,
            CalendarContract.Calendars.IS_PRIMARY
        )
        val selection = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ? AND ${CalendarContract.Calendars.VISIBLE} = 1"
        val selectionArgs = arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString())

        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                val name = cursor.getString(1) ?: (if (en) "Calendar" else "Kalenteri")
                val account = cursor.getString(2) ?: ""
                val accountType = cursor.getString(3) ?: ""
                val isPrimary = cursor.getInt(4) == 1
                list.add(CalendarOption(id, name, account, accountType, en) to isPrimary)
            }
        }
        return list
            .sortedWith(
                compareBy<Pair<CalendarOption, Boolean>>(
                    { if (it.first.accountType == "com.google") 0 else 1 },
                    { if (it.second) 0 else 1 },
                    { it.first.id }
                )
            )
            .map { it.first }
    }

    fun formatTimestamp(ms: Long, fallback: String, en: Boolean = false): String {
        if (ms <= 0L) return fallback
        val fmt = if (en) FMT_TS_EN else FMT_TS_FI
        return Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(fmt)
    }

    fun launchSystemSettingsIntent(context: Context, intent: Intent): Boolean {
        return try {
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun openPlayStorePage(context: Context) {
        val pkg = context.packageName
        val marketIntent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg"))
        if (!launchSystemSettingsIntent(context, marketIntent)) {
            launchSystemSettingsIntent(context, Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$pkg")))
        }
    }

    fun openPrivacyPolicy(context: Context, en: Boolean) {
        val url = SettingsDialogHelper.PRIVACY_POLICY_URL.trim()
        if (url.startsWith("https://") || url.startsWith("http://")) {
            if (!launchSystemSettingsIntent(context, Intent(Intent.ACTION_VIEW, Uri.parse(url)))) {
                Toast.makeText(
                    context,
                    if (en) "Could not open browser" else "Selainta ei voitu avata",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    fun openBatteryOptimizationSettings(context: Context) {
        val pkgUri = Uri.parse("package:${context.packageName}")
        if (!launchSystemSettingsIntent(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))) {
            launchSystemSettingsIntent(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    fun openNotificationSettings(context: Context) {
        val pkgUri = Uri.parse("package:${context.packageName}")
        val notifIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        }
        if (!launchSystemSettingsIntent(context, notifIntent)) {
            launchSystemSettingsIntent(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
        }
    }

    fun openLiveUpdatesSettings(context: Context) {
        val pkgUri = Uri.parse("package:${context.packageName}")
        val liveIntent = Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS").apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            data = pkgUri
        }
        if (!launchSystemSettingsIntent(context, liveIntent)) {
            val fallbackLiveIntent = Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS").apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
            if (!launchSystemSettingsIntent(context, fallbackLiveIntent)) {
                openNotificationSettings(context)
            }
        }
    }

    fun openExactAlarmSettings(context: Context) {
        val pkgUri = Uri.parse("package:${context.packageName}")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val exactIntent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkgUri)
            if (!launchSystemSettingsIntent(context, exactIntent)) {
                launchSystemSettingsIntent(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
            }
        } else {
            launchSystemSettingsIntent(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
        }
    }

    fun areAppNotificationsAllowed(context: Context): Boolean {
        val hasRuntimePerm = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return hasRuntimePerm && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun wipeLocalAppData(appCtx: Context) {
        SecureCredentialManager.clearCredentials(appCtx)
        SessionCookieStore.clear(appCtx)
        PeriodBalanceManager.clearAllBaselines(appCtx)
        CalendarChangeTracker.clearChanges(appCtx)
        ShiftReminderReceiver.cancelActiveStampNotifications(appCtx)
        appCtx.cacheDir?.listFiles()?.forEach { f ->
            if (f.isFile && (f.name.endsWith(".json") || f.name.endsWith(".tmp"))) {
                try { f.delete() } catch (_: Exception) {}
            }
        }
        File(appCtx.cacheDir, "shared_schedules").listFiles()?.forEach { f ->
            try { f.delete() } catch (_: Exception) {}
        }
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
        ShiftWidgetProvider.updateAllWidgets(appCtx)
        QuickStampTileService.requestTileUpdate(appCtx)
    }

    fun testCredentialsAsync(
        baseUrl: String,
        username: String,
        password: String,
        callback: (Boolean, String) -> Unit
    ): Job {
        return CoroutineScope(Dispatchers.IO).launch {
            val (success, msg) = BackgroundAuthHelper.testCredentials(baseUrl, username, password)
            withContext(Dispatchers.Main) {
                callback(success, msg)
            }
        }
    }
}
"""


def split_settings_dialog_helper(pkg: Path) -> int:
    sdh_path = pkg / "SettingsDialogHelper.kt"
    sys_path = pkg / "SettingsSystemHelper.kt"
    if not sdh_path.exists():
        return 0

    text, nl = read_text_keep_nl(sdh_path)
    orig = text
    changed = 0

    if write_if_changed(sys_path, SETTINGS_SYSTEM_HELPER_KT, nl):
        print("  [LUOTU] SettingsSystemHelper.kt (mallit, kalenterihaku, järjestelmäintentit ja datan tyhjennys)")
        changed += 1

    text = re.sub(
        r"data class CalendarOption\([\s\S]*?data class ShiftColorChoice\([\s\S]*?\n\}\n\nobject SettingsDialogHelper \{",
        "object SettingsDialogHelper {",
        text,
        count=1,
    )

    text = re.sub(
        r'\n    private val FMT_TS_FI: DateTimeFormatter = [^\n]+\n'
        r'    private val FMT_TS_EN: DateTimeFormatter = [^\n]+\n'
        r'    private val FMT_DATE_DMY: DateTimeFormatter = [^\n]+\n',
        "\n",
        text,
        count=1,
    )

    lines = text.splitlines()
    cals_r = find_brace_block(lines, "    fun getAvailableCalendars(context: Context): List<CalendarOption> {")
    fmt_r = find_brace_block(lines, "    private fun formatTimestamp(")
    launch_r = find_brace_block(lines, "        fun launchSystemSettingsIntent(")
    play_r = find_brace_block(lines, "        fun openPlayStorePage()")
    priv_r = find_brace_block(lines, "        fun openPrivacyPolicy()")
    batt_r = find_brace_block(lines, "        fun openBatteryOptimizationSettings()")
    notif_r = find_brace_block(lines, "        fun openNotificationSettings()")
    live_r = find_brace_block(lines, "        fun openLiveUpdatesSettings()")
    exact_r = find_brace_block(lines, "        fun openExactAlarmSettings()")
    allow_r = find_brace_block(lines, "        fun areAppNotificationsAllowed():")
    wipe_r = find_brace_block(lines, "        fun wipeLocalAppData(appCtx: Context) {")
    test_r = find_brace_block(lines, "    private fun testCredentialsAsync(")

    to_rm = [r for r in [cals_r, fmt_r, launch_r, play_r, priv_r, batt_r, notif_r, live_r, exact_r, allow_r, wipe_r, test_r] if r is not None]
    if to_rm:
        lines = remove_line_ranges(lines, to_rm)
        text = "\n".join(lines) + "\n"

        if "fun getAvailableCalendars(context: Context)" not in text:
            text = text.replace(
                "    fun showSettingsDialog(",
                "    fun getAvailableCalendars(context: Context): List<CalendarOption> =\n"
                "        SettingsSystemHelper.getAvailableCalendars(context)\n\n"
                "    fun showSettingsDialog(",
                1,
            )

        call_replacements = [
            ("formatTimestamp(", "SettingsSystemHelper.formatTimestamp("),
            ("openPlayStorePage()", "SettingsSystemHelper.openPlayStorePage(context)"),
            ("openPrivacyPolicy()", "SettingsSystemHelper.openPrivacyPolicy(context, en)"),
            ("openBatteryOptimizationSettings()", "SettingsSystemHelper.openBatteryOptimizationSettings(context)"),
            ("openNotificationSettings()", "SettingsSystemHelper.openNotificationSettings(context)"),
            ("openLiveUpdatesSettings()", "SettingsSystemHelper.openLiveUpdatesSettings(context)"),
            ("openExactAlarmSettings()", "SettingsSystemHelper.openExactAlarmSettings(context)"),
            ("areAppNotificationsAllowed()", "SettingsSystemHelper.areAppNotificationsAllowed(context)"),
            ("wipeLocalAppData(appCtx)", "SettingsSystemHelper.wipeLocalAppData(appCtx)"),
            ("testCredentialsAsync(", "SettingsSystemHelper.testCredentialsAsync("),
        ]
        for old_c, new_c in call_replacements:
            text = re.sub(r"(?<!SettingsSystemHelper\.)" + re.escape(old_c), new_c, text)

    text = prune_unused_imports(text)
    if text != orig:
        write_text_keep_nl(sdh_path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt (järjestelmäapufunktiot ja mallit siirretty)")
        changed += 1
    elif changed == 0:
        print("  [OK - jo pilkottu] SettingsDialogHelper.kt")
    return changed


def main() -> int:
    pkg = find_pkg_dir()
    if pkg is None:
        print("[VIRHE] Paketinhakemistoa fi/numeron/vuorovahti ei löytynyt.")
        return 1

    total = 0
    print(f"Paketinhakemisto: {pkg}\n")
    total += split_quick_stamp_activity(pkg)
    total += split_numeron_api_client(pkg)
    total += split_native_stamp_view(pkg)
    total += split_native_shifts_view(pkg)
    total += split_settings_dialog_helper(pkg)

    print(f"\nValmis! Muokattuja tai luotuja tiedostoja: {total}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
