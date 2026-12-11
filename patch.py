#!/usr/bin/env python3
# Numeron Vuorovahti - Kuukausinäkymän .circle-kommenttien talteenotto + menneiden merkintöjen synkronointi päivään X saakka (patch.py)
#
# 1. NumeronCacheStore.kt:
#    - Lisää `saveNumeronCommentStrings(context, commentsByDate)`-metodin `vv_numeron_comments.json`-välimuistiin.
# 2. NumeronParser.kt:
#    - Tallentaa `enrichShiftsWithListCommentsFromCircleDates`-haussa löydetyt listakommentit päiväkohtaisesti
#      `NumeronCacheStore.saveNumeronCommentStrings`-metodilla, jolloin `.circle`-päivien kommentit
#      tulevat hakuun myös ilman viikkolistan avaamista.
# 3. NativeShiftsView.kt:
#    - Kun kuukausi ladataan verkosta ja päivillä on `.circle`-merkki, hakee ja tallentaa listakommentit
#      myös silloin kun Google-kalenterisynkronointi ei ole päällä.
# 4. SettingsConnectionTabBuilder.kt, SettingsDialogHelper.kt, ShiftSyncCoordinator.kt,
#    SettingsBackupManager.kt & strings.xml (EN/FI):
#    - Lisää asetuksiin menneiden merkintöjen synkronointirajan (`past_sync_until_date`, YYYY-MM-DD)
#      päivämäärävalitsimella ja tyhjennysnapilla.
#    - `ShiftSyncCoordinator.fetchAndParseMonths` hakee ja välimuistittaa myös menneet kuukaudet ja
#      niiden `.circle`-kommentit valittuun päivämäärään `X` asti.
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


CACHE_METHODS = r'''    fun saveNumeronCommentStrings(context: Context, commentsByDate: Map<LocalDate, List<String>>) {
        if (DemoModeHelper.isDemoEnabled(context) || commentsByDate.isEmpty()) return
        try {
            val file = File(context.applicationContext.cacheDir, "vv_numeron_comments.json")
            val root = if (file.exists()) {
                try { JSONObject(file.readText(Charsets.UTF_8)) } catch (_: Exception) { JSONObject() }
            } else {
                JSONObject()
            }
            var changed = false
            for ((date, rawList) in commentsByDate) {
                val key = date.toString()
                val cleaned = rawList.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                if (cleaned.isNotEmpty()) {
                    val arr = JSONArray()
                    cleaned.forEach { arr.put(it) }
                    val newStr = arr.toString()
                    if (root.optJSONArray(key)?.toString() != newStr) {
                        root.put(key, arr)
                        changed = true
                    }
                }
            }
            if (changed) {
                writeFileAtomically(file, root.toString())
            }
        } catch (_: Exception) {
        }
    }
'''

EN_STRINGS = [
    ("sync_past_until_label", "Sync past entries back to"),
    ("sync_past_until_none", "Not set (current &amp; upcoming only)"),
    ("sync_past_until_pick", "Pick date"),
    ("sync_past_until_clear", "Clear"),
]

FI_STRINGS = [
    ("sync_past_until_label", "Synkronoi menneet merkinnät päivään"),
    ("sync_past_until_none", "Ei asetettu (vain nykyiset ja tulevat)"),
    ("sync_past_until_pick", "Valitse pvm"),
    ("sync_past_until_clear", "Tyhjennä"),
]


def patch_strings_xml(path: Path, entries: list[tuple[str, str]]) -> bool:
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
            print(f"  [VIRHE] </resources> ei löytynyt: {path}")
            return False
        text = text.replace("</resources>", "".join(to_append) + "</resources>", 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.relative_to(path.parents[3])}")
        return True
    print(f"  [OK - jo sovellettu] {path.relative_to(path.parents[3])}")
    return False


def patch_cache_store(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "fun saveNumeronCommentStrings(" in text:
        print("  [OK - jo sovellettu] NumeronCacheStore.kt")
        return False
    anchor = "    fun getMonthCacheSavedAtMs(context: Context, year: Int, month: Int): Long {"
    if anchor not in text:
        print("  [VIRHE] getMonthCacheSavedAtMs-ankkuria ei löytynyt: NumeronCacheStore.kt")
        return False
    text = text.replace(anchor, CACHE_METHODS + "\n" + anchor, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronCacheStore.kt")
        return True
    return False


def patch_parser(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "NumeronCacheStore.saveNumeronCommentStrings(" in text:
        print("  [OK - jo sovellettu] NumeronParser.kt")
        return False
    anchor = "        if (commentsMap.isEmpty()) return shifts\n"
    addition = """        if (commentsMap.isEmpty()) return shifts

        val byDate = LinkedHashMap<LocalDate, MutableList<String>>()
        for ((dateKey, txt) in commentsMap) {
            val cleaned = txt.trim()
            if (cleaned.isNotEmpty()) {
                val list = byDate.getOrPut(dateKey.first) { mutableListOf() }
                if (cleaned !in list) list.add(cleaned)
            }
        }
        if (byDate.isNotEmpty()) {
            NumeronCacheStore.saveNumeronCommentStrings(context, byDate)
        }
"""
    if anchor not in text:
        print("  [VIRHE] commentsMap.isEmpty-ankkuria ei löytynyt: NumeronParser.kt")
        return False
    text = text.replace(anchor, addition, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronParser.kt")
        return True
    return False


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "circleDatesForComments" in text:
        print("  [OK - jo sovellettu] NativeShiftsView.kt")
        return False
    anchor = """                    val syncEnabled = context.numeronPrefs()
                        .getBoolean("sync_calendar_enabled", false)
                    val baseUrlForSync = UrlNormalizer.getSavedBaseUrl(context)"""
    addition = """                    val syncEnabled = context.numeronPrefs()
                        .getBoolean("sync_calendar_enabled", false)
                    val baseUrlForSync = UrlNormalizer.getSavedBaseUrl(context)
                    val circleDatesForComments = parsed.days.values
                        .filter { it.hasCommentCircle }
                        .mapTo(mutableSetOf()) { it.date }
                    if (!DemoModeHelper.isDemoEnabled(context) &&
                        !syncEnabled &&
                        baseUrlForSync.isNotBlank() &&
                        circleDatesForComments.isNotEmpty() &&
                        !BackgroundAuthHelper.isCredentialBlocked(context)
                    ) {
                        val appCtxComments = context.applicationContext
                        val parsedDocForComments = doc
                        AppCoroutines.launchIo {
                            try {
                                val workShiftsForComments = NumeronParser.parseCalendarDoc(parsedDocForComments).orEmpty()
                                if (workShiftsForComments.isNotEmpty()) {
                                    NumeronParser.enrichShiftsWithListCommentsFromCircleDates(
                                        context = appCtxComments,
                                        baseUrl = baseUrlForSync,
                                        circleDates = circleDatesForComments,
                                        shifts = workShiftsForComments
                                    )
                                }
                            } catch (_: Exception) {
                            }
                        }
                    }"""
    if anchor not in text:
        print("  [VIRHE] syncEnabled/baseUrlForSync-ankkuria ei löytynyt: NativeShiftsView.kt")
        return False
    text = text.replace(anchor, addition, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt")
        return True
    return False


def patch_sync_coordinator(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "past_sync_until_date" in text:
        print("  [OK - jo sovellettu] ShiftSyncCoordinator.kt")
        return False

    old_range = """        val nowYm = YearMonth.now()
        val monthsAhead = if (includeExtendedLeaves) EXTENDED_MONTHS_AHEAD else NORMAL_MONTHS_AHEAD
        val targetMonths = (0..monthsAhead).map { nowYm.plusMonths(it.toLong()) }
        val urls = targetMonths.map { buildMonthUrl(baseUrl, it) }"""

    new_range = """        val nowYm = YearMonth.now()
        val pastUntilDate: LocalDate? = context.numeronPrefs()
            .getString("past_sync_until_date", "")
            .orEmpty()
            .trim()
            .takeIf { it.isNotEmpty() }
            ?.let { raw ->
                try {
                    val parsedD = LocalDate.parse(raw)
                    val todayD = LocalDate.now()
                    if (parsedD.isBefore(todayD)) parsedD else null
                } catch (_: Exception) {
                    null
                }
            }
        val pastMonths: List<YearMonth> = if (pastUntilDate != null) {
            val startYm = YearMonth.from(pastUntilDate)
            val endPastYm = nowYm.minusMonths(1)
            if (!startYm.isAfter(endPastYm)) {
                val list = ArrayList<YearMonth>()
                var curYm = startYm
                while (!curYm.isAfter(endPastYm)) {
                    list.add(curYm)
                    curYm = curYm.plusMonths(1)
                }
                list
            } else {
                emptyList()
            }
        } else {
            emptyList()
        }
        val monthsAhead = if (includeExtendedLeaves) EXTENDED_MONTHS_AHEAD else NORMAL_MONTHS_AHEAD
        val futureMonths = (0..monthsAhead).map { nowYm.plusMonths(it.toLong()) }
        val targetMonths = (pastMonths + futureMonths).distinct()
        val urls = targetMonths.map { buildMonthUrl(baseUrl, it) }"""

    if old_range not in text:
        print("  [VIRHE] targetMonths-ankkuria ei löytynyt: ShiftSyncCoordinator.kt")
        return False
    text = text.replace(old_range, new_range, 1)

    old_loop_head = """        for (i in targetMonths.indices) {
            val isNearMonth = i <= NORMAL_MONTHS_AHEAD"""
    new_loop_head = """        for (i in targetMonths.indices) {
            val ymItem = targetMonths[i]
            val isNearMonth = !ymItem.isBefore(nowYm) && ymItem <= nowYm.plusMonths(NORMAL_MONTHS_AHEAD.toLong())"""
    if old_loop_head not in text:
        print("  [VIRHE] isNearMonth-ankkuria ei löytynyt: ShiftSyncCoordinator.kt")
        return False
    text = text.replace(old_loop_head, new_loop_head, 1)

    old_merge = """        val merged = NumeronParser.mergeConsecutiveLeaves(enriched)"""
    new_merge = """        val filteredForSync = if (pastUntilDate != null) {
            enriched.filter { sh ->
                if (sh.isAllDayLeave) {
                    !sh.end.toLocalDate().isBefore(pastUntilDate)
                } else {
                    !sh.start.toLocalDate().isBefore(pastUntilDate)
                }
            }
        } else {
            enriched
        }
        val merged = NumeronParser.mergeConsecutiveLeaves(filteredForSync)"""
    if old_merge not in text:
        print("  [VIRHE] mergeConsecutiveLeaves-ankkuria ei löytynyt: ShiftSyncCoordinator.kt")
        return False
    text = text.replace(old_merge, new_merge, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftSyncCoordinator.kt")
        return True
    return False


def patch_connection_tab(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "past_sync_until_date" in text:
        print("  [OK - jo sovellettu] SettingsConnectionTabBuilder.kt")
        return False

    if "import android.app.DatePickerDialog" not in text:
        text = text.replace("import android.app.Activity\n", "import android.app.Activity\nimport android.app.DatePickerDialog\n", 1)

    anchor = "        authCard.addView(btnTestCredentials)"
    ui_block = """        val pastUntilCard = ui.createSectionCard(secConn, DemoModeHelper.str(context, R.string.sync_past_until_label))
        var selectedPastUntilIso = (prefs.getString("past_sync_until_date", "") ?: "").trim()
        val pastUntilStatusTv = TextView(context).apply {
            textSize = 13f
            setTextColor(ui.mutedTextColor)
            setPadding(0, 0, 0, dp(8))
        }
        fun refreshPastUntilLabel() {
            pastUntilStatusTv.text = if (selectedPastUntilIso.isNotEmpty()) {
                selectedPastUntilIso
            } else {
                DemoModeHelper.str(context, R.string.sync_past_until_none)
            }
        }
        refreshPastUntilLabel()
        pastUntilCard.addView(pastUntilStatusTv)

        val pastUntilBtnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val btnPickPastUntil = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.sync_past_until_pick)
            ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
            setOnClickListener {
                val initDate = try {
                    if (selectedPastUntilIso.isNotEmpty()) java.time.LocalDate.parse(selectedPastUntilIso)
                    else java.time.LocalDate.now().minusMonths(1)
                } catch (_: Exception) {
                    java.time.LocalDate.now().minusMonths(1)
                }
                DatePickerDialog(
                    context,
                    { _, y, m, d ->
                        selectedPastUntilIso = String.format(java.util.Locale.US, "%04d-%02d-%02d", y, m + 1, d)
                        refreshPastUntilLabel()
                    },
                    initDate.year,
                    initDate.monthValue - 1,
                    initDate.dayOfMonth
                ).apply {
                    datePicker.maxDate = System.currentTimeMillis()
                }.show()
            }
        }
        val btnClearPastUntil = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.sync_past_until_clear)
            ui.styleButton(this, themeNegBg, themeNegBd, themeNegFg)
            setOnClickListener {
                selectedPastUntilIso = ""
                refreshPastUntilLabel()
            }
        }
        pastUntilBtnRow.addView(btnPickPastUntil, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(8)
        })
        pastUntilBtnRow.addView(btnClearPastUntil, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        pastUntilCard.addView(pastUntilBtnRow)

        fun updatePastUntilVisibility() {
            val u = editUser.text.toString().trim()
            val p = editPass.text.toString()
            val o = editOrg.text.toString().trim()
            val hasCreds = u.isNotEmpty() || p.isNotEmpty() || existingPasswordProvider().isNotEmpty()
            val isDemoCreds = o.isEmpty() || UrlNormalizer.isDemoInput(o) || DemoModeHelper.isDemoCredentials(o, u, p)
            pastUntilCard.visibility = if (hasCreds && !isDemoCreds) View.VISIBLE else View.GONE
        }
        updatePastUntilVisibility()
        editOrg.doAfterTextChanged { updatePastUntilVisibility() }
        editUser.doAfterTextChanged { updatePastUntilVisibility() }
        editPass.doAfterTextChanged { updatePastUntilVisibility() }

        authCard.addView(btnTestCredentials)"""

    if anchor not in text:
        print("  [VIRHE] btnTestCredentials-ankkuria ei löytynyt: SettingsConnectionTabBuilder.kt")
        return False
    text = text.replace(anchor, ui_block, 1)

    add_card_anchor = "        secConn.addView(authCard)"
    if add_card_anchor not in text:
        print("  [VIRHE] secConn.addView(authCard)-ankkuria ei löytynyt: SettingsConnectionTabBuilder.kt")
        return False
    text = text.replace(add_card_anchor, "        secConn.addView(authCard)\n        secConn.addView(pastUntilCard)", 1)

    old_res_end = "    val cancelTestCredentialsJob: () -> Unit\n)"
    new_res_end = "    val getSelectedPastUntilIso: () -> String,\n    val cancelTestCredentialsJob: () -> Unit\n)"
    if old_res_end not in text:
        print("  [VIRHE] SettingsConnectionTabResult-ankkuria ei löytynyt: SettingsConnectionTabBuilder.kt")
        return False
    text = text.replace(old_res_end, new_res_end, 1)

    old_ret_end = "            cancelTestCredentialsJob = { testCredentialsJob?.cancel() }\n        )"
    new_ret_end = "            getSelectedPastUntilIso = { selectedPastUntilIso },\n            cancelTestCredentialsJob = { testCredentialsJob?.cancel() }\n        )"
    if old_ret_end not in text:
        print("  [VIRHE] return SettingsConnectionTabResult-ankkuria ei löytynyt: SettingsConnectionTabBuilder.kt")
        return False
    text = text.replace(old_ret_end, new_ret_end, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsConnectionTabBuilder.kt")
        return True
    return False


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "getSelectedPastUntilIso" in text:
        print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
        return False

    anchor_get = "            val reminderMins = reminderPicker.getValue()"
    if anchor_get not in text:
        print("  [VIRHE] reminderMins-ankkuria ei löytynyt: SettingsDialogHelper.kt")
        return False
    text = text.replace(
        anchor_get,
        anchor_get + "\n            val pastSyncUntilIso = if (editUser.text.toString().trim().isEmpty() && existingPassword.isEmpty()) \"\" else connTab.getSelectedPastUntilIso()",
        1,
    )

    anchor_save = '                    .putString("calendar_user_tag", userTag)'
    if anchor_save not in text:
        print("  [VIRHE] calendar_user_tag-ankkuria ei löytynyt: SettingsDialogHelper.kt")
        return False
    text = text.replace(
        anchor_save,
        anchor_save + '\n                    .putString("past_sync_until_date", if (isDemo) "" else pastSyncUntilIso)',
        1,
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt")
        return True
    return False


def patch_backup_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if '"past_sync_until_date"' in text:
        print("  [OK - jo sovellettu] SettingsBackupManager.kt")
        return False
    anchor = '"calendar_user_tag"'
    if anchor not in text:
        print("  [VIRHE] calendar_user_tag-ankkuria ei löytynyt: SettingsBackupManager.kt")
        return False
    text = text.replace(anchor, '"calendar_user_tag",\n            "past_sync_until_date"', 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsBackupManager.kt")
        return True
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    changed = 0
    for rel, entries in [
        ("app/src/main/res/values/strings.xml", EN_STRINGS),
        ("app/src/main/res/values-fi/strings.xml", FI_STRINGS),
    ]:
        p = root / rel
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings_xml(p, entries):
            changed += 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    for fname, fn in [
        ("NumeronCacheStore.kt", patch_cache_store),
        ("NumeronParser.kt", patch_parser),
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("ShiftSyncCoordinator.kt", patch_sync_coordinator),
        ("SettingsConnectionTabBuilder.kt", patch_connection_tab),
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
        ("SettingsBackupManager.kt", patch_backup_manager),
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
