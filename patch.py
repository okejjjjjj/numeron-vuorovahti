#!/usr/bin/env python3
# Numeron Vuorovahti - Kohta 1.3 + kohdat 2-4: optimoinnit, delegaattien siivous & strings.xml-deduplikaatio (patch.py)
#
# 1.3 Bugi / elinkaari:
#    - SettingsDialogHelper.kt: CoroutineScope(Dispatchers.Main) -> CoroutineScope(SupervisorJob() + Dispatchers.Main)
#
# 2. Optimoinnit:
#    - CalendarChangeTracker.kt & MainActivity.kt: muistivälimuisti getLastChanges()-metodille + preload() IO-säikeessä
#    - UiStyleHelper.kt + NativeShiftsGridRenderer.kt + NativeStampView.kt + NativeShiftsWeekListSheet.kt:
#      välimuistitettu parseColorCached(hex) kuumiin UI-polkuihin
#    - NativeShiftsView.kt: buildCombinedDayMap()-tuloksen muistivälimuistitus (välttää turhat LinkedHashMap-allokaatiot)
#
# 3. Turhan koodin poisto (yksiriviset delegaatit):
#    - NumeronApiClient.kt: 17 yksirivistä delegaattia poistettu ja kaikki kutsujat ohjattu suoraan
#      NumeronRequestsApi-, NumeronBulletinsApi- ja NumeronCacheStore-luokkiin
#    - SettingsDialogHelper.kt: 10 paikallista delegaattia poistettu ja kutsut ohjattu suoraan ui.*-oliolle
#    - NativeShiftsView.kt: 5 yksirivistä delegaattia (buildAllowanceCardView, hasAnyEntryInWeek,
#      buildRequestsSummaryCardView, shiftDurationMinutes, resolvePeriodAnchorMonday) poistettu
#
# 4. Toiston poisto:
#    - Poistaa 5 identtistä kaksoiskappaleavainta values/strings.xml & values-fi/strings.xml -tiedostoista
#    - Siirtää DemoModeHelper.kt:n jäljellä olevat staattiset `if (en)`-tekstit res/values/strings.xml &
#      res/values-fi/strings.xml -resursseihin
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


# ==============================================================================
# 1.3 SettingsDialogHelper.kt: SupervisorJob() + 3.2 paikallisten delegaattien poisto
# ==============================================================================
def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import kotlinx.coroutines.SupervisorJob")

    old_scope = "val asyncInitJob = CoroutineScope(Dispatchers.Main).launch {"
    new_scope = "val asyncInitJob = CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {"
    if old_scope in text:
        text = text.replace(old_scope, new_scope, 1)

    old_dels_1 = """        fun animateCollapsibleSection(container: View, expand: Boolean) = ui.animateCollapsibleSection(container, expand)
        fun createCollapsibleContainer(initialVisible: Boolean): LinearLayout = ui.createCollapsibleContainer(initialVisible)
        fun createSectionCard(
            parentSection: LinearLayout,
            title: String,
            cardAccentHex: String = themeAccent,
            strongAccent: Boolean = false
        ): LinearLayout = ui.createSectionCard(parentSection, title, cardAccentHex, strongAccent)
        fun createLabel(text: String): TextView = ui.createLabel(text)
        fun styleEditText(et: EditText) = ui.styleEditText(et)
        fun styleButton(btn: Button, bgHex: String = themeBtnHex, strokeHex: String = themeBorderHex, textHex: String = themeTextPrimary) =
            ui.styleButton(btn, bgHex, strokeHex, textHex)
        fun createToggleRow(
            parent: LinearLayout,
            title: String,
            subtitle: String,
            initialChecked: Boolean,
            onToggle: ((Boolean) -> Unit)? = null
        ): Switch = ui.createToggleRow(parent, title, subtitle, initialChecked, onToggle)
        fun addStatusRow(parent: LinearLayout, title: String, value: String, subValue: String? = null): Pair<TextView, TextView> =
            ui.addStatusRow(parent, title, value, subValue)

"""
    if old_dels_1 in text:
        text = text.replace(old_dels_1, "", 1)
        for fn in [
            "animateCollapsibleSection",
            "createCollapsibleContainer",
            "createSectionCard",
            "createLabel",
            "styleEditText",
            "styleButton",
            "createToggleRow",
            "addStatusRow",
        ]:
            text = re.sub(r"(?<!ui\.)\b" + fn + r"\(", f"ui.{fn}(", text)

    old_dels_2 = """        fun checkForAppUpdate() = ui.checkForAppUpdate(
            en = en,
            isDialogDismissedProvider = { isDialogDismissed },
            updateBanner = updateBanner,
            updateBannerSubTv = updateBannerSubTv,
            versionSubTv = versionSubTv,
            btnUpdateApp = btnUpdateApp
        )

        fun showConfirmSheet(
            header: String,
            message: String,
            positiveLabel: String,
            negativeLabel: String,
            positiveDanger: Boolean,
            onPositive: () -> Unit,
            onNegative: () -> Unit
        ) = ui.showConfirmSheet(header, message, positiveLabel, negativeLabel, positiveDanger, onPositive, onNegative)

"""
    if old_dels_2 in text:
        text = text.replace(old_dels_2, "", 1)
        text = re.sub(r"(?<!ui\.)\bshowConfirmSheet\(", "ui.showConfirmSheet(", text)
        text = text.replace(
            "        checkForAppUpdate()",
            """        ui.checkForAppUpdate(
            en = en,
            isDialogDismissedProvider = { isDialogDismissed },
            updateBanner = updateBanner,
            updateBannerSubTv = updateBannerSubTv,
            versionSubTv = versionSubTv,
            btnUpdateApp = btnUpdateApp
        )""",
            1,
        )

    text = remove_unused_imports(text, ["import android.widget.Switch"])

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: SupervisorJob() + poistettu 10 paikallista delegaattia")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


# ==============================================================================
# 2.1 CalendarChangeTracker.kt + MainActivity.kt: muistivälimuisti & preload
# ==============================================================================
def patch_calendar_change_tracker_cache(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_save_get = """    fun saveChanges(context: Context, changes: List<CalendarChangeItem>) = synchronized(trackerLock) {
        val arr = JSONArray()
        for (item in changes) {
            arr.put(item.toJson())
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CHANGES, arr.toString())
            .apply()
    }

    fun getLastChanges(context: Context): List<CalendarChangeItem> = synchronized(trackerLock) {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CHANGES, null) ?: return@synchronized emptyList()
        val result = mutableListOf<CalendarChangeItem>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                try {
                    result.add(CalendarChangeItem.fromJson(arr.getJSONObject(i)))
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }
        result
    }"""

    new_save_get = """    @Volatile
    private var cachedChangesRaw: String? = null
    @Volatile
    private var cachedChangesList: List<CalendarChangeItem>? = null

    fun preload(context: Context) {
        getLastChanges(context.applicationContext)
    }

    fun saveChanges(context: Context, changes: List<CalendarChangeItem>) = synchronized(trackerLock) {
        val arr = JSONArray()
        for (item in changes) {
            arr.put(item.toJson())
        }
        val serialized = arr.toString()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CHANGES, serialized)
            .apply()
        cachedChangesRaw = serialized
        cachedChangesList = changes.toList()
    }

    fun getLastChanges(context: Context): List<CalendarChangeItem> = synchronized(trackerLock) {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CHANGES, null)
        if (raw == null) {
            cachedChangesRaw = null
            cachedChangesList = emptyList()
            return@synchronized emptyList()
        }
        val mem = cachedChangesList
        if (mem != null && raw == cachedChangesRaw) {
            return@synchronized mem
        }
        val result = mutableListOf<CalendarChangeItem>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                try {
                    result.add(CalendarChangeItem.fromJson(arr.getJSONObject(i)))
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }
        val snapshot = result.toList()
        cachedChangesRaw = raw
        cachedChangesList = snapshot
        snapshot
    }"""

    if "private var cachedChangesList:" not in text and old_save_get in text:
        text = text.replace(old_save_get, new_save_get, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarChangeTracker.kt: muistivälimuisti getLastChanges()-metodille + preload()")
        return True
    print("  [OK - jo sovellettu] CalendarChangeTracker.kt")
    return False


def patch_main_activity_preload(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_pre = """            PeriodBalanceManager.preload(this@MainActivity)
            ShiftRequestsHelper.preload(this@MainActivity)"""
    new_pre = """            PeriodBalanceManager.preload(this@MainActivity)
            ShiftRequestsHelper.preload(this@MainActivity)
            CalendarChangeTracker.preload(this@MainActivity)"""
    if "CalendarChangeTracker.preload(" not in text and old_pre in text:
        text = text.replace(old_pre, new_pre, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt: CalendarChangeTracker.preload() taustakäynnistykseen")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


# ==============================================================================
# 2.2 UiStyleHelper.parseColorCached + käyttö kuumissa UI-tiedostoissa
# ==============================================================================
def patch_color_cache(pkg: Path) -> int:
    changed = 0
    ui_path = pkg / "UiStyleHelper.kt"
    text, nl = read_text_keep_nl(ui_path)
    orig = text

    text = ensure_import_exact(text, "import java.util.concurrent.ConcurrentHashMap")

    old_line = "    private val FMT_TIME: DateTimeFormatter = ShiftDomainUtils.FMT_TIME"
    new_line = (
        "    private val colorParseCache = ConcurrentHashMap<String, Int>(64)\n"
        "    private val FMT_TIME: DateTimeFormatter = ShiftDomainUtils.FMT_TIME\n\n"
        "    fun parseColorCached(hex: String): Int =\n"
        "        colorParseCache[hex] ?: Color.parseColor(hex).also {\n"
        "            if (colorParseCache.size < 256) colorParseCache[hex] = it\n"
        "        }"
    )
    if "fun parseColorCached(" not in text and old_line in text:
        text = text.replace(old_line, new_line, 1)

    if text != orig:
        write_text_keep_nl(ui_path, text, nl)
        print("  [PÄIVITETTY] UiStyleHelper.kt: lisätty välimuistitettu parseColorCached()")
        changed += 1

    for fname in ["NativeShiftsGridRenderer.kt", "NativeStampView.kt", "NativeShiftsWeekListSheet.kt"]:
        p = pkg / fname
        if not p.exists():
            continue
        ftxt, fnl = read_text_keep_nl(p)
        forig = ftxt
        ftxt = ftxt.replace("Color.parseColor(", "UiStyleHelper.parseColorCached(")
        ftxt = remove_unused_imports(ftxt, ["import android.graphics.Color"])
        if ftxt != forig:
            write_text_keep_nl(p, ftxt, fnl)
            print(f"  [PÄIVITETTY] {fname}: käyttää UiStyleHelper.parseColorCached()")
            changed += 1
    return changed


# ==============================================================================
# 2.3 NativeShiftsView.kt: buildCombinedDayMap()-välimuisti + 3.3 delegaattien poisto
# ==============================================================================
def patch_native_shifts_view_and_callers(pkg: Path) -> int:
    changed = 0
    nsv_path = pkg / "NativeShiftsView.kt"
    text, nl = read_text_keep_nl(nsv_path)
    orig = text

    old_comb = """    internal fun buildCombinedDayMap(): Map<LocalDate, CalendarDisplayDay> {
        val combined = LinkedHashMap<LocalDate, CalendarDisplayDay>(adjacentDayMap.size + (currentData?.days?.size ?: 0))
        combined.putAll(adjacentDayMap)
        currentData?.days?.let { combined.putAll(it) }
        return combined
    }"""
    new_comb = """    private var cachedCombinedCurRef: MonthDisplayData? = null
    private var cachedCombinedAdjRef: Map<LocalDate, CalendarDisplayDay>? = null
    private var cachedCombinedMap: Map<LocalDate, CalendarDisplayDay>? = null

    internal fun buildCombinedDayMap(): Map<LocalDate, CalendarDisplayDay> {
        val cur = currentData
        val adj = adjacentDayMap
        val cached = cachedCombinedMap
        if (cached != null && cur === cachedCombinedCurRef && adj === cachedCombinedAdjRef) {
            return cached
        }
        val combined = LinkedHashMap<LocalDate, CalendarDisplayDay>(adj.size + (cur?.days?.size ?: 0))
        combined.putAll(adj)
        cur?.days?.let { combined.putAll(it) }
        cachedCombinedCurRef = cur
        cachedCombinedAdjRef = adj
        cachedCombinedMap = combined
        return combined
    }"""
    if "private var cachedCombinedMap:" not in text and old_comb in text:
        text = text.replace(old_comb, new_comb, 1)

    dels_to_remove = [
        """    internal fun resolvePeriodAnchorMonday(): LocalDate =
        ShiftDomainUtils.resolvePeriodAnchorMonday(context)

""",
        """    internal fun shiftDurationMinutes(date: LocalDate, shift: CalendarDisplayShift): Int = ShiftDomainUtils.shiftDurationMinutes(date, shift)

""",
        """    internal fun buildAllowanceCardView(summary: ShiftAllowanceSummary, en: Boolean): LinearLayout =
        ShiftSummaryCardsHelper.buildAllowanceCardView(context, summary, en)

""",
        """    internal fun hasAnyEntryInWeek(date: LocalDate): Boolean =
        ShiftRequestsHelper.hasAnyEntryInWeek(context, date, buildCombinedDayMap())

""",
        """    internal fun buildRequestsSummaryCardView(
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        combinedMap: Map<LocalDate, CalendarDisplayDay>,
        en: Boolean,
        onRequestClick: ((LocalDate, LocalDate?) -> Unit)? = null
    ): LinearLayout? =
        ShiftSummaryCardsHelper.buildRequestsSummaryCardView(context, rangeStart, rangeEnd, combinedMap, en, onRequestClick)

""",
    ]
    for d in dels_to_remove:
        text = text.replace(d, "")

    text = re.sub(r"(?<!\.)\bresolvePeriodAnchorMonday\(\)", "ShiftDomainUtils.resolvePeriodAnchorMonday(context)", text)
    text = text.replace("mins += shiftDurationMinutes(d, shift)", "mins += ShiftDomainUtils.shiftDurationMinutes(d, shift)")

    if text != orig:
        write_text_keep_nl(nsv_path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt: buildCombinedDayMap()-välimuisti + poistettu 5 delegaattia")
        changed += 1

    sibling_regex_repls = {
        "NativeShiftsDialogs.kt": [
            (r"(?<!\.)\bresolvePeriodAnchorMonday\(\)", "ShiftDomainUtils.resolvePeriodAnchorMonday(context)"),
            (r"(?<!\.)\bbuildAllowanceCardView\(periodAllow, en\)", "ShiftSummaryCardsHelper.buildAllowanceCardView(context, periodAllow, en)"),
            (r"(?<!\.)\bhasAnyEntryInWeek\(date\)", "ShiftRequestsHelper.hasAnyEntryInWeek(context, date, buildCombinedDayMap())"),
            (r"(?<!\.)\bbuildRequestsSummaryCardView\(\n", "ShiftSummaryCardsHelper.buildRequestsSummaryCardView(\n            context = context,\n"),
        ],
        "NativeShiftsGridRenderer.kt": [
            (r"(?<!\.)\bresolvePeriodAnchorMonday\(\)", "ShiftDomainUtils.resolvePeriodAnchorMonday(context)"),
            (r"totalMinutes \+= shiftDurationMinutes\(date, shift\)", "totalMinutes += ShiftDomainUtils.shiftDurationMinutes(date, shift)"),
        ],
        "NativeShiftsSearchSheet.kt": [
            (r"(?<!\.)\bresolvePeriodAnchorMonday\(\)", "ShiftDomainUtils.resolvePeriodAnchorMonday(context)"),
        ],
        "NativeShiftsWeekListSheet.kt": [
            (r"(?<!\.)\bresolvePeriodAnchorMonday\(\)", "ShiftDomainUtils.resolvePeriodAnchorMonday(context)"),
        ],
    }
    for fname, repls in sibling_regex_repls.items():
        p = pkg / fname
        if not p.exists():
            continue
        ftxt, fnl = read_text_keep_nl(p)
        forig = ftxt
        for pat, repl in repls:
            ftxt = re.sub(pat, repl, ftxt)
        if ftxt != forig:
            write_text_keep_nl(p, ftxt, fnl)
            print(f"  [PÄIVITETTY] {fname}: suorat kutsut delegaattien sijaan")
            changed += 1

    return changed


# ==============================================================================
# 3.1 NumeronApiClient.kt: 17 yksirivisen delegaatin poisto & suorat kutsut
# ==============================================================================
def patch_remove_api_client_delegates(pkg: Path) -> int:
    changed = 0
    delegate_map = {
        "fetchRequestFormState": "NumeronRequestsApi",
        "submitRequestForm": "NumeronRequestsApi",
        "fetchRequests": "NumeronRequestsApi",
        "parseRequestsJson": "NumeronRequestsApi",
        "parseBulletinsJson": "NumeronBulletinsApi",
        "fetchBulletins": "NumeronBulletinsApi",
        "loadCachedBulletins": "NumeronCacheStore",
        "saveCachedStampingState": "NumeronCacheStore",
        "loadCachedStampingState": "NumeronCacheStore",
        "updateCachedNextDirection": "NumeronCacheStore",
        "loadCachedRequests": "NumeronCacheStore",
        "saveMonthDisplayCache": "NumeronCacheStore",
        "loadMonthDisplayCache": "NumeronCacheStore",
        "buildMonthDisplayFromCachedShifts": "NumeronCacheStore",
        "getStampingCacheSavedAtMs": "NumeronCacheStore",
        "getRequestsCacheSavedAtMs": "NumeronCacheStore",
        "getMonthCacheSavedAtMs": "NumeronCacheStore",
    }

    for kf in sorted(pkg.glob("*.kt")):
        text, nl = read_text_keep_nl(kf)
        orig = text
        for fn, target in delegate_map.items():
            old_ref = f"NumeronApiClient.{fn}"
            if old_ref in text:
                text = text.replace(old_ref, f"{target}.{fn}")
        if text != orig:
            write_text_keep_nl(kf, text, nl)
            print(f"  [PÄIVITETTY] {kf.name}: NumeronApiClient-delegaatit -> suorat kutsut")
            changed += 1

    nac = pkg / "NumeronApiClient.kt"
    text, nl = read_text_keep_nl(nac)
    orig = text

    text = re.sub(r"(?<!\.)\bsaveCachedStampingState\(", "NumeronCacheStore.saveCachedStampingState(", text)
    text = re.sub(r"(?<!\.)\bloadMonthDisplayCache\(", "NumeronCacheStore.loadMonthDisplayCache(", text)
    text = re.sub(r"(?<!\.)\bbuildMonthDisplayFromCachedShifts\(", "NumeronCacheStore.buildMonthDisplayFromCachedShifts(", text)

    old_req_dels = """    // =========================================================================
    // TOIVELOMAKKEEN NATIIVI HAKU JA LÄHETYS (/PersonRequests/Edit)
    // =========================================================================

    suspend fun fetchRequestFormState(
        context: Context,
        requestId: Int? = null,
        preselectedDate: LocalDate? = null,
        preselectedTypeId: Int? = null
    ): RequestFormState? = NumeronRequestsApi.fetchRequestFormState(
        context = context,
        requestId = requestId,
        preselectedDate = preselectedDate,
        preselectedTypeId = preselectedTypeId
    )

    suspend fun submitRequestForm(
        context: Context,
        formState: RequestFormState,
        selectedTypeId: Int,
        isFullDay: Boolean,
        dateFromText: String,
        timeFromText: String,
        dateToText: String,
        timeToText: String,
        infoText: String,
        isDelete: Boolean = false
    ): RequestSubmitResult = NumeronRequestsApi.submitRequestForm(
        context = context,
        formState = formState,
        selectedTypeId = selectedTypeId,
        isFullDay = isFullDay,
        dateFromText = dateFromText,
        timeFromText = timeFromText,
        dateToText = dateToText,
        timeToText = timeToText,
        infoText = infoText,
        isDelete = isDelete
    )

"""
    if old_req_dels in text:
        text = text.replace(old_req_dels, "", 1)

    old_tail_dels = """    suspend fun fetchRequests(context: Context, filter: String = "active"): RequestsFetchResult =
        NumeronRequestsApi.fetchRequests(context, filter)

    fun parseRequestsJson(context: Context, jsonStr: String): List<PersonRequestItem>? =
        NumeronRequestsApi.parseRequestsJson(context, jsonStr)

    // =========================================================================
    // ETUSIVUN TIEDOTTEET (/Widget/GetBulletinsData)
    // =========================================================================

    fun parseBulletinsJson(jsonStr: String): List<BulletinItem>? =
        NumeronBulletinsApi.parseBulletinsJson(jsonStr)

    suspend fun fetchBulletins(context: Context): List<BulletinItem>? =
        NumeronBulletinsApi.fetchBulletins(context)

    fun loadCachedBulletins(context: Context): List<BulletinItem>? =
        NumeronCacheStore.loadCachedBulletins(context)

    fun saveCachedStampingState(context: Context, state: StampingPageState) =
        NumeronCacheStore.saveCachedStampingState(context, state)

    fun loadCachedStampingState(context: Context): StampingPageState? =
        NumeronCacheStore.loadCachedStampingState(context)

    fun updateCachedNextDirection(context: Context, stampedIn: Boolean) =
        NumeronCacheStore.updateCachedNextDirection(context, stampedIn)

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
    if old_tail_dels in text:
        text = text.replace(old_tail_dels, "", 1)

    if text != orig:
        write_text_keep_nl(nac, text, nl)
        print("  [PÄIVITETTY] NumeronApiClient.kt: poistettu 17 yksirivistä delegaattia")
        changed += 1

    return changed


# ==============================================================================
# 4.1 & 4.2 strings.xml deduplikaatio + DemoModeHelper staattisten tekstien siirto
# ==============================================================================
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


def patch_strings_dedup_and_migrate(root: Path) -> int:
    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    en_xml_path = root / "app/src/main/res/values/strings.xml"
    fi_xml_path = root / "app/src/main/res/values-fi/strings.xml"
    en_entries = parse_existing_strings(en_xml_path)
    fi_entries = parse_existing_strings(fi_xml_path)

    changed = 0

    dup_map = {
        "ui_0aa3a460": "nav_requests",
        "ui_99161c33": "nav_settings",
        "ui_32f7cd47": "notif_default_subtitle",
        "ui_36b5b81e": "widget_no_shifts",
        "ui_d1a888b8": "widget_stamp_in_short",
    }
    for kf in sorted(pkg.glob("*.kt")):
        text, nl = read_text_keep_nl(kf)
        orig = text
        for old_k, new_k in dup_map.items():
            if f"R.string.{old_k}" in text:
                text = text.replace(f"R.string.{old_k}", f"R.string.{new_k}")
        if text != orig:
            write_text_keep_nl(kf, text, nl)
            print(f"  [PÄIVITETTY] {kf.name}: yhdistetty duplikaatti strings.xml-avain")
            changed += 1

    for old_k in dup_map:
        en_entries.pop(old_k, None)
        fi_entries.pop(old_k, None)

    pair_to_key: dict[tuple[str, str], str] = {}
    for k in en_entries:
        pair_to_key[(en_entries[k][0], fi_entries.get(k, ("", False))[0])] = k

    pat_braced = re.compile(
        r'if\s*\(\s*en\s*\)\s*\{\s*"([^"\\$]*(?:\\.[^"\\$]*)*)"\s*\}\s*else\s*\{\s*"([^"\\$]*(?:\\.[^"\\$]*)*)"\s*\}',
        flags=re.DOTALL,
    )
    pat_plain = re.compile(
        r'if\s*\(\s*en\s*\)\s*"([^"\\$]*(?:\\.[^"\\$]*)*)"\s*else\s*"([^"\\$]*(?:\\.[^"\\$]*)*)"',
        flags=re.DOTALL,
    )

    migrated = 0
    for fname in ["DemoModeHelper.kt"]:
        fpath = pkg / fname
        if not fpath.exists():
            continue
        text, nl = read_text_keep_nl(fpath)
        orig = text

        for pat in (pat_braced, pat_plain):
            no_ctx_ranges: list[tuple[int, int]] = []
            for fm in re.finditer(
                r"^\s{4}(?:(?:private|internal|public)\s+)?(?:suspend\s+)?fun\s+[A-Za-z_][A-Za-z0-9_]*\s*\(([^)]*)\)",
                text,
                flags=re.MULTILINE,
            ):
                if "context: Context" not in fm.group(1):
                    nxt = re.search(
                        r"^\s{4}(?:(?:private|internal|public)\s+)?(?:suspend\s+)?fun\s+",
                        text[fm.end():],
                        flags=re.MULTILINE,
                    )
                    no_ctx_ranges.append((fm.start(), fm.end() + nxt.start() if nxt else len(text)))

            def repl(m: re.Match) -> str:
                nonlocal migrated
                if any(a <= m.start() < b for a, b in no_ctx_ranges):
                    return m.group(0)
                en_lit, fi_lit = m.group(1), m.group(2)
                if not en_lit.strip() or not fi_lit.strip():
                    return m.group(0)
                en_esc, en_fmt = xml_escape_android_string(en_lit)
                fi_esc, fi_fmt = xml_escape_android_string(fi_lit)
                existing_key = pair_to_key.get((en_esc, fi_esc))
                if existing_key:
                    key = existing_key
                else:
                    fmt_false = en_fmt or fi_fmt
                    digest = hashlib.sha1(f"{en_lit}\x1f{fi_lit}".encode("utf-8")).hexdigest()[:8]
                    key = f"ui_{digest}"
                    en_entries[key] = (en_esc, fmt_false)
                    fi_entries[key] = (fi_esc, fmt_false)
                    pair_to_key[(en_esc, fi_esc)] = key
                migrated += 1
                return f"str(context, R.string.{key})"

            text = pat.sub(repl, text)

        if text != orig:
            write_text_keep_nl(fpath, text, nl)
            print(f"  [PÄIVITETTY] {fname}: siirretty {migrated} staattista tekstiä strings.xml:ään")
            changed += 1

    dm_path = pkg / "DemoModeHelper.kt"
    dm_txt, dm_nl = read_text_keep_nl(dm_path)
    dm_orig = dm_txt
    dm_lines = dm_txt.splitlines()
    drop_idx: set[int] = set()
    for i, l in enumerate(dm_lines):
        if re.match(r"^\s+val\s+en\s*=\s*isEnglish\([^)]+\)\s*$", l):
            indent = len(l) - len(l.lstrip())
            scope_lines = []
            for j in range(i + 1, len(dm_lines)):
                lj = dm_lines[j]
                if lj.strip() and (len(lj) - len(lj.lstrip())) < indent and (
                    lj.strip().startswith(("fun ", "private fun ", "internal fun ")) or lj.strip() == "}"
                ):
                    break
                scope_lines.append(lj)
            if not re.search(r"\ben\b", "\n".join(scope_lines)):
                drop_idx.add(i)
    if drop_idx:
        dm_new = "\n".join(l for idx, l in enumerate(dm_lines) if idx not in drop_idx) + "\n"
        if dm_new != dm_orig:
            write_text_keep_nl(dm_path, dm_new, dm_nl)

    if write_strings_xml(en_xml_path, en_entries):
        print(f"  [PÄIVITETTY] res/values/strings.xml ({len(en_entries)} avainta, 0 duplikaattia)")
        changed += 1
    if write_strings_xml(fi_xml_path, fi_entries):
        print(f"  [PÄIVITETTY] res/values-fi/strings.xml ({len(fi_entries)} avainta, 0 duplikaattia)")
        changed += 1

    return changed


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    if patch_settings_dialog_helper(pkg / "SettingsDialogHelper.kt"):
        changed += 1
    if patch_calendar_change_tracker_cache(pkg / "CalendarChangeTracker.kt"):
        changed += 1
    if patch_main_activity_preload(pkg / "MainActivity.kt"):
        changed += 1
    changed += patch_color_cache(pkg)
    changed += patch_native_shifts_view_and_callers(pkg)
    changed += patch_remove_api_client_delegates(pkg)
    changed += patch_strings_dedup_and_migrate(root)

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
