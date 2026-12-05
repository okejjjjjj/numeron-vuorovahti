#!/usr/bin/env python3
# Numeron Vuorovahti - Ulkoasun viimeistely, teemakorjaukset, alapalkki & Back-sulkeminen (patch.py)
# 1. Vaalean teeman & järjestelmädialogien yhtenäistäminen:
#    - UiStyleHelper.kt: pickerDialogTheme(context) (vaalea/tumma DatePickerDialog & TimePickerDialog)
#      sekä applyCappedTextSize() kalenterin soluteksteille (estää ylivuodon suurilla fonttiasetuksilla)
#    - MainActivity.kt: valitsee Theme_AppCompat_Light_NoActionBar vaaleassa tilassa ja asettaa ikkunataustan heti
#    - NativeRequestsFormSheet.kt / NativeRequestsView.kt, NativeStampFormSheet.kt & CalendarChangeTracker.kt:
#      kaikki DatePickerDialog- ja TimePickerDialog-valitsimet käyttävät sovelluksen omaa teemaa
# 2. Alapalkki & Back-navigointi:
#    - activity_main.xml & MainActivity.kt: poistaa punaisen Sulje-painikkeen (4 tasalevyistä välilehteä)
#    - MainActivity.kt: Back-nappi / reunasta sipaisu Leimaus-välilehdellä kutsuu finishAndRemoveTask()
# 3. Komponenttien yhtenäistäminen:
#    - SettingsDialogHelper.kt: korvaa vakio-Spinnerin sovelluksen tyylisellä bottom sheet -kalenterivalitsimella
#    - NativeRequestsView.kt: yhdenmukaistaa yläotsikon koon (21sp -> 20sp)
# 4. Kalenteriruudukon solutekstit:
#    - NativeShiftsView.kt: rajoittaa 7-sarakkeisen kalenteriruudukon solutekstien fonttiskaalauksen (max 1.15x)
# - Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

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


# 1. UiStyleHelper.kt
def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_anchor = """    fun applyTabularNums(tv: TextView) {
        tv.fontFeatureSettings = "tnum"
    }"""

    new_block = """    fun applyTabularNums(tv: TextView) {
        tv.fontFeatureSettings = "tnum"
    }

    fun pickerDialogTheme(context: Context): Int =
        if (isLight(context)) android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
        else android.R.style.Theme_DeviceDefault_Dialog_Alert

    fun applyCappedTextSize(tv: TextView, spValue: Float, maxFontScale: Float = 1.15f) {
        val fontScale = tv.resources.configuration.fontScale.coerceIn(0.85f, maxFontScale)
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, spValue * fontScale)
    }"""

    if "fun pickerDialogTheme(" not in text and old_anchor in text:
        text = text.replace(old_anchor, new_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] UiStyleHelper.kt: pickerDialogTheme() & applyCappedTextSize()")
        return True
    print("  [OK - jo sovellettu] UiStyleHelper.kt")
    return False


# 2. activity_main.xml
def patch_activity_main_xml(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_nav = """        <Button
            android:id="@+id/btnNavStamp"
            android:layout_width="0dp"
            android:layout_height="match_parent"
            android:layout_weight="1.15"
            android:background="@drawable/nav_btn_active"
            android:drawableTop="@drawable/ic_nav_stamp"
            android:drawableTint="#38BDF8"
            android:drawablePadding="5dp"
            android:paddingTop="9dp"
            android:paddingBottom="4dp"
            android:paddingStart="1dp"
            android:paddingEnd="1dp"
            android:gravity="center"
            android:text="Leimaus"
            android:textAllCaps="false"
            android:textColor="#FFFFFF"
            android:textStyle="bold"
            android:textSize="11sp"
            android:maxLines="1" />

        <Button
            android:id="@+id/btnNavRequests"
            android:layout_width="0dp"
            android:layout_height="match_parent"
            android:layout_weight="1.15"
            android:background="@drawable/nav_btn_inactive"
            android:drawableTop="@drawable/ic_nav_requests"
            android:drawableTint="#94A3B8"
            android:drawablePadding="5dp"
            android:paddingTop="9dp"
            android:paddingBottom="4dp"
            android:paddingStart="1dp"
            android:paddingEnd="1dp"
            android:gravity="center"
            android:text="Toiveet"
            android:textAllCaps="false"
            android:textColor="#94A3B8"
            android:textSize="11sp"
            android:maxLines="1" />

        <Button
            android:id="@+id/btnNavShifts"
            android:layout_width="0dp"
            android:layout_height="match_parent"
            android:layout_weight="1.1"
            android:background="@drawable/nav_btn_inactive"
            android:drawableTop="@drawable/ic_nav_shifts"
            android:drawableTint="#94A3B8"
            android:drawablePadding="5dp"
            android:paddingTop="9dp"
            android:paddingBottom="4dp"
            android:paddingStart="1dp"
            android:paddingEnd="1dp"
            android:gravity="center"
            android:text="Vuorot"
            android:textAllCaps="false"
            android:textColor="#94A3B8"
            android:textSize="11sp"
            android:maxLines="1" />

        <Button
            android:id="@+id/btnNavSettings"
            android:layout_width="0dp"
            android:layout_height="match_parent"
            android:layout_weight="1.25"
            android:background="@drawable/nav_btn_inactive"
            android:drawableTop="@drawable/ic_nav_settings"
            android:drawableTint="#94A3B8"
            android:drawablePadding="5dp"
            android:paddingTop="9dp"
            android:paddingBottom="4dp"
            android:paddingStart="1dp"
            android:paddingEnd="1dp"
            android:gravity="center"
            android:text="Asetukset"
            android:textAllCaps="false"
            android:textColor="#94A3B8"
            android:textSize="11sp"
            android:maxLines="1"
            android:contentDescription="Asetukset" />

        <Button
            android:id="@+id/btnNavClose"
            android:layout_width="0dp"
            android:layout_height="match_parent"
            android:layout_weight="0.82"
            android:background="@drawable/nav_btn_close"
            android:drawableTop="@drawable/ic_nav_close"
            android:drawableTint="#F87171"
            android:paddingTop="18dp"
            android:paddingBottom="0dp"
            android:paddingStart="0dp"
            android:paddingEnd="0dp"
            android:gravity="center"
            android:text=""
            android:contentDescription="Sulje sovellus" />"""

    new_nav = """        <Button
            android:id="@+id/btnNavStamp"
            android:layout_width="0dp"
            android:layout_height="match_parent"
            android:layout_weight="1"
            android:background="@drawable/nav_btn_active"
            android:drawableTop="@drawable/ic_nav_stamp"
            android:drawableTint="#38BDF8"
            android:drawablePadding="5dp"
            android:paddingTop="9dp"
            android:paddingBottom="4dp"
            android:paddingStart="4dp"
            android:paddingEnd="4dp"
            android:gravity="center"
            android:text="Leimaus"
            android:textAllCaps="false"
            android:textColor="#FFFFFF"
            android:textStyle="bold"
            android:textSize="11.5sp"
            android:maxLines="1" />

        <Button
            android:id="@+id/btnNavRequests"
            android:layout_width="0dp"
            android:layout_height="match_parent"
            android:layout_weight="1"
            android:background="@drawable/nav_btn_inactive"
            android:drawableTop="@drawable/ic_nav_requests"
            android:drawableTint="#94A3B8"
            android:drawablePadding="5dp"
            android:paddingTop="9dp"
            android:paddingBottom="4dp"
            android:paddingStart="4dp"
            android:paddingEnd="4dp"
            android:gravity="center"
            android:text="Toiveet"
            android:textAllCaps="false"
            android:textColor="#94A3B8"
            android:textSize="11.5sp"
            android:maxLines="1" />

        <Button
            android:id="@+id/btnNavShifts"
            android:layout_width="0dp"
            android:layout_height="match_parent"
            android:layout_weight="1"
            android:background="@drawable/nav_btn_inactive"
            android:drawableTop="@drawable/ic_nav_shifts"
            android:drawableTint="#94A3B8"
            android:drawablePadding="5dp"
            android:paddingTop="9dp"
            android:paddingBottom="4dp"
            android:paddingStart="4dp"
            android:paddingEnd="4dp"
            android:gravity="center"
            android:text="Vuorot"
            android:textAllCaps="false"
            android:textColor="#94A3B8"
            android:textSize="11.5sp"
            android:maxLines="1" />

        <Button
            android:id="@+id/btnNavSettings"
            android:layout_width="0dp"
            android:layout_height="match_parent"
            android:layout_weight="1"
            android:background="@drawable/nav_btn_inactive"
            android:drawableTop="@drawable/ic_nav_settings"
            android:drawableTint="#94A3B8"
            android:drawablePadding="5dp"
            android:paddingTop="9dp"
            android:paddingBottom="4dp"
            android:paddingStart="4dp"
            android:paddingEnd="4dp"
            android:gravity="center"
            android:text="Asetukset"
            android:textAllCaps="false"
            android:textColor="#94A3B8"
            android:textSize="11.5sp"
            android:maxLines="1"
            android:contentDescription="Asetukset" />"""

    if "btnNavClose" in text and old_nav in text:
        text = text.replace(old_nav, new_nav, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] activity_main.xml: 4 tasalevyistä välilehteä ilman Sulje-painiketta")
        return True
    print("  [OK - jo sovellettu] activity_main.xml")
    return False


# 3. MainActivity.kt
def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import android.graphics.drawable.ColorDrawable")

    text = text.replace("    private lateinit var btnNavClose: Button\n", "")
    text = text.replace("        btnNavClose = findViewById(R.id.btnNavClose)\n", "")

    old_theme = """        setTheme(androidx.appcompat.R.style.Theme_AppCompat_NoActionBar)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)"""
    new_theme = """        setTheme(
            if (UiStyleHelper.isLight(this)) androidx.appcompat.R.style.Theme_AppCompat_Light_NoActionBar
            else androidx.appcompat.R.style.Theme_AppCompat_NoActionBar
        )
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(ColorDrawable(Color.parseColor(UiStyleHelper.bgHex(this))))
        setContentView(R.layout.activity_main)"""
    if "Theme_AppCompat_Light_NoActionBar" not in text and old_theme in text:
        text = text.replace(old_theme, new_theme, 1)

    old_close_tint = """        btnNavClose.setBackgroundResource(if (isLight) R.drawable.nav_btn_close_light else R.drawable.nav_btn_close)
        val closeTint = Color.parseColor(if (isLight) "#DC2626" else "#F87171")
        TextViewCompat.setCompoundDrawableTintList(btnNavClose, ColorStateList.valueOf(closeTint))

"""
    text = text.replace(old_close_tint, "")

    old_close_click = """
        btnNavClose.setOnClickListener {
            UiStyleHelper.performTickHaptic(it)
            finishAndRemoveTask()
        }"""
    text = text.replace(old_close_click, "")

    old_back = """                        Tab.STAMP -> {
                            moveTaskToBack(true)
                        }"""
    new_back = """                        Tab.STAMP -> {
                            finishAndRemoveTask()
                        }"""
    if old_back in text:
        text = text.replace(old_back, new_back, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt: vaalea/tumma AppCompat-teema, 4-tab alapalkki & finishAndRemoveTask() Back-eleellä")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


# 4. Picker dialog themes helper
def patch_picker_dialogs_in_file(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # Replace DatePickerDialog(context, { ... }) -> DatePickerDialog(context, UiStyleHelper.pickerDialogTheme(context), { ... })
    text = re.sub(
        r"DatePickerDialog\(\s*context,\s*\{",
        lambda m: m.group(0).replace("context,", "context, UiStyleHelper.pickerDialogTheme(context),", 1),
        text,
    )
    text = re.sub(
        r"TimePickerDialog\(\s*context,\s*\{",
        lambda m: m.group(0).replace("context,", "context, UiStyleHelper.pickerDialogTheme(context),", 1),
        text,
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.name}: DatePickerDialog/TimePickerDialog seuraavat sovelluksen teemaa")
        return True
    print(f"  [OK - jo sovellettu] {path.name}")
    return False


# 5. NativeRequestsView.kt (otsikon koko 21f -> 20f + mahdolliset pickerit jos ei eriytetty)
def patch_native_requests_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_title = """        txtTitle = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            setTypeface(null, Typeface.BOLD)
        }"""
    new_title = """        txtTitle = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTypeface(null, Typeface.BOLD)
        }"""
    if old_title in text:
        text = text.replace(old_title, new_title, 1)

    text = re.sub(
        r"DatePickerDialog\(\s*context,\s*\{",
        lambda m: m.group(0).replace("context,", "context, UiStyleHelper.pickerDialogTheme(context),", 1),
        text,
    )
    text = re.sub(
        r"TimePickerDialog\(\s*context,\s*\{",
        lambda m: m.group(0).replace("context,", "context, UiStyleHelper.pickerDialogTheme(context),", 1),
        text,
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsView.kt: pääotsikko 20sp + valitsimien teema")
        return True
    print("  [OK - jo sovellettu] NativeRequestsView.kt")
    return False


# 6. SettingsDialogHelper.kt (korvaa vakio-Spinner bottom sheet -kalenterivalitsimella)
def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = ensure_import_exact(text, "import android.text.TextUtils")

    old_spinner_decl = """        calDetailsContainer.addView(createLabel(if (en) "Target calendar" else "Kohdekalenteri"))
        val spinnerCalendar = Spinner(context).apply { styleSpinner(this) }
        spinnerCalendar.adapter = createDarkAdapter(listOf(if (en) "Loading calendars…" else "Haetaan kalentereita…"))
        calDetailsContainer.addView(spinnerCalendar)"""

    new_picker_decl = """        calDetailsContainer.addView(createLabel(if (en) "Target calendar" else "Kohdekalenteri"))
        var availableCalendars: List<CalendarOption> = emptyList()
        var selectedCalendarOption: CalendarOption? = null
        val btnCalendarPicker = Button(context).apply {
            text = if (en) "Loading calendars…" else "Haetaan kalentereita…"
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
                    text = if (en) "SELECT TARGET CALENDAR" else "VALITSE KOHDEKALENTERI"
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
                            text = opt.toString()
                            setTextColor(primaryTextColor)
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
        )"""

    if "val btnCalendarPicker = Button(context)" not in text and old_spinner_decl in text:
        text = text.replace(old_spinner_decl, new_picker_decl, 1)

    # Fix inner button text reference inside optBtn setOnClickListener -> btnCalendarPicker.text / setTextColor
    text = text.replace(
        """                            selectedCalendarOption = opt
                            text = opt.toString()
                            setTextColor(primaryTextColor)
                            calSheet.dismiss()""",
        """                            selectedCalendarOption = opt
                            btnCalendarPicker.text = opt.toString()
                            btnCalendarPicker.setTextColor(primaryTextColor)
                            calSheet.dismiss()""",
        1,
    )

    text = text.replace(
        "            val selCal = if (asyncInitCompleted) spinnerCalendar.selectedItem as? CalendarOption else null",
        "            val selCal = if (asyncInitCompleted) selectedCalendarOption else null",
        1,
    )

    old_async_cals = """            if (cals.isNotEmpty()) {
                spinnerCalendar.adapter = createDarkAdapter(cals)
                val savedCalId = prefs.getLong("calendar_id", -1L)
                val idx = cals.indexOfFirst { it.id == savedCalId }
                val targetIdx = if (idx >= 0) idx else 0
                initialSelectedCalId = cals[targetIdx].id
                spinnerCalendar.setSelection(targetIdx)
            } else {
                val hasCalPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
                val emptyLabel = if (hasCalPerm) {
                    if (en) "No writable calendars" else "Ei kirjoitettavia kalentereita"
                } else {
                    if (en) "Calendar permission requested on save" else "Kalenterilupa pyydetään tallennettaessa"
                }
                spinnerCalendar.adapter = createDarkAdapter(listOf(emptyLabel))
            }"""

    new_async_cals = """            availableCalendars = cals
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
                    if (en) "No writable calendars" else "Ei kirjoitettavia kalentereita"
                } else {
                    if (en) "Calendar permission requested on save" else "Kalenterilupa pyydetään tallennettaessa"
                }
                btnCalendarPicker.text = emptyLabel
                btnCalendarPicker.setTextColor(mutedTextColor)
                btnCalendarPicker.isEnabled = false
            }"""

    if "availableCalendars = cals" not in text and old_async_cals in text:
        text = text.replace(old_async_cals, new_async_cals, 1)

    text = text.replace(
        "            val selectedCal = spinnerCalendar.selectedItem as? CalendarOption",
        "            val selectedCal = selectedCalendarOption",
        1,
    )

    # Remove now-unused local styleSpinner & createDarkAdapter delegates/definitions if present
    text = text.replace("        fun styleSpinner(spinner: Spinner) = ui.styleSpinner(spinner)\n", "")
    text = text.replace("        fun createDarkAdapter(items: List<Any>): ArrayAdapter<Any> = ui.createDarkAdapter(items)\n", "")
    text = text.replace(
        """        fun styleSpinner(spinner: Spinner) {
            spinner.background = makeCardBg(themeCardAltHex, themeBorderHex, 12)
            spinner.setPadding(dp(8), dp(6), dp(8), dp(6))
        }

""",
        "",
    )
    text = text.replace(
        """        fun createDarkAdapter(items: List<Any>): ArrayAdapter<Any> {
            return object : ArrayAdapter<Any>(context, android.R.layout.simple_spinner_item, items) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val tv = super.getView(position, convertView, parent) as TextView
                    tv.setTextColor(primaryTextColor)
                    tv.textSize = 14f
                    return tv
                }

                override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val tv = super.getDropDownView(position, convertView, parent) as TextView
                    tv.setBackgroundColor(cardColor)
                    tv.setTextColor(primaryTextColor)
                    tv.setPadding(dp(14), dp(12), dp(14), dp(12))
                    tv.textSize = 14f
                    return tv
                }
            }
        }

""",
        "",
    )

    text = remove_unused_imports(
        text,
        [
            "import android.widget.ArrayAdapter",
            "import android.widget.Spinner",
        ],
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper.kt: kalenterivalitsin vaihdettu bottom sheet -valitsimeen")
        return True
    print("  [OK - jo sovellettu] SettingsDialogHelper.kt")
    return False


# 7. NativeShiftsView.kt (kalenteriruudukon solutekstien fonttiskaalauksen rajoitus)
def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # Restrict fontScale inside renderCalendarGrid() for compact 7-column cells (<= 11.5f)
    anchor_start = "    private fun renderCalendarGrid() {"
    anchor_end = "        // Kaksiosainen kuukausikooste + SOTE-TES lisälaskenta napautukselle"
    if anchor_start in text and anchor_end in text:
        s_idx = text.index(anchor_start)
        e_idx = text.index(anchor_end)
        grid_part = text[s_idx:e_idx]
        grid_new = re.sub(
            r"setTextSize\(TypedValue\.COMPLEX_UNIT_SP,\s*(8\.0|8|8\.5|9\.5|10|10\.0|10\.5|11|11\.0|11\.5)f\)",
            r"UiStyleHelper.applyCappedTextSize(this, \1f)",
            grid_part,
        )
        if grid_new != grid_part:
            text = text[:s_idx] + grid_new + text[e_idx:]

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt: rajoitettu kalenteriruudukon solutekstien fonttiskaalaus (max 1.15x)")
        return True
    print("  [OK - jo sovellettu] NativeShiftsView.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    tasks = [
        (pkg / "UiStyleHelper.kt", patch_ui_style_helper),
        (root / "app/src/main/res/layout/activity_main.xml", patch_activity_main_xml),
        (pkg / "MainActivity.kt", patch_main_activity),
        (pkg / "NativeRequestsView.kt", patch_native_requests_view),
        (pkg / "NativeStampFormSheet.kt", patch_picker_dialogs_in_file),
        (pkg / "CalendarChangeTracker.kt", patch_picker_dialogs_in_file),
        (pkg / "SettingsDialogHelper.kt", patch_settings_dialog_helper),
        (pkg / "NativeShiftsView.kt", patch_native_shifts_view),
    ]
    if (pkg / "NativeRequestsFormSheet.kt").exists():
        tasks.append((pkg / "NativeRequestsFormSheet.kt", patch_picker_dialogs_in_file))

    for fpath, fn in tasks:
        if fpath.exists():
            print(f"Käsitellään: {fpath.relative_to(root)}")
            if fn(fpath):
                changed += 1
        else:
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fpath}")
            return 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
