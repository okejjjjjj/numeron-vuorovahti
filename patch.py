#!/usr/bin/env python3
# Numeron Vuorovahti - YearlyReportHelper: `renderYear`-korjaus, dynaaminen korkeus, vierityssuoja & vuosiselauksen rajoitus (patch.py)
#
# YearlyReportHelper.kt:
# 1. Korjaa käännösvirheen `Unresolved reference: renderYear` `bindReport()`-funktiossa
#    (`var refreshYear: (() -> Unit)? = null` -> `refreshYear?.invoke()` -> `refreshYear = { renderYear() }`).
# 2. Korvaa kiinteän `dp(320)` ScrollView-korkeuden dynaamisesti mukautuvalla `ScrollView`:lla
#    (`WRAP_CONTENT`, maksimikorkeus 62 % näytön korkeudesta).
# 3. Estää kortin sulkeutumisen ylöspäin selatessa (`wrapInScrollView = false`, `dragHeaderExtraPx = dp(64)`,
#    `canChildScrollUp = { scroll.scrollY > 0 || scroll.canScrollVertically(-1) }`).
# 4. Rajoittaa vuosiselauksen: ei tulevia vuosia kuluvasta vuodesta eteenpäin, ja taaksepäin vain
#    vuosiin, joilta löytyy paikallista dataa (`resolveAvailableYears`).
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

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


AVAILABLE_YEARS_HELPER = r'''    private val MONTH_CACHE_YEAR_REGEX = Regex("^vv_month_(\\d{4})_")

    private fun resolveAvailableYears(context: Context, maxYear: Int): List<Int> {
        val years = HashSet<Int>()
        years.add(maxYear)
        if (DemoModeHelper.isDemoEnabled(context)) {
            DemoModeHelper.generateDemoWorkShifts(context).forEach { sh ->
                val y = sh.start.year
                if (y <= maxYear) years.add(y)
            }
        } else {
            try {
                context.applicationContext.cacheDir?.listFiles()?.forEach { f ->
                    if (!f.isFile || f.length() <= 32L) return@forEach
                    val m = MONTH_CACHE_YEAR_REGEX.find(f.name) ?: return@forEach
                    val y = m.groupValues[1].toIntOrNull() ?: return@forEach
                    if (y <= maxYear) years.add(y)
                }
            } catch (_: Exception) {
            }
            CalendarSyncHelper.loadCachedShifts(context)?.forEach { sh ->
                val y = sh.start.year
                if (y <= maxYear) years.add(y)
            }
        }
        return years.sorted()
    }
'''


def patch_yearly_report_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Insert resolveAvailableYears helper before `fun showDialog(`
    if "private fun resolveAvailableYears(" not in text:
        show_anchor = "    fun showDialog(context: Context, initialYear: Int = LocalDate.now().year) {"
        if show_anchor not in text:
            print("  [VIRHE] showDialog-ankkuria ei löytynyt: YearlyReportHelper.kt")
            return False
        text = text.replace(show_anchor, AVAILABLE_YEARS_HELPER + "\n" + show_anchor, 1)

    # 2. Clamp selectedYear to currentYear and declare availableYears
    old_sel = "        var selectedYear = initialYear"
    if old_sel in text and "var availableYears =" not in text:
        new_sel = (
            "        val currentYear = LocalDate.now().year\n"
            "        var selectedYear = initialYear.coerceAtMost(currentYear)\n"
            "        var availableYears = listOf(selectedYear)"
        )
        text = text.replace(old_sel, new_sel, 1)

    # 3. Dynamic ScrollView height + BottomSheet scroll-dismiss guard
    old_scroll_and_dialog = """        val scroll = ScrollView(context).apply {
            addView(contentHost)
        }

        val dialog = UiStyleHelper.createBottomSheetDialog(context, root)"""

    new_scroll_and_dialog = """        val maxScrollH = (context.resources.displayMetrics.heightPixels * 0.62f)
            .toInt()
            .coerceAtLeast(dp(320))
        val scroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val cappedHSpec = MeasureSpec.makeMeasureSpec(maxScrollH, MeasureSpec.AT_MOST)
                super.onMeasure(widthMeasureSpec, cappedHSpec)
            }
        }.apply {
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(contentHost)
        }

        val dialog = UiStyleHelper.createBottomSheetDialog(
            context = context,
            contentView = root,
            wrapInScrollView = false,
            dragHeaderExtraPx = dp(64),
            canChildScrollUp = { scroll.scrollY > 0 || scroll.canScrollVertically(-1) }
        )"""

    if old_scroll_and_dialog in text:
        text = text.replace(old_scroll_and_dialog, new_scroll_and_dialog, 1)

    old_add_scroll = "        root.addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, dp(320)))"
    new_add_scroll = "        root.addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))"
    if old_add_scroll in text:
        text = text.replace(old_add_scroll, new_add_scroll, 1)

    # 4. Fix forward reference to local function `renderYear()` inside `bindReport()`
    if "var refreshYear: (() -> Unit)? = null" not in text:
        bind_anchor = "        fun bindReport(report: YearlyReportData) {"
        if bind_anchor not in text:
            print("  [VIRHE] bindReport-ankkuria ei löytynyt: YearlyReportHelper.kt")
            return False
        text = text.replace(
            bind_anchor,
            "        var refreshYear: (() -> Unit)? = null\n\n" + bind_anchor,
            1,
        )

    old_callback = """                            showUnitCommuteDialog(context, u.unitName, oneWayKm, otherUnits) {
                                renderYear()
                            }"""
    new_callback = """                            showUnitCommuteDialog(context, u.unitName, oneWayKm, otherUnits) {
                                refreshYear?.invoke()
                            }"""
    if old_callback in text:
        text = text.replace(old_callback, new_callback, 1)

    # 5. Replace btnPrev / btnNext with guarded navigation + updateYearNavButtons()
    old_nav = """        val btnPrev = Button(context).apply {
            text = "◀"
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                selectedYear--
                renderYear()
            }
        }
        val btnNext = Button(context).apply {
            text = "▶"
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                selectedYear++
                renderYear()
            }
        }"""

    new_nav = """        lateinit var btnPrev: Button
        lateinit var btnNext: Button

        fun updateYearNavButtons() {
            val canPrev = availableYears.any { it < selectedYear }
            val canNext = selectedYear < currentYear && availableYears.any { it > selectedYear && it <= currentYear }
            btnPrev.isEnabled = canPrev
            btnPrev.alpha = if (canPrev) 1f else 0.32f
            btnNext.isEnabled = canNext
            btnNext.alpha = if (canNext) 1f else 0.32f
        }

        btnPrev = Button(context).apply {
            text = "◀"
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
            isEnabled = false
            alpha = 0.32f
            setOnClickListener {
                val prevYear = availableYears.lastOrNull { it < selectedYear } ?: return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                selectedYear = prevYear
                updateYearNavButtons()
                renderYear()
            }
        }
        btnNext = Button(context).apply {
            text = "▶"
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = UiStyleHelper.rippleHairlineBg(context, btnBg, 10f)
            isEnabled = false
            alpha = 0.32f
            setOnClickListener {
                val nextYear = availableYears.firstOrNull { it > selectedYear && it <= currentYear } ?: return@setOnClickListener
                UiStyleHelper.performTickHaptic(it)
                selectedYear = nextYear
                updateYearNavButtons()
                renderYear()
            }
        }"""

    if old_nav in text:
        text = text.replace(old_nav, new_nav, 1)

    # 6. Wire refreshYear + updateYearNavButtons + async availableYears load before dialog.show()
    if "resolveAvailableYears(appCtx, currentYear)" not in text:
        old_open_with_refresh = "        refreshYear = { renderYear() }\n        dialog.show()\n        renderYear()"
        old_open_plain = "        dialog.show()\n        renderYear()"
        new_open = """        refreshYear = { renderYear() }
        updateYearNavButtons()
        dialog.show()
        renderYear()
        AppCoroutines.launchIo {
            val years = resolveAvailableYears(appCtx, currentYear)
            withContext(Dispatchers.Main) {
                val hostAct = context as? Activity
                if (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed)) return@withContext
                if (dialog.isShowing) {
                    availableYears = years
                    updateYearNavButtons()
                }
            }
        }"""
        if old_open_with_refresh in text:
            text = text.replace(old_open_with_refresh, new_open, 1)
        elif old_open_plain in text:
            text = text.replace(old_open_plain, new_open, 1)
        else:
            print("  [VIRHE] dialog.show()/renderYear()-ankkuria ei löytynyt: YearlyReportHelper.kt")
            return False

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyReportHelper.kt")
        return True
    print("  [OK - jo sovellettu] YearlyReportHelper.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    target = root / "app/src/main/java/fi/numeron/vuorovahti/YearlyReportHelper.kt"
    if not target.exists():
        print("[VIRHE] Tiedostoa ei löytynyt: YearlyReportHelper.kt")
        return 1

    changed = 1 if patch_yearly_report_helper(target) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
