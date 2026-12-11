#!/usr/bin/env python3
# Numeron Vuorovahti - Vuosikoosteen sulava vuodenvaihtosiirtymä (patch.py)
#
# Korjaa YearlyReportHelper.kt-tiedostossa vuosikoosteen vuodenvaihdon niin, ettei
# koko kortti enää romahda kasaan ja välähdä takaisin:
# 1. Lukitsee vieritysalueen korkeuden (`scroll.minimumHeight`) ensimmäisen raportin
#    latauduttua, jotta kortin ulkokehys pysyy vakaana vuosia selatessa.
# 2. Ei korvaa nykyistä raporttia tyhjällä spinnerillä vuotta vaihdettaessa (spinneri
#    näkyy vain kortin ensiavauksessa).
# 3. Välimuistittaa saman dialogin sisällä jo lasketut vuodet (`reportCache`), jolloin
#    vuosien välillä selaaminen on välitöntä (välimuisti nollautuu, jos käyttäjä muokkaa
#    työmatkoja/yksiköitä tai hakee puuttuvia kuukausia).
# 4. Lisää sulavan sivuliuku- ja häivytyssiirtymän sekä vuosiotsikkoon että sisältöön
#    (`◀` liukuu vasemmalta, `▶` oikealta; saman vuoden päivitys säilyttää vierityskohdan),
#    kunnioittaen järjestelmän `ANIMATOR_DURATION_SCALE`-asetusta.
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path


def find_repo_root() -> Path | None:
    for c in [Path("."), Path("numeron-vuorovahti-2-with-light-theme")]:
        if (c / "app/src/main/java/fi/numeron/vuorovahti/YearlyReportHelper.kt").is_file():
            return c
    for p in Path(".").rglob("YearlyReportHelper.kt"):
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


OLD_SCROLL_BLOCK = """        val scroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val cappedHSpec = MeasureSpec.makeMeasureSpec(maxScrollH, MeasureSpec.AT_MOST)
                super.onMeasure(widthMeasureSpec, cappedHSpec)
            }
        }.apply {
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(contentHost)
        }"""

NEW_SCROLL_BLOCK = """        val scroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val cappedHSpec = MeasureSpec.makeMeasureSpec(maxScrollH, MeasureSpec.AT_MOST)
                super.onMeasure(widthMeasureSpec, cappedHSpec)
            }
        }.apply {
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            clipChildren = true
            clipToPadding = true
            addView(contentHost)
        }"""

OLD_DISMISS_LINE = "        dialog.setOnDismissListener { yearFetchJob?.cancel() }"

NEW_DISMISS_BLOCK = """        val reportCache = HashMap<Int, YearlyReportData>()
        var lockedScrollMinH = 0
        val animationsEnabled = try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) > 0f
        } catch (_: Exception) {
            true
        }

        dialog.setOnDismissListener {
            yearFetchJob?.cancel()
            contentHost.animate().cancel()
            yearTitleTv.animate().cancel()
        }"""

OLD_RENDER_AND_NAV = """        fun renderYear() {
            yearFetchJob?.cancel()
            val targetYear = selectedYear
            val seq = ++loadSeq
            yearTitleTv.text = targetYear.toString()
            currentReport = null
            btnCsv.isEnabled = false
            btnCsv.alpha = 0.55f
            btnPdf.isEnabled = false
            btnPdf.alpha = 0.55f
            contentHost.removeAllViews()
            contentHost.addView(
                ProgressBar(context).apply {
                    isIndeterminate = true
                    indeterminateTintList = ColorStateList.valueOf(accentColor)
                    setPadding(0, dp(32), 0, dp(32))
                },
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
            )
            AppCoroutines.launchIo {
                val computed = computeReport(appCtx, targetYear)
                withContext(Dispatchers.Main) {
                    val hostAct = context as? Activity
                    if (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed)) return@withContext
                    if (dialog.isShowing && seq == loadSeq) {
                        bindReport(computed)
                    }
                }
            }
        }

        lateinit var btnPrev: Button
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

NEW_RENDER_AND_NAV = """        fun animateYearTitle(newYearText: String, slideDirection: Int) {
            yearTitleTv.animate().cancel()
            yearTitleTv.text = newYearText
            if (slideDirection == 0 || !animationsEnabled) {
                yearTitleTv.translationX = 0f
                yearTitleTv.alpha = 1f
                return
            }
            yearTitleTv.translationX = dp(14).toFloat() * slideDirection
            yearTitleTv.alpha = 0f
            yearTitleTv.animate()
                .translationX(0f)
                .alpha(1f)
                .setDuration(160L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }

        fun applyComputedReportWithTransition(
            computed: YearlyReportData,
            slideDirection: Int,
            hadVisibleReport: Boolean,
            seq: Int
        ) {
            if (!dialog.isShowing || seq != loadSeq) return
            contentHost.animate().cancel()

            fun lockScrollHeightAfterBind() {
                scroll.post {
                    if (!dialog.isShowing) return@post
                    val h = scroll.height.coerceAtMost(maxScrollH)
                    if (h > lockedScrollMinH) {
                        lockedScrollMinH = h
                        scroll.minimumHeight = lockedScrollMinH
                    }
                }
            }

            if (!animationsEnabled) {
                if (slideDirection != 0) scroll.scrollTo(0, 0)
                bindReport(computed)
                contentHost.translationX = 0f
                contentHost.alpha = 1f
                lockScrollHeightAfterBind()
                return
            }

            if (!hadVisibleReport) {
                scroll.scrollTo(0, 0)
                bindReport(computed)
                contentHost.translationX = 0f
                contentHost.alpha = 0f
                contentHost.animate()
                    .alpha(1f)
                    .setDuration(170L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
                lockScrollHeightAfterBind()
                return
            }

            if (slideDirection == 0) {
                val savedScrollY = scroll.scrollY
                bindReport(computed)
                scroll.post {
                    if (dialog.isShowing) scroll.scrollTo(0, savedScrollY)
                }
                contentHost.translationX = 0f
                contentHost.alpha = 0.72f
                contentHost.animate()
                    .alpha(1f)
                    .setDuration(140L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
                lockScrollHeightAfterBind()
                return
            }

            val outShift = -dp(24).toFloat() * slideDirection
            val inShift = dp(32).toFloat() * slideDirection
            contentHost.animate()
                .translationX(outShift)
                .alpha(0f)
                .setDuration(95L)
                .withEndAction {
                    if (!dialog.isShowing || seq != loadSeq) return@withEndAction
                    scroll.scrollTo(0, 0)
                    bindReport(computed)
                    contentHost.translationX = inShift
                    contentHost.alpha = 0f
                    contentHost.animate()
                        .translationX(0f)
                        .alpha(1f)
                        .setDuration(190L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                    lockScrollHeightAfterBind()
                }
                .start()
        }

        fun renderYear(slideDirection: Int = 0, forceRecompute: Boolean = false) {
            yearFetchJob?.cancel()
            val targetYear = selectedYear
            val seq = ++loadSeq
            val hadVisibleReport = currentReport != null && contentHost.childCount > 0

            if (scroll.height > lockedScrollMinH) {
                lockedScrollMinH = scroll.height.coerceAtMost(maxScrollH)
                scroll.minimumHeight = lockedScrollMinH
            }

            animateYearTitle(targetYear.toString(), slideDirection)

            val cached = if (!forceRecompute) reportCache[targetYear] else null
            if (cached != null) {
                applyComputedReportWithTransition(cached, slideDirection, hadVisibleReport, seq)
                return
            }

            if (!hadVisibleReport) {
                currentReport = null
                btnCsv.isEnabled = false
                btnCsv.alpha = 0.55f
                btnPdf.isEnabled = false
                btnPdf.alpha = 0.55f
                contentHost.removeAllViews()
                contentHost.addView(
                    ProgressBar(context).apply {
                        isIndeterminate = true
                        indeterminateTintList = ColorStateList.valueOf(accentColor)
                        setPadding(0, dp(32), 0, dp(32))
                    },
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                    }
                )
            } else {
                btnCsv.isEnabled = false
                btnCsv.alpha = 0.55f
                btnPdf.isEnabled = false
                btnPdf.alpha = 0.55f
                if (animationsEnabled && slideDirection != 0) {
                    contentHost.animate().cancel()
                    contentHost.animate()
                        .alpha(0.55f)
                        .setDuration(80L)
                        .start()
                }
            }

            AppCoroutines.launchIo {
                val computed = computeReport(appCtx, targetYear)
                withContext(Dispatchers.Main) {
                    val hostAct = context as? Activity
                    if (hostAct != null && (hostAct.isFinishing || hostAct.isDestroyed)) return@withContext
                    if (dialog.isShowing && seq == loadSeq) {
                        reportCache[targetYear] = computed
                        applyComputedReportWithTransition(computed, slideDirection, hadVisibleReport, seq)
                    }
                }
            }
        }

        lateinit var btnPrev: Button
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
                renderYear(slideDirection = -1)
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
                renderYear(slideDirection = 1)
            }
        }"""

OLD_REFRESH_LINE = "        refreshYear = { renderYear() }"
NEW_REFRESH_LINE = """        refreshYear = {
            reportCache.clear()
            renderYear(slideDirection = 0, forceRecompute = true)
        }"""


def patch_yearly_report_helper(path: Path) -> bool:
    if not path.exists():
        print("  [VIRHE] Tiedostoa ei löytynyt: YearlyReportHelper.kt")
        return False

    text, nl = read_text_keep_nl(path)
    orig = text

    if "fun applyComputedReportWithTransition(" in text and "val reportCache = HashMap<Int, YearlyReportData>()" in text:
        print("  [OK - jo sovellettu] YearlyReportHelper.kt")
        return False

    # 1. Tarvittavat importit
    anchor_imp = "import java.util.Locale\n"
    if anchor_imp not in text:
        print("  [VIRHE] import java.util.Locale -ankkuria ei löytynyt: YearlyReportHelper.kt")
        return False
    extra_imps = []
    if "import android.provider.Settings" not in text:
        extra_imps.append("import android.provider.Settings\n")
    if "import android.view.animation.DecelerateInterpolator" not in text:
        extra_imps.append("import android.view.animation.DecelerateInterpolator\n")
    if extra_imps:
        text = text.replace(anchor_imp, anchor_imp + "".join(extra_imps), 1)

    # 2. ScrollView clipChildren / clipToPadding
    if OLD_SCROLL_BLOCK not in text:
        print("  [VIRHE] ScrollView-ankkuria ei löytynyt: YearlyReportHelper.kt")
        return False
    text = text.replace(OLD_SCROLL_BLOCK, NEW_SCROLL_BLOCK, 1)

    # 3. Dismiss-kuuntelija + reportCache + lockedScrollMinH + animationsEnabled
    if OLD_DISMISS_LINE not in text:
        print("  [VIRHE] dialog.setOnDismissListener-ankkuria ei löytynyt: YearlyReportHelper.kt")
        return False
    text = text.replace(OLD_DISMISS_LINE, NEW_DISMISS_BLOCK, 1)

    # 4. renderYear + animoitu vuodenvaihto + btnPrev/btnNext
    if OLD_RENDER_AND_NAV not in text:
        print("  [VIRHE] renderYear / btnPrev / btnNext -ankkuria ei löytynyt: YearlyReportHelper.kt")
        return False
    text = text.replace(OLD_RENDER_AND_NAV, NEW_RENDER_AND_NAV, 1)

    # 5. refreshYear nollaa dialogin raporttivälimuistin ja päivittää ilman sivuliukua
    if OLD_REFRESH_LINE not in text:
        print("  [VIRHE] refreshYear-ankkuria ei löytynyt: YearlyReportHelper.kt")
        return False
    text = text.replace(OLD_REFRESH_LINE, NEW_REFRESH_LINE, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyReportHelper.kt")
        return True
    print("  [OK - jo sovellettu] YearlyReportHelper.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa tai YearlyReportHelper.kt-tiedostoa ei löytynyt.")
        return 1

    target = root / "app/src/main/java/fi/numeron/vuorovahti/YearlyReportHelper.kt"
    changed = 1 if patch_yearly_report_helper(target) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
