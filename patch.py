#!/usr/bin/env python3
# Numeron Vuorovahti - Idempotentti patch.py
# - Uudistaa Vuorot-kalenterin yläosan yhden rivin otsikkopalkiksi (Joulukuu 2026 ▾ + Lista, Haku, ⋯)
# - Yhdistää peräkkäiset lomapäivät vuorohaussa yhdeksi merkinnäksi (esim. "La 20.2. – Ke 24.2. / Vuosiloma")
# - Siistii "Vuosiloma, ennalta tiedetty" -> "Vuosiloma" näkymissä ja haussa
# - Rajaa vapaiden viikonloppujen haun vain 3 viikon listoihin, joilla on vähintään yksi työvuoro
# - Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa sen

import re
import sys
from pathlib import Path


IC_LIST_XML = """<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="18dp"
    android:height="18dp"
    android:viewportWidth="24"
    android:viewportHeight="24">
    <path
        android:fillColor="#FFFFFF"
        android:pathData="M4,10.5c-0.83,0 -1.5,0.67 -1.5,1.5s0.67,1.5 1.5,1.5 1.5,-0.67 1.5,-1.5 -0.67,-1.5 -1.5,-1.5zM4,4.5c-0.83,0 -1.5,0.67 -1.5,1.5S3.17,7.5 4,7.5 5.5,6.83 5.5,6 4.83,4.5 4,4.5zM4,16.5c-0.83,0 -1.5,0.68 -1.5,1.5s0.68,1.5 1.5,1.5 1.5,-0.68 1.5,-1.5 -0.67,-1.5 -1.5,-1.5zM7,19h14v-2H7v2zM7,13h14v-2H7v2zM7,5v2h14V5H7z" />
</vector>
"""

IC_MORE_XML = """<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="18dp"
    android:height="18dp"
    android:viewportWidth="24"
    android:viewportHeight="24">
    <path
        android:fillColor="#FFFFFF"
        android:pathData="M6,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2zM18,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2zM12,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z" />
</vector>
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


def find_drawable_dir() -> Path | None:
    for c in [Path("app/src/main/res/drawable"), Path("src/main/res/drawable")]:
        if c.exists() and c.is_dir():
            return c
    for p in Path(".").rglob("ic_search.xml"):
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


def ensure_drawables() -> int:
    changed = 0
    ddir = find_drawable_dir()
    if ddir is None:
        print("  [VAROITUS] drawable-kansiota ei löytynyt")
        return 0
    for name, xml in [("ic_list.xml", IC_LIST_XML), ("ic_more.xml", IC_MORE_XML)]:
        p = ddir / name
        if not p.exists() or p.read_text(encoding="utf-8") != xml:
            p.write_text(xml, encoding="utf-8", newline="\n")
            print(f"  [PÄIVITETTY] {p}")
            changed += 1
        else:
            print(f"  [OK - jo olemassa] {p}")
    return changed


def patch_numeron_parser(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    helper_anchor = "    private fun classifyDisplayAbsence(nameText: String): String {"
    helper_block = """    private fun normalizeDisplayAbsenceTitle(rawTitle: String): String {
        val trimmed = rawTitle.trim()
        return if (trimmed.startsWith("vuosiloma, ennalta tiedetty", ignoreCase = true)) {
            "Vuosiloma"
        } else {
            trimmed
        }
    }

    private fun classifyDisplayAbsence(nameText: String): String {"""

    if "private fun normalizeDisplayAbsenceTitle(" not in text and helper_anchor in text:
        text = text.replace(helper_anchor, helper_block, 1)

    old_month_title = '                val displayTitle = "$timePrefix$nameText"'
    new_month_title = '                val displayTitle = "$timePrefix${normalizeDisplayAbsenceTitle(nameText)}"'
    if old_month_title in text:
        text = text.replace(old_month_title, new_month_title, 1)

    old_list_title = '                    val displayTitle = "$timePrefix$rawTitle"'
    new_list_title = '                    val displayTitle = "$timePrefix${normalizeDisplayAbsenceTitle(rawTitle)}"'
    if old_list_title in text:
        text = text.replace(old_list_title, new_list_title, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronParser.kt: 'Vuosiloma, ennalta tiedetty' -> 'Vuosiloma' näkymissä")
        return True
    print("  [OK - jo sovellettu] NumeronParser.kt")
    return False


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Yhden rivin otsikkopalkin kentät
    old_fields = """    private val txtMonthTitle: TextView
    private val btnPrev: ImageButton
    private val btnNext: ImageButton
    private val btnToday: Button
    private val btnRefresh: ImageButton
    private val btnShare: Button
    private val btnList: Button
    private val btnSearch: ImageButton
    private val txtStatus: TextView"""

    new_fields = """    private val txtMonthTitle: TextView
    private val btnList: ImageButton
    private val btnSearch: ImageButton
    private val btnMore: ImageButton
    private var lastStatusText: String = "" """.rstrip()

    if "private val btnMore: ImageButton" not in text and old_fields in text:
        text = text.replace(old_fields, new_fields, 1)

    # 2. Yhden rivin otsikkopalkki init-lohkossa
    old_header_re = re.compile(
        r"        // Kehyksetön yläosa suoraan taustalle \(enemmän tilaa kalenterille\)[\s\S]*?        addView\(headerArea, LayoutParams\(LayoutParams\.MATCH_PARENT, LayoutParams\.WRAP_CONTENT\)\)"
    )
    new_header = """        // Yhden rivin selkeä otsikkopalkki (kuukausi vasemmalla, 3 toimintokuvaketta oikealla)
        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(10), dp(6))
        }

        txtMonthTitle = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(4), dp(6), dp(8), dp(6))
            compoundDrawablePadding = dp(5)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                showMonthJumpDialog()
            }
        }
        val titleWrap = FrameLayout(context).apply {
            addView(
                txtMonthTitle,
                FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.CENTER_VERTICAL)
            )
        }
        headerRow.addView(
            titleWrap,
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        )

        btnList = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setPadding(0, 0, 0, 0)
            contentDescription = "Viikkoluettelo"
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                val anchor = if (YearMonth.now() == displayedMonth) LocalDate.now() else displayedMonth.atDay(1)
                showSurroundingDaysListSheet(anchor)
            }
        }
        headerRow.addView(btnList, LayoutParams(dp(38), dp(38)))

        btnSearch = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setPadding(0, 0, 0, 0)
            contentDescription = "Etsi vuoroja ja vapaita"
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                showShiftSearchSheet()
            }
        }
        headerRow.addView(
            btnSearch,
            LayoutParams(dp(38), dp(38)).apply {
                marginStart = dp(8)
            }
        )

        btnMore = ImageButton(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setPadding(0, 0, 0, 0)
            contentDescription = "Lisää toimintoja"
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                showMoreActionsSheet()
            }
        }
        headerRow.addView(
            btnMore,
            LayoutParams(dp(38), dp(38)).apply {
                marginStart = dp(8)
            }
        )

        addView(headerRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))"""

    if "showMoreActionsSheet()" not in text and old_header_re.search(text):
        text = old_header_re.sub(new_header, text, count=1)

    # 3. applyThemeColors päivitys uudelle otsikkopalkille
    old_theme_hdr = """        btnPrev.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_left, accent))
        btnPrev.background = UiStyleHelper.rippleHairlineBg(context, chipBg, 99f, strokeHex = null)
        btnNext.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_right, accent))
        btnNext.background = UiStyleHelper.rippleHairlineBg(context, chipBg, 99f, strokeHex = null)
        txtMonthTitle.setTextColor(primaryColor)
        txtMonthTitle.setCompoundDrawables(
            null,
            null,
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, accent, 18),
            null
        )
        txtMonthTitle.background = UiStyleHelper.rippleTransparentBg(context, 12f)

        btnToday.setTextColor(softColor)
        btnToday.background = UiStyleHelper.rippleHairlineBg(context, chipBg, 99f, strokeHex = null)
        btnRefresh.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_refresh, accent))
        btnRefresh.background = UiStyleHelper.rippleHairlineBg(context, chipBg, 99f, strokeHex = null)
        btnShare.setTextColor(softColor)
        btnShare.setCompoundDrawables(
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_share, muted, 14),
            null,
            null,
            null
        )
        btnShare.background = UiStyleHelper.rippleHairlineBg(context, chipBg, 99f, strokeHex = null)
        btnList.setTextColor(softColor)
        btnList.background = UiStyleHelper.rippleHairlineBg(context, chipBg, 99f, strokeHex = null)
        btnSearch.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_search, secondary))
        btnSearch.background = UiStyleHelper.rippleHairlineBg(context, chipBg, 99f, strokeHex = null)
        txtStatus.setTextColor(mutedColor)"""

    new_theme_hdr = """        txtMonthTitle.setTextColor(primaryColor)
        txtMonthTitle.setCompoundDrawables(
            null,
            null,
            UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_down, accent, 18),
            null
        )
        txtMonthTitle.background = UiStyleHelper.rippleTransparentBg(context, 12f)

        btnList.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_list, secondary))
        btnList.background = UiStyleHelper.rippleHairlineBg(context, chipBg, 99f, strokeHex = null)
        btnSearch.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_search, secondary))
        btnSearch.background = UiStyleHelper.rippleHairlineBg(context, chipBg, 99f, strokeHex = null)
        btnMore.setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_more, secondary))
        btnMore.background = UiStyleHelper.rippleHairlineBg(context, chipBg, 99f, strokeHex = null)"""

    if old_theme_hdr in text:
        text = text.replace(old_theme_hdr, new_theme_hdr, 1)

    text = text.replace(
        """        val soft = UiStyleHelper.textSoftHex(context)
        val muted = UiStyleHelper.textMutedHex(context)
        val secondary = UiStyleHelper.textSecondaryHex(context)

        val primaryColor = Color.parseColor(primary)
        val softColor = Color.parseColor(soft)
        val mutedColor = Color.parseColor(muted)""",
        """        val muted = UiStyleHelper.textMutedHex(context)
        val secondary = UiStyleHelper.textSecondaryHex(context)

        val primaryColor = Color.parseColor(primary)
        val mutedColor = Color.parseColor(muted)""",
    )

    # 4. updateLocalizedLabels päivitys
    old_loc = """    private fun updateLocalizedLabels() {
        val en = DemoModeHelper.isEnglish(context)
        val monthName = (if (en) EN_MONTHS else FI_MONTHS)[displayedMonth.monthValue - 1]
        txtMonthTitle.text = "$monthName ${displayedMonth.year}"
        btnToday.text = if (en) "Today" else "Tänään"
        btnShare.text = if (en) "Share" else "Jaa"
        txtSummaryHint.text = if (en) "Allowances" else "Lisät"
        btnList.text = if (en) "List" else "Lista"
    }"""

    new_loc = """    private fun updateLocalizedLabels() {
        val en = DemoModeHelper.isEnglish(context)
        val monthName = (if (en) EN_MONTHS else FI_MONTHS)[displayedMonth.monthValue - 1]
        txtMonthTitle.text = "$monthName ${displayedMonth.year}"
        txtSummaryHint.text = if (en) "Allowances" else "Lisät"
        btnList.contentDescription = if (en) "Weekly list" else "Viikkoluettelo"
        btnSearch.contentDescription = if (en) "Search shifts and free weekends" else "Etsi vuoroja ja vapaita"
        btnMore.contentDescription = if (en) "More actions" else "Lisää toimintoja"
    }"""

    if old_loc in text:
        text = text.replace(old_loc, new_loc, 1)

    # 5. Korvaa txtStatus.text = -> lastStatusText =
    text = text.replace("txtStatus.text =", "lastStatusText =")

    # 6. Lisää showMoreActionsSheet() openShareMenu()-metodin yhteyteen
    more_sheet_anchor = "    private fun openShareMenu() {"
    more_sheet_fn = """    private fun showMoreActionsSheet() {
        val en = DemoModeHelper.isEnglish(context)
        val altBg = UiStyleHelper.cardAltHex(context)
        val accentHex = UiStyleHelper.accentHex(context)
        val primaryColor = Color.parseColor(UiStyleHelper.textPrimaryHex(context))
        val mutedColor = Color.parseColor(UiStyleHelper.textMutedHex(context))

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(6))
        }

        root.addView(
            TextView(context).apply {
                text = if (en) "CALENDAR ACTIONS" else "KALENTERIN TOIMINNOT"
                setTextColor(Color.parseColor(accentHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.06f
            }
        )

        if (lastStatusText.isNotBlank()) {
            root.addView(
                TextView(context).apply {
                    text = lastStatusText
                    setTextColor(mutedColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setPadding(0, dp(3), 0, dp(12))
                    UiStyleHelper.applyTabularNums(this)
                }
            )
        } else {
            root.addView(View(context), LayoutParams(1, dp(10)))
        }

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)

        fun addActionRow(label: String, iconRes: Int?, iconTintHex: String, onClick: () -> Unit) {
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiStyleHelper.rippleHairlineBg(context, altBg, 12f, strokeHex = null)
                setPadding(dp(14), dp(12), dp(12), dp(12))
                setOnClickListener {
                    UiStyleHelper.performTickHaptic(it)
                    dialog.dismiss()
                    onClick()
                }
            }
            if (iconRes != null) {
                row.addView(
                    ImageView(context).apply {
                        setImageDrawable(UiStyleHelper.tintedIconDrawable(context, iconRes, iconTintHex, 18))
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                    },
                    LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(12) }
                )
            }
            row.addView(
                TextView(context).apply {
                    text = label
                    setTextColor(primaryColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    setTypeface(null, Typeface.BOLD)
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            )
            row.addView(
                ImageView(context).apply {
                    setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, UiStyleHelper.textMutedHex(context)))
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                },
                LayoutParams(dp(16), dp(16))
            )
            root.addView(
                row,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
            )
        }

        if (!isOnCurrentMonth()) {
            addActionRow(
                label = if (en) "Jump to today" else "Siirry tähän kuukauteen",
                iconRes = R.drawable.ic_nav_shifts,
                iconTintHex = accentHex
            ) {
                jumpToCurrentMonth()
            }
        }

        addActionRow(
            label = if (en) "Refresh month" else "Päivitä kuukausi",
            iconRes = R.drawable.ic_refresh,
            iconTintHex = accentHex
        ) {
            loadMonth(forceNetwork = true, fromSwipe = false)
        }

        addActionRow(
            label = if (en) "Share shifts" else "Jaa työvuorot",
            iconRes = R.drawable.ic_share,
            iconTintHex = UiStyleHelper.textSecondaryHex(context)
        ) {
            openShareMenu()
        }

        root.addView(
            createDialogCloseButton(en) { dialog.dismiss() },
            LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(2) }
        )
        dialog.show()
    }

    private fun openShareMenu() {"""

    if "private fun showMoreActionsSheet()" not in text and more_sheet_anchor in text:
        text = text.replace(more_sheet_anchor, more_sheet_fn, 1)

    # 7. Vuorojen haku:
    #    - Vapaat viikonloput vain 3 viikon listoista, joilla on vähintään yksi työvuoro
    #    - Lomat yhdistettynä peräkkäisiksi jaksoiksi (esim. "La 20.2. – Ke 24.2." / "Vuosiloma")
    old_search_logic = """            if (selectedFilter == "FREE_WEEKENDS") {
                var sat = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
                while (!sat.isAfter(maxKnownDate) && rows.size < 10) {
                    val sun = sat.plusDays(1)
                    if (YearMonth.from(sat) in loadedYearMonths && YearMonth.from(sun) in loadedYearMonths) {
                        val satShifts = loadedDaysMap[sat]?.shifts.orEmpty()
                        val sunShifts = loadedDaysMap[sun]?.shifts.orEmpty()
                        if (satShifts.isEmpty() && sunShifts.isEmpty()) {
                            val wk = sat.get(WeekFields.ISO.weekOfWeekBasedYear())
                            val absNote = (loadedDaysMap[sat]?.absences.orEmpty() + loadedDaysMap[sun]?.absences.orEmpty())
                                .map { it.title }.distinct().joinToString(", ")
                            val sub = if (absNote.isNotEmpty()) {
                                (if (en) "Wk $wk • $absNote" else "Vko $wk • $absNote")
                            } else {
                                if (en) "Wk $wk • Sat & Sun off" else "Vko $wk • La & Su vapaana"
                            }
                            rows.add(SearchRow(sat, "${sat.format(FMT_SHORT_DATE)}–${sun.format(FMT_DATE_SINGLE)}", sub, "#22C55E"))
                        }
                    }
                    sat = sat.plusWeeks(1)
                }
            } else {
                val sortedDates = loadedDaysMap.keys.filter { !it.isBefore(today) }.sorted()
                for (d in sortedDates) {
                    if (rows.size >= 14) break
                    val day = loadedDaysMap[d] ?: continue
                    val dow = (if (en) EN_WEEKDAYS else FI_WEEKDAYS)[d.dayOfWeek.value - 1]
                    if (selectedFilter == "LEAVES") {
                        for (a in day.absences) {
                            rows.add(
                                SearchRow(
                                    d,
                                    "$dow ${d.format(FMT_DATE_SINGLE)}",
                                    a.title,
                                    if (a.kind == "sick") "#EF4444" else "#22C55E"
                                )
                            )
                        }
                    } else {
                        for (s in day.shifts) {
                            val kind = classifyShift(s)
                            if (kind.name == selectedFilter) {
                                val col = when (kind) {
                                    ShiftKind.NIGHT -> "#A855F7"
                                    ShiftKind.EVENING -> "#F59E0B"
                                    ShiftKind.MORNING -> "#22C55E"
                                }
                                val loc = s.location.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
                                rows.add(SearchRow(d, "$dow ${d.format(FMT_DATE_SINGLE)}", "${s.startText}–${s.endText}$loc", col))
                            }
                        }
                    }
                }
            }"""

    new_search_logic = """            fun cleanSearchAbsenceTitle(raw: String): String {
                val trimmed = raw.trim()
                return if (trimmed.startsWith("vuosiloma, ennalta tiedetty", ignoreCase = true)) {
                    "Vuosiloma"
                } else {
                    trimmed
                }
            }

            if (selectedFilter == "FREE_WEEKENDS") {
                val anchorMonday = resolvePeriodAnchorMonday()
                val scheduledPeriodIndices = HashSet<Long>()
                var maxScheduledPeriodEnd: LocalDate? = null
                for ((d, day) in loadedDaysMap) {
                    if (day.shifts.isNotEmpty()) {
                        val period = resolvePeriodRange(d, anchorMonday)
                        scheduledPeriodIndices.add(period.index)
                        if (maxScheduledPeriodEnd == null || period.end.isAfter(maxScheduledPeriodEnd)) {
                            maxScheduledPeriodEnd = period.end
                        }
                    }
                }
                val limitDate = maxScheduledPeriodEnd
                var sat = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
                while (limitDate != null && !sat.isAfter(limitDate) && !sat.isAfter(maxKnownDate) && rows.size < 10) {
                    val sun = sat.plusDays(1)
                    val periodIdx = resolvePeriodRange(sat, anchorMonday).index
                    if (periodIdx in scheduledPeriodIndices &&
                        YearMonth.from(sat) in loadedYearMonths &&
                        YearMonth.from(sun) in loadedYearMonths
                    ) {
                        val satShifts = loadedDaysMap[sat]?.shifts.orEmpty()
                        val sunShifts = loadedDaysMap[sun]?.shifts.orEmpty()
                        if (satShifts.isEmpty() && sunShifts.isEmpty()) {
                            val wk = sat.get(WeekFields.ISO.weekOfWeekBasedYear())
                            val absNote = (loadedDaysMap[sat]?.absences.orEmpty() + loadedDaysMap[sun]?.absences.orEmpty())
                                .map { cleanSearchAbsenceTitle(it.title) }
                                .distinct()
                                .joinToString(", ")
                            val sub = if (absNote.isNotEmpty()) {
                                (if (en) "Wk $wk • $absNote" else "Vko $wk • $absNote")
                            } else {
                                if (en) "Wk $wk • Sat & Sun off" else "Vko $wk • La & Su vapaana"
                            }
                            rows.add(SearchRow(sat, "${sat.format(FMT_SHORT_DATE)}–${sun.format(FMT_DATE_SINGLE)}", sub, "#22C55E"))
                        }
                    }
                    sat = sat.plusWeeks(1)
                }
            } else if (selectedFilter == "LEAVES") {
                val datesByKey = LinkedHashMap<Pair<String, String>, Pair<String, MutableSet<LocalDate>>>()
                for ((d, day) in loadedDaysMap) {
                    for (a in day.absences) {
                        val cleanTitle = cleanSearchAbsenceTitle(a.title)
                        val key = a.kind to cleanTitle.lowercase()
                        val entry = datesByKey.getOrPut(key) { cleanTitle to mutableSetOf() }
                        entry.second.add(d)
                    }
                }
                val spans = mutableListOf<Triple<LocalDate, LocalDate, Pair<String, String>>>()
                for ((key, pair) in datesByKey) {
                    val (displayTitle, dateSet) = pair
                    val sorted = dateSet.sorted()
                    if (sorted.isEmpty()) continue
                    var runStart = sorted[0]
                    var runEnd = sorted[0]
                    for (i in 1 until sorted.size) {
                        val cur = sorted[i]
                        if (cur == runEnd.plusDays(1)) {
                            runEnd = cur
                        } else {
                            if (!runEnd.isBefore(today)) {
                                spans.add(Triple(runStart, runEnd, displayTitle to key.first))
                            }
                            runStart = cur
                            runEnd = cur
                        }
                    }
                    if (!runEnd.isBefore(today)) {
                        spans.add(Triple(runStart, runEnd, displayTitle to key.first))
                    }
                }
                spans.sortBy { it.first }
                for ((sDate, eDate, info) in spans.take(14)) {
                    val (displayTitle, kind) = info
                    val dowStart = (if (en) EN_WEEKDAYS else FI_WEEKDAYS)[sDate.dayOfWeek.value - 1]
                    val dowEnd = (if (en) EN_WEEKDAYS else FI_WEEKDAYS)[eDate.dayOfWeek.value - 1]
                    val rangeTitle = if (sDate == eDate) {
                        "$dowStart ${sDate.format(FMT_DATE_SINGLE)}"
                    } else {
                        "$dowStart ${sDate.format(FMT_SHORT_DATE)} – $dowEnd ${eDate.format(FMT_SHORT_DATE)}"
                    }
                    val targetJump = if (sDate.isBefore(today)) today else sDate
                    rows.add(
                        SearchRow(
                            targetJump,
                            rangeTitle,
                            displayTitle,
                            if (kind == "sick") "#EF4444" else "#22C55E"
                        )
                    )
                }
            } else {
                val sortedDates = loadedDaysMap.keys.filter { !it.isBefore(today) }.sorted()
                for (d in sortedDates) {
                    if (rows.size >= 14) break
                    val day = loadedDaysMap[d] ?: continue
                    val dow = (if (en) EN_WEEKDAYS else FI_WEEKDAYS)[d.dayOfWeek.value - 1]
                    for (s in day.shifts) {
                        val kind = classifyShift(s)
                        if (kind.name == selectedFilter) {
                            val col = when (kind) {
                                ShiftKind.NIGHT -> "#A855F7"
                                ShiftKind.EVENING -> "#F59E0B"
                                ShiftKind.MORNING -> "#22C55E"
                            }
                            val loc = s.location.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
                            rows.add(SearchRow(d, "$dow ${d.format(FMT_DATE_SINGLE)}", "${s.startText}–${s.endText}$loc", col))
                        }
                    }
                }
            }"""

    if "fun cleanSearchAbsenceTitle(" not in text and old_search_logic in text:
        text = text.replace(old_search_logic, new_search_logic, 1)

    # 8. Lataa hakudataan myös edellinen kuukausi (-1L..5L), jotta kuluvan 3 viikon jakson aiemmat vuorot näkyvät
    old_search_load = """                if (DemoModeHelper.isDemoEnabled(context)) {
                    val demoShifts = DemoModeHelper.generateDemoWorkShifts(context)
                    for (mOff in 0L..5L) {
                        val ym = nowYm.plusMonths(mOff)
                        val data = NumeronApiClient.buildMonthDisplayFromCachedShifts(demoShifts, ym.year, ym.monthValue)
                        if (data != null) {
                            map.putAll(data.days)
                            monthsWithData.add(ym)
                        }
                    }
                } else {
                    val cachedShifts by lazy { CalendarSyncHelper.loadCachedShifts(context) }
                    for (mOff in 0L..5L) {
                        val ym = nowYm.plusMonths(mOff)
                        val mem = getMemoryMonth(ym)?.first
                        val disk = mem ?: NumeronApiClient.loadMonthDisplayCache(context, ym.year, ym.monthValue)
                        val data = disk ?: cachedShifts?.let {
                            NumeronApiClient.buildMonthDisplayFromCachedShifts(it, ym.year, ym.monthValue)
                        }
                        if (data != null) {
                            map.putAll(data.days)
                            if (disk != null || data.days.values.any { it.shifts.isNotEmpty() || it.absences.isNotEmpty() }) {
                                monthsWithData.add(ym)
                            }
                        }
                    }
                }
                // Rajataan vapaa-viikonloppuhaku vain oikeasti ladattuihin kuukausiin viimeisimpään merkintään asti
                val lastShiftDate = map.entries
                    .filter { it.value.shifts.isNotEmpty() || it.value.absences.isNotEmpty() }
                    .maxOfOrNull { it.key }
                    ?: nowYm.atEndOfMonth()
                val horizon = YearMonth.from(lastShiftDate).atEndOfMonth()"""

    new_search_load = """                if (DemoModeHelper.isDemoEnabled(context)) {
                    val demoShifts = DemoModeHelper.generateDemoWorkShifts(context)
                    for (mOff in -1L..5L) {
                        val ym = nowYm.plusMonths(mOff)
                        val data = NumeronApiClient.buildMonthDisplayFromCachedShifts(demoShifts, ym.year, ym.monthValue)
                        if (data != null) {
                            map.putAll(data.days)
                            monthsWithData.add(ym)
                        }
                    }
                } else {
                    val cachedShifts by lazy { CalendarSyncHelper.loadCachedShifts(context) }
                    for (mOff in -1L..5L) {
                        val ym = nowYm.plusMonths(mOff)
                        val mem = getMemoryMonth(ym)?.first
                        val disk = mem ?: NumeronApiClient.loadMonthDisplayCache(context, ym.year, ym.monthValue)
                        val data = disk ?: cachedShifts?.let {
                            NumeronApiClient.buildMonthDisplayFromCachedShifts(it, ym.year, ym.monthValue)
                        }
                        if (data != null) {
                            map.putAll(data.days)
                            if (disk != null || data.days.values.any { it.shifts.isNotEmpty() || it.absences.isNotEmpty() }) {
                                monthsWithData.add(ym)
                            }
                        }
                    }
                }
                // Rajataan vapaa-viikonloppuhaku viimeisimmän työvuoron sisältävän 3 viikon jakson loppuun
                val lastShiftDate = map.entries
                    .filter { it.value.shifts.isNotEmpty() }
                    .maxOfOrNull { it.key }
                    ?: nowYm.atEndOfMonth()
                val horizon = resolvePeriodRange(lastShiftDate, resolvePeriodAnchorMonday()).end"""

    if old_search_load in text:
        text = text.replace(old_search_load, new_search_load, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt: yhden rivin otsikkopalkki, yhdistetyt lomajaksot ja 3 viikon listan vkl-rajaus")
        return True
    print("  [OK - jo sovellettu] NativeShiftsView.kt")
    return False


def main() -> int:
    changed = 0
    changed += ensure_drawables()

    for fname, fn in [
        ("NumeronParser.kt", patch_numeron_parser),
        ("NativeShiftsView.kt", patch_native_shifts_view),
    ]:
        p = find_file(fname)
        if p is not None:
            print(f"Käsitellään: {p}")
            if fn(p):
                changed += 1
        else:
            print(f"  [VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1

    print(f"\nValmis! Muokattuja/luotuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
