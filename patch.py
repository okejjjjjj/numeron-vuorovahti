#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2-with-light-theme) – Asetusten jäsentely (patch_settings_layout.py):
- SettingsDialogHelper.kt:
  * Nimeää ensimmäisen välilehden uudelleen: Yhteys -> Yleiset (Login -> General)
  * Siirtää sovelluksen teemavalitsimen (Järj. / Vaalea / Tumma / AMOLED) Kalenteri-sivulta
    Yleiset-sivun ylimmäksi omaksi Ulkoasu-kortikseen
  * Siirtää tunnusten tietoturvahuomautuksen ja suoran tietoturvaselostelinkin Kirjautuminen ja yhteys
    -kortin alaosaan; Tietoja ja tietoturva -korttiin jää pelkkä epävirallisen sovelluksen lauseke
  * Päivittää Kalenteri-sivun värikortin otsikon (Vuorovärit ja tyyli) ja Tinted-kuvauksen
- app/build.gradle.kts:
  * Nostaa versionCode +1 ja versionName +1 (idempotentti)
"""

import re
import sys
from pathlib import Path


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
    newline = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), newline


def write_text_keep_nl(path: Path, content: str, newline: str) -> None:
    normalized = content.replace("\r\n", "\n")
    if newline == "\r\n":
        normalized = normalized.replace("\n", "\r\n")
    path.write_bytes(normalized.encode("utf-8"))


def replace_once(content: str, old: str, new: str, label: str) -> str:
    if new in content:
        print(f"  [OK - jo sovellettu] {label}")
        return content
    if old in content:
        print(f"  [PÄIVITETTY] {label}")
        return content.replace(old, new, 1)
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return content


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Ensimmäisen välilehden nimi: Yhteys -> Yleiset (Login -> General)
    text = replace_once(
        text,
        '            Triple(if (en) "Login" else "Yhteys", secConn, 0),',
        '            Triple(if (en) "General" else "Yleiset", secConn, 0),',
        "SettingsDialogHelper: ensimmäisen välilehden nimi Yleiset / General"
    )

    # 2. Lisää Ulkoasu / Teema -kortti Yleiset-sivun ylimmäksi (ennen Kirjautuminen ja yhteys -korttia)
    old_sec1_head = """        // =====================================================================
        // OSIO 1: YHTEYS & TILA (secConn)
        // =====================================================================
        val authCard = createSectionCard(secConn, if (en) "Login and connection" else "Kirjautuminen ja yhteys")"""

    new_sec1_head = """        // =====================================================================
        // OSIO 1: YLEISET, YHTEYS & TILA (secConn)
        // =====================================================================
        val themeCard = createSectionCard(secConn, if (en) "Appearance" else "Ulkoasu")
        var selectedThemeMode = UiStyleHelper.getThemeMode(context)
        themeCard.addView(createLabel(if (en) "App theme" else "Sovelluksen teema"))
        val themeSegBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = makeCardBg(themeCardAltHex, themeBorderHex, 12)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(2)
            }
        }
        val themeModeChoices = listOf(
            UiStyleHelper.THEME_SYSTEM to (if (en) "System" else "Järj."),
            UiStyleHelper.THEME_LIGHT to (if (en) "Light" else "Vaalea"),
            UiStyleHelper.THEME_DARK to (if (en) "Dark" else "Tumma"),
            UiStyleHelper.THEME_AMOLED to "AMOLED"
        )
        val themeModeBtns = mutableListOf<Pair<String, Button>>()
        fun refreshThemeModeBtns() {
            for ((modeKey, b) in themeModeBtns) {
                val active = (modeKey == selectedThemeMode)
                b.background = if (active) {
                    UiStyleHelper.rippleHairlineBg(context, "#1982C4", 9f, "#44FFFFFF", strokeHex = null)
                } else {
                    UiStyleHelper.rippleTransparentBg(context, 9f)
                }
                b.setTextColor(if (active) Color.WHITE else Color.parseColor(themeTextMuted))
                b.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
        }
        for ((modeKey, modeLabel) in themeModeChoices) {
            val b = Button(context).apply {
                text = modeLabel
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(dp(2), dp(2), dp(2), dp(2))
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = dp(34)
                maxLines = 1
                setOnClickListener {
                    selectedThemeMode = modeKey
                    refreshThemeModeBtns()
                }
            }
            themeModeBtns.add(modeKey to b)
            themeSegBar.addView(b, LinearLayout.LayoutParams(0, dp(34), 1f))
        }
        refreshThemeModeBtns()
        themeCard.addView(themeSegBar)

        val authCard = createSectionCard(secConn, if (en) "Login and connection" else "Kirjautuminen ja yhteys")"""

    text = replace_once(
        text,
        old_sec1_head,
        new_sec1_head,
        "SettingsDialogHelper: Ulkoasu-kortti ja teemavalitsin Yleiset-sivulle"
    )

    # 3. Lisää tunnusten tietoturvahuomautus + linkki Kirjautuminen ja yhteys -kortin alaosaan
    old_auth_tail = """        authCard.addView(btnTestCredentials)
        authCard.addView(tvTestStatus)

        val statusCard = createSectionCard(secConn, if (en) "Status and schedules" else "Tila ja aikataulut")"""

    new_auth_tail = """        authCard.addView(btnTestCredentials)
        authCard.addView(tvTestStatus)
        authCard.addView(TextView(context).apply {
            text = if (en) {
                "Credentials are stored only on your device and sent solely to the Numeron address you enter. They are never shared with third parties or external servers."
            } else {
                "Tunnukset tallennetaan vain laitteellesi ja välitetään ainoastaan antamaasi Numeron-osoitteeseen. Niitä ei tallenneta tai jaeta ulkopuolisille palvelimille."
            }
            textSize = 11f
            setTextColor(Color.parseColor(themeTextMuted))
            setPadding(0, dp(8), 0, dp(4))
        })
        authCard.addView(TextView(context).apply {
            text = if (en) "Read privacy policy →" else "Lue tietoturvaseloste →"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(themeAccent))
            paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
            setPadding(0, dp(4), 0, dp(2))
            setOnClickListener { openPrivacyPolicy() }
        })

        val statusCard = createSectionCard(secConn, if (en) "Status and schedules" else "Tila ja aikataulut")"""

    text = replace_once(
        text,
        old_auth_tail,
        new_auth_tail,
        "SettingsDialogHelper: tunnusten tietoturvateksti ja linkki kirjautumiskorttiin"
    )

    # 4. Päivitä Kalenteri-sivun värikortin otsikko ja Tinted-kuvaus sekä poista sieltä siirretty teemavalitsin
    text = replace_once(
        text,
        '        val colorsCard = createSectionCard(secCal, if (en) "Shift colors & appearance" else "Vuorovärit ja ulkoasu")',
        '        val colorsCard = createSectionCard(secCal, if (en) "Shift colors & style" else "Vuorovärit ja tyyli")',
        "SettingsDialogHelper: Kalenteri-sivun värikortin otsikko Vuorovärit ja tyyli"
    )

    old_tinted_and_theme = """        val switchTintedShifts = createToggleRow(
            parent = colorsCard,
            title = if (en) "Soft tinted shift badges" else "Pehmeä vuoropalkkien tyyli (Tinted)",
            subtitle = if (en) "Translucent dark shift pills with a bright accent bar" else "Tummasävyiset läpikuultavat vuoropalkit kirkkaalla reunalla",
            initialChecked = initialTintedShifts
        )

        var selectedThemeMode = UiStyleHelper.getThemeMode(context)
        colorsCard.addView(createLabel(if (en) "App theme" else "Sovelluksen teema"))
        val themeSegBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = makeCardBg(themeCardAltHex, themeBorderHex, 12)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(4)
            }
        }
        val themeModeChoices = listOf(
            UiStyleHelper.THEME_SYSTEM to (if (en) "System" else "Järj."),
            UiStyleHelper.THEME_LIGHT to (if (en) "Light" else "Vaalea"),
            UiStyleHelper.THEME_DARK to (if (en) "Dark" else "Tumma"),
            UiStyleHelper.THEME_AMOLED to "AMOLED"
        )
        val themeModeBtns = mutableListOf<Pair<String, Button>>()
        fun refreshThemeModeBtns() {
            for ((modeKey, b) in themeModeBtns) {
                val active = (modeKey == selectedThemeMode)
                b.background = if (active) {
                    UiStyleHelper.rippleHairlineBg(context, "#1982C4", 9f, "#44FFFFFF", strokeHex = null)
                } else {
                    UiStyleHelper.rippleTransparentBg(context, 9f)
                }
                b.setTextColor(if (active) Color.WHITE else Color.parseColor(UiStyleHelper.textMutedHex(context)))
                b.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
        }
        for ((modeKey, modeLabel) in themeModeChoices) {
            val b = Button(context).apply {
                text = modeLabel
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(dp(2), dp(2), dp(2), dp(2))
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = dp(34)
                maxLines = 1
                setOnClickListener {
                    selectedThemeMode = modeKey
                    refreshThemeModeBtns()
                }
            }
            themeModeBtns.add(modeKey to b)
            themeSegBar.addView(b, LinearLayout.LayoutParams(0, dp(34), 1f))
        }
        refreshThemeModeBtns()
        colorsCard.addView(themeSegBar)"""

    new_tinted_only = """        val switchTintedShifts = createToggleRow(
            parent = colorsCard,
            title = if (en) "Soft tinted shift badges" else "Pehmeä vuoropalkkien tyyli (Tinted)",
            subtitle = if (en) "Translucent shift pills with an accent bar" else "Läpikuultavat vuoropalkit korostusreunalla",
            initialChecked = initialTintedShifts
        )"""

    text = replace_once(
        text,
        old_tinted_and_theme,
        new_tinted_only,
        "SettingsDialogHelper: poista teemavalitsin Kalenteri-sivulta ja päivitä Tinted-kuvaus"
    )

    # 5. Jätä Tietoja-korttiin vain epävirallisen sovelluksen vastuuvapauslauseke
    old_about_disclaimer = """        aboutCard.addView(TextView(context).apply {
            text = if (en) {
                "Credentials are stored only on your device and sent solely to the Numeron address you enter.\\n\\nThis is an independent, unofficial third-party client application. Numeron vuorovahti is not affiliated with Visma, Numeron, or any other entity."
            } else {
                "Tunnukset tallennetaan vain laitteellesi ja välitetään ainoastaan antamaasi Numeron-osoitteeseen.\\n\\nTämä on itsenäinen, epävirallinen kolmannen osapuolen asiakassovellus. Numeron vuorovahti ei ole millään tavalla sidoksissa Vismaan, Numeroniin tai muihin mahdollisiin tahoihin."
            }"""

    new_about_disclaimer = """        aboutCard.addView(TextView(context).apply {
            text = if (en) {
                "This is an independent, unofficial third-party client application. Numeron vuorovahti is not affiliated with Visma, Numeron, or any other entity."
            } else {
                "Tämä on itsenäinen, epävirallinen kolmannen osapuolen asiakassovellus. Numeron vuorovahti ei ole millään tavalla sidoksissa Vismaan, Numeroniin tai muihin mahdollisiin tahoihin."
            }"""

    text = replace_once(
        text,
        old_about_disclaimer,
        new_about_disclaimer,
        "SettingsDialogHelper: poista tunnusteksti Tietoja-kortista"
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_build_gradle(path: Path, should_bump: bool) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    if should_bump:
        m_code = re.search(r"versionCode\s*=\s*(\d+)", text)
        if m_code:
            old_code = int(m_code.group(1))
            new_code = old_code + 1
            text = text[:m_code.start()] + f"versionCode = {new_code}" + text[m_code.end():]
            print(f"  [PÄIVITETTY] versionCode {old_code} -> {new_code}")

        m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
        if m_name:
            maj, minor, patch_num = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
            old_name = f"{maj}.{minor}.{patch_num}"
            new_name = f"{maj}.{minor}.{patch_num + 1}"
            text = text[:m_name.start()] + f'versionName = "{new_name}"' + text[m_name.end():]
            print(f'  [PÄIVITETTY] versionName "{old_name}" -> "{new_name}"')
    else:
        print("  [OK - jo sovellettu] versiota ei koroteta toistuvassa ajossa")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0

    sdh_path = find_file("SettingsDialogHelper.kt")
    if sdh_path is None:
        print("[VIRHE] SettingsDialogHelper.kt ei löytynyt!")
        return 1

    print(f"Käsitellään: {sdh_path}")
    sdh_changed = patch_settings_dialog_helper(sdh_path)
    if sdh_changed:
        changed += 1

    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=sdh_changed):
            changed += 1
    else:
        print("[EI LÖYTYNYT] build.gradle.kts")

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
