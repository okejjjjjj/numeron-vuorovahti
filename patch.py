#!/usr/bin/env python3
# Numeron Vuorovahti - Globaali kielenvaihto (Auto/Suomi/English) + kääntämättömien tekstien ulkoistus (patch.py)
#
# 1. res/values/strings.xml & res/values-fi/strings.xml:
#    - Poistaa 2 käyttämätöntä avainta (ui_89637cd7, ui_140728a8)
#    - Lisää FI/EN-avaimet kielivalitsimelle, kirjautumistestille, muistutusselitteille,
#      saavutettavuusteksteille ja asetusten vahvistusviesteille
# 2. DemoModeHelper.kt:
#    - Lisää globaalin app_language-asetuksen (system / fi / en) toimimaan myös demotilan ulkopuolella
#    - Lisää strByLang(), strArray() ja strArrayByLang() -apumetodit
# 3. SettingsDialogHelper.kt:
#    - Poistaa demotilakohtaisen FI/EN-yläpalkkipillerin
#    - Lisää "Sovelluksen kieli" (Auto / Suomi / English) -segmenttipalkin Ulkoasu-korttiin
#    - Ulkoistaa kirjautumistestin ja tietojen/synkan poiston tekstit strings.xml-tiedostoihin
# 4. BackgroundAuthHelper.kt, SettingsSystemHelper.kt, ShiftReminderScheduler.kt,
#    NumeronCacheStore.kt, NativeStampView.kt, NativeRequestsView.kt, NativeShiftsView.kt:
#    - Kääntää ja ulkoistaa kaikki aiemmin suomenkielisiksi jääneet UI-tekstit strings.xml-tiedostoihin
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


# 1. strings.xml & values-fi/strings.xml
def patch_strings_xml(root: Path) -> int:
    dead_keys = ["ui_89637cd7", "ui_140728a8"]
    new_strings = [
        ("settings_app_language_label", "App language", "Sovelluksen kieli"),
        ("settings_lang_auto", "Auto", "Auto"),
        ("settings_lang_fi", "Suomi", "Suomi"),
        ("settings_lang_en", "English", "English"),
        (
            "auth_err_org_unreachable",
            "Connection error: Organization %1$s was not found or network is unavailable.",
            "Yhteysvirhe: Organisaatiota %1$s ei löytynyt tai verkkoyhteys puuttuu.",
        ),
        (
            "auth_err_form_not_found",
            "Error: Login form was not recognized on the page.",
            "Virhe: Kirjautumislomaketta ei tunnistettu sivulta.",
        ),
        ("auth_err_during_login", "Connection error during login.", "Yhteysvirhe kirjautumisen aikana."),
        (
            "auth_err_http",
            "Server error during login (HTTP %1$d).",
            "Palvelinvirhe kirjautumisessa (HTTP %1$d).",
        ),
        (
            "auth_err_invalid_creds",
            "Invalid username or password.",
            "Virheellinen käyttäjätunnus tai salasana.",
        ),
        ("auth_err_no_connection", "Could not connect to server", "Palvelimeen ei saatu yhteyttä"),
        ("auth_err_generic", "Connection error: %1$s", "Yhteysvirhe: %1$s"),
        (
            "auth_test_success",
            "Connection and credentials work! (%1$s)",
            "Yhteys ja tunnukset toimivat! (%1$s)",
        ),
        ("auth_test_failed", "Login failed: %1$s", "Kirjautuminen epäonnistui: %1$s"),
        ("auth_testing_url", "Testing address %1$s…", "Testataan osoitetta %1$s…"),
        ("next_reminder_in_label", "In (%1$s, shift at %2$s)", "Sisään (%1$s, vuoro klo %2$s)"),
        ("next_reminder_out_label", "Out (%1$s, ends at %2$s)", "Ulos (%1$s, päättyy klo %2$s)"),
        ("cd_refresh", "Refresh", "Päivitä"),
        ("cd_week_list", "Weekly list", "Viikkoluettelo"),
        ("cd_search_shifts", "Search shifts and days off", "Etsi vuoroja ja vapaita"),
        ("cd_more_actions", "More actions", "Lisää toimintoja"),
        ("stamp_dir_in", "In", "Sisään"),
        ("stamp_dir_out", "Out", "Ulos"),
        ("cal_type_local", "Local", "Paikallinen"),
        (
            "settings_sync_disabled_delete_msg",
            "Calendar sync was disabled. Do you want to delete the upcoming events added by this app to Google Calendar (%1$d events)?",
            "Kalenterisynkronointi otettiin pois käytöstä. Haluatko poistaa sovelluksen Google-kalenteriin lisäämät tulevat merkinnät (%1$d kpl)?",
        ),
        (
            "settings_wipe_cal_confirm_msg",
            "Do you also want to delete the upcoming shifts added to Google Calendar by this app (%1$d events)?",
            "Poistetaanko myös tämän sovelluksen Google-kalenteriin lisäämät tulevat työvuorot (%1$d kpl)?",
        ),
        (
            "settings_wipe_done_all",
            "All app data and synced calendar events deleted",
            "Kaikki sovellustiedot ja kalenterimerkinnät poistettu",
        ),
        (
            "settings_wipe_done_local",
            "All local app data deleted",
            "Kaikki sovelluksen paikalliset tiedot poistettu",
        ),
    ]

    changed = 0
    for rel, is_fi in [
        ("app/src/main/res/values/strings.xml", False),
        ("app/src/main/res/values-fi/strings.xml", True),
    ]:
        p = root / rel
        if not p.exists():
            continue
        text, nl = read_text_keep_nl(p)
        orig = text
        for dk in dead_keys:
            text = re.sub(
                rf'^\s*<string\s+name="{dk}"[^>]*>.*?</string>\s*\n',
                "",
                text,
                flags=re.MULTILINE,
            )
        add_lines = []
        for key, en_val, fi_val in new_strings:
            if f'name="{key}"' not in text:
                val = fi_val if is_fi else en_val
                add_lines.append(f'    <string name="{key}">{val}</string>')
        if add_lines and "</resources>" in text:
            insert_block = "\n".join(add_lines) + "\n"
            idx = text.rindex("</resources>")
            text = text[:idx] + insert_block + text[idx:]
        if text != orig:
            write_text_keep_nl(p, text, nl)
            print(f"  [PÄIVITETTY] {rel}: lisätty {len(add_lines)} avainta, siivottu vanhat")
            changed += 1
        else:
            print(f"  [OK - jo sovellettu] {rel}")
    return changed


# 2. DemoModeHelper.kt
def patch_demo_mode_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import androidx.annotation.ArrayRes")

    old_consts = """    private const val PREFS_NAME = "NumeronPrefs"
    private const val MAX_DEMO_HISTORY_ROWS = 20"""
    new_consts = """    private const val PREFS_NAME = "NumeronPrefs"
    const val PREF_APP_LANGUAGE = "app_language"
    const val LANG_SYSTEM = "system"
    const val LANG_FI = "fi"
    const val LANG_EN = "en"
    private const val MAX_DEMO_HISTORY_ROWS = 20"""
    if "const val PREF_APP_LANGUAGE" not in text and old_consts in text:
        text = text.replace(old_consts, new_consts, 1)

    old_lang_fns = """    fun isEnglish(context: Context): Boolean {
        if (isDemoEnabled(context)) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            when (prefs.getString("demo_language", null)) {
                "en" -> return true
                "fi" -> return false
            }
        }
        val locales = context.resources.configuration.locales
        val sysLang = if (!locales.isEmpty) {
            locales.get(0)?.language ?: Locale.getDefault().language
        } else {
            Locale.getDefault().language
        }
        return !sysLang.equals("fi", ignoreCase = true)
    }

    fun setDemoLanguage(context: Context, lang: String) {
        val normalized = if (lang.equals("en", ignoreCase = true)) "en" else "fi"
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("demo_language", normalized)
            .apply()
    }"""

    new_lang_fns = """    fun getAppLanguage(context: Context): String {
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
    }

    fun isEnglish(context: Context): Boolean {
        when (getAppLanguage(context)) {
            LANG_EN -> return true
            LANG_FI -> return false
        }
        val locales = context.resources.configuration.locales
        val sysLang = if (!locales.isEmpty) {
            locales.get(0)?.language ?: Locale.getDefault().language
        } else {
            Locale.getDefault().language
        }
        return !sysLang.equals("fi", ignoreCase = true)
    }

    fun setDemoLanguage(context: Context, lang: String) = setAppLanguage(context, lang)"""

    if "fun getAppLanguage(" not in text and old_lang_fns in text:
        text = text.replace(old_lang_fns, new_lang_fns, 1)

    old_str_fn = """    fun str(context: Context, @StringRes resId: Int, vararg formatArgs: Any): String {
        val localizedRes = getLocalizedResources(context, isEnglish(context))
        return if (formatArgs.isEmpty()) {
            localizedRes.getString(resId)
        } else {
            localizedRes.getString(resId, *formatArgs)
        }
    }"""

    new_str_fn = """    fun str(context: Context, @StringRes resId: Int, vararg formatArgs: Any): String =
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
        getLocalizedResources(context, en).getStringArray(resId)"""

    if "fun strArray(" not in text and old_str_fn in text:
        text = text.replace(old_str_fn, new_str_fn, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] DemoModeHelper.kt: globaali app_language & strArray()-tuki")
        return True
    print("  [OK - jo sovellettu] DemoModeHelper.kt")
    return False


# 3. SettingsDialogHelper.kt
def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 3a. Poista vanha vain demotilassa näkynyt FI/EN-yläpalkkipilleri
    old_demo_pill = """        if (isDemoActive) {
            val langPill = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                background = makeCardBg(themeCardAltHex, themeBorderHex, 10)
                setPadding(dp(2), dp(2), dp(2), dp(2))
            }
            fun makeLangBtn(label: String, targetLang: String, active: Boolean): TextView {
                return TextView(context).apply {
                    text = label
                    textSize = 11f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(if (active) Color.WHITE else mutedTextColor)
                    setPadding(dp(9), dp(5), dp(9), dp(5))
                    if (active) {
                        background = makeCardBg("#1982C4", "#38BDF8", 8)
                    }
                    setOnClickListener {
                        DemoModeHelper.setDemoLanguage(context, targetLang)
                        dialogRef?.dismiss()
                        onSaved()
                        showSettingsDialog(context, onManualSync, onManageChanges, onTestNotification, onSaved, onBulletinsChanged)
                    }
                }
            }
            langPill.addView(makeLangBtn("FI", "fi", !en))
            langPill.addView(makeLangBtn("EN", "en", en))
            headerBar.addView(langPill)
        }"""
    if old_demo_pill in text:
        text = text.replace(old_demo_pill, "", 1)

    # 3b. Lisää globaali kielivalitsin Ulkoasu-korttiin
    old_theme_end = """        refreshThemeModeBtns(animate = false)
        themeCard.addView(themeSegBar)"""

    new_theme_end = """        refreshThemeModeBtns(animate = false)
        themeCard.addView(themeSegBar)

        val initialAppLanguage = DemoModeHelper.getAppLanguage(context)
        var selectedAppLanguage = initialAppLanguage
        themeCard.addView(ui.createLabel(DemoModeHelper.str(context, R.string.settings_app_language_label)))
        val langSegBar = UiStyleHelper.SlidingSegmentBar(context, paddingDp = 3).apply {
            applyTheme(themeCardAltHex)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(2)
            }
        }
        val langModeChoices = listOf(
            DemoModeHelper.LANG_SYSTEM to DemoModeHelper.str(context, R.string.settings_lang_auto),
            DemoModeHelper.LANG_FI to DemoModeHelper.str(context, R.string.settings_lang_fi),
            DemoModeHelper.LANG_EN to DemoModeHelper.str(context, R.string.settings_lang_en)
        )
        fun refreshLangModeBtns(animate: Boolean = true) {
            val idx = langModeChoices.indexOfFirst { it.first == selectedAppLanguage }.coerceAtLeast(0)
            langSegBar.selectIndex(idx, animate = animate)
        }
        for ((langKey, langLabel) in langModeChoices) {
            val b = Button(context).apply {
                text = langLabel
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(2), dp(2), dp(2), dp(2))
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = dp(34)
                maxLines = 1
                setOnClickListener {
                    if (selectedAppLanguage != langKey) {
                        UiStyleHelper.performTickHaptic(it)
                        selectedAppLanguage = langKey
                        refreshLangModeBtns(animate = true)
                    }
                }
            }
            langSegBar.addSegmentButton(b, heightDp = 34)
        }
        refreshLangModeBtns(animate = false)
        themeCard.addView(langSegBar)"""

    if "val initialAppLanguage =" not in text and old_theme_end in text:
        text = text.replace(old_theme_end, new_theme_end, 1)

    # 3c. Kytke kielivalinta hasUnsavedChanges() & btnSave -logiikkaan
    old_unsaved = "                selectedThemeMode != initialThemeMode ||"
    new_unsaved = (
        "                selectedThemeMode != initialThemeMode ||\n"
        "                selectedAppLanguage != initialAppLanguage ||"
    )
    if "selectedAppLanguage != initialAppLanguage ||" not in text and old_unsaved in text:
        text = text.replace(old_unsaved, new_unsaved, 1)

    old_save_theme = "                    .putString(UiStyleHelper.PREF_THEME_MODE, selectedThemeMode)"
    new_save_theme = (
        "                    .putString(UiStyleHelper.PREF_THEME_MODE, selectedThemeMode)\n"
        "                    .putString(DemoModeHelper.PREF_APP_LANGUAGE, selectedAppLanguage)\n"
        '                    .remove("demo_language")'
    )
    if "DemoModeHelper.PREF_APP_LANGUAGE" not in text and old_save_theme in text:
        text = text.replace(old_save_theme, new_save_theme, 1)

    # 3d. Kirjautumistesti & strings.xml-tekstit
    old_test_url = '                tvTestStatus.text = if (en) "Testing address $normalizedUrl..." else "Testataan osoitetta $normalizedUrl..."'
    new_test_url = "                tvTestStatus.text = DemoModeHelper.str(context, R.string.auth_testing_url, normalizedUrl)"
    if old_test_url in text:
        text = text.replace(old_test_url, new_test_url, 1)

    old_test_call = "                testCredentialsJob = SettingsSystemHelper.testCredentialsAsync(normalizedUrl, user, pass) { success, message ->"
    new_test_call = "                testCredentialsJob = SettingsSystemHelper.testCredentialsAsync(context, normalizedUrl, user, pass) { success, message ->"
    if old_test_call in text:
        text = text.replace(old_test_call, new_test_call, 1)

    old_wipe_msg = """                                    val msg = if (en) {
                                        if (deletedCalEvents) "All app data and synced calendar events deleted"
                                        else "All local app data deleted"
                                    } else {
                                        if (deletedCalEvents) "Kaikki sovellustiedot ja kalenterimerkinnät poistettu"
                                        else "Kaikki sovelluksen paikalliset tiedot poistettu"
                                    }"""
    new_wipe_msg = """                                    val msg = DemoModeHelper.str(
                                        appCtx,
                                        if (deletedCalEvents) R.string.settings_wipe_done_all else R.string.settings_wipe_done_local
                                    )"""
    if old_wipe_msg in text:
        text = text.replace(old_wipe_msg, new_wipe_msg, 1)

    old_wipe_cal = """                                        if (en) {
                                            "Do you also want to delete the upcoming shifts added to Google Calendar by this app ($futureCount events)?"
                                        } else {
                                            "Poistetaanko myös tämän sovelluksen Google-kalenteriin lisäämät tulevat työvuorot ($futureCount kpl)?"
                                        },"""
    new_wipe_cal = "                                        DemoModeHelper.str(context, R.string.settings_wipe_cal_confirm_msg, futureCount),"
    if old_wipe_cal in text:
        text = text.replace(old_wipe_cal, new_wipe_cal, 1)

    old_sync_dis = """                                    en -> "Calendar sync was disabled. Do you want to delete the upcoming events added by this app to Google Calendar ($futureCount events)?"
                                    else -> "Kalenterisynkronointi otettiin pois käytöstä. Haluatko poistaa sovelluksen Google-kalenteriin lisäämät tulevat merkinnät ($futureCount kpl)?\""""
    new_sync_dis = "                                    else -> DemoModeHelper.str(context, R.string.settings_sync_disabled_delete_msg, futureCount)"
    if old_sync_dis in text:
        text = text.replace(old_sync_dis, new_sync_dis, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: globaali kielivalitsin & ulkoistetut tekstit")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


# 4. BackgroundAuthHelper.kt (käännetyt virhe- ja testiviestit)
def patch_background_auth_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_sig = """        baseUrl: String,
        username: String,
        password: String,
        cookieStore: MutableMap<String, String>
    ): LoginAttempt {"""
    new_sig = """        baseUrl: String,
        username: String,
        password: String,
        cookieStore: MutableMap<String, String>,
        context: Context? = null
    ): LoginAttempt {"""
    if "context: Context? = null" not in text and old_sig in text:
        text = text.replace(old_sig, new_sig, 1)

    repls = [
        (
            ') ?: return LoginAttempt.Failure("Yhteysvirhe: Organisaatiota \'$baseUrl\' ei löytynyt tai verkkoyhteys puuttuu.")',
            ') ?: return LoginAttempt.Failure(context?.let { DemoModeHelper.str(it, R.string.auth_err_org_unreachable, baseUrl) } ?: "Connection error: $baseUrl")',
        ),
        (
            '?: return LoginAttempt.Failure("Virhe: Kirjautumislomaketta ei tunnistettu sivulta.")',
            '?: return LoginAttempt.Failure(context?.let { DemoModeHelper.str(it, R.string.auth_err_form_not_found) } ?: "Login form not recognized")',
        ),
        (
            ') ?: return LoginAttempt.Failure("Yhteysvirhe kirjautumisen aikana.")',
            ') ?: return LoginAttempt.Failure(context?.let { DemoModeHelper.str(it, R.string.auth_err_during_login) } ?: "Connection error during login")',
        ),
        (
            'return LoginAttempt.Failure("Palvelinvirhe kirjautumisessa (HTTP ${loginResp.statusCode}).")',
            'return LoginAttempt.Failure(context?.let { DemoModeHelper.str(it, R.string.auth_err_http, loginResp.statusCode) } ?: "HTTP ${loginResp.statusCode}")',
        ),
        (
            'errText.ifEmpty { "Virheellinen käyttäjätunnus tai salasana." }',
            'errText.ifEmpty { context?.let { DemoModeHelper.str(it, R.string.auth_err_invalid_creds) } ?: "Invalid username or password." }',
        ),
        (
            'return LoginAttempt.Failure("Virheellinen käyttäjätunnus tai salasana.")',
            'return LoginAttempt.Failure(context?.let { DemoModeHelper.str(it, R.string.auth_err_invalid_creds) } ?: "Invalid username or password.")',
        ),
        (
            'LoginAttempt.Failure("Yhteysvirhe: ${e.message ?: "Palvelimeen ei saatu yhteyttä"}")',
            'LoginAttempt.Failure(context?.let { DemoModeHelper.str(it, R.string.auth_err_generic, e.message ?: DemoModeHelper.str(it, R.string.auth_err_no_connection)) } ?: "Connection error: ${e.message}")',
        ),
    ]
    for a, b in repls:
        if a in text:
            text = text.replace(a, b, 1)

    old_test_fn = """    fun testCredentials(baseUrl: String, username: String, password: String): Pair<Boolean, String> {
        val cookieStore = LinkedHashMap<String, String>()
        return when (val attempt = submitLoginForm(baseUrl, username, password, cookieStore)) {
            is LoginAttempt.Success -> true to "Yhteys ja tunnukset toimivat! ($baseUrl)"
            is LoginAttempt.InvalidCredentials -> {
                val msg = if (attempt.reason == "Virheellinen käyttäjätunnus tai salasana.") {
                    attempt.reason
                } else {
                    "Kirjautuminen epäonnistui: ${attempt.reason}"
                }
                false to msg
            }
            is LoginAttempt.Failure -> false to attempt.message
        }
    }"""

    new_test_fn = """    fun testCredentials(context: Context, baseUrl: String, username: String, password: String): Pair<Boolean, String> {
        val cookieStore = LinkedHashMap<String, String>()
        val invalidDefault = DemoModeHelper.str(context, R.string.auth_err_invalid_creds)
        return when (val attempt = submitLoginForm(baseUrl, username, password, cookieStore, context)) {
            is LoginAttempt.Success -> true to DemoModeHelper.str(context, R.string.auth_test_success, baseUrl)
            is LoginAttempt.InvalidCredentials -> {
                val msg = if (attempt.reason == invalidDefault) {
                    attempt.reason
                } else {
                    DemoModeHelper.str(context, R.string.auth_test_failed, attempt.reason)
                }
                false to msg
            }
            is LoginAttempt.Failure -> false to attempt.message
        }
    }"""

    if "fun testCredentials(context: Context," not in text and old_test_fn in text:
        text = text.replace(old_test_fn, new_test_fn, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] BackgroundAuthHelper.kt: lokalisoidut kirjautumistestin ja yhteysvirheen tekstit")
        return True
    print("  [OK - jo sovellettu] BackgroundAuthHelper.kt")
    return False


# 5. SettingsSystemHelper.kt
def patch_settings_system_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_cal_opt = """data class CalendarOption(
    val id: Long,
    val name: String,
    val accountName: String,
    val accountType: String,
    val isEnglish: Boolean = false,
    val color: Int = 0
) {
    override fun toString(): String {
        val typeTag = if (accountType == "com.google") "Google" else if (isEnglish) "Local" else "Paikallinen"
        return "$name ($accountName) [$typeTag]"
    }
}"""
    new_cal_opt = """data class CalendarOption(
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
}"""
    if "val localTag: String =" not in text and old_cal_opt in text:
        text = text.replace(old_cal_opt, new_cal_opt, 1)

    old_cal_add = "                list.add(CalendarOption(id, name, account, accountType, en, calColor) to isPrimary)"
    new_cal_add = "                list.add(CalendarOption(id, name, account, accountType, en, calColor, DemoModeHelper.str(context, R.string.cal_type_local)) to isPrimary)"
    if old_cal_add in text:
        text = text.replace(old_cal_add, new_cal_add, 1)

    old_test_async = """    fun testCredentialsAsync(
        baseUrl: String,
        username: String,
        password: String,
        callback: (Boolean, String) -> Unit
    ): Job {
        return AppCoroutines.launchIo {
            val (success, msg) = BackgroundAuthHelper.testCredentials(baseUrl, username, password)
            withContext(Dispatchers.Main) {
                callback(success, msg)
            }
        }
    }"""
    new_test_async = """    fun testCredentialsAsync(
        context: Context,
        baseUrl: String,
        username: String,
        password: String,
        callback: (Boolean, String) -> Unit
    ): Job {
        val appCtx = context.applicationContext
        return AppCoroutines.launchIo {
            val (success, msg) = BackgroundAuthHelper.testCredentials(appCtx, baseUrl, username, password)
            withContext(Dispatchers.Main) {
                callback(success, msg)
            }
        }
    }"""
    if "fun testCredentialsAsync(\n        context: Context," not in text and old_test_async in text:
        text = text.replace(old_test_async, new_test_async, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsSystemHelper.kt: context testCredentialsAsync():lle & lokalisoitu cal_type_local")
        return True
    print("  [OK - jo sovellettu] SettingsSystemHelper.kt")
    return False


# 6. ShiftReminderScheduler.kt, NumeronCacheStore.kt & contentDescription-tekstit
def patch_remaining_untranslated(pkg: Path) -> int:
    changed = 0
    edits = [
        (
            "ShiftReminderScheduler.kt",
            [
                (
                    'earliestNextLabel = "Sisään (${current.displayTitle}, vuoro klo $startStr)"',
                    "earliestNextLabel = DemoModeHelper.str(context, R.string.next_reminder_in_label, current.displayTitle, startStr)",
                ),
                (
                    'earliestNextLabel = "Ulos (${current.displayTitle}, päättyy klo $endStr)"',
                    "earliestNextLabel = DemoModeHelper.str(context, R.string.next_reminder_out_label, current.displayTitle, endStr)",
                ),
            ],
        ),
        (
            "NumeronCacheStore.kt",
            [
                (
                    'val btnText = if (stampedIn) "Ulos" else "Sisään"',
                    "val btnText = DemoModeHelper.str(context, if (stampedIn) R.string.stamp_dir_out else R.string.stamp_dir_in)",
                ),
            ],
        ),
        (
            "NativeStampView.kt",
            [
                ('contentDescription = "Päivitä"', "contentDescription = DemoModeHelper.str(context, R.string.cd_refresh)"),
            ],
        ),
        (
            "NativeRequestsView.kt",
            [
                ('contentDescription = "Päivitä"', "contentDescription = DemoModeHelper.str(context, R.string.cd_refresh)"),
            ],
        ),
        (
            "NativeShiftsView.kt",
            [
                ('contentDescription = "Viikkoluettelo"', "contentDescription = DemoModeHelper.str(context, R.string.cd_week_list)"),
                ('contentDescription = "Etsi vuoroja ja vapaita"', "contentDescription = DemoModeHelper.str(context, R.string.cd_search_shifts)"),
                ('contentDescription = "Lisää toimintoja"', "contentDescription = DemoModeHelper.str(context, R.string.cd_more_actions)"),
            ],
        ),
    ]

    for fname, pairs in edits:
        p = pkg / fname
        if not p.exists():
            continue
        text, nl = read_text_keep_nl(p)
        orig = text
        for old_s, new_s in pairs:
            if old_s in text:
                text = text.replace(old_s, new_s, 1)
        if text != orig:
            write_text_keep_nl(p, text, nl)
            print(f"  [PÄIVITETTY] {fname}: kääntämättömät tekstit ulkoistettu strings.xml:ään")
            changed += 1
        else:
            print(f"  [OK - jo sovellettu] {fname}")
    return changed


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0
    changed += patch_strings_xml(root)

    for fname, fn in [
        ("DemoModeHelper.kt", patch_demo_mode_helper),
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
        ("BackgroundAuthHelper.kt", patch_background_auth_helper),
        ("SettingsSystemHelper.kt", patch_settings_system_helper),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        print(f"Käsitellään: {p.relative_to(root)}")
        if fn(p):
            changed += 1

    changed += patch_remaining_untranslated(pkg)

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
