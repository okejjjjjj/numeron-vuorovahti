#!/usr/bin/env python3
# Numeron Vuorovahti - Asetussivun UX-uudistus ja oletusarvojen hienosäätö (patch.py)
#
# Toteuttaa kaikki asetussivun kehitysehdotukset:
# 1. Yleiset:
#    - Teemavalitsimen "Järj." / "System" -> "Auto"
#    - Reaaliaikainen esikatselu normalisoidusta organisaatio-osoitteesta (esim. -> https://...numeron.fi)
#    - Käyttäjätunnus & salasana: Android autofillHints-tuki + salasanan näytä/piilota-silmäikoni
# 2. Kalenteri:
#    - Suora "Myönnä kalenterilupa" -painike kohdekalenterin alle kun lupa puuttuu (päivittää listan palatessa)
#    - Kalenterin oma väripallo kohdekalenteripainikkeessa ja valintalistassa
#    - Henkilötunnisteen reaaliaikainen esikatselu ("Esikatselu: Aamuvuoro (Matti)")
#    - "Palauta oletukset" -painike vuoroväreille + kahden esikatselukortin tyylivalitsin (Täytetty vs. Pehmeä)
#    - "Nollaa saldohistoria" -painike vahvistuksella tuntisaldoasetuksen alla
#    - "Korosta vuorot muualla" oletus true -> false kaikkialla + vuoroista poimitut kotiosaston pikavalinta-chipit
# 3. Ilmoitukset:
#    - Muistutus ennen vuoroa: oletus 30 -> 15 min kaikkialla + SeekBar-slideri (5–60 min) + pikavalintanapit + "Muu…" (1–240 min)
#    - Tarkistusviive: SeekBar-slideri (5–60 min) + pikavalintanapit (5–60 min)
#    - Live Pill (Android 16+): suora "Myönnä Live-ilmoitusten lupa →" -pikalinkki kytkimen alla kun lupa puuttuu
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path

IC_VISIBILITY_XML = '<?xml version="1.0" encoding="utf-8"?>\n<vector xmlns:android="http://schemas.android.com/apk/res/android"\n    android:width="24dp"\n    android:height="24dp"\n    android:viewportWidth="24"\n    android:viewportHeight="24">\n    <path\n        android:fillColor="#FFFFFF"\n        android:pathData="M12,4.5C7,4.5 2.73,7.61 1,12c1.73,4.39 6,7.5 11,7.5s9.27,-3.11 11,-7.5c-1.73,-4.39 -6,-7.5 -11,-7.5zM12,17c-2.76,0 -5,-2.24 -5,-5s2.24,-5 5,-5 5,2.24 5,5 -2.24,5 -5,5zM12,9c-1.66,0 -3,1.34 -3,3s1.34,3 3,3 3,-1.34 3,-3 -1.34,-3 -3,-3z" />\n</vector>\n'
IC_VISIBILITY_OFF_XML = '<?xml version="1.0" encoding="utf-8"?>\n<vector xmlns:android="http://schemas.android.com/apk/res/android"\n    android:width="24dp"\n    android:height="24dp"\n    android:viewportWidth="24"\n    android:viewportHeight="24">\n    <path\n        android:fillColor="#FFFFFF"\n        android:pathData="M12,7c2.76,0 5,2.24 5,5 0,0.65 -0.13,1.26 -0.36,1.83l2.92,2.92c1.51,-1.26 2.7,-2.89 3.43,-4.75 -1.73,-4.39 -6,-7.5 -11,-7.5 -1.4,0 -2.74,0.25 -3.98,0.7l2.16,2.16C10.74,7.13 11.35,7 12,7zM2,4.27l2.28,2.28 0.46,0.46C3.08,8.3 1.78,10.02 1,12c1.73,4.39 6,7.5 11,7.5 1.55,0 3.03,-0.3 4.38,-0.84l0.42,0.42L19.73,22 21,20.73 3.27,3 2,4.27zM7.53,9.8l1.55,1.55c-0.05,0.21 -0.08,0.43 -0.08,0.65 0,1.66 1.34,3 3,3 0.22,0 0.44,-0.03 0.65,-0.08l1.55,1.55c-0.67,0.33 -1.41,0.53 -2.2,0.53 -2.76,0 -5,-2.24 -5,-5 0,-0.79 0.2,-1.53 0.53,-2.2zM11.84,9.02l3.15,3.15 0.02,-0.16c0,-1.66 -1.34,-3 -3,-3l-0.17,0.01z" />\n</vector>\n'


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


# 1. strings.xml & values-fi/strings.xml
def patch_strings_xml(root: Path) -> int:
    new_strings = [
        ("settings_org_preview_demo", "Demo mode", "Demotila"),
        ("settings_pass_show", "Show password", "Näytä salasana"),
        ("settings_pass_hide", "Hide password", "Piilota salasana"),
        ("settings_grant_cal_perm", "Grant calendar permission", "Myönnä kalenterilupa"),
        ("settings_tag_preview", "Preview: %1$s (%2$s)", "Esikatselu: %1$s (%2$s)"),
        ("settings_colors_reset", "Reset defaults", "Palauta oletukset"),
        ("settings_style_label", "Shift badge style", "Vuoropalkkien tyyli"),
        ("settings_style_solid", "Solid", "Täytetty"),
        ("settings_style_tinted", "Soft (Tinted)", "Pehmeä (Tinted)"),
        ("settings_reset_balance_btn", "Reset balance history", "Nollaa saldohistoria"),
        ("settings_reset_balance_title", "Reset balance history?", "Nollataanko saldohistoria?"),
        (
            "settings_reset_balance_msg",
            "This clears saved original shift baselines used for period balance comparisons. Future schedules will be recorded automatically.",
            "Tämä poistaa saldoseurantaan tallennetut alkuperäiset vuorolistavertailut. Tulevien listojen seuranta alkaa automaattisesti uudelleen.",
        ),
        ("settings_reset_balance_done", "Balance history cleared", "Saldohistoria nollattu"),
        ("settings_home_unit_chips_hint", "Tap units found in your shifts:", "Valitse vuoroistasi löytyneistä yksiköistä:"),
        ("settings_custom_minutes_chip", "Custom…", "Muu…"),
        ("settings_custom_minutes_title", "Custom reminder time", "Oma muistutusaika"),
        ("settings_custom_minutes_hint", "Enter minutes before shift (1–240)", "Syötä minuutit ennen vuoroa (1–240)"),
        ("settings_custom_apply", "Set", "Aseta"),
        (
            "settings_live_pill_perm_cta",
            "Live Updates permission missing — tap to allow →",
            "Live-ilmoitusten lupa puuttuu — myönnä tästä →",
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

        # Rename "Järj." / "System" -> "Auto"
        text = re.sub(
            r'(<string\s+name="ui_c3f4907d"[^>]*>)(?:Järj\.|System)(</string>)',
            r"\1Auto\2",
            text,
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
            print(f"  [PÄIVITETTY] {rel}: Auto-teemanimi & {len(add_lines)} uutta asetusmerkkijonoa")
            changed += 1
        else:
            print(f"  [OK - jo sovellettu] {rel}")
    return changed


# 2. UiStyleHelper.kt (lisää tintedOverride-parametri shiftBadgeDrawable & shiftBadgeTextColor -funktioihin)
def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_bg = """    fun shiftBadgeDrawable(context: Context, rgb: Int, radiusDp: Float = 6f): Drawable {
        val r = dpF(context, radiusDp)
        if (!isTintedShifts(context)) {"""
    new_bg = """    fun shiftBadgeDrawable(
        context: Context,
        rgb: Int,
        radiusDp: Float = 6f,
        tintedOverride: Boolean? = null
    ): Drawable {
        val r = dpF(context, radiusDp)
        val useTinted = tintedOverride ?: isTintedShifts(context)
        if (!useTinted) {"""
    if "tintedOverride: Boolean? = null" not in text and old_bg in text:
        text = text.replace(old_bg, new_bg, 1)

    old_fg = """    fun shiftBadgeTextColor(context: Context, rgb: Int): Int {
        if (isTintedShifts(context)) {"""
    new_fg = """    fun shiftBadgeTextColor(context: Context, rgb: Int, tintedOverride: Boolean? = null): Int {
        if (tintedOverride ?: isTintedShifts(context)) {"""
    if old_fg in text:
        text = text.replace(old_fg, new_fg, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] UiStyleHelper.kt: tintedOverride-tuki vuoropalkkiesikatseluun")
        return True
    print("  [OK - jo sovellettu] UiStyleHelper.kt")
    return False


# 3. SettingsSystemHelper.kt (kalenterin väri CalendarOption-oliolle)
def patch_settings_system_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_dc = """data class CalendarOption(
    val id: Long,
    val name: String,
    val accountName: String,
    val accountType: String,
    val isEnglish: Boolean = false
) {"""
    new_dc = """data class CalendarOption(
    val id: Long,
    val name: String,
    val accountName: String,
    val accountType: String,
    val isEnglish: Boolean = false,
    val color: Int = 0
) {"""
    if "val color: Int = 0" not in text and old_dc in text:
        text = text.replace(old_dc, new_dc, 1)

    old_proj = """            CalendarContract.Calendars.ACCOUNT_TYPE,
            CalendarContract.Calendars.IS_PRIMARY
        )"""
    new_proj = """            CalendarContract.Calendars.ACCOUNT_TYPE,
            CalendarContract.Calendars.IS_PRIMARY,
            CalendarContract.Calendars.CALENDAR_COLOR
        )"""
    if "CalendarContract.Calendars.CALENDAR_COLOR" not in text and old_proj in text:
        text = text.replace(old_proj, new_proj, 1)

    old_add = """                val isPrimary = cursor.getInt(4) == 1
                list.add(CalendarOption(id, name, account, accountType, en) to isPrimary)"""
    new_add = """                val isPrimary = cursor.getInt(4) == 1
                val calColor = if (!cursor.isNull(5)) cursor.getInt(5) else 0
                list.add(CalendarOption(id, name, account, accountType, en, calColor) to isPrimary)"""
    if old_add in text:
        text = text.replace(old_add, new_add, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsSystemHelper.kt: kalenterin väri CalendarOption-tietoihin")
        return True
    print("  [OK - jo sovellettu] SettingsSystemHelper.kt")
    return False


# 4. SettingsDialogComponents.kt (väripallojen palautus, minuuttisliderit, tyyliesikatselu, kalenterin väripallo)
def patch_settings_dialog_components(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    for imp in [
        "import android.graphics.drawable.Drawable",
        "import android.text.InputType",
        "import android.widget.SeekBar",
    ]:
        text = ensure_import_exact(text, imp)

    # 4a. Add handles before SettingsUiKit
    old_class = "internal class SettingsUiKit(private val context: Context) {"
    handles_def = """internal data class MinutesControlHandle(
    val getValue: () -> Int,
    val setValue: (Int) -> Unit
)

internal data class ShiftStylePickerHandle(
    val isTinted: () -> Boolean,
    val updatePreviewColor: (Int) -> Unit
)

"""
    if "internal data class MinutesControlHandle(" not in text and old_class in text:
        text = text.replace(old_class, handles_def + old_class, 1)

    # 4b. Make addColorDotPicker return (Int) -> Unit setter so "Reset defaults" can update dots
    old_dot_sig = """    fun addColorDotPicker(
        parent: LinearLayout,
        titlePrefix: String,
        localizedColors: List<ShiftColorChoice>,
        initialRgb: Int,
        onPicked: (Int) -> Unit
    ) {"""
    new_dot_sig = """    fun addColorDotPicker(
        parent: LinearLayout,
        titlePrefix: String,
        localizedColors: List<ShiftColorChoice>,
        initialRgb: Int,
        onPicked: (Int) -> Unit
    ): (Int) -> Unit {"""
    if old_dot_sig in text:
        text = text.replace(old_dot_sig, new_dot_sig, 1)

    old_dot_end = """        parent.addView(
            hScroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
    }

    fun showConfirmSheet("""

    new_dot_end = """        parent.addView(
            hScroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        return { newRgb ->
            if (currentRgb != newRgb) {
                currentRgb = newRgb
                refreshDots(animate = true)
            }
        }
    }

    fun createCalendarColorDotDrawable(calColor: Int, sizeDp: Int = 10): Drawable {
        val px = dp(sizeDp)
        val resolved = if (calColor != 0) (calColor or (0xFF shl 24)) else accentColor
        val stroke = Color.parseColor(if (isLight) "#260F172A" else "#33FFFFFF")
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(resolved)
            setStroke(1, stroke)
            setSize(px, px)
            setBounds(0, 0, px, px)
        }
    }

    fun createShiftStylePicker(
        parent: LinearLayout,
        initialTinted: Boolean,
        initialPreviewRgb: Int
    ): ShiftStylePickerHandle {
        var selectedTinted = initialTinted
        var previewRgb = initialPreviewRgb
        val (infoBg, infoBd, _) = infoColors

        parent.addView(createLabel(DemoModeHelper.str(context, R.string.settings_style_label)))

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(2)
                bottomMargin = dp(4)
            }
        }

        val sampleTime = "07:00–15:00"
        lateinit var solidCard: LinearLayout
        lateinit var tintedCard: LinearLayout
        lateinit var solidBadge: TextView
        lateinit var tintedBadge: TextView
        lateinit var solidLbl: TextView
        lateinit var tintedLbl: TextView

        fun refreshStyleCards() {
            solidBadge.background = UiStyleHelper.shiftBadgeDrawable(context, previewRgb, 7f, tintedOverride = false)
            solidBadge.setTextColor(UiStyleHelper.shiftBadgeTextColor(context, previewRgb, tintedOverride = false))
            tintedBadge.background = UiStyleHelper.shiftBadgeDrawable(context, previewRgb, 7f, tintedOverride = true)
            tintedBadge.setTextColor(UiStyleHelper.shiftBadgeTextColor(context, previewRgb, tintedOverride = true))

            solidCard.background = if (!selectedTinted) {
                UiStyleHelper.rippleHairlineBg(context, infoBg, 12f, strokeHex = infoBd)
            } else {
                UiStyleHelper.rippleHairlineBg(context, themeCardAltHex, 12f, strokeHex = themeBorderHex)
            }
            tintedCard.background = if (selectedTinted) {
                UiStyleHelper.rippleHairlineBg(context, infoBg, 12f, strokeHex = infoBd)
            } else {
                UiStyleHelper.rippleHairlineBg(context, themeCardAltHex, 12f, strokeHex = themeBorderHex)
            }

            solidLbl.setTextColor(if (!selectedTinted) primaryTextColor else mutedTextColor)
            solidLbl.setTypeface(null, if (!selectedTinted) Typeface.BOLD else Typeface.NORMAL)
            tintedLbl.setTextColor(if (selectedTinted) primaryTextColor else mutedTextColor)
            tintedLbl.setTypeface(null, if (selectedTinted) Typeface.BOLD else Typeface.NORMAL)
        }

        fun makePreviewOption(tintedOption: Boolean, labelText: String): Triple<LinearLayout, TextView, TextView> {
            val box = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(10), dp(10), dp(10), dp(10))
                setOnClickListener {
                    if (selectedTinted != tintedOption) {
                        UiStyleHelper.performTickHaptic(it)
                        selectedTinted = tintedOption
                        refreshStyleCards()
                    }
                }
            }
            val badge = TextView(context).apply {
                text = sampleTime
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(null, Typeface.BOLD)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                UiStyleHelper.applyTabularNums(this)
            }
            box.addView(
                badge,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            val lbl = TextView(context).apply {
                text = labelText
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, dp(7), 0, 0)
            }
            box.addView(lbl)
            return Triple(box, badge, lbl)
        }

        val (sCard, sBadge, sLbl) = makePreviewOption(false, DemoModeHelper.str(context, R.string.settings_style_solid))
        val (tCard, tBadge, tLbl) = makePreviewOption(true, DemoModeHelper.str(context, R.string.settings_style_tinted))
        solidCard = sCard
        solidBadge = sBadge
        solidLbl = sLbl
        tintedCard = tCard
        tintedBadge = tBadge
        tintedLbl = tLbl

        row.addView(
            solidCard,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        )
        row.addView(
            tintedCard,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        refreshStyleCards()
        parent.addView(row)

        return ShiftStylePickerHandle(
            isTinted = { selectedTinted },
            updatePreviewColor = { newRgb ->
                previewRgb = newRgb
                refreshStyleCards()
            }
        )
    }

    fun createMinutesSliderControl(
        parent: LinearLayout,
        title: String,
        initialMinutes: Int,
        presets: List<Int>,
        allowCustom: Boolean,
        minVal: Int = 5,
        maxVal: Int = 60,
        onChanged: ((Int) -> Unit)? = null
    ): MinutesControlHandle {
        var currentMinutes = initialMinutes.coerceIn(minVal, maxVal)
        var suppressSeek = false
        val (infoBg, infoBd, infoFg) = infoColors
        val infoFgColor = Color.parseColor(infoFg)

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = makeCardBg(themeCardAltHex, themeBorderHex, 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(6)
            }
        }

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(
            TextView(context).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(secondaryTextColor)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        )
        val valueTv = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(accentColor)
            UiStyleHelper.applyTabularNums(this)
        }
        topRow.addView(valueTv)
        card.addView(topRow)

        val seekBar = SeekBar(context).apply {
            max = 11 // 5..60 min, 5 min portain
            progressTintList = ColorStateList.valueOf(accentColor)
            thumbTintList = ColorStateList.valueOf(accentColor)
            progressBackgroundTintList = ColorStateList.valueOf(borderColor)
            setPadding(dp(4), dp(8), dp(4), dp(6))
        }
        card.addView(
            seekBar,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val chipsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(2))
        }
        val presetButtons = mutableListOf<Pair<Int, Button>>()
        var customBtn: Button? = null

        fun refreshUi(syncSeekBar: Boolean) {
            valueTv.text = "$currentMinutes min"
            if (syncSeekBar) {
                suppressSeek = true
                seekBar.progress = ((currentMinutes.coerceIn(5, 60) - 5) / 5).coerceIn(0, 11)
                suppressSeek = false
            }
            for ((p, btn) in presetButtons) {
                val active = (currentMinutes == p)
                btn.background = if (active) {
                    UiStyleHelper.rippleHairlineBg(context, infoBg, 99f, strokeHex = infoBd)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, themeCardHex, 99f, strokeHex = themeBorderHex)
                }
                btn.setTextColor(if (active) infoFgColor else secondaryTextColor)
                btn.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
            customBtn?.let { cb ->
                val isCustomActive = currentMinutes !in presets
                cb.text = if (isCustomActive) {
                    "$currentMinutes min ✎"
                } else {
                    DemoModeHelper.str(context, R.string.settings_custom_minutes_chip)
                }
                cb.background = if (isCustomActive) {
                    UiStyleHelper.rippleHairlineBg(context, infoBg, 99f, strokeHex = infoBd)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, themeCardHex, 99f, strokeHex = themeBorderHex)
                }
                cb.setTextColor(if (isCustomActive) infoFgColor else secondaryTextColor)
                cb.setTypeface(null, if (isCustomActive) Typeface.BOLD else Typeface.NORMAL)
            }
        }

        fun applyValue(newVal: Int, syncSeekBar: Boolean) {
            val clamped = newVal.coerceIn(minVal, maxVal)
            if (clamped != currentMinutes || syncSeekBar) {
                currentMinutes = clamped
                refreshUi(syncSeekBar = syncSeekBar)
                onChanged?.invoke(currentMinutes)
            }
        }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || suppressSeek) return
                val snapped = (progress + 1) * 5
                if (snapped != currentMinutes) {
                    sb?.let { UiStyleHelper.performTickHaptic(it) }
                    applyValue(snapped, syncSeekBar = false)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        for (p in presets) {
            val btn = Button(context).apply {
                text = "$p min"
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = dp(30)
                UiStyleHelper.applyTabularNums(this)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    applyValue(p, syncSeekBar = true)
                }
            }
            presetButtons.add(p to btn)
            chipsRow.addView(
                btn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
            )
        }

        if (allowCustom) {
            val cb = Button(context).apply {
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = dp(30)
                UiStyleHelper.applyTabularNums(this)
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    val sheetRoot = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(20), dp(6), dp(20), dp(8))
                    }
                    sheetRoot.addView(TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.settings_custom_minutes_title)
                        setTextColor(primaryTextColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                        setTypeface(null, Typeface.BOLD)
                        setPadding(0, 0, 0, dp(4))
                    })
                    sheetRoot.addView(TextView(context).apply {
                        text = DemoModeHelper.str(context, R.string.settings_custom_minutes_hint)
                        setTextColor(mutedTextColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setPadding(0, 0, 0, dp(10))
                    })
                    val customEt = EditText(context).apply {
                        setText(currentMinutes.toString())
                        inputType = InputType.TYPE_CLASS_NUMBER
                        isSingleLine = true
                        styleEditText(this)
                        UiStyleHelper.applyTabularNums(this)
                        setSelection(text.length)
                    }
                    sheetRoot.addView(
                        customEt,
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(12) }
                    )
                    val customDlg = UiStyleHelper.createBottomSheetDialog(context, sheetRoot, accentHex = themeAccent)
                    val btnRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                    val btnNo = Button(context).apply {
                        text = DemoModeHelper.str(context, R.string.ui_10cb154e)
                        isAllCaps = false
                        setTextColor(secondaryTextColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        background = UiStyleHelper.rippleHairlineBg(context, themeBtnHex, 12f)
                        setOnClickListener { customDlg.dismiss() }
                    }
                    val btnOk = Button(context).apply {
                        text = DemoModeHelper.str(context, R.string.settings_custom_apply)
                        isAllCaps = false
                        setTextColor(Color.WHITE)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        setTypeface(null, Typeface.BOLD)
                        background = UiStyleHelper.rippleGradientRoundedBg(context, "#2090D8", "#1675B5", 12f)
                        setOnClickListener {
                            val parsed = customEt.text.toString().trim().toIntOrNull()
                            if (parsed != null) {
                                applyValue(parsed, syncSeekBar = true)
                            }
                            customDlg.dismiss()
                        }
                    }
                    btnRow.addView(btnNo, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
                    btnRow.addView(btnOk, LinearLayout.LayoutParams(0, dp(42), 1f))
                    sheetRoot.addView(btnRow)
                    customDlg.show()
                }
            }
            customBtn = cb
            chipsRow.addView(
                cb,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        val chipsScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipsRow)
        }
        card.addView(
            chipsScroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        refreshUi(syncSeekBar = true)
        parent.addView(card)

        return MinutesControlHandle(
            getValue = { currentMinutes },
            setValue = { v -> applyValue(v, syncSeekBar = true) }
        )
    }

    fun showConfirmSheet("""

    if "fun createMinutesSliderControl(" not in text and old_dot_end in text:
        text = text.replace(old_dot_end, new_dot_end, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogComponents.kt: sliderit, tyyliesikatselu, kalenterin väripallo & värinollaus")
        return True
    print("  [OK - jo sovellettu] SettingsDialogComponents.kt")
    return False


# 5. Päivitä oletusarvot kaikkialla koodissa:
#    - reminder_minutes: 30 -> 15
#    - highlight_other_location_shifts: true -> false
def patch_global_defaults(pkg: Path) -> int:
    changed = 0
    for fname in [
        "MainActivity.kt",
        "ShiftReminderReceiver.kt",
        "ShiftReminderScheduler.kt",
        "ShiftDomainUtils.kt",
        "NativeShiftsGridRenderer.kt",
        "NativeShiftsView.kt",
        "NativeShiftsWeekListSheet.kt",
        "NativeShiftsSearchSheet.kt",
        "NativeShiftsDialogs.kt",
        "ScheduleShareHelper.kt",
    ]:
        p = pkg / fname
        if not p.exists():
            continue
        text, nl = read_text_keep_nl(p)
        orig = text
        text = text.replace('getInt("reminder_minutes", 30)', 'getInt("reminder_minutes", 15)')
        text = text.replace(
            'getBoolean("highlight_other_location_shifts", true)',
            'getBoolean("highlight_other_location_shifts", false)',
        )
        if text != orig:
            write_text_keep_nl(p, text, nl)
            print(f"  [PÄIVITETTY] {fname}: päivitetty oletusarvot (reminder=15 min / highlightOther=false)")
            changed += 1
    return changed


# 6. SettingsDialogHelper.kt (kaikki uudet UX-parannukset, toimii ennen ja jälkeen patch_10 & patch_11)
def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    for imp in [
        "import android.text.Editable",
        "import android.text.TextWatcher",
        "import android.widget.FrameLayout",
        "import android.widget.ImageButton",
        "import android.widget.ImageView",
        "import androidx.core.app.ActivityCompat",
    ]:
        text = ensure_import_exact(text, imp)

    # 6a. Org normalized URL preview + Autofill hints + Password reveal eye toggle
    old_auth_fields = """        val editOrg = EditText(context).apply {
            hint = "demo"
            setText(savedOrgPref)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
            ui.styleEditText(this)
        }
        authCard.addView(editOrg)

        authCard.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_c5623e20)))
        val editUser = EditText(context).apply {
            hint = DemoModeHelper.str(context, R.string.ui_c5623e20)
            setText("")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSingleLine = true
            ui.styleEditText(this)
        }
        authCard.addView(editUser)

        var asyncInitCompleted = false
        var initialSelectedCalId: Long? = null
        var initialUser = ""
        var existingPassword = ""
        var wasBlockedOnOpen = false

        authCard.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_f8d223a3)))
        val editPass = EditText(context).apply {
            hint = DemoModeHelper.str(context, R.string.ui_f8d223a3)
            setText("")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            transformationMethod = PasswordTransformationMethod.getInstance()
            isSingleLine = true
            ui.styleEditText(this)
        }
        authCard.addView(editPass)"""

    new_auth_fields = """        val editOrg = EditText(context).apply {
            hint = "demo"
            setText(savedOrgPref)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
            ui.styleEditText(this)
        }
        authCard.addView(editOrg)
        val tvOrgPreview = TextView(context).apply {
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(4), dp(4), dp(4), dp(2))
            visibility = View.GONE
        }
        fun updateOrgPreview() {
            val raw = editOrg.text.toString().trim()
            if (raw.isEmpty()) {
                tvOrgPreview.visibility = View.GONE
            } else if (UrlNormalizer.isDemoInput(raw)) {
                tvOrgPreview.text = "→ ${DemoModeHelper.str(context, R.string.settings_org_preview_demo)}"
                tvOrgPreview.setTextColor(mutedTextColor)
                tvOrgPreview.visibility = View.VISIBLE
            } else {
                val norm = UrlNormalizer.normalizeOrgUrl(raw)
                if (norm.isNotEmpty()) {
                    tvOrgPreview.text = "→ $norm"
                    tvOrgPreview.setTextColor(accentColor)
                    tvOrgPreview.visibility = View.VISIBLE
                } else {
                    tvOrgPreview.visibility = View.GONE
                }
            }
        }
        updateOrgPreview()
        editOrg.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updateOrgPreview()
            }
        })
        authCard.addView(tvOrgPreview)

        authCard.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_c5623e20)))
        val editUser = EditText(context).apply {
            hint = DemoModeHelper.str(context, R.string.ui_c5623e20)
            setText("")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSingleLine = true
            setAutofillHints(View.AUTOFILL_HINT_USERNAME)
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
            ui.styleEditText(this)
        }
        authCard.addView(editUser)

        var asyncInitCompleted = false
        var initialSelectedCalId: Long? = null
        var initialUser = ""
        var existingPassword = ""
        var wasBlockedOnOpen = false

        authCard.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_f8d223a3)))
        var passwordVisible = false
        val editPass = EditText(context).apply {
            hint = DemoModeHelper.str(context, R.string.ui_f8d223a3)
            setText("")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            transformationMethod = PasswordTransformationMethod.getInstance()
            isSingleLine = true
            setAutofillHints(View.AUTOFILL_HINT_PASSWORD)
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
            ui.styleEditText(this)
            setPadding(dp(12), dp(10), dp(46), dp(10))
        }
        val btnTogglePass = ImageButton(context).apply {
            background = UiStyleHelper.rippleTransparentBg(context, 99f)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_visibility, themeTextMuted, 20))
            contentDescription = DemoModeHelper.str(context, R.string.settings_pass_show)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val selStart = editPass.selectionStart.coerceAtLeast(0)
                val selEnd = editPass.selectionEnd.coerceAtLeast(0)
                passwordVisible = !passwordVisible
                editPass.transformationMethod = if (passwordVisible) null else PasswordTransformationMethod.getInstance()
                val iconRes = if (passwordVisible) R.drawable.ic_visibility_off else R.drawable.ic_visibility
                setImageDrawable(UiStyleHelper.tintedIconDrawable(context, iconRes, themeTextMuted, 20))
                contentDescription = DemoModeHelper.str(
                    context,
                    if (passwordVisible) R.string.settings_pass_hide else R.string.settings_pass_show
                )
                val len = editPass.text?.length ?: 0
                editPass.setSelection(selStart.coerceAtMost(len), selEnd.coerceAtMost(len))
            }
        }
        val passWrap = FrameLayout(context).apply {
            addView(
                editPass,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )
            addView(
                btnTogglePass,
                FrameLayout.LayoutParams(dp(40), dp(40), Gravity.END or Gravity.CENTER_VERTICAL).apply {
                    marginEnd = dp(4)
                }
            )
        }
        authCard.addView(passWrap)"""

    if "val tvOrgPreview =" not in text and old_auth_fields in text:
        text = text.replace(old_auth_fields, new_auth_fields, 1)

    # 6b. Calendar picker with color dot + direct Grant calendar permission button + User tag live preview
    old_cal_picker = """        val btnCalendarPicker = Button(context).apply {
            val pickerBtn = this
            text = DemoModeHelper.str(context, R.string.ui_f1f9014b)
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(mutedTextColor)
            textSize = 14f
            background = UiStyleHelper.rippleHairlineBg(context, themeCardAltHex, 12f, strokeHex = themeBorderHex)
            setPadding(dp(12), dp(10), dp(10), dp(10))
            compoundDrawablePadding = dp(6)
            setCompoundDrawables(
                null,
                null,
                UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, UiStyleHelper.textMutedHex(context), 18),
                null
            )
            isEnabled = false
            setOnClickListener {
                if (availableCalendars.isEmpty()) return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                val sheetRoot = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(20), dp(4), dp(20), dp(6))
                }
                sheetRoot.addView(TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_4bb0a19c)
                    setTextColor(accentColor)
                    textSize = 11.5f
                    setTypeface(null, Typeface.BOLD)
                    letterSpacing = 0.06f
                    setPadding(0, 0, 0, dp(10))
                })
                val calSheet = UiStyleHelper.createBottomSheetDialog(context, sheetRoot, accentHex = themeAccent)
                for (opt in availableCalendars) {
                    val active = opt.id == selectedCalendarOption?.id
                    val optBtn = Button(context).apply {
                        text = opt.toString()
                        isAllCaps = false
                        gravity = Gravity.START or Gravity.CENTER_VERTICAL
                        setTextColor(if (active) primaryTextColor else secondaryTextColor)
                        textSize = 14f
                        setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
                        background = if (active) {
                            UiStyleHelper.rippleHairlineBg(context, themeInfoBg, 12f, strokeHex = themeInfoBd)
                        } else {
                            UiStyleHelper.rippleHairlineBg(context, themeCardAltHex, 12f, strokeHex = null)
                        }
                        setPadding(dp(14), dp(11), dp(14), dp(11))
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            selectedCalendarOption = opt
                            pickerBtn.text = opt.toString()
                            pickerBtn.setTextColor(primaryTextColor)
                            calSheet.dismiss()
                        }
                    }
                    sheetRoot.addView(
                        optBtn,
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(8) }
                    )
                }
                calSheet.show()
            }
        }
        calDetailsContainer.addView(
            btnCalendarPicker,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        calDetailsContainer.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_63968ae1)))
        val editUserTag = EditText(context).apply {
            hint = DemoModeHelper.str(context, R.string.ui_f834a166)
            setText(prefs.getString("calendar_user_tag", ""))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            isSingleLine = true
            ui.styleEditText(this)
        }
        calDetailsContainer.addView(editUserTag)"""

    new_cal_picker = """        val calChevronDrawable = UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, UiStyleHelper.textMutedHex(context), 18)
        lateinit var btnCalendarPicker: Button
        fun setCalendarPickerDisplay(opt: CalendarOption?) {
            if (opt != null) {
                btnCalendarPicker.text = opt.toString()
                btnCalendarPicker.setTextColor(primaryTextColor)
                btnCalendarPicker.setCompoundDrawables(
                    ui.createCalendarColorDotDrawable(opt.color, 10),
                    null,
                    calChevronDrawable,
                    null
                )
            } else {
                btnCalendarPicker.setCompoundDrawables(null, null, calChevronDrawable, null)
            }
        }
        btnCalendarPicker = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.ui_f1f9014b)
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(mutedTextColor)
            textSize = 14f
            background = UiStyleHelper.rippleHairlineBg(context, themeCardAltHex, 12f, strokeHex = themeBorderHex)
            setPadding(dp(12), dp(10), dp(10), dp(10))
            compoundDrawablePadding = dp(8)
            setCompoundDrawables(null, null, calChevronDrawable, null)
            isEnabled = false
            setOnClickListener {
                if (availableCalendars.isEmpty()) return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                val sheetRoot = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(20), dp(4), dp(20), dp(6))
                }
                sheetRoot.addView(TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.ui_4bb0a19c)
                    setTextColor(accentColor)
                    textSize = 11.5f
                    setTypeface(null, Typeface.BOLD)
                    letterSpacing = 0.06f
                    setPadding(0, 0, 0, dp(10))
                })
                val calSheet = UiStyleHelper.createBottomSheetDialog(context, sheetRoot, accentHex = themeAccent)
                for (opt in availableCalendars) {
                    val active = opt.id == selectedCalendarOption?.id
                    val optBtn = Button(context).apply {
                        text = opt.toString()
                        isAllCaps = false
                        gravity = Gravity.START or Gravity.CENTER_VERTICAL
                        setTextColor(if (active) primaryTextColor else secondaryTextColor)
                        textSize = 14f
                        setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
                        background = if (active) {
                            UiStyleHelper.rippleHairlineBg(context, themeInfoBg, 12f, strokeHex = themeInfoBd)
                        } else {
                            UiStyleHelper.rippleHairlineBg(context, themeCardAltHex, 12f, strokeHex = null)
                        }
                        setPadding(dp(14), dp(11), dp(14), dp(11))
                        compoundDrawablePadding = dp(10)
                        setCompoundDrawables(ui.createCalendarColorDotDrawable(opt.color, 11), null, null, null)
                        setOnClickListener {
                            UiStyleHelper.performTickHaptic(it)
                            selectedCalendarOption = opt
                            setCalendarPickerDisplay(opt)
                            calSheet.dismiss()
                        }
                    }
                    sheetRoot.addView(
                        optBtn,
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(8) }
                    )
                }
                calSheet.show()
            }
        }
        calDetailsContainer.addView(
            btnCalendarPicker,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val btnGrantCalPerm = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.settings_grant_cal_perm)
            ui.styleButton(this, themeInfoBg, themeInfoBd, themeInfoFg)
            visibility = View.GONE
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val hostAct = context as? Activity
                if (hostAct != null) {
                    ActivityCompat.requestPermissions(
                        hostAct,
                        arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
                        109
                    )
                } else {
                    SettingsSystemHelper.openBatteryOptimizationSettings(context)
                }
            }
        }
        calDetailsContainer.addView(btnGrantCalPerm)

        fun applyCalendarOptions(cals: List<CalendarOption>) {
            availableCalendars = cals
            val hasCalPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
            btnGrantCalPerm.visibility = if (hasCalPerm) View.GONE else View.VISIBLE
            if (cals.isNotEmpty()) {
                val targetId = selectedCalendarOption?.id ?: prefs.getLong("calendar_id", -1L)
                val idx = cals.indexOfFirst { it.id == targetId }
                val targetIdx = if (idx >= 0) idx else 0
                val chosen = cals[targetIdx]
                if (initialSelectedCalId == null) {
                    initialSelectedCalId = chosen.id
                }
                selectedCalendarOption = chosen
                setCalendarPickerDisplay(chosen)
                btnCalendarPicker.isEnabled = true
            } else {
                selectedCalendarOption = null
                val emptyLabel = if (hasCalPerm) {
                    DemoModeHelper.str(context, R.string.ui_b8387ecb)
                } else {
                    DemoModeHelper.str(context, R.string.ui_11e1e7e6)
                }
                setCalendarPickerDisplay(null)
                btnCalendarPicker.text = emptyLabel
                btnCalendarPicker.setTextColor(mutedTextColor)
                btnCalendarPicker.isEnabled = false
            }
        }

        calDetailsContainer.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_63968ae1)))
        val editUserTag = EditText(context).apply {
            hint = DemoModeHelper.str(context, R.string.ui_f834a166)
            setText(prefs.getString("calendar_user_tag", ""))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            isSingleLine = true
            ui.styleEditText(this)
        }
        calDetailsContainer.addView(editUserTag)
        val tvUserTagPreview = TextView(context).apply {
            setTextColor(mutedTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(4), dp(4), dp(4), dp(2))
            visibility = View.GONE
        }
        fun updateUserTagPreview() {
            val tag = editUserTag.text.toString().trim()
            if (tag.isNotEmpty()) {
                tvUserTagPreview.text = DemoModeHelper.str(
                    context,
                    R.string.settings_tag_preview,
                    DemoModeHelper.str(context, R.string.notif_default_subtitle),
                    tag
                )
                tvUserTagPreview.visibility = View.VISIBLE
            } else {
                tvUserTagPreview.visibility = View.GONE
            }
        }
        updateUserTagPreview()
        editUserTag.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updateUserTagPreview()
            }
        })
        calDetailsContainer.addView(tvUserTagPreview)"""

    if "val btnGrantCalPerm =" not in text and old_cal_picker in text:
        text = text.replace(old_cal_picker, new_cal_picker, 1)

    # 6c. Colors card: "Reset defaults" link + visual Shift Style Picker
    old_colors_block = """        // Väripallovalitsimet (näkyvät aina, koska värit vaikuttavat myös natiivikalenteriin ja widgettiin!)
        val colorsCard = ui.createSectionCard(secCal, DemoModeHelper.str(context, R.string.ui_1db049a2))
        val localizedColors = SHIFT_COLOR_CHOICES.map { it.copy(isEnglish = en) }

        val initialMorningRgb = prefs.getInt("color_morning_rgb", DEFAULT_MORNING_RGB)
        val initialEveningRgb = prefs.getInt("color_evening_rgb", DEFAULT_EVENING_RGB)
        val initialNightRgb = prefs.getInt("color_night_rgb", DEFAULT_NIGHT_RGB)
        var selectedMorningRgb = initialMorningRgb
        var selectedEveningRgb = initialEveningRgb
        var selectedNightRgb = initialNightRgb

        ui.addColorDotPicker(colorsCard, DemoModeHelper.str(context, R.string.notif_default_subtitle), localizedColors, selectedMorningRgb) { selectedMorningRgb = it }
        ui.addColorDotPicker(colorsCard, DemoModeHelper.str(context, R.string.ui_1ccb808d), localizedColors, selectedEveningRgb) { selectedEveningRgb = it }
        ui.addColorDotPicker(colorsCard, DemoModeHelper.str(context, R.string.ui_452c6e5d), localizedColors, selectedNightRgb) { selectedNightRgb = it }

        val initialTintedShifts = prefs.getBoolean(UiStyleHelper.PREF_TINTED_SHIFTS, false)
        val switchTintedShifts = ui.createToggleRow(
            parent = colorsCard,
            title = DemoModeHelper.str(context, R.string.ui_89637cd7),
            subtitle = DemoModeHelper.str(context, R.string.ui_140728a8),
            initialChecked = initialTintedShifts
        )"""

    new_colors_block = """        // Väripallovalitsimet (näkyvät aina, koska värit vaikuttavat myös natiivikalenteriin ja widgettiin!)
        val colorsCard = ui.createSectionCard(secCal, DemoModeHelper.str(context, R.string.ui_1db049a2))
        val localizedColors = SHIFT_COLOR_CHOICES.map { it.copy(isEnglish = en) }

        val initialMorningRgb = prefs.getInt("color_morning_rgb", DEFAULT_MORNING_RGB)
        val initialEveningRgb = prefs.getInt("color_evening_rgb", DEFAULT_EVENING_RGB)
        val initialNightRgb = prefs.getInt("color_night_rgb", DEFAULT_NIGHT_RGB)
        var selectedMorningRgb = initialMorningRgb
        var selectedEveningRgb = initialEveningRgb
        var selectedNightRgb = initialNightRgb

        lateinit var shiftStylePicker: ShiftStylePickerHandle
        val setMorningDot = ui.addColorDotPicker(colorsCard, DemoModeHelper.str(context, R.string.notif_default_subtitle), localizedColors, selectedMorningRgb) {
            selectedMorningRgb = it
            shiftStylePicker.updatePreviewColor(it)
        }
        val setEveningDot = ui.addColorDotPicker(colorsCard, DemoModeHelper.str(context, R.string.ui_1ccb808d), localizedColors, selectedEveningRgb) { selectedEveningRgb = it }
        val setNightDot = ui.addColorDotPicker(colorsCard, DemoModeHelper.str(context, R.string.ui_452c6e5d), localizedColors, selectedNightRgb) { selectedNightRgb = it }

        val initialTintedShifts = prefs.getBoolean(UiStyleHelper.PREF_TINTED_SHIFTS, false)
        shiftStylePicker = ui.createShiftStylePicker(
            parent = colorsCard,
            initialTinted = initialTintedShifts,
            initialPreviewRgb = selectedMorningRgb
        )

        val origColorsHeader = colorsCard.getChildAt(0)
        if (origColorsHeader is TextView) {
            colorsCard.removeViewAt(0)
            origColorsHeader.setPadding(0, 0, 0, 0)
            val headerRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, dp(8))
            }
            headerRow.addView(origColorsHeader, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val btnResetColors = TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.settings_colors_reset)
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                background = UiStyleHelper.rippleTransparentBg(context, 8f)
                setPadding(dp(8), dp(4), dp(6), dp(4))
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    selectedMorningRgb = DEFAULT_MORNING_RGB
                    selectedEveningRgb = DEFAULT_EVENING_RGB
                    selectedNightRgb = DEFAULT_NIGHT_RGB
                    setMorningDot(DEFAULT_MORNING_RGB)
                    setEveningDot(DEFAULT_EVENING_RGB)
                    setNightDot(DEFAULT_NIGHT_RGB)
                    shiftStylePicker.updatePreviewColor(DEFAULT_MORNING_RGB)
                }
            }
            headerRow.addView(btnResetColors)
            colorsCard.addView(headerRow, 0)
        }"""

    if "lateinit var shiftStylePicker: ShiftStylePickerHandle" not in text and old_colors_block in text:
        text = text.replace(old_colors_block, new_colors_block, 1)

    # 6d. Balance history reset button under switchPeriodBalance (handles both raw zip and after patch_11)
    old_bal_p11 = """        val initialPeriodBalance = prefs.getBoolean(PeriodBalanceManager.PREF_ENABLED, true)
        val switchPeriodBalance = ui.createToggleRow(
            parent = periodBalanceContainer,
            title = DemoModeHelper.str(context, R.string.ui_e706a128),
            subtitle = DemoModeHelper.str(context, R.string.ui_7d97999e),
            initialChecked = initialPeriodBalance
        )
        displayCard.addView(periodBalanceContainer)"""

    new_bal_p11 = """        val initialPeriodBalance = prefs.getBoolean(PeriodBalanceManager.PREF_ENABLED, true)
        val balanceResetContainer = ui.createCollapsibleContainer(initialPeriodBalance)
        val switchPeriodBalance = ui.createToggleRow(
            parent = periodBalanceContainer,
            title = DemoModeHelper.str(context, R.string.ui_e706a128),
            subtitle = DemoModeHelper.str(context, R.string.ui_7d97999e),
            initialChecked = initialPeriodBalance
        ) { enabled ->
            ui.animateCollapsibleSection(balanceResetContainer, enabled)
        }
        val btnResetBalance = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.settings_reset_balance_btn)
            ui.styleButton(this, themeBtnHex, themeBorderHex, themeTextSecondary)
            (layoutParams as? LinearLayout.LayoutParams)?.apply {
                topMargin = dp(4)
                bottomMargin = dp(4)
            }
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                ui.showConfirmSheet(
                    header = DemoModeHelper.str(context, R.string.settings_reset_balance_title),
                    message = DemoModeHelper.str(context, R.string.settings_reset_balance_msg),
                    positiveLabel = DemoModeHelper.str(context, R.string.ui_66f0683e),
                    negativeLabel = DemoModeHelper.str(context, R.string.ui_10cb154e),
                    positiveDanger = true,
                    onPositive = {
                        val appCtx = context.applicationContext
                        AppCoroutines.launchIo {
                            PeriodBalanceManager.clearAllBaselines(appCtx)
                            withContext(Dispatchers.Main) {
                                Toast.makeText(
                                    appCtx,
                                    DemoModeHelper.str(appCtx, R.string.settings_reset_balance_done),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    },
                    onNegative = {}
                )
            }
        }
        balanceResetContainer.addView(btnResetBalance)
        periodBalanceContainer.addView(balanceResetContainer)
        displayCard.addView(periodBalanceContainer)"""

    old_bal_raw = """        val initialPeriodBalance = prefs.getBoolean(PeriodBalanceManager.PREF_ENABLED, true)
        val switchPeriodBalance = ui.createToggleRow(
            parent = displayCard,
            title = DemoModeHelper.str(context, R.string.ui_e706a128),
            subtitle = DemoModeHelper.str(context, R.string.ui_7d97999e),
            initialChecked = initialPeriodBalance
        )"""

    new_bal_raw = """        val initialPeriodBalance = prefs.getBoolean(PeriodBalanceManager.PREF_ENABLED, true)
        val balanceResetContainer = ui.createCollapsibleContainer(initialPeriodBalance)
        val switchPeriodBalance = ui.createToggleRow(
            parent = displayCard,
            title = DemoModeHelper.str(context, R.string.ui_e706a128),
            subtitle = DemoModeHelper.str(context, R.string.ui_7d97999e),
            initialChecked = initialPeriodBalance
        ) { enabled ->
            ui.animateCollapsibleSection(balanceResetContainer, enabled)
        }
        val btnResetBalance = Button(context).apply {
            text = DemoModeHelper.str(context, R.string.settings_reset_balance_btn)
            ui.styleButton(this, themeBtnHex, themeBorderHex, themeTextSecondary)
            (layoutParams as? LinearLayout.LayoutParams)?.apply {
                topMargin = dp(4)
                bottomMargin = dp(4)
            }
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                ui.showConfirmSheet(
                    header = DemoModeHelper.str(context, R.string.settings_reset_balance_title),
                    message = DemoModeHelper.str(context, R.string.settings_reset_balance_msg),
                    positiveLabel = DemoModeHelper.str(context, R.string.ui_66f0683e),
                    negativeLabel = DemoModeHelper.str(context, R.string.ui_10cb154e),
                    positiveDanger = true,
                    onPositive = {
                        val appCtx = context.applicationContext
                        AppCoroutines.launchIo {
                            PeriodBalanceManager.clearAllBaselines(appCtx)
                            withContext(Dispatchers.Main) {
                                Toast.makeText(
                                    appCtx,
                                    DemoModeHelper.str(appCtx, R.string.settings_reset_balance_done),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    },
                    onNegative = {}
                )
            }
        }
        balanceResetContainer.addView(btnResetBalance)
        displayCard.addView(balanceResetContainer)"""

    if "val balanceResetContainer =" not in text:
        if old_bal_p11 in text:
            text = text.replace(old_bal_p11, new_bal_p11, 1)
        elif old_bal_raw in text:
            text = text.replace(old_bal_raw, new_bal_raw, 1)

    # 6e. Highlight other location default -> false + quick-select unit chips under editHomeUnit
    text = text.replace(
        'val initialHighlightOther = prefs.getBoolean("highlight_other_location_shifts", true)',
        'val initialHighlightOther = prefs.getBoolean("highlight_other_location_shifts", false)',
    )

    chips_snippet = """        val homeUnitChipsBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(6), 0, dp(2))
        }
        homeUnitChipsBox.addView(
            TextView(context).apply {
                text = DemoModeHelper.str(context, R.string.settings_home_unit_chips_hint)
                setTextColor(mutedTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(dp(2), 0, 0, dp(5))
            }
        )
        val homeUnitChipsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val homeUnitChipsScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(homeUnitChipsRow)
        }
        homeUnitChipsBox.addView(homeUnitChipsScroll)
        val homeUnitChipButtons = mutableListOf<Pair<String, Button>>()
        val homeUnitInfoFgColor = Color.parseColor(themeInfoFg)

        fun refreshHomeUnitChipsState() {
            val selectedNorms = editHomeUnit.text.toString()
                .split(",", ";", "|")
                .map { ShiftDomainUtils.normalizeUnitToken(it) }
                .filter { it.length >= 2 }
                .toSet()
            for ((unitName, btn) in homeUnitChipButtons) {
                val norm = ShiftDomainUtils.normalizeUnitToken(unitName)
                val active = norm.isNotEmpty() && selectedNorms.contains(norm)
                btn.background = if (active) {
                    UiStyleHelper.rippleHairlineBg(context, themeInfoBg, 99f, strokeHex = themeInfoBd)
                } else {
                    UiStyleHelper.rippleHairlineBg(context, themeCardAltHex, 99f, strokeHex = themeBorderHex)
                }
                btn.setTextColor(if (active) homeUnitInfoFgColor else secondaryTextColor)
                btn.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
        }

        fun populateHomeUnitChips(units: List<String>) {
            homeUnitChipsRow.removeAllViews()
            homeUnitChipButtons.clear()
            if (units.isEmpty()) {
                homeUnitChipsBox.visibility = View.GONE
                return
            }
            for (uName in units) {
                val chipBtn = Button(context).apply {
                    text = uName
                    isAllCaps = false
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    minWidth = 0
                    minimumWidth = 0
                    minHeight = 0
                    minimumHeight = dp(30)
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        val normTarget = ShiftDomainUtils.normalizeUnitToken(uName)
                        val existingParts = editHomeUnit.text.toString()
                            .split(",")
                            .map { p -> p.trim() }
                            .filter { p -> p.isNotEmpty() }
                            .toMutableList()
                        val matchIdx = existingParts.indexOfFirst { p ->
                            ShiftDomainUtils.normalizeUnitToken(p) == normTarget
                        }
                        if (matchIdx >= 0) {
                            existingParts.removeAt(matchIdx)
                        } else {
                            existingParts.add(uName)
                        }
                        val nextText = existingParts.joinToString(", ")
                        editHomeUnit.setText(nextText)
                        editHomeUnit.setSelection(nextText.length)
                        refreshHomeUnitChipsState()
                    }
                }
                homeUnitChipButtons.add(uName to chipBtn)
                homeUnitChipsRow.addView(
                    chipBtn,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(6) }
                )
            }
            refreshHomeUnitChipsState()
            homeUnitChipsBox.visibility = View.VISIBLE
        }

        editHomeUnit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                refreshHomeUnitChipsState()
            }
        })
        otherDetailsContainer.addView(homeUnitChipsBox)"""

    if "val homeUnitChipsBox =" not in text:
        anchor_after_warn = "        otherDetailsContainer.addView(tvHomeUnitWarn)\n        displayCard.addView(otherDetailsContainer)"
        anchor_raw_other = "        otherDetailsContainer.addView(editHomeUnit)\n        displayCard.addView(otherDetailsContainer)"
        if anchor_after_warn in text:
            text = text.replace(
                anchor_after_warn,
                "        otherDetailsContainer.addView(tvHomeUnitWarn)\n" + chips_snippet + "\n        displayCard.addView(otherDetailsContainer)",
                1,
            )
        elif anchor_raw_other in text:
            text = text.replace(
                anchor_raw_other,
                "        otherDetailsContainer.addView(editHomeUnit)\n" + chips_snippet + "\n        displayCard.addView(otherDetailsContainer)",
                1,
            )

    # 6f. Replace editReminder & editGuardMinutes with SeekBar sliders + preset chips + Live Pill permission CTA
    old_rem_input = """        reminderDetailsContainer.addView(ui.createLabel(DemoModeHelper.str(context, R.string.ui_1ec9e937)))
        val editReminder = EditText(context).apply {
            setText(prefs.getInt("reminder_minutes", 30).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            ui.styleEditText(this)
            UiStyleHelper.applyTabularNums(this)
        }
        reminderDetailsContainer.addView(editReminder)"""

    new_rem_input = """        val reminderSlider = ui.createMinutesSliderControl(
            parent = reminderDetailsContainer,
            title = DemoModeHelper.str(context, R.string.ui_1ec9e937),
            initialMinutes = prefs.getInt("reminder_minutes", 15).coerceIn(1, 240),
            presets = listOf(5, 10, 15, 30, 45, 60),
            allowCustom = true,
            minVal = 1,
            maxVal = 240
        )"""

    if "val reminderSlider =" not in text and old_rem_input in text:
        text = text.replace(old_rem_input, new_rem_input, 1)

    old_guard_input = """        guardDetailsContainer.addView(
            ui.createLabel(DemoModeHelper.str(context, R.string.ui_5e7f8755))
        )
        val editGuardMinutes = EditText(context).apply {
            setText(prefs.getInt("forgotten_stamp_guard_minutes", 15).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            ui.styleEditText(this)
            UiStyleHelper.applyTabularNums(this)
        }
        guardDetailsContainer.addView(editGuardMinutes)"""

    new_guard_input = """        val guardSlider = ui.createMinutesSliderControl(
            parent = guardDetailsContainer,
            title = DemoModeHelper.str(context, R.string.ui_5e7f8755),
            initialMinutes = prefs.getInt("forgotten_stamp_guard_minutes", 15).coerceIn(5, 60),
            presets = listOf(5, 10, 15, 20, 30, 45, 60),
            allowCustom = false,
            minVal = 5,
            maxVal = 60
        )"""

    if "val guardSlider =" not in text and old_guard_input in text:
        text = text.replace(old_guard_input, new_guard_input, 1)

    # Live Pill direct permission CTA banner (handles both after patch_11 and raw zip)
    old_lp_p11 = """        val switchLivePill = if (livePillContainer != null) {
            ui.createToggleRow(
                parent = livePillContainer,
                title = DemoModeHelper.str(context, R.string.ui_d9e98247),
                subtitle = DemoModeHelper.str(context, R.string.ui_e8a198c1),
                initialChecked = ShiftReminderReceiver.isLivePillEnabled(context)
            ).also {
                actionCard.addView(livePillContainer)
            }
        } else {
            null
        }"""

    new_lp_p11 = """        var btnLivePillPermCta: Button? = null
        fun updateLivePillPermCtaVisibility(checked: Boolean) {
            btnLivePillPermCta?.visibility = if (
                Build.VERSION.SDK_INT >= 36 &&
                checked &&
                !ShiftReminderReceiver.canPostPromotedNotifications(context)
            ) View.VISIBLE else View.GONE
        }
        val switchLivePill = if (livePillContainer != null) {
            ui.createToggleRow(
                parent = livePillContainer,
                title = DemoModeHelper.str(context, R.string.ui_d9e98247),
                subtitle = DemoModeHelper.str(context, R.string.ui_e8a198c1),
                initialChecked = ShiftReminderReceiver.isLivePillEnabled(context)
            ) { checked ->
                updateLivePillPermCtaVisibility(checked)
            }.also { sw ->
                val cta = Button(context).apply {
                    text = DemoModeHelper.str(context, R.string.settings_live_pill_perm_cta)
                    ui.styleButton(this, themeWarnBg, themeWarnIcon, themeWarnFg)
                    textSize = 12.5f
                    (layoutParams as? LinearLayout.LayoutParams)?.apply {
                        topMargin = dp(4)
                        bottomMargin = dp(4)
                    }
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        SettingsSystemHelper.openLiveUpdatesSettings(context)
                    }
                }
                btnLivePillPermCta = cta
                livePillContainer.addView(cta)
                updateLivePillPermCtaVisibility(sw.isChecked)
                actionCard.addView(livePillContainer)
            }
        } else {
            null
        }"""

    old_lp_raw = """        val switchLivePill = if (Build.VERSION.SDK_INT >= 36) {
            ui.createToggleRow(
                parent = reminderDetailsContainer,
                title = DemoModeHelper.str(context, R.string.ui_d9e98247),
                subtitle = DemoModeHelper.str(context, R.string.ui_e8a198c1),
                initialChecked = ShiftReminderReceiver.isLivePillEnabled(context)
            )
        } else {
            null
        }"""

    new_lp_raw = """        var btnLivePillPermCta: Button? = null
        fun updateLivePillPermCtaVisibility(checked: Boolean) {
            btnLivePillPermCta?.visibility = if (
                Build.VERSION.SDK_INT >= 36 &&
                checked &&
                !ShiftReminderReceiver.canPostPromotedNotifications(context)
            ) View.VISIBLE else View.GONE
        }
        val switchLivePill = if (Build.VERSION.SDK_INT >= 36) {
            ui.createToggleRow(
                parent = reminderDetailsContainer,
                title = DemoModeHelper.str(context, R.string.ui_d9e98247),
                subtitle = DemoModeHelper.str(context, R.string.ui_e8a198c1),
                initialChecked = ShiftReminderReceiver.isLivePillEnabled(context)
            ) { checked ->
                updateLivePillPermCtaVisibility(checked)
            }.also { sw ->
                val cta = Button(context).apply {
                    text = DemoModeHelper.str(context, R.string.settings_live_pill_perm_cta)
                    ui.styleButton(this, themeWarnBg, themeWarnIcon, themeWarnFg)
                    textSize = 12.5f
                    (layoutParams as? LinearLayout.LayoutParams)?.apply {
                        topMargin = dp(4)
                        bottomMargin = dp(4)
                    }
                    setOnClickListener {
                        UiStyleHelper.performTickHaptic(it)
                        SettingsSystemHelper.openLiveUpdatesSettings(context)
                    }
                }
                btnLivePillPermCta = cta
                reminderDetailsContainer.addView(cta)
                updateLivePillPermCtaVisibility(sw.isChecked)
            }
        } else {
            null
        }"""

    if "var btnLivePillPermCta: Button? = null" not in text:
        if old_lp_p11 in text:
            text = text.replace(old_lp_p11, new_lp_p11, 1)
        elif old_lp_raw in text:
            text = text.replace(old_lp_raw, new_lp_raw, 1)

    # 6g. Update references to initialReminderMins, editReminder, editGuardMinutes, switchTintedShifts
    text = text.replace(
        'val initialReminderMins = prefs.getInt("reminder_minutes", 30)',
        'val initialReminderMins = prefs.getInt("reminder_minutes", 15)',
    )
    text = text.replace(
        "val remMins = (editReminder.text.toString().toIntOrNull() ?: initialReminderMins).coerceIn(1, 240)",
        "val remMins = reminderSlider.getValue()",
    )
    text = text.replace(
        "val grdMins = (editGuardMinutes.text.toString().toIntOrNull() ?: initialGuardMinutes).coerceIn(5, 60)",
        "val grdMins = guardSlider.getValue()",
    )
    text = text.replace(
        "switchTintedShifts.isChecked != initialTintedShifts",
        "shiftStylePicker.isTinted() != initialTintedShifts",
    )
    text = text.replace(
        "val newTintedShifts = switchTintedShifts.isChecked",
        "val newTintedShifts = shiftStylePicker.isTinted()",
    )
    text = text.replace(
        "val reminderMins = (editReminder.text.toString().toIntOrNull() ?: initialReminderMins).coerceIn(1, 240)",
        "val reminderMins = reminderSlider.getValue()",
    )
    text = text.replace(
        "val reminderMins = (editReminder.text.toString().toIntOrNull() ?: 30).coerceIn(1, 240)",
        "val reminderMins = reminderSlider.getValue()",
    )
    text = text.replace(
        "val guardMins = (editGuardMinutes.text.toString().toIntOrNull() ?: initialGuardMinutes).coerceIn(5, 60)",
        "val guardMins = guardSlider.getValue()",
    )
    text = text.replace(
        "val guardMins = (editGuardMinutes.text.toString().toIntOrNull() ?: 15).coerceIn(5, 60)",
        "val guardMins = guardSlider.getValue()",
    )
    old_test_1 = """            val testMins = (editReminder.text.toString().toIntOrNull()
                ?: prefs.getInt("reminder_minutes", 30)).coerceIn(1, 240)"""
    new_test_1 = "            val testMins = reminderSlider.getValue()"
    if old_test_1 in text:
        text = text.replace(old_test_1, new_test_1, 1)

    # 6h. asyncInitJob: load unit chips from cached/demo shifts + call applyCalendarOptions(cals)
    old_async_cals = """            availableCalendars = cals
            if (cals.isNotEmpty()) {
                val savedCalId = prefs.getLong("calendar_id", -1L)
                val idx = cals.indexOfFirst { it.id == savedCalId }
                val targetIdx = if (idx >= 0) idx else 0
                val chosen = cals[targetIdx]
                initialSelectedCalId = chosen.id
                selectedCalendarOption = chosen
                btnCalendarPicker.text = chosen.toString()
                btnCalendarPicker.setTextColor(primaryTextColor)
                btnCalendarPicker.isEnabled = true
            } else {
                selectedCalendarOption = null
                val hasCalPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
                val emptyLabel = if (hasCalPerm) {
                    DemoModeHelper.str(context, R.string.ui_b8387ecb)
                } else {
                    DemoModeHelper.str(context, R.string.ui_11e1e7e6)
                }
                btnCalendarPicker.text = emptyLabel
                btnCalendarPicker.setTextColor(mutedTextColor)
                btnCalendarPicker.isEnabled = false
            }"""

    new_async_cals = """            applyCalendarOptions(cals)"""
    if old_async_cals in text:
        text = text.replace(old_async_cals, new_async_cals, 1)

    old_async_end_block = """            val baseLabel = DemoModeHelper.str(context, R.string.ui_91c04807)
            btnChanges.text = if (pendingChangesCount > 0) "$baseLabel ($pendingChangesCount)" else baseLabel"""

    new_async_end_block = """            val baseLabel = DemoModeHelper.str(context, R.string.ui_91c04807)
            btnChanges.text = if (pendingChangesCount > 0) "$baseLabel ($pendingChangesCount)" else baseLabel
            val suggestedUnits = withContext(Dispatchers.IO) {
                val srcShifts = if (isDemoActive) {
                    DemoModeHelper.generateDemoWorkShifts(context)
                } else {
                    CalendarSyncHelper.loadCachedShifts(context).orEmpty()
                }
                val counts = LinkedHashMap<String, Pair<String, Int>>()
                for (sh in srcShifts) {
                    if (sh.isAllDayLeave || sh.location.isBlank()) continue
                    val clean = sh.location.replace(NativeShiftsView.LEADING_NUMS_REGEX, "").trim()
                    val norm = ShiftDomainUtils.normalizeUnitToken(clean)
                    if (clean.length < 2 || norm.length < 2) continue
                    val prev = counts[norm]
                    counts[norm] = if (prev == null) clean to 1 else prev.first to (prev.second + 1)
                }
                counts.values
                    .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first.lowercase() })
                    .map { it.first }
                    .take(8)
            }
            if (!isDialogDismissed) {
                populateHomeUnitChips(suggestedUnits)
            }"""

    if "populateHomeUnitChips(suggestedUnits)" not in text and old_async_end_block in text:
        text = text.replace(old_async_end_block, new_async_end_block, 1)

    # 6i. refreshSystemPermissionStates & focusListener: update Live Pill CTA + reload calendars if cal perm newly granted
    old_live_status_end = """                    liveSubTv.text = DemoModeHelper.str(context, R.string.ui_f1cf2c53)
                    liveSubTv.visibility = View.VISIBLE
                }
            }
        }"""

    new_live_status_end = """                    liveSubTv.text = DemoModeHelper.str(context, R.string.ui_f1cf2c53)
                    liveSubTv.visibility = View.VISIBLE
                }
            }
            switchLivePill?.let { updateLivePillPermCtaVisibility(it.isChecked) }
        }"""

    if "switchLivePill?.let { updateLivePillPermCtaVisibility(it.isChecked) }" not in text and old_live_status_end in text:
        text = text.replace(old_live_status_end, new_live_status_end, 1)

    old_focus = """        var lastExactAllowed = CalendarSyncHelper.canScheduleExactAlarms(context)
        val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (hasFocus) {
                refreshSystemPermissionStates()
                val nowExact = CalendarSyncHelper.canScheduleExactAlarms(context)
                if (!lastExactAllowed && nowExact) {
                    val appCtx = context.applicationContext
                    AppCoroutines.launchIo {
                        CalendarSyncHelper.scheduleShiftReminders(appCtx)
                    }
                }
                lastExactAllowed = nowExact
            }
        }"""

    new_focus = """        var lastExactAllowed = CalendarSyncHelper.canScheduleExactAlarms(context)
        var lastCalPermAllowed = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
        val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (hasFocus) {
                refreshSystemPermissionStates()
                val nowExact = CalendarSyncHelper.canScheduleExactAlarms(context)
                if (!lastExactAllowed && nowExact) {
                    val appCtx = context.applicationContext
                    AppCoroutines.launchIo {
                        CalendarSyncHelper.scheduleShiftReminders(appCtx)
                    }
                }
                lastExactAllowed = nowExact
                val nowCalPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
                if (!lastCalPermAllowed && nowCalPerm) {
                    CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
                        val reloaded = withContext(Dispatchers.IO) { getAvailableCalendars(context) }
                        if (!isDialogDismissed) {
                            applyCalendarOptions(reloaded)
                        }
                    }
                }
                lastCalPermAllowed = nowCalPerm
            }
        }"""

    if "var lastCalPermAllowed =" not in text and old_focus in text:
        text = text.replace(old_focus, new_focus, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: kaikki asetussivun UX-parannukset & uudet ohjaimet")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for rel, xml in [
        ("app/src/main/res/drawable/ic_visibility.xml", IC_VISIBILITY_XML),
        ("app/src/main/res/drawable/ic_visibility_off.xml", IC_VISIBILITY_OFF_XML),
    ]:
        if write_if_changed(root / rel, xml):
            print(f"  [LUOTU/PÄIVITETTY] {rel}")
            changed += 1
        else:
            print(f"  [OK - jo ajantasalla] {rel}")

    changed += patch_strings_xml(root)

    for fname, fn in [
        ("UiStyleHelper.kt", patch_ui_style_helper),
        ("SettingsSystemHelper.kt", patch_settings_system_helper),
        ("SettingsDialogComponents.kt", patch_settings_dialog_components),
        ("SettingsDialogHelper.kt", patch_settings_dialog_helper),
    ]:
        p = pkg / fname
        if p.exists():
            print(f"Käsitellään: {p.relative_to(root)}")
            if fn(p):
                changed += 1
        else:
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1

    changed += patch_global_defaults(pkg)

    print(f"\nValmis! Muokattuja tai luotuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
