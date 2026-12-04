#!/usr/bin/env python3
# Numeron Vuorovahti - Idempotentti korjaus- ja optimointipatch (patch.py)
# - SettingsDialogHelper.kt:
#   * Poistaa välilehtivaihdon automaattitallennuksen (Peruuta toimii oikeasti)
#   * Lisää tarkan hasUnsavedChanges()-tarkistuksen ja varmistusdialogin suljettaessa
#     (Tallenna / Hylkää / Jatka muokkausta) sekä Peruuta- että Takaisin-napilla
#   * Poistaa käyttämättömän android.provider.Settings -importin
# - CalendarSyncHelper.kt:
#   * Tallentaa koko päivän lomat aikavyöhykeneutraaleina ISO-päivinä (startDate/endDate)
#     säilyttäen taaksepäin yhteensopivuuden vanhan välimuistin kanssa
#   * Esikäännetyt Regex-vakiot ja PREFS_NAME-vakio isOtherLocationWorkShift-metodiin
# - NumeronCacheStore.kt:
#   * Lisää muistivälimuistin loadCachedStampingState/saveCachedStampingState-metodeihin
# - ShiftWidgetProvider.kt:
#   * Siirtää onUpdate-latauksen taustasäikeeseen (goAsync + Dispatchers.IO)
#   * Esikäännetyt Regex-vakiot
# - NativeStampView.kt:
#   * Pysäyttää 30 s ticker-ajastimen ja pulssianimaation taustalla (onWindowVisibilityChanged)
#   * Peruu mahdollisen pendingAutoFinishRunnable-ajastimen onDetachedFromWindow-metodissa
# - NativeShiftsView.kt, NativeShiftsDialogs.kt, NativeShiftsWeekListSheet.kt:
#   * Suojaa showManageChangesDialog-kutsun isAttachedToWindow + Activity-elossaolotarkistuksella
#   * Esikäännetyt Regex-vakiot silmukoista pois + käyttämätön PeriodNumbering.numberText pois
# - ShiftSyncCoordinator.kt:
#   * Tarkentaa hasBoundaryCrossingLeave-ehdon (ei turhaa +1 kk hakua kuukauden lopun 1 pv lomasta)
#   * Poistaa käyttämättömän ym-muuttujan
# - MainActivity.kt:
#   * Poistaa ennenaikaisen widget-päivityksen manuaalisynkasta ja päivittää widget + QS-tilen kerran lopuksi
# - app/proguard-rules.pro:
#   * Poistaa käyttämättömän JavascriptInterface-säännön
# - Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa sen.

import re
import sys
from pathlib import Path


PROGUARD_RULES_CLEAN = """# Ohitetaan Tink / security-crypto -kirjaston käännösaikaiset annotaatiot
-dontwarn javax.annotation.**
-dontwarn com.google.errorprone.annotations.**
"""


def find_file(filename: str) -> Path | None:
    candidates = [
        Path("app/src/main/java/fi/numeron/vuorovahti") / filename,
        Path("src/main/java/fi/numeron/vuorovahti") / filename,
        Path("app") / filename,
        Path(filename),
    ]
    for c in candidates:
        if c.exists():
            return c
    for p in Path(".").rglob(filename):
        if ".git" not in p.parts and "build" not in p.parts:
            return p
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


def ensure_import_exact(text: str, import_line: str) -> str:
    if re.search(r"^" + re.escape(import_line) + r"\s*$", text, flags=re.MULTILINE):
        return text
    matches = list(re.finditer(r"^import [^\n]+$", text, flags=re.MULTILINE))
    if matches:
        last = matches[-1]
        return text[: last.end()] + "\n" + import_line + text[last.end() :]
    return import_line + "\n" + text


# 1. SettingsDialogHelper.kt
def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace("import android.provider.Settings\n", "")
    text = ensure_import_exact(text, "import android.view.KeyEvent")

    old_tab_vars = """        var activeTabIdx = 0
        var didAutoPersistOnTabSwitch = false
        var savedExplicitly = false
        var autoPersistCurrentTab: ((Int) -> Unit)? = null

        fun selectSettingsTab(idx: Int, slideDirection: Int = 0, animatePill: Boolean = true) {
            if (activeTabIdx != idx) {
                autoPersistCurrentTab?.invoke(activeTabIdx)
            }
            activeTabIdx = idx"""

    new_tab_vars = """        var activeTabIdx = 0

        fun selectSettingsTab(idx: Int, slideDirection: Int = 0, animatePill: Boolean = true) {
            activeTabIdx = idx"""

    if old_tab_vars in text:
        text = text.replace(old_tab_vars, new_tab_vars, 1)

    old_theme_var = "        var selectedThemeMode = UiStyleHelper.getThemeMode(context)"
    new_theme_var = """        val initialThemeMode = UiStyleHelper.getThemeMode(context)
        var selectedThemeMode = initialThemeMode"""
    if "val initialThemeMode =" not in text and old_theme_var in text:
        text = text.replace(old_theme_var, new_theme_var, 1)

    old_color_vars = """        var selectedMorningRgb = prefs.getInt("color_morning_rgb", DEFAULT_MORNING_RGB)
        var selectedEveningRgb = prefs.getInt("color_evening_rgb", DEFAULT_EVENING_RGB)
        var selectedNightRgb = prefs.getInt("color_night_rgb", DEFAULT_NIGHT_RGB)"""
    new_color_vars = """        val initialMorningRgb = prefs.getInt("color_morning_rgb", DEFAULT_MORNING_RGB)
        val initialEveningRgb = prefs.getInt("color_evening_rgb", DEFAULT_EVENING_RGB)
        val initialNightRgb = prefs.getInt("color_night_rgb", DEFAULT_NIGHT_RGB)
        var selectedMorningRgb = initialMorningRgb
        var selectedEveningRgb = initialEveningRgb
        var selectedNightRgb = initialNightRgb"""
    if "val initialMorningRgb =" not in text and old_color_vars in text:
        text = text.replace(old_color_vars, new_color_vars, 1)

    old_async_vars = "        var asyncInitCompleted = false"
    new_async_vars = """        var asyncInitCompleted = false
        var initialSelectedCalId: Long? = null"""
    if "var initialSelectedCalId: Long? = null" not in text and old_async_vars in text:
        text = text.replace(old_async_vars, new_async_vars, 1)

    old_cal_sel = """                val savedCalId = prefs.getLong("calendar_id", -1L)
                val idx = cals.indexOfFirst { it.id == savedCalId }
                spinnerCalendar.setSelection(if (idx >= 0) idx else 0)"""
    new_cal_sel = """                val savedCalId = prefs.getLong("calendar_id", -1L)
                val idx = cals.indexOfFirst { it.id == savedCalId }
                val targetIdx = if (idx >= 0) idx else 0
                initialSelectedCalId = cals[targetIdx].id
                spinnerCalendar.setSelection(targetIdx)"""
    if "initialSelectedCalId = cals[targetIdx].id" not in text and old_cal_sel in text:
        text = text.replace(old_cal_sel, new_cal_sel, 1)

    old_auto_re = re.compile(
        r"        autoPersistCurrentTab = \{ prevTabIdx ->[\s\S]*?        \}\n\n        selectSettingsTab\(0, slideDirection = 0, animatePill = false\)"
    )
    new_unsaved_block = """        val initialUserTag = prefs.getString("calendar_user_tag", "").orEmpty().trim()
        val initialHomeUnit = prefs.getString("home_unit_name", "").orEmpty().trim()
        val initialReminderMins = prefs.getInt("reminder_minutes", 30)
        val initialGuardMinutes = prefs.getInt("forgotten_stamp_guard_minutes", 15)
        val initialLivePill = ShiftReminderReceiver.isLivePillEnabled(context)

        fun hasUnsavedChanges(): Boolean {
            val rawOrg = editOrg.text.toString().trim()
            val typedUser = editUser.text.toString().trim()
            val typedPass = editPass.text.toString()
            val userChanged = if (asyncInitCompleted) typedUser != initialUser else typedUser.isNotEmpty()
            val passChanged = typedPass.isNotEmpty()
            val selCal = if (asyncInitCompleted) spinnerCalendar.selectedItem as? CalendarOption else null
            val calChanged = initialSelectedCalId != null && selCal != null && selCal.id != initialSelectedCalId
            val remMins = (editReminder.text.toString().toIntOrNull() ?: initialReminderMins).coerceIn(1, 240)
            val grdMins = (editGuardMinutes.text.toString().toIntOrNull() ?: initialGuardMinutes).coerceIn(5, 60)

            return rawOrg != savedOrgPref ||
                userChanged ||
                passChanged ||
                selectedThemeMode != initialThemeMode ||
                switchSyncCalendar.isChecked != initialSyncCalendar ||
                calChanged ||
                editUserTag.text.toString().trim() != initialUserTag ||
                selectedMorningRgb != initialMorningRgb ||
                selectedEveningRgb != initialEveningRgb ||
                selectedNightRgb != initialNightRgb ||
                switchTintedShifts.isChecked != initialTintedShifts ||
                switchShowShiftPeriods.isChecked != initialShowShiftPeriods ||
                switchPeriodBalance.isChecked != initialPeriodBalance ||
                switchShowHolidays.isChecked != initialShowHolidays ||
                switchShortRest.isChecked != initialShortRest ||
                switchHighlightOther.isChecked != initialHighlightOther ||
                editHomeUnit.text.toString().trim() != initialHomeUnit ||
                switchShiftReminders.isChecked != initialShiftReminders ||
                remMins != initialReminderMins ||
                switchForgottenGuard.isChecked != initialGuardEnabled ||
                grdMins != initialGuardMinutes ||
                switchTrackRequests.isChecked != initialTrackRequests ||
                (switchLivePill != null && switchLivePill.isChecked != initialLivePill)
        }

        var unsavedConfirmShowing = false
        fun handleRequestClose() {
            if (!hasUnsavedChanges()) {
                dialog.dismiss()
                return
            }
            if (unsavedConfirmShowing) return
            unsavedConfirmShowing = true

            val sheetContent = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(4), dp(20), dp(6))
            }
            sheetContent.addView(TextView(context).apply {
                text = if (en) "UNSAVED CHANGES" else "TALLENTAMATTOMAT MUUTOKSET"
                setTextColor(warnIconColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.06f
            })
            sheetContent.addView(TextView(context).apply {
                text = if (en) {
                    "You have unsaved settings changes. Do you want to save them before closing?"
                } else {
                    "Olet muuttanut asetuksia. Haluatko tallentaa muutokset ennen sulkemista?"
                }
                setTextColor(softTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setPadding(0, dp(8), 0, dp(16))
            })

            val sheet = UiStyleHelper.createBottomSheetDialog(context, sheetContent)
            sheet.setOnDismissListener { unsavedConfirmShowing = false }

            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            val bDiscard = Button(context).apply {
                text = if (en) "Discard" else "Hylkää"
                isAllCaps = false
                setTextColor(negTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.rippleHairlineBg(context, themeNegBg, 12f, "#33F87171", themeNegBd)
                setOnClickListener {
                    sheet.dismiss()
                    dialog.dismiss()
                }
            }
            val bSaveNow = Button(context).apply {
                text = if (en) "Save" else "Tallenna"
                isAllCaps = false
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.rippleGradientRoundedBg(context, "#16A34A", "#15803D", 12f)
                UiStyleHelper.attachPressScale(this)
                setOnClickListener {
                    sheet.dismiss()
                    btnSave.performClick()
                }
            }
            row.addView(bDiscard, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
            row.addView(bSaveNow, LinearLayout.LayoutParams(0, dp(44), 1f))
            sheetContent.addView(row)

            val bKeepEditing = Button(context).apply {
                text = if (en) "Keep editing" else "Jatka muokkausta"
                isAllCaps = false
                setTextColor(mutedTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                background = UiStyleHelper.rippleTransparentBg(context, 12f)
                setOnClickListener { sheet.dismiss() }
            }
            sheetContent.addView(
                bKeepEditing,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(4) }
            )
            sheet.show()
        }

        dialog.setCancelable(false)
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                handleRequestClose()
                true
            } else {
                false
            }
        }

        selectSettingsTab(0, slideDirection = 0, animatePill = false)"""

    if "fun hasUnsavedChanges(): Boolean" not in text and old_auto_re.search(text):
        text = old_auto_re.sub(new_unsaved_block, text, count=1)

    text = text.replace(
        "        btnCancel.setOnClickListener { dialog.dismiss() }",
        "        btnCancel.setOnClickListener { handleRequestClose() }",
    )
    text = text.replace(
        """            fun finishSave(forceSync: Boolean = false) {
                savedExplicitly = true
                dialog.dismiss()""",
        """            fun finishSave(forceSync: Boolean = false) {
                dialog.dismiss()""",
    )
    text = text.replace(
        """        dialog.setOnDismissListener {
            isDialogDismissed = true
            if (didAutoPersistOnTabSwitch && !savedExplicitly) {
                onSaved()
            }""",
        """        dialog.setOnDismissListener {
            isDialogDismissed = true""",
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: varmistusdialogi tallentamattomille muutoksille (Peruuta & Takaisin)")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


# 2. CalendarSyncHelper.kt
def patch_calendar_sync_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_regex_anchor = '    private val USER_TAG_REGEX = Regex("${Regex.escape(EVENT_DESCRIPTION_TAG)}\\\\s*\\\\[(.+?)]")'
    new_regex_block = (
        old_regex_anchor
        + '\n    private val LEADING_NUMS_REGEX = Regex("^\\\\d+\\\\s*")'
        + '\n    private val NON_ALNUM_REGEX = Regex("[^a-zåäö0-9]+")'
        + '\n    private val MULTI_SPACE_REGEX = Regex("\\\\s+")'
    )
    if "private val LEADING_NUMS_REGEX" not in text and old_regex_anchor in text:
        text = text.replace(old_regex_anchor, new_regex_block, 1)

    old_save_loop = """        for (shift in shifts) {
            val obj = JSONObject().apply {
                put("title", shift.title)
                put("startMs", shift.start.atZone(zone).toInstant().toEpochMilli())
                put("endMs", shift.end.atZone(zone).toInstant().toEpochMilli())
                put("isAllDayLeave", shift.isAllDayLeave)
                put("location", shift.location)
                put("description", shift.description)
            }
            arr.put(obj)
        }"""

    new_save_loop = """        for (shift in shifts) {
            val obj = JSONObject().apply {
                put("title", shift.title)
                if (shift.isAllDayLeave) {
                    put("startDate", shift.start.toLocalDate().toString())
                    put("endDate", shift.end.toLocalDate().toString())
                    put("startMs", shift.start.toInstant(ZoneOffset.UTC).toEpochMilli())
                    put("endMs", shift.end.toInstant(ZoneOffset.UTC).toEpochMilli())
                } else {
                    put("startMs", shift.start.atZone(zone).toInstant().toEpochMilli())
                    put("endMs", shift.end.atZone(zone).toInstant().toEpochMilli())
                }
                put("isAllDayLeave", shift.isAllDayLeave)
                put("location", shift.location)
                put("description", shift.description)
            }
            arr.put(obj)
        }"""

    if 'put("startDate",' not in text and old_save_loop in text:
        text = text.replace(old_save_loop, new_save_loop, 1)

    old_load_loop = """            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val startMs = obj.getLong("startMs")
                val endMs = obj.getLong("endMs")
                list.add(
                    WorkShift(
                        title = obj.optString("title", "Työvuoro"),
                        start = Instant.ofEpochMilli(startMs).atZone(zone).toLocalDateTime(),
                        end = Instant.ofEpochMilli(endMs).atZone(zone).toLocalDateTime(),
                        isAllDayLeave = obj.optBoolean("isAllDayLeave", false),
                        location = obj.optString("location", ""),
                        description = obj.optString("description", "")
                    )
                )
            }"""

    new_load_loop = """            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val isAllDay = obj.optBoolean("isAllDayLeave", false)
                val startDateStr = obj.optString("startDate", "")
                val endDateStr = obj.optString("endDate", "")
                val startDt = if (isAllDay && startDateStr.isNotEmpty()) {
                    LocalDate.parse(startDateStr).atStartOfDay()
                } else {
                    Instant.ofEpochMilli(obj.getLong("startMs")).atZone(zone).toLocalDateTime()
                }
                val endDt = if (isAllDay && endDateStr.isNotEmpty()) {
                    LocalDate.parse(endDateStr).atStartOfDay()
                } else {
                    Instant.ofEpochMilli(obj.getLong("endMs")).atZone(zone).toLocalDateTime()
                }
                list.add(
                    WorkShift(
                        title = obj.optString("title", "Työvuoro"),
                        start = startDt,
                        end = endDt,
                        isAllDayLeave = isAllDay,
                        location = obj.optString("location", ""),
                        description = obj.optString("description", "")
                    )
                )
            }"""

    if 'obj.optString("startDate",' not in text and old_load_loop in text:
        text = text.replace(old_load_loop, new_load_loop, 1)

    old_norm = """    private fun normalizeCalendarUnitToken(raw: String): String {
        val noLeadingNums = raw.replace(Regex("^\\\\d+\\\\s*"), " ")
        return noLeadingNums.lowercase().replace(Regex("[^a-zåäö0-9]+"), " ").trim().replace(Regex("\\\\s+"), " ")
    }

    private fun isOtherLocationWorkShift(
        context: Context,
        title: String,
        description: String
    ): Boolean {
        val prefs = context.getSharedPreferences("NumeronPrefs", Context.MODE_PRIVATE)"""

    new_norm = """    private fun normalizeCalendarUnitToken(raw: String): String {
        val noLeadingNums = raw.replace(LEADING_NUMS_REGEX, " ")
        return noLeadingNums.lowercase().replace(NON_ALNUM_REGEX, " ").trim().replace(MULTI_SPACE_REGEX, " ")
    }

    private fun isOtherLocationWorkShift(
        context: Context,
        title: String,
        location: String
    ): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)"""

    if old_norm in text:
        text = text.replace(old_norm, new_norm, 1)
        text = text.replace("val candidates = listOf(title, description)", "val candidates = listOf(title, location)", 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarSyncHelper.kt: aikavyöhykeneutraali lomavälimuisti ja esikäännetyt regexit")
        return True
    print("  [OK - jo sovellettu] CalendarSyncHelper.kt")
    return False


# 3. NumeronCacheStore.kt
def patch_numeron_cache_store(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_lock = "    private val cacheIoLock = Any()"
    new_lock = """    private val cacheIoLock = Any()
    @Volatile
    private var cachedStampingModMs: Long = -1L
    @Volatile
    private var cachedStampingState: StampingPageState? = null"""
    if "private var cachedStampingState:" not in text and old_lock in text:
        text = text.replace(old_lock, new_lock, 1)

    old_save_end = """            writeFileAtomically(stampingCacheFile(context), root.toString())
        } catch (_: Exception) {
        }"""
    new_save_end = """            val file = stampingCacheFile(context)
            writeFileAtomically(file, root.toString())
            cachedStampingState = state.copy(fromCache = true, verificationToken = "")
            cachedStampingModMs = file.lastModified()
        } catch (_: Exception) {
        }"""
    if "cachedStampingState = state.copy(" not in text and old_save_end in text:
        text = text.replace(old_save_end, new_save_end, 1)

    old_load_head = """    fun loadCachedStampingState(context: Context): StampingPageState? {
        return try {
            val file = stampingCacheFile(context)
            if (!file.exists()) return null
            val root = JSONObject(file.readText(Charsets.UTF_8))"""

    new_load_head = """    fun loadCachedStampingState(context: Context): StampingPageState? {
        return try {
            val file = stampingCacheFile(context)
            if (!file.exists()) {
                cachedStampingState = null
                cachedStampingModMs = -1L
                return null
            }
            val modMs = file.lastModified()
            val mem = cachedStampingState
            if (mem != null && modMs == cachedStampingModMs && modMs > 0L) {
                return mem
            }
            val root = JSONObject(file.readText(Charsets.UTF_8))"""

    if "val mem = cachedStampingState" not in text and old_load_head in text:
        text = text.replace(old_load_head, new_load_head, 1)

    old_load_ret = """                getMoreStampsUrl = root.optString("getMoreStampsUrl", "/WorktimeStamping/GetMoreStamps"),
                fromCache = true
            )
        } catch (_: Exception) {"""

    new_load_ret = """                getMoreStampsUrl = root.optString("getMoreStampsUrl", "/WorktimeStamping/GetMoreStamps"),
                fromCache = true
            ).also { parsed ->
                cachedStampingState = parsed
                cachedStampingModMs = modMs
            }
        } catch (_: Exception) {"""

    if "cachedStampingState = parsed" not in text and old_load_ret in text:
        text = text.replace(old_load_ret, new_load_ret, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronCacheStore.kt: muistivälimuisti leimaustilalle")
        return True
    print("  [OK - jo sovellettu] NumeronCacheStore.kt")
    return False


# 4. ShiftWidgetProvider.kt
def patch_shift_widget_provider(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import kotlinx.coroutines.CoroutineScope")
    text = ensure_import_exact(text, "import kotlinx.coroutines.Dispatchers")
    text = ensure_import_exact(text, "import kotlinx.coroutines.launch")

    old_on_update = """    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        val snapshot = buildSnapshot(context)
        for (appWidgetId in appWidgetIds) {
            applySnapshot(context, appWidgetManager, appWidgetId, snapshot)
        }
    }"""

    new_on_update = """    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        val appCtx = context.applicationContext
        val idsCopy = appWidgetIds.copyOf()
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val snapshot = buildSnapshot(appCtx)
                for (appWidgetId in idsCopy) {
                    applySnapshot(appCtx, appWidgetManager, appWidgetId, snapshot)
                }
            } catch (_: Exception) {
            } finally {
                pendingResult.finish()
            }
        }
    }"""

    if "val pendingResult = goAsync()" not in text and old_on_update in text:
        text = text.replace(old_on_update, new_on_update, 1)

    old_dow = '        private val EN_DOW = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")'
    new_dow = (
        old_dow
        + '\n        private val LEADING_NUMS_REGEX = Regex("^\\\\d+\\\\s*")'
        + '\n        private val NON_ALNUM_REGEX = Regex("[^a-zåäö0-9]+")'
        + '\n        private val MULTI_SPACE_REGEX = Regex("\\\\s+")'
    )
    if "private val LEADING_NUMS_REGEX" not in text and old_dow in text:
        text = text.replace(old_dow, new_dow, 1)

    old_norm = """        private fun normalizeWidgetUnitToken(raw: String): String {
            val noLeadingNums = raw.replace(Regex("^\\\\d+\\\\s*"), " ")
            return noLeadingNums.lowercase().replace(Regex("[^a-zåäö0-9]+"), " ").trim().replace(Regex("\\\\s+"), " ")
        }"""
    new_norm = """        private fun normalizeWidgetUnitToken(raw: String): String {
            val noLeadingNums = raw.replace(LEADING_NUMS_REGEX, " ")
            return noLeadingNums.lowercase().replace(NON_ALNUM_REGEX, " ").trim().replace(MULTI_SPACE_REGEX, " ")
        }"""
    if old_norm in text:
        text = text.replace(old_norm, new_norm, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftWidgetProvider.kt: onUpdate taustasäikeeseen ja esikäännetyt regexit")
        return True
    print("  [OK - jo sovellettu] ShiftWidgetProvider.kt")
    return False


# 5. NativeStampView.kt
def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_jobs = "    private var moreStampsJob: Job? = null"
    new_jobs = """    private var moreStampsJob: Job? = null
    private var pendingAutoFinishRunnable: Runnable? = null"""
    if "private var pendingAutoFinishRunnable:" not in text and old_jobs in text:
        text = text.replace(old_jobs, new_jobs, 1)

    old_attach = """    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        tickerHandler.removeCallbacks(liveDurationRunnable)
        tickerHandler.postDelayed(liveDurationRunnable, 30_000L)
        if (workingPillBox.visibility == View.VISIBLE && workingPulseDot.visibility == View.VISIBLE) {
            startWorkingDotPulse()
        }
    }

    override fun onDetachedFromWindow() {
        tickerHandler.removeCallbacks(liveDurationRunnable)
        stopWorkingDotPulse()
        punchColorAnimator?.cancel()
        punchColorAnimator = null
        loadJob?.cancel()
        moreStampsJob?.cancel()
        super.onDetachedFromWindow()
    }"""

    new_attach = """    private fun scheduleAutoFinish(delayMs: Long, onFinished: () -> Unit) {
        pendingAutoFinishRunnable?.let { removeCallbacks(it) }
        val r = Runnable {
            pendingAutoFinishRunnable = null
            if (isAttachedToWindow) {
                onFinished()
            }
        }
        pendingAutoFinishRunnable = r
        postDelayed(r, delayMs)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (windowVisibility == View.VISIBLE) {
            tickerHandler.removeCallbacks(liveDurationRunnable)
            tickerHandler.postDelayed(liveDurationRunnable, 30_000L)
            if (workingPillBox.visibility == View.VISIBLE && workingPulseDot.visibility == View.VISIBLE) {
                startWorkingDotPulse()
            }
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == View.VISIBLE) {
            tickerHandler.removeCallbacks(liveDurationRunnable)
            tickerHandler.postDelayed(liveDurationRunnable, 30_000L)
            val state = currentState
            if (state != null) {
                if (state.nextDirection.equals("OUT", ignoreCase = true)) {
                    updateWorkingStatusPill()
                } else {
                    renderStateIfChanged(state)
                }
            }
            if (workingPillBox.visibility == View.VISIBLE && workingPulseDot.visibility == View.VISIBLE) {
                startWorkingDotPulse()
            }
        } else {
            tickerHandler.removeCallbacks(liveDurationRunnable)
            stopWorkingDotPulse()
        }
    }

    override fun onDetachedFromWindow() {
        tickerHandler.removeCallbacks(liveDurationRunnable)
        pendingAutoFinishRunnable?.let { removeCallbacks(it) }
        pendingAutoFinishRunnable = null
        stopWorkingDotPulse()
        punchColorAnimator?.cancel()
        punchColorAnimator = null
        loadJob?.cancel()
        moreStampsJob?.cancel()
        super.onDetachedFromWindow()
    }"""

    if "override fun onWindowVisibilityChanged(" not in text and old_attach in text:
        text = text.replace(old_attach, new_attach, 1)

    text = text.replace("postDelayed(onFinished, 1200L)", "scheduleAutoFinish(1200L, onFinished)")
    text = text.replace("postDelayed(onFinished, 1400L)", "scheduleAutoFinish(1400L, onFinished)")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt: 30 s ajastimen taustapysäytys ja onFinished-siivous")
        return True
    print("  [OK - jo sovellettu] NativeStampView.kt")
    return False


# 6. NativeShiftsView.kt, NativeShiftsDialogs.kt, NativeShiftsWeekListSheet.kt
def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import android.app.Activity")

    old_comp_end = '        internal val EN_WEEKDAYS = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")'
    new_comp_end = (
        old_comp_end
        + '\n        internal val LEADING_NUMS_REGEX = Regex("^\\\\d+\\\\s*")'
        + '\n        private val NON_ALNUM_REGEX = Regex("[^a-zåäö0-9]+")'
        + '\n        private val MULTI_SPACE_REGEX = Regex("\\\\s+")'
        + '\n        private val ABSENCE_TIME_PREFIX_REGEX = Regex("^\\\\d{1,2}:\\\\d{2}\\\\s*[–-]\\\\s*\\\\d{1,2}:\\\\d{2}\\\\s+")'
    )
    if "internal val LEADING_NUMS_REGEX" not in text and old_comp_end in text:
        text = text.replace(old_comp_end, new_comp_end, 1)

    old_dialog_cb = """                                    if (detected.isNotEmpty()) {
                                        withContext(Dispatchers.Main) {
                                            renderCalendarGridIfChanged(forceRender = true)"""
    new_dialog_cb = """                                    if (detected.isNotEmpty()) {
                                        withContext(Dispatchers.Main) {
                                            val hostAct = context as? Activity
                                            if (!isAttachedToWindow || (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed))) {
                                                return@withContext
                                            }
                                            renderCalendarGridIfChanged(forceRender = true)"""
    if "val hostAct = context as? Activity" not in text and old_dialog_cb in text:
        text = text.replace(old_dialog_cb, new_dialog_cb, 1)

    old_pnum = """    internal data class PeriodNumbering(
        val number: Int,
        val year: Int
    ) {
        val numberText: String get() = number.toString()
    }"""
    new_pnum = """    internal data class PeriodNumbering(
        val number: Int,
        val year: Int
    )"""
    if old_pnum in text:
        text = text.replace(old_pnum, new_pnum, 1)

    old_abs_norm = (
        '            fun normAbsenceKeyTitle(raw: String): String = raw\n'
        '                .replace(Regex("""^\\d{1,2}:\\d{2}\\s*[–-]\\s*\\d{1,2}:\\d{2}\\s+"""), "")\n'
        '                .replace(Regex("""\\s+"""), " ")\n'
        '                .trim()\n'
        '                .lowercase()'
    )
    new_abs_norm = (
        '            fun normAbsenceKeyTitle(raw: String): String = raw\n'
        '                .replace(ABSENCE_TIME_PREFIX_REGEX, "")\n'
        '                .replace(MULTI_SPACE_REGEX, " ")\n'
        '                .trim()\n'
        '                .lowercase()'
    )
    if old_abs_norm in text:
        text = text.replace(old_abs_norm, new_abs_norm, 1)

    old_loc_norm = """    private fun normalizeLocationToken(raw: String): String {
        val noLeadingNums = raw.replace(Regex("^\\\\d+\\\\s*"), " ")
        return noLeadingNums.lowercase().replace(Regex("[^a-zåäö0-9]+"), " ").trim().replace(Regex("\\\\s+"), " ")
    }"""
    new_loc_norm = """    private fun normalizeLocationToken(raw: String): String {
        val noLeadingNums = raw.replace(LEADING_NUMS_REGEX, " ")
        return noLeadingNums.lowercase().replace(NON_ALNUM_REGEX, " ").trim().replace(MULTI_SPACE_REGEX, " ")
    }"""
    if old_loc_norm in text:
        text = text.replace(old_loc_norm, new_loc_norm, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt: dialogisuoja, esikäännetyt regexit ja siivous")
        return True
    print("  [OK - jo sovellettu] NativeShiftsView.kt")
    return False


def patch_native_shifts_dialogs(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    old_line = 'val cleanLoc = shift.location.replace(Regex("^\\\\d+\\\\s*"), "").trim()'
    new_line = 'val cleanLoc = shift.location.replace(NativeShiftsView.LEADING_NUMS_REGEX, "").trim()'
    if old_line in text:
        text = text.replace(old_line, new_line, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsDialogs.kt: esikäännetty LEADING_NUMS_REGEX")
        return True
    print("  [OK - jo sovellettu] NativeShiftsDialogs.kt")
    return False


def patch_native_shifts_week_list(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    old_line = 'val locClean = sh.location.replace(Regex("^\\\\d+\\\\s*"), "").trim()'
    new_line = 'val locClean = sh.location.replace(NativeShiftsView.LEADING_NUMS_REGEX, "").trim()'
    if old_line in text:
        text = text.replace(old_line, new_line, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsWeekListSheet.kt: esikäännetty LEADING_NUMS_REGEX")
        return True
    print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")
    return False


# 7. ShiftSyncCoordinator.kt
def patch_shift_sync_coordinator(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_boundary = """    private fun hasBoundaryCrossingLeave(shifts: List<WorkShift>, boundaryMonth: YearMonth): Boolean {
        val monthEnd = boundaryMonth.atEndOfMonth()
        val lastWeekStart = monthEnd.minusDays(6)
        return shifts.any { sh ->
            if (!sh.isAllDayLeave) return@any false
            val startDate = sh.start.toLocalDate()
            val endExcl = sh.end.toLocalDate()
            val reachesEndOrBeyond = !endExcl.isBefore(monthEnd)
            val startsNearMonthEnd = YearMonth.from(startDate) == boundaryMonth && !startDate.isBefore(lastWeekStart)
            reachesEndOrBeyond || startsNearMonthEnd
        }
    }"""

    new_boundary = """    private fun hasBoundaryCrossingLeave(shifts: List<WorkShift>, boundaryMonth: YearMonth): Boolean {
        val nextMonthFirstDay = boundaryMonth.plusMonths(1).atDay(1)
        return shifts.any { sh ->
            if (!sh.isAllDayLeave) return@any false
            val endExcl = sh.end.toLocalDate()
            !endExcl.isBefore(nextMonthFirstDay)
        }
    }"""

    if old_boundary in text:
        text = text.replace(old_boundary, new_boundary, 1)

    text = text.replace(
        "        for (i in targetMonths.indices) {\n            val ym = targetMonths[i]\n            val doc = Jsoup.parse(pages[i])",
        "        for (i in targetMonths.indices) {\n            val doc = Jsoup.parse(pages[i])",
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftSyncCoordinator.kt: tarkempi rajalomantunnistus ja käyttämätön muuttuja poistettu")
        return True
    print("  [OK - jo sovellettu] ShiftSyncCoordinator.kt")
    return False


# 8. MainActivity.kt
def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_ma_merge = """            val allShifts = CalendarSyncHelper.mergeAndSaveCachedShifts(
                this@MainActivity,
                syncResult.fetchedMonths,
                syncResult.shifts
            )"""
    new_ma_merge = """            val allShifts = CalendarSyncHelper.mergeAndSaveCachedShifts(
                this@MainActivity,
                syncResult.fetchedMonths,
                syncResult.shifts,
                updateWidgets = false
            )"""
    if old_ma_merge in text:
        text = text.replace(old_ma_merge, new_ma_merge, 1)

    old_ma_after = """            CalendarSyncHelper.scheduleShiftReminders(this@MainActivity, calId)
            if (prefs.getBoolean("track_requests", true) && baseUrl.isNotBlank()) {
                ShiftReminderReceiver.syncRequestsAndNotify(this@MainActivity, baseUrl)
            }"""
    new_ma_after = """            CalendarSyncHelper.scheduleShiftReminders(this@MainActivity, calId)
            if (prefs.getBoolean("track_requests", true) && baseUrl.isNotBlank()) {
                ShiftReminderReceiver.syncRequestsAndNotify(this@MainActivity, baseUrl)
            }
            ShiftWidgetProvider.updateAllWidgets(this@MainActivity)
            QuickStampTileService.requestTileUpdate(this@MainActivity)"""
    if "ShiftWidgetProvider.updateAllWidgets(this@MainActivity)\n            QuickStampTileService.requestTileUpdate(this@MainActivity)\n\n            withContext" not in text and old_ma_after in text:
        text = text.replace(old_ma_after, new_ma_after, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt: widget- ja QS-tile-päivitys kerran manuaalisynkan lopuksi")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


# 9. app/proguard-rules.pro
def patch_proguard_rules(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    if text.strip() != PROGUARD_RULES_CLEAN.strip():
        write_text_keep_nl(path, PROGUARD_RULES_CLEAN, nl)
        print("  [PÄIVITETTY] proguard-rules.pro: poistettu käyttämätön JavascriptInterface-sääntö")
        return True
    print("  [OK - jo sovellettu] proguard-rules.pro")
    return False


def main() -> int:
    changed = 0
    tasks = [
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
        ("CalendarSyncHelper.kt", patch_calendar_sync_helper),
        ("NumeronCacheStore.kt", patch_numeron_cache_store),
        ("ShiftWidgetProvider.kt", patch_shift_widget_provider),
        ("NativeStampView.kt", patch_native_stamp_view),
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("NativeShiftsDialogs.kt", patch_native_shifts_dialogs),
        ("NativeShiftsWeekListSheet.kt", patch_native_shifts_week_list),
        ("ShiftSyncCoordinator.kt", patch_shift_sync_coordinator),
        ("MainActivity.kt", patch_main_activity),
        ("proguard-rules.pro", patch_proguard_rules),
    ]

    for fname, fn in tasks:
        p = find_file(fname)
        if p is not None:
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
