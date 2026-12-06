#!/usr/bin/env python3
# Numeron Vuorovahti - Osa 3: Kielenvaihto, UI-välimuistit & kuolleen koodin poisto (patch.py)
#
# 1. DemoModeHelper.kt:
#    - Lisää @Volatile-välimuistin kieliasetukselle (cachedAppLanguage) ja invalidateLanguageCache()-metodin
#    - Poistaa vanhan demo_language-siirtymäkoodin
# 2. MainActivity.kt:
#    - Tallentaa käytetyn kielen (appliedLangEn) ja kutsuu recreate(), kun pelkkä sovelluksen kieli
#      vaihtuu (päivittää kaikki luodut välilehdet, alapalkin ja kortit heti)
# 3. SettingsSystemHelper.kt:
#    - Kutsuu DemoModeHelper.invalidateLanguageCache() wipeLocalAppData()-metodissa
#    - Poistaa käyttämättömän isEnglish-kentän CalendarOption-luokasta ja turhan val en -rivin
#    - Yksinkertaistaa ShiftColorChoice-luokan (poistaa käyttämättömät enName & isEnglish -kentät)
# 4. SettingsDialogHelper.kt:
#    - Tallentaa kielivalinnan DemoModeHelper.setAppLanguage()-metodin kautta (päivittää välimuistin)
#    - Korvaa SHIFT_COLOR_CHOICES-luettelon kovakoodatut väriotsikot SHIFT_COLOR_RGBS-listalla
#      (värien nimet tulevat R.array.shift_color_names -resurssista)
#    - Säilyttää käyttäjän senhetkisen kielen "Poista kaikki tietoni sovelluksesta" -jatkodialogissa
#      ja lopputoastissa myös prefs-tyhjennyksen jälkeen
# 5. NativeBulletinsSheet.kt:
#    - Lisää rajatut muistivälimuistit (ConcurrentHashMap, max 64) formatBulletinPreview()- ja
#      bulletinFingerprint()-kutsuille, poistaen toistuvan Jsoup-jäsennyksen ja SHA-256:n pääsäikeestä
# 6. NativeShiftsWeekListSheet.kt:
#    - Nostaa genericShiftNames-vakion tiedostotason private val GENERIC_SHIFT_NAMES -vakioksi
#      pois vuorosilmmukasta
# 7. NativeShiftsView.kt & NativeShiftsDialogs.kt:
#    - Poistaa käyttämättömät reqEnd- ja combinedMap-parametrit openTargetFromRequest()-metodista
# 8. NumeronApiModels.kt & NumeronApiClient.kt:
#    - Poistaa käyttämättömän serverMessage-kentän StampSubmitResult.Success-luokasta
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


def ensure_import_exact(text: str, import_line: str) -> str:
    if re.search(r"^" + re.escape(import_line) + r"\s*$", text, flags=re.MULTILINE):
        return text
    matches = list(re.finditer(r"^import [^\n]+$", text, flags=re.MULTILINE))
    if matches:
        last = matches[-1]
        return text[: last.end()] + "\n" + import_line + text[last.end() :]
    return import_line + "\n" + text


# 1. DemoModeHelper.kt
def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_lang_fns = """    fun getAppLanguage(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(PREF_APP_LANGUAGE, null)?.trim()?.lowercase()
        if (saved == LANG_SYSTEM || saved == LANG_FI || saved == LANG_EN) {
            return saved
        }
        if (isDemoEnabled(context)) {
            val legacyDemo = prefs.getString("demo_language", null)?.trim()?.lowercase()
            if (legacyDemo == LANG_FI || legacyDemo == LANG_EN) {
                return legacyDemo
            }
        }
        return LANG_SYSTEM
    }

    fun setAppLanguage(context: Context, lang: String) {
        val normalized = when (lang.trim().lowercase()) {
            LANG_EN -> LANG_EN
            LANG_FI -> LANG_FI
            else -> LANG_SYSTEM
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(PREF_APP_LANGUAGE, normalized)
            .remove("demo_language")
            .apply()
    }"""

    new_lang_fns = """    @Volatile
    private var cachedAppLanguage: String? = null

    fun invalidateLanguageCache() {
        cachedAppLanguage = null
    }

    fun getAppLanguage(context: Context): String {
        cachedAppLanguage?.let { return it }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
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
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(PREF_APP_LANGUAGE, normalized)
            .apply()
    }"""

    if "private var cachedAppLanguage:" not in text and old_lang_fns in text:
        text = text.replace(old_lang_fns, new_lang_fns, 1)

    text = text.replace('            .remove("demo_language")\n', "")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt: @Volatile-kielivälimuisti & demo_language-siivous")
        return True
    print("  [OK - jo sovellettu] DemoModeHelper.kt")
    return False


# 2. MainActivity.kt
def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_field = "    private var appliedLightTheme: Boolean = false"
    new_field = (
        "    private var appliedLightTheme: Boolean = false\n"
        "    private var appliedLangEn: Boolean = false"
    )
    if "private var appliedLangEn:" not in text and old_field in text:
        text = text.replace(old_field, new_field, 1)

    old_oncreate = "        appliedLightTheme = UiStyleHelper.isLight(this)"
    new_oncreate = (
        "        appliedLightTheme = UiStyleHelper.isLight(this)\n"
        "        appliedLangEn = DemoModeHelper.isEnglish(this)"
    )
    if "appliedLangEn = DemoModeHelper.isEnglish(this)" not in text and old_oncreate in text:
        text = text.replace(old_oncreate, new_oncreate, 1)

    old_apply = """    private fun applyAppThemeColors(): Boolean {
        val isLight = UiStyleHelper.isLight(this)
        if (lastAppliedThemeKey.isNotEmpty() && isLight != appliedLightTheme) {
            recreate()
            return true
        }"""
    new_apply = """    private fun applyAppThemeColors(): Boolean {
        val isLight = UiStyleHelper.isLight(this)
        val isLangEn = DemoModeHelper.isEnglish(this)
        if (lastAppliedThemeKey.isNotEmpty() && (isLight != appliedLightTheme || isLangEn != appliedLangEn)) {
            recreate()
            return true
        }"""
    if old_apply in text:
        text = text.replace(old_apply, new_apply, 1)

    old_resume = """        val curThemeKey = UiStyleHelper.themeCacheKey(this)
        if (lastAppliedThemeKey.isNotEmpty() && curThemeKey != lastAppliedThemeKey) {
            applyAppThemeColors()
        }"""
    new_resume = """        val curThemeKey = UiStyleHelper.themeCacheKey(this)
        val curLangEn = DemoModeHelper.isEnglish(this)
        if (lastAppliedThemeKey.isNotEmpty() && (curThemeKey != lastAppliedThemeKey || curLangEn != appliedLangEn)) {
            applyAppThemeColors()
        }"""
    if old_resume in text:
        text = text.replace(old_resume, new_resume, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt: recreate() myös pelkän kielen vaihtuessa")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


# 3. SettingsSystemHelper.kt
def patch_settings_system_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_models = """data class CalendarOption(
    val id: Long,
    val name: String,
    val accountName: String,
    val accountType: String,
    val isEnglish: Boolean = false,
    val color: Int = 0,
    val localTag: String = "Local"
) {
    override fun toString(): String {
        val typeTag = if (accountType == "com.google") "Google" else localTag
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
}"""

    new_models = """data class CalendarOption(
    val id: Long,
    val name: String,
    val accountName: String,
    val accountType: String,
    val color: Int = 0,
    val localTag: String = "Local"
) {
    override fun toString(): String {
        val typeTag = if (accountType == "com.google") "Google" else localTag
        return "$name ($accountName) [$typeTag]"
    }
}

data class ShiftColorChoice(
    val name: String,
    val rgb: Int
) {
    override fun toString(): String = name
}"""

    if old_models in text:
        text = text.replace(old_models, new_models, 1)

    text = text.replace(
        "    fun getAvailableCalendars(context: Context): List<CalendarOption> {\n        val en = DemoModeHelper.isEnglish(context)\n",
        "    fun getAvailableCalendars(context: Context): List<CalendarOption> {\n",
        1,
    )
    text = text.replace(
        "list.add(CalendarOption(id, name, account, accountType, en, calColor, DemoModeHelper.str(context, R.string.cal_type_local)) to isPrimary)",
        "list.add(CalendarOption(id, name, account, accountType, calColor, DemoModeHelper.str(context, R.string.cal_type_local)) to isPrimary)",
        1,
    )

    old_wipe_prefs = """        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()"""
    new_wipe_prefs = """        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
        DemoModeHelper.invalidateLanguageCache()"""
    if "DemoModeHelper.invalidateLanguageCache()" not in text and old_wipe_prefs in text:
        text = text.replace(old_wipe_prefs, new_wipe_prefs, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsSystemHelper.kt: CalendarOption, ShiftColorChoice & kielivälimuistin tyhjennys")
        return True
    print("  [OK - jo sovellettu] SettingsSystemHelper.kt")
    return False


# 4. SettingsDialogHelper.kt
def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_colors = """    val SHIFT_COLOR_CHOICES = listOf(
        ShiftColorChoice("Havunvihreä", Color.rgb(22, 101, 74), "Pine Green"),
        ShiftColorChoice("Salvia", Color.rgb(62, 138, 110), "Sage"),
        ShiftColorChoice("Meren sininen", Color.rgb(32, 98, 148), "Marine Blue"),
        ShiftColorChoice("Teräksensininen", Color.rgb(58, 92, 138), "Steel Blue"),
        ShiftColorChoice("Luumu", Color.rgb(106, 58, 128), "Plum"),
        ShiftColorChoice("Kanerva", Color.rgb(138, 78, 124), "Heather"),
        ShiftColorChoice("Kupari", Color.rgb(166, 86, 46), "Copper"),
        ShiftColorChoice("Okra", Color.rgb(168, 124, 38), "Ochre"),
        ShiftColorChoice("Ruosteenpunainen", Color.rgb(156, 58, 58), "Rust Red"),
        ShiftColorChoice("Liuskekivi", Color.rgb(82, 92, 108), "Slate")
    )"""

    new_colors = """    private val SHIFT_COLOR_RGBS = listOf(
        Color.rgb(22, 101, 74),
        Color.rgb(62, 138, 110),
        Color.rgb(32, 98, 148),
        Color.rgb(58, 92, 138),
        Color.rgb(106, 58, 128),
        Color.rgb(138, 78, 124),
        Color.rgb(166, 86, 46),
        Color.rgb(168, 124, 38),
        Color.rgb(156, 58, 58),
        Color.rgb(82, 92, 108)
    )"""

    if old_colors in text:
        text = text.replace(old_colors, new_colors, 1)

    old_loc_colors = """        val colorNames = DemoModeHelper.strArray(context, R.array.shift_color_names)
        val localizedColors = SHIFT_COLOR_CHOICES.mapIndexed { idx, c ->
            val locName = colorNames.getOrNull(idx) ?: c.name
            c.copy(name = locName, enName = locName, isEnglish = false)
        }"""

    new_loc_colors = """        val colorNames = DemoModeHelper.strArray(context, R.array.shift_color_names)
        val localizedColors = SHIFT_COLOR_RGBS.mapIndexed { idx, rgb ->
            ShiftColorChoice(colorNames.getOrElse(idx) { "" }, rgb)
        }"""

    if old_loc_colors in text:
        text = text.replace(old_loc_colors, new_loc_colors, 1)

    old_wipe_block = """                        val appCtx = context.applicationContext
                        AppCoroutines.launchIo {
                            val savedUserTag = try {
                                CalendarSyncHelper.getUserTag(appCtx)
                            } catch (_: Exception) {
                                ""
                            }
                            val (targetCalId, futureCount) = try {
                                val calId = CalendarSyncHelper.getTargetCalendarId(appCtx)
                                val cnt = if (calId != null) {
                                    CalendarSyncHelper.countFutureSyncedEvents(
                                        appCtx,
                                        calId,
                                        userTagOverride = savedUserTag
                                    )
                                } else {
                                    0
                                }
                                calId to cnt
                            } catch (_: Exception) {
                                null to 0
                            }
                            SettingsSystemHelper.wipeLocalAppData(appCtx)
                            withContext(Dispatchers.Main) {
                                val act = context as? Activity
                                if (act != null && (act.isFinishing || act.isDestroyed)) return@withContext
                                fun finishWipe(deletedCalEvents: Boolean = false) {
                                    isDialogDismissed = true
                                    try { dialogRef?.dismiss() } catch (_: Exception) {}
                                    onSaved()
                                    val msg = DemoModeHelper.str(
                                        appCtx,
                                        if (deletedCalEvents) R.string.settings_wipe_done_all else R.string.settings_wipe_done_local
                                    )
                                    Toast.makeText(appCtx, msg, Toast.LENGTH_SHORT).show()
                                }
                                if (targetCalId != null && futureCount > 0) {
                                    openConfirmSheetFn?.invoke(
                                        DemoModeHelper.str(context, R.string.ui_e707b642),
                                        DemoModeHelper.str(context, R.string.settings_wipe_cal_confirm_msg, futureCount),
                                        DemoModeHelper.str(context, R.string.ui_66f0683e),
                                        DemoModeHelper.str(context, R.string.ui_26417e4f),"""

    new_wipe_block = """                        val appCtx = context.applicationContext
                        val wipeLangEn = DemoModeHelper.isEnglish(context)
                        AppCoroutines.launchIo {
                            val savedUserTag = try {
                                CalendarSyncHelper.getUserTag(appCtx)
                            } catch (_: Exception) {
                                ""
                            }
                            val (targetCalId, futureCount) = try {
                                val calId = CalendarSyncHelper.getTargetCalendarId(appCtx)
                                val cnt = if (calId != null) {
                                    CalendarSyncHelper.countFutureSyncedEvents(
                                        appCtx,
                                        calId,
                                        userTagOverride = savedUserTag
                                    )
                                } else {
                                    0
                                }
                                calId to cnt
                            } catch (_: Exception) {
                                null to 0
                            }
                            SettingsSystemHelper.wipeLocalAppData(appCtx)
                            withContext(Dispatchers.Main) {
                                val act = context as? Activity
                                if (act != null && (act.isFinishing || act.isDestroyed)) return@withContext
                                fun finishWipe(deletedCalEvents: Boolean = false) {
                                    isDialogDismissed = true
                                    try { dialogRef?.dismiss() } catch (_: Exception) {}
                                    onSaved()
                                    val msg = DemoModeHelper.strByLang(
                                        appCtx,
                                        wipeLangEn,
                                        if (deletedCalEvents) R.string.settings_wipe_done_all else R.string.settings_wipe_done_local
                                    )
                                    Toast.makeText(appCtx, msg, Toast.LENGTH_SHORT).show()
                                }
                                if (targetCalId != null && futureCount > 0) {
                                    openConfirmSheetFn?.invoke(
                                        DemoModeHelper.strByLang(context, wipeLangEn, R.string.ui_e707b642),
                                        DemoModeHelper.strByLang(context, wipeLangEn, R.string.settings_wipe_cal_confirm_msg, futureCount),
                                        DemoModeHelper.strByLang(context, wipeLangEn, R.string.ui_66f0683e),
                                        DemoModeHelper.strByLang(context, wipeLangEn, R.string.ui_26417e4f),"""

    if "val wipeLangEn =" not in text and old_wipe_block in text:
        text = text.replace(old_wipe_block, new_wipe_block, 1)

    old_lang_save = """                    .putString(UiStyleHelper.PREF_THEME_MODE, selectedThemeMode)
                    .putString(DemoModeHelper.PREF_APP_LANGUAGE, selectedAppLanguage)
                    .remove("demo_language")"""
    new_lang_save = """                    .putString(UiStyleHelper.PREF_THEME_MODE, selectedThemeMode)"""
    if old_lang_save in text:
        text = text.replace(old_lang_save, new_lang_save, 1)

    old_apply_anchor = """                    .also { if (selectedCal != null) it.putLong("calendar_id", selectedCal.id) }
                    .apply()"""
    new_apply_anchor = """                    .also { if (selectedCal != null) it.putLong("calendar_id", selectedCal.id) }
                    .apply()
                DemoModeHelper.setAppLanguage(appCtxForSave, selectedAppLanguage)"""
    if "DemoModeHelper.setAppLanguage(appCtxForSave, selectedAppLanguage)" not in text and old_apply_anchor in text:
        text = text.replace(old_apply_anchor, new_apply_anchor, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: setAppLanguage(), SHIFT_COLOR_RGBS & wipe-kielisuoja")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


# 5. NativeBulletinsSheet.kt
def patch_native_bulletins_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import java.util.concurrent.ConcurrentHashMap")

    old_fields = """    @Volatile
    private var demoSeenFingerprint: String = ""
    private val demoHiddenFingerprints = HashSet<String>()"""
    new_fields = """    private const val MAX_BULLETIN_CACHE_SIZE = 64
    private val previewCache = ConcurrentHashMap<String, String>()
    private val fingerprintCache = ConcurrentHashMap<String, String>()

    @Volatile
    private var demoSeenFingerprint: String = ""
    private val demoHiddenFingerprints = HashSet<String>()"""
    if "private val previewCache =" not in text and old_fields in text:
        text = text.replace(old_fields, new_fields, 1)

    old_fp = """    fun bulletinFingerprint(item: BulletinItem): String {
        val d = item.dateText.trim()
        val t = item.title.trim()
        val b = formatBulletinPreview(item.htmlBody)
        if (d.isEmpty() && t.isEmpty() && b.isEmpty()) return ""
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("$d\\n$t\\n$b".toByteArray(Charsets.UTF_8))
            val sb = StringBuilder(19).append("v2:")
            for (i in 0 until 8) {
                val v = digest[i].toInt() and 0xFF
                sb.append("0123456789abcdef"[v ushr 4])
                sb.append("0123456789abcdef"[v and 0x0F])
            }
            sb.toString()
        } catch (_: Exception) {
            legacyBulletinFingerprint(item)
        }
    }"""

    new_fp = """    fun bulletinFingerprint(item: BulletinItem): String {
        val cacheKey = "${item.dateText}\\u0000${item.title}\\u0000${item.htmlBody}"
        fingerprintCache[cacheKey]?.let { return it }
        val d = item.dateText.trim()
        val t = item.title.trim()
        val b = formatBulletinPreview(item.htmlBody)
        if (d.isEmpty() && t.isEmpty() && b.isEmpty()) return ""
        val computed = try {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("$d\\n$t\\n$b".toByteArray(Charsets.UTF_8))
            val sb = StringBuilder(19).append("v2:")
            for (i in 0 until 8) {
                val v = digest[i].toInt() and 0xFF
                sb.append("0123456789abcdef"[v ushr 4])
                sb.append("0123456789abcdef"[v and 0x0F])
            }
            sb.toString()
        } catch (_: Exception) {
            legacyBulletinFingerprint(item)
        }
        if (fingerprintCache.size >= MAX_BULLETIN_CACHE_SIZE) {
            fingerprintCache.clear()
        }
        fingerprintCache[cacheKey] = computed
        return computed
    }"""

    if "fingerprintCache[cacheKey]" not in text and old_fp in text:
        text = text.replace(old_fp, new_fp, 1)

    old_prev = """    fun formatBulletinPreview(rawHtml: String): String {
        if (rawHtml.isBlank()) return ""
        return try {
            Jsoup.parseBodyFragment(rawHtml)
                .text()
                .replace(WHITESPACE_REGEX, " ")
                .trim()
        } catch (_: Exception) {
            rawHtml.replace(WHITESPACE_REGEX, " ").trim()
        }
    }"""

    new_prev = """    fun formatBulletinPreview(rawHtml: String): String {
        if (rawHtml.isBlank()) return ""
        previewCache[rawHtml]?.let { return it }
        val formatted = try {
            Jsoup.parseBodyFragment(rawHtml)
                .text()
                .replace(WHITESPACE_REGEX, " ")
                .trim()
        } catch (_: Exception) {
            rawHtml.replace(WHITESPACE_REGEX, " ").trim()
        }
        if (previewCache.size >= MAX_BULLETIN_CACHE_SIZE) {
            previewCache.clear()
        }
        previewCache[rawHtml] = formatted
        return formatted
    }"""

    if "previewCache[rawHtml]" not in text and old_prev in text:
        text = text.replace(old_prev, new_prev, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeBulletinsSheet.kt: välimuistitettu formatBulletinPreview() & bulletinFingerprint()")
        return True
    print("  [OK - jo sovellettu] NativeBulletinsSheet.kt")
    return False


# 6. NativeShiftsWeekListSheet.kt
def patch_week_list_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_top = "internal fun NativeShiftsView.buildDemoWeekEntries(wkMon: LocalDate): List<DayListEntry> {"
    new_top = """private val GENERIC_SHIFT_NAMES = setOf(
    "aamu", "aamuvuoro", "ilta", "iltavuoro", "yö", "yövuoro",
    "päivä", "päivävuoro", "väli", "välivuoro",
    "morning", "evening", "night", "day", "work shift", "työvuoro"
)

internal fun NativeShiftsView.buildDemoWeekEntries(wkMon: LocalDate): List<DayListEntry> {"""
    if "private val GENERIC_SHIFT_NAMES =" not in text and old_top in text:
        text = text.replace(old_top, new_top, 1)

    old_in_loop = """                val genericShiftNames = setOf(
                    "aamu", "aamuvuoro", "ilta", "iltavuoro", "yö", "yövuoro",
                    "päivä", "päivävuoro", "väli", "välivuoro",
                    "morning", "evening", "night", "day", "work shift", "työvuoro"
                )
                val cleanShiftName = sh.shiftName.trim()
                val cleanRole = sh.role.trim()
                val specialTag = when {
                    cleanRole.equals("k-vuoro", ignoreCase = true) -> cleanRole
                    cleanShiftName.isNotEmpty() && cleanShiftName.lowercase() !in genericShiftNames -> cleanShiftName"""

    new_in_loop = """                val cleanShiftName = sh.shiftName.trim()
                val cleanRole = sh.role.trim()
                val specialTag = when {
                    cleanRole.equals("k-vuoro", ignoreCase = true) -> cleanRole
                    cleanShiftName.isNotEmpty() && cleanShiftName.lowercase() !in GENERIC_SHIFT_NAMES -> cleanShiftName"""

    if old_in_loop in text:
        text = text.replace(old_in_loop, new_in_loop, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsWeekListSheet.kt: GENERIC_SHIFT_NAMES nostettu tiedostotason vakioksi")
        return True
    print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")
    return False


# 7. NativeShiftsView.kt, NativeShiftsDialogs.kt, NumeronApiModels.kt & NumeronApiClient.kt
SIMPLE_REPLACEMENTS: list[tuple[str, list[tuple[str, str]]]] = [
    (
        "NativeShiftsView.kt",
        [
            (
                """            onRequestClick = { reqStart, reqEnd ->
                openTargetFromRequest(reqStart, reqEnd, combinedMap) {""",
                """            onRequestClick = { reqStart, _ ->
                openTargetFromRequest(reqStart) {""",
            ),
            (
                """    internal fun openTargetFromRequest(
        reqStart: LocalDate,
        @Suppress("UNUSED_PARAMETER") reqEnd: LocalDate?,
        @Suppress("UNUSED_PARAMETER") combinedMap: Map<LocalDate, CalendarDisplayDay>,
        onReturnToParent: () -> Unit
    ) {""",
                """    internal fun openTargetFromRequest(
        reqStart: LocalDate,
        onReturnToParent: () -> Unit
    ) {""",
            ),
        ],
    ),
    (
        "NativeShiftsDialogs.kt",
        [
            (
                """        onRequestClick = { reqStart, reqEnd ->
            navigatingToChild = true
            dialog.dismiss()
            openTargetFromRequest(reqStart, reqEnd, combinedMap) {""",
                """        onRequestClick = { reqStart, _ ->
            navigatingToChild = true
            dialog.dismiss()
            openTargetFromRequest(reqStart) {""",
            ),
        ],
    ),
    (
        "NumeronApiModels.kt",
        [
            (
                """    data class Success(
        val updatedState: StampingPageState?,
        val directionUsed: String,
        val serverMessage: String = ""
    ) : StampSubmitResult()""",
                """    data class Success(
        val updatedState: StampingPageState?,
        val directionUsed: String
    ) : StampSubmitResult()""",
            ),
        ],
    ),
    (
        "NumeronApiClient.kt",
        [
            (
                "StampSubmitResult.Success(updated, direction, alertMsg.orEmpty())",
                "StampSubmitResult.Success(updated, direction)",
            ),
            (
                'StampSubmitResult.Success(updated, "", alertMsg.orEmpty())',
                'StampSubmitResult.Success(updated, "")',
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
        ("DemoModeHelper.kt", patch_demo_mode_helper),
        ("MainActivity.kt", patch_main_activity),
        ("SettingsSystemHelper.kt", patch_settings_system_helper),
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
        ("NativeBulletinsSheet.kt", patch_native_bulletins_sheet),
        ("NativeShiftsWeekListSheet.kt", patch_week_list_sheet),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        print(f"Käsitellään: {p.relative_to(root)}")
        if fn(p):
            changed += 1

    for fname, pairs in SIMPLE_REPLACEMENTS:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        text, nl = read_text_keep_nl(p)
        orig = text
        for old_s, new_s in pairs:
            if old_s in text:
                text = text.replace(old_s, new_s, 1)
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
