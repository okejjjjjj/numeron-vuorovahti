#!/usr/bin/env python3
# Numeron Vuorovahti - Käyttöliittymän kaunistus ja kalenterin rauhoittaminen (patch.py)
#
# Toteuttaa kaikki ehdotetut visuaaliset parannukset yhdessä idempotentissa patchissa:
#
# 1. Kalenterin rauhoittaminen (NativeShiftsGridRenderer.kt, SettingsCalendarTabBuilder.kt, UiStyleHelper.kt):
#    - Yksinkertaistaa päiväsolujen taustat (tänään, arkipyhä, hento viikonloppu, normaali);
#      menneet päivät himmennetään kevyellä sisällön läpinäkyvyydellä (alpha = 0.64f) ilman
#      erillistä harmaata solutaustaa (myös menneet yövuoropalkit himmenevät tasaisesti).
#    - Siivoaa päiväsolun ylärivin (päivänumero + mahdollinen mitali / lyhyt lepo -varoitus);
#      yhdistää Numeron-kommentin ja oman muistiinpanon yhdeksi pallukaksi ja siirtää sen
#      sekä kertakorvauspisteen alariviin toivetähden (✦) viereen.
#    - Poistaa vuoropalkkien tekstietuliitteet (↗, (!), +, ~) kellonaikojen edestä ja korvaa ne
#      siisteillä visuaalisilla merkeillä (`UiStyleHelper.decorateShiftBadgeDrawable`: korostusreuna
#      vieraalle yksikölle, 4 dp kulmapiste lisätylle/muutetulle/yhdistetylle vuorolle).
#    - Sävytetyt vuoropalkit (vasen 3 dp korostusraita + hento tausta) oletukseksi uusille/muuttamattomille
#      asetuksille sekä sama 3 dp korostusraita myös split-yövuoropalkkeihin.
#    - Tiivistää 3 viikon jakso-otsikkopalkin (periodBar) yhdeksi rauhalliseksi riviksi
#      (jakso + päiväväli vasemmalla, tiivis tunti-/saldopilleri oikealla; A/I/Y-erittely
#      löytyy edelleen napauttamalla avautuvasta jaksoyhteenvedosta).
#
# 2. Leimaussivu (NativeStampView.kt, NativeStampShiftLogic.kt, NativeStampAnnouncementsCard.kt):
#    - Selkeyttää korttihierarkiaa: kulmakorostus jää vain pääkorteille (todayCard & aktiivinen stampCard),
#      historia- ja tiedotekortit piirretään rauhallisella hairlineBg-pinnalla.
#    - Vahvistaa hero-kortin typografiaa (vuoroaika 27 sp, hengittävämpi välistys, 6 dp edistymispalkki).
#    - Päivittää viimeisimpien leimausten listan pystyaikajanaksi, jossa saman päivän IN/OUT-leimaukset
#      kytkeytyvät toisiinsa pystyviivalla ja suuntapisteellä (vihreä IN / punainen OUT).
#
# 3. Toiveet-sivu & yhtenäiset ikonit (NativeRequestsView.kt, ShiftSummaryCardsHelper.kt):
#    - Ryhmittelee toiveet kuukausittain väliotsikoiden alle (otsikossa osumaprosenttipilleri, kun
#      päätettyjä toiveita on).
#    - Korostaa avoimet (Odottaa) toiveet täydellä kontrastilla ja rauhoittaa päätettyjen korttien ilmettä,
#      sekä lisää yhtenäisen ic_chevron_small-nuoli-ikonin klikattaviin riveihin (myös ShiftSummaryCardsHelperissa).
#
# 4. Koko sovelluksen viimeistely (UiStyleHelper.kt, activity_main.xml, MainActivity.kt, bottom sheetit):
#    - Pehmentää reunaviivoja (borderHex, hairlineHex, gridDividerHex, weekendCellHex).
#    - Lisää alapalkkiin pehmeästi liukuvan pilleri-indikaattorin sekä lukemattoman tiedotteen pisteen
#      Leimaus-välilehden kulmaan.
#    - Lisää vierittyvien korttien yläreunan häivytyksen ja jakoviivan (`wrapScrollWithTopEdgeFade`)
#      Vuosikoosteeseen, Hall of Fameen, Viikkonäkymään ja Kehitysgalleriaan.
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


# =============================================================================
# 1. UiStyleHelper.kt
# =============================================================================

UI_NEW_HELPERS = """
    fun navIndicatorBg(context: Context): Drawable {
        val accent = parseColorCached(accentHex(context))
        val fillAlpha = if (isLight(context)) 32 else 40
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(context, 99f)
            setColor(ColorUtils.setAlphaComponent(accent, fillAlpha))
        }
    }

    fun decorateShiftBadgeDrawable(
        context: Context,
        baseDrawable: Drawable,
        radiusDp: Float = 6f,
        isOtherLoc: Boolean = false,
        isAdded: Boolean = false,
        isModified: Boolean = false,
        isBundled: Boolean = false
    ): Drawable {
        if (!isOtherLoc && !isAdded && !isModified && !isBundled) return baseDrawable
        val layers = ArrayList<Drawable>(3)
        layers.add(baseDrawable)
        if (isOtherLoc) {
            val r = dpF(context, radiusDp)
            val stroke = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = r
                setColor(Color.TRANSPARENT)
                setStroke(
                    dp(context, 2).coerceAtLeast(2),
                    parseColorCached(otherLocationStrokeHex(context))
                )
            }
            layers.add(stroke)
        }
        val dotColorHex = when {
            isAdded -> positiveAccentHex(context)
            isModified -> warningAccentHex(context)
            isBundled -> accentHex(context)
            else -> null
        }
        var dotLayerIdx = -1
        if (dotColorHex != null) {
            val dot = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(parseColorCached(dotColorHex))
                setStroke(1, parseColorCached(cardHex(context)))
            }
            dotLayerIdx = layers.size
            layers.add(dot)
        }
        val ld = LayerDrawable(layers.toTypedArray())
        if (dotLayerIdx >= 0) {
            val dotSize = dp(context, 5)
            val inset = dp(context, 2)
            ld.setLayerWidth(dotLayerIdx, dotSize)
            ld.setLayerHeight(dotLayerIdx, dotSize)
            ld.setLayerGravity(dotLayerIdx, Gravity.TOP or Gravity.END)
            ld.setLayerInsetTop(dotLayerIdx, inset)
            ld.setLayerInsetEnd(dotLayerIdx, inset)
        }
        return ld
    }

    fun wrapScrollWithTopEdgeFade(
        context: Context,
        scrollView: ScrollView,
        surfaceHex: String = cardHex(context)
    ): FrameLayout {
        val surfaceCol = parseColorCached(surfaceHex)
        val wrapper = FrameLayout(context)
        wrapper.addView(
            scrollView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        val fadeView = View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    ColorUtils.setAlphaComponent(surfaceCol, 225),
                    ColorUtils.setAlphaComponent(surfaceCol, 0)
                )
            )
            alpha = 0f
            isClickable = false
            isFocusable = false
        }
        val dividerView = View(context).apply {
            setBackgroundColor(parseColorCached(hairlineHex(context)))
            alpha = 0f
            isClickable = false
            isFocusable = false
        }
        wrapper.addView(
            fadeView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(context, 14),
                Gravity.TOP
            )
        )
        wrapper.addView(
            dividerView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                1,
                Gravity.TOP
            )
        )
        val fadeDistPx = dpF(context, 18f).coerceAtLeast(1f)
        scrollView.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            val a = (scrollY.toFloat() / fadeDistPx).coerceIn(0f, 1f)
            if (fadeView.alpha != a) {
                fadeView.alpha = a
                dividerView.alpha = a
            }
        }
        return wrapper
    }
"""


def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if (
        "fun decorateShiftBadgeDrawable(" in text
        and "fun wrapScrollWithTopEdgeFade(" in text
        and "fun navIndicatorBg(" in text
    ):
        print("  [OK - jo sovellettu] UiStyleHelper.kt")
        return False

    # 1. Varmista Settings-import areAnimationsEnabled:ia varten
    if "fun areAnimationsEnabled(context: Context): Boolean" not in text:
        if "import android.provider.Settings" not in text:
            text = text.replace("import android.content.Context\n", "import android.content.Context\nimport android.provider.Settings\n", 1)

    # 2. Oletuksena rauhallisemmat sävytetyt vuoropalkit
    text = text.replace(
        "            .getBoolean(PREF_TINTED_SHIFTS, false)",
        "            .getBoolean(PREF_TINTED_SHIFTS, true)",
        1,
    )

    # 3. Pehmeämmät reunaviivat ja viikonloppusävy
    text = text.replace(
        'fun borderHex(context: Context): String = pickSurface(context, "#B8C7D9", "#2B3B52", "#334763")',
        'fun borderHex(context: Context): String = pickSurface(context, "#CDD8E5", "#223044", "#293A50")',
        1,
    )
    text = text.replace(
        'fun hairlineHex(context: Context): String = pickSurface(context, "#280F172A", "#26FFFFFF", "#28FFFFFF")',
        'fun hairlineHex(context: Context): String = pickSurface(context, "#1C0F172A", "#1BFFFFFF", "#1EFFFFFF")',
        1,
    )
    text = text.replace(
        'fun gridDividerHex(context: Context): String = pickSurface(context, "#1A0F172A", "#1CFFFFFF", "#1EFFFFFF")',
        'fun gridDividerHex(context: Context): String = pickSurface(context, "#140F172A", "#15FFFFFF", "#17FFFFFF")',
        1,
    )
    text = text.replace(
        'fun weekendCellHex(context: Context): String = pickSurface(context, "#EDF4FF", "#070B11", "#111A27")',
        'fun weekendCellHex(context: Context): String = pickSurface(context, "#F3F7FD", "#060A10", "#101926")',
        1,
    )

    # 4. Lisää uudet apufunktiot ennen UiStyleHelper-objektin loppua
    a_end = "\n}\n\ninternal fun Context.dp("
    if a_end not in text:
        print("  [VIRHE] UiStyleHelper loppuankkuri puuttuu")
        return False

    extra_block = UI_NEW_HELPERS
    if "fun areAnimationsEnabled(context: Context): Boolean" not in text:
        extra_block += """
    fun areAnimationsEnabled(context: Context): Boolean {
        return try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) > 0f
        } catch (_: Exception) {
            true
        }
    }
"""
    text = text.replace(a_end, extra_block + a_end, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] UiStyleHelper.kt")
        return True
    return False


# =============================================================================
# 2. SettingsCalendarTabBuilder.kt (synkronoi sävytetyn tyylin oletus)
# =============================================================================

def patch_settings_calendar_tab(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    old = "val initialTintedShifts = prefs.getBoolean(UiStyleHelper.PREF_TINTED_SHIFTS, false)"
    new = "val initialTintedShifts = UiStyleHelper.isTintedShifts(context)"
    if new in text:
        print("  [OK - jo sovellettu] SettingsCalendarTabBuilder.kt")
        return False
    if old in text:
        text = text.replace(old, new, 1)
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsCalendarTabBuilder.kt")
        return True
    print("  [OK - ei tarvetta] SettingsCalendarTabBuilder.kt")
    return False


# =============================================================================
# 3. NativeShiftsGridRenderer.kt (kalenterin rauhoittaminen)
# =============================================================================

def patch_grid_renderer(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "UiStyleHelper.decorateShiftBadgeDrawable(" in text and "val hasNoteOrComment =" in text:
        print("  [OK - jo sovellettu] NativeShiftsGridRenderer.kt")
        return False

    if "import android.graphics.drawable.LayerDrawable" not in text:
        text = text.replace(
            "import android.graphics.drawable.GradientDrawable\n",
            "import android.graphics.drawable.GradientDrawable\nimport android.graphics.drawable.LayerDrawable\n",
            1,
        )

    # 3a. WeekOvernightSpan: lisää status-liput ja alphaFactor
    old_span_cls = """private data class WeekOvernightSpan(
    val startOffset: Int,
    val endOffset: Int,
    val startsAtMidpoint: Boolean,
    val endsAtMidpoint: Boolean,
    val label: String,
    val bgRgb: Int,
    val fgColor: Int,
    val isOtherLoc: Boolean,
    val hasCurrentMonthDay: Boolean
)"""
    new_span_cls = """private data class WeekOvernightSpan(
    val startOffset: Int,
    val endOffset: Int,
    val startsAtMidpoint: Boolean,
    val endsAtMidpoint: Boolean,
    val label: String,
    val bgRgb: Int,
    val fgColor: Int,
    val isOtherLoc: Boolean,
    val isAdded: Boolean,
    val isModified: Boolean,
    val isBundled: Boolean,
    val alphaFactor: Float
)"""
    if old_span_cls not in text:
        print("  [VIRHE] WeekOvernightSpan-ankkuri puuttuu: NativeShiftsGridRenderer.kt")
        return False
    text = text.replace(old_span_cls, new_span_cls, 1)

    # 3b. buildSplitOvernightDrawable: sävytettyyn split-yövuoroon myös vasen 3 dp korostusraita kun rL > 0f
    old_split = """    return GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadii = radii
        setColor(ColorUtils.setAlphaComponent(rgb, fillAlpha))
        setStroke(1, ColorUtils.setAlphaComponent(rgb, strokeAlpha))
    }"""
    new_split = """    val base = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadii = radii
        setColor(ColorUtils.setAlphaComponent(rgb, fillAlpha))
        setStroke(1, ColorUtils.setAlphaComponent(rgb, strokeAlpha))
    }
    if (rL <= 0f) return base
    val accent = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadii = floatArrayOf(rL, rL, 0f, 0f, 0f, 0f, rL, rL)
        setColor(rgb)
    }
    return LayerDrawable(arrayOf(base, accent)).apply {
        setLayerWidth(1, UiStyleHelper.dp(context, 3))
        setLayerGravity(1, Gravity.START or Gravity.FILL_VERTICAL)
    }"""
    if old_split in text:
        text = text.replace(old_split, new_split, 1)

    # 3c. Poista tarpeettomat pastCellHex / pastWeekendCellHex -muuttujat
    text = text.replace("    val pastWeekendCellHex = UiStyleHelper.pastWeekendCellHex(context)\n", "", 1)
    text = text.replace("    val pastCellHex = UiStyleHelper.pastCellHex(context)\n", "", 1)

    # 3d. Tiivistä 3 viikon jakso-otsikkopalkki (periodBar) yhdeksi rauhalliseksi riviksi
    old_pbar = """            if (pStats.shiftCount > 0) {
                val pHours = ScheduleShareHelper.formatHours(pStats.totalMinutes, en)
                val unitShort = DemoModeHelper.str(context, R.string.ui_9a72d734)
                val pBreakdown = formatShiftBreakdown(pStats.morningCount, pStats.eveningCount, pStats.nightCount)
                val pBreakdownSuffix = if (pBreakdown.isNotEmpty()) " • $pBreakdown" else ""

                val hTv = TextView(context).apply {
                    text = if (periodBalance != null) {
                        "${pStats.shiftCount} $unitShort$pBreakdownSuffix"
                    } else {
                        "${pStats.shiftCount} $unitShort • $pHours h$pBreakdownSuffix"
                    }
                    gravity = Gravity.END
                    setTextColor(if (isPeriodStartRow) textSoftColor else textMutedColor)
                    UiStyleHelper.applyCappedTextSize(this, 10f)
                    setTypeface(typeface, Typeface.BOLD)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    UiStyleHelper.applyTabularNums(this)
                }
                topLine.addView(
                    hTv,
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(6)
                    }
                )
            } else {
                val periodDeadline = ShiftDomainUtils.findRequestDeadlineForDate(context, periodStart)
                if (periodDeadline != null && !today.isAfter(periodDeadline.deadlineDate)) {
                    val dlShort = periodDeadline.deadlineDate.format(NativeShiftsView.FMT_SHORT_DATE)
                    val daysLeft = ChronoUnit.DAYS.between(today, periodDeadline.deadlineDate)
                    val dlLabel = DemoModeHelper.str(context, R.string.req_deadline_by_short, dlShort)
                    val dlColor = if (daysLeft <= 3L) {
                        UiStyleHelper.parseColorCached(UiStyleHelper.warningIconHex(context))
                    } else {
                        periodAccentColor
                    }
                    val dlTv = TextView(context).apply {
                        text = dlLabel
                        gravity = Gravity.END
                        setTextColor(dlColor)
                        UiStyleHelper.applyCappedTextSize(this, 10f)
                        setTypeface(typeface, Typeface.BOLD)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        UiStyleHelper.applyTabularNums(this)
                    }
                    topLine.addView(
                        dlTv,
                        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginStart = dp(6)
                        }
                    )
                }
            }
            periodContent.addView(topLine, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            if (periodBalance != null) {
                val balRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(2), 0, 0)
                }
                val planH = PeriodBalanceManager.formatHoursDecimal(periodBalance.plannedMinutes, en)
                val sickTag = if (periodBalance.creditedSickDays > 0) {
                    DemoModeHelper.str(context, R.string.grid_sick_credited_tag, periodBalance.creditedSickDays)
                } else {
                    ""
                }
                val origTv = TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.grid_plan_hours, planH) + sickTag
                    setTextColor(textMutedColor)
                    UiStyleHelper.applyCappedTextSize(this, 9.5f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    UiStyleHelper.applyTabularNums(this)
                }
                balRow.addView(origTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(6)
                })

                val signedStr = PeriodBalanceManager.formatSignedHours(context, periodBalance.diffMinutes)
                val balColor = when {
                    periodBalance.diffMinutes > 0 -> positiveTextColor
                    periodBalance.diffMinutes < 0 -> negativeTextColor
                    else -> textMutedColor
                }
                val balTv = TextView(context).apply {
                    text = DemoModeHelper.str(context, R.string.grid_balance_short, signedStr)
                    setTextColor(balColor)
                    UiStyleHelper.applyCappedTextSize(this, 10f)
                    setTypeface(typeface, Typeface.BOLD)
                    maxLines = 1
                    UiStyleHelper.applyTabularNums(this)
                }
                balRow.addView(balTv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
                periodContent.addView(balRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            }"""

    new_pbar = """            if (pStats.shiftCount > 0) {
                val pHours = ScheduleShareHelper.formatHours(pStats.totalMinutes, en)
                val rightBox = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.END or Gravity.CENTER_VERTICAL
                }
                val hoursTv = TextView(context).apply {
                    text = "$pHours h"
                    setTextColor(if (isPeriodStartRow) textSoftColor else textMutedColor)
                    UiStyleHelper.applyCappedTextSize(this, 10f)
                    setTypeface(typeface, Typeface.BOLD)
                    maxLines = 1
                    UiStyleHelper.applyTabularNums(this)
                }
                rightBox.addView(hoursTv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

                if (periodBalance != null) {
                    val signedStr = PeriodBalanceManager.formatSignedHours(context, periodBalance.diffMinutes)
                    val (pillBg, pillBd, pillFgColor) = when {
                        periodBalance.diffMinutes > 0 -> {
                            val (b, bd, _) = UiStyleHelper.positiveColors(context)
                            Triple(b, bd, positiveTextColor)
                        }
                        periodBalance.diffMinutes < 0 -> {
                            val (b, bd, _) = UiStyleHelper.negativeColors(context)
                            Triple(b, bd, negativeTextColor)
                        }
                        else -> Triple(cardAltHex, UiStyleHelper.hairlineHex(context), textMutedColor)
                    }
                    val balPill = TextView(context).apply {
                        text = signedStr
                        setTextColor(pillFgColor)
                        UiStyleHelper.applyCappedTextSize(this, 9.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        maxLines = 1
                        background = UiStyleHelper.hairlineBg(context, pillBg, 99f, pillBd)
                        setPadding(dp(6), dp(1), dp(6), dp(1))
                        UiStyleHelper.applyTabularNums(this)
                    }
                    rightBox.addView(
                        balPill,
                        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                            marginStart = dp(5)
                        }
                    )
                }
                topLine.addView(
                    rightBox,
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(6)
                    }
                )
            } else {
                val periodDeadline = ShiftDomainUtils.findRequestDeadlineForDate(context, periodStart)
                if (periodDeadline != null && !today.isAfter(periodDeadline.deadlineDate)) {
                    val dlShort = periodDeadline.deadlineDate.format(NativeShiftsView.FMT_SHORT_DATE)
                    val daysLeft = ChronoUnit.DAYS.between(today, periodDeadline.deadlineDate)
                    val dlLabel = DemoModeHelper.str(context, R.string.req_deadline_by_short, dlShort)
                    val dlColor = if (daysLeft <= 3L) {
                        UiStyleHelper.parseColorCached(UiStyleHelper.warningIconHex(context))
                    } else {
                        periodAccentColor
                    }
                    val dlTv = TextView(context).apply {
                        text = dlLabel
                        gravity = Gravity.END
                        setTextColor(dlColor)
                        UiStyleHelper.applyCappedTextSize(this, 10f)
                        setTypeface(typeface, Typeface.BOLD)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        UiStyleHelper.applyTabularNums(this)
                    }
                    topLine.addView(
                        dlTv,
                        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginStart = dp(6)
                        }
                    )
                }
            }
            periodContent.addView(topLine, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))"""
    if old_pbar not in text:
        print("  [VIRHE] periodBar-ankkuri puuttuu: NativeShiftsGridRenderer.kt")
        return False
    text = text.replace(old_pbar, new_pbar, 1)

    # 3e. Yövuorospannit ilman tekstietuliitteitä + menneiden himmennys
    old_night_collect = """                val prefixParts = mutableListOf<String>()
                if (isOtherLoc) prefixParts.add("↗")
                if (bundledPrev.isBundled) prefixParts.add("(!)")
                if (isAddedFromPlan) prefixParts.add("+")
                else if (isModifiedShift) prefixParts.add("~")
                val prefix = if (prefixParts.isEmpty()) "" else "${prefixParts.joinToString(" ")} "
                val monInMonth = (weekDates[0].monthValue == ym.monthValue && weekDates[0].year == ym.year)
                weekNightSpans.add(
                    WeekOvernightSpan(
                        startOffset = 0,
                        endOffset = 0,
                        startsAtMidpoint = false,
                        endsAtMidpoint = true,
                        label = "$prefix→\\n${prevSh.endText}",
                        bgRgb = bgRgb,
                        fgColor = fgColor,
                        isOtherLoc = isOtherLoc,
                        hasCurrentMonthDay = monInMonth
                    )
                )
            }
        }
        for (off in 0..6) {
            val d = weekDates[off]
            val dd = weekDayData[off]
            val db = weekDayBalances[off]
            val curInMonth = (d.monthValue == ym.monthValue && d.year == ym.year)
            ShiftDomainUtils.bundleConsecutiveDisplayShifts(dd?.shifts.orEmpty()).forEach { bundledSh ->
                val sh = bundledSh.primary
                if (ShiftDomainUtils.isOvernightShift(sh)) {
                    val bgRgb = pickShiftRgb(sh, morningRgb, eveningRgb, nightRgb)
                    val fgColor = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)
                    val isOtherLoc = highlightOther && bundledSh.parts.any { isOtherLocationShift(it, homeUnit) }
                    val isAddedFromPlan = db?.changeKind == DayShiftChangeKind.ADDED
                    val isModifiedShift = db?.changeKind == DayShiftChangeKind.CHANGED ||
                        d in movedOrModifiedDates
                    val prefixParts = mutableListOf<String>()
                    if (isOtherLoc) prefixParts.add("↗")
                    if (bundledSh.isBundled) prefixParts.add("(!)")
                    if (isAddedFromPlan) prefixParts.add("+")
                    else if (isModifiedShift) prefixParts.add("~")
                    val prefix = if (prefixParts.isEmpty()) "" else "${prefixParts.joinToString(" ")} "
                    if (off < 6) {
                        val nextD = weekDates[off + 1]
                        val nextInMonth = (nextD.monthValue == ym.monthValue && nextD.year == ym.year)
                        weekNightSpans.add(
                            WeekOvernightSpan(
                                startOffset = off,
                                endOffset = off + 1,
                                startsAtMidpoint = true,
                                endsAtMidpoint = true,
                                label = "$prefix${sh.startText}\\n${sh.endText}",
                                bgRgb = bgRgb,
                                fgColor = fgColor,
                                isOtherLoc = isOtherLoc,
                                hasCurrentMonthDay = curInMonth || nextInMonth
                            )
                        )
                    } else {
                        weekNightSpans.add(
                            WeekOvernightSpan(
                                startOffset = 6,
                                endOffset = 6,
                                startsAtMidpoint = true,
                                endsAtMidpoint = false,
                                label = "$prefix${sh.startText}\\n→",
                                bgRgb = bgRgb,
                                fgColor = fgColor,
                                isOtherLoc = isOtherLoc,
                                hasCurrentMonthDay = curInMonth
                            )
                        )
                    }"""

    new_night_collect = """                val monInMonth = (weekDates[0].monthValue == ym.monthValue && weekDates[0].year == ym.year)
                val monAlpha = when {
                    !monInMonth -> 0.42f
                    weekDates[0].isBefore(today) -> 0.64f
                    else -> 1f
                }
                weekNightSpans.add(
                    WeekOvernightSpan(
                        startOffset = 0,
                        endOffset = 0,
                        startsAtMidpoint = false,
                        endsAtMidpoint = true,
                        label = "→\\n${prevSh.endText}",
                        bgRgb = bgRgb,
                        fgColor = fgColor,
                        isOtherLoc = isOtherLoc,
                        isAdded = isAddedFromPlan,
                        isModified = isModifiedShift,
                        isBundled = bundledPrev.isBundled,
                        alphaFactor = monAlpha
                    )
                )
            }
        }
        for (off in 0..6) {
            val d = weekDates[off]
            val dd = weekDayData[off]
            val db = weekDayBalances[off]
            val curInMonth = (d.monthValue == ym.monthValue && d.year == ym.year)
            ShiftDomainUtils.bundleConsecutiveDisplayShifts(dd?.shifts.orEmpty()).forEach { bundledSh ->
                val sh = bundledSh.primary
                if (ShiftDomainUtils.isOvernightShift(sh)) {
                    val bgRgb = pickShiftRgb(sh, morningRgb, eveningRgb, nightRgb)
                    val fgColor = UiStyleHelper.shiftBadgeTextColor(context, bgRgb)
                    val isOtherLoc = highlightOther && bundledSh.parts.any { isOtherLocationShift(it, homeUnit) }
                    val isAddedFromPlan = db?.changeKind == DayShiftChangeKind.ADDED
                    val isModifiedShift = db?.changeKind == DayShiftChangeKind.CHANGED ||
                        d in movedOrModifiedDates
                    if (off < 6) {
                        val nextD = weekDates[off + 1]
                        val nextInMonth = (nextD.monthValue == ym.monthValue && nextD.year == ym.year)
                        val spanAlpha = when {
                            !(curInMonth || nextInMonth) -> 0.42f
                            nextD.isBefore(today) -> 0.64f
                            else -> 1f
                        }
                        weekNightSpans.add(
                            WeekOvernightSpan(
                                startOffset = off,
                                endOffset = off + 1,
                                startsAtMidpoint = true,
                                endsAtMidpoint = true,
                                label = "${sh.startText}\\n${sh.endText}",
                                bgRgb = bgRgb,
                                fgColor = fgColor,
                                isOtherLoc = isOtherLoc,
                                isAdded = isAddedFromPlan,
                                isModified = isModifiedShift,
                                isBundled = bundledSh.isBundled,
                                alphaFactor = spanAlpha
                            )
                        )
                    } else {
                        val spanAlpha = when {
                            !curInMonth -> 0.42f
                            d.isBefore(today) -> 0.64f
                            else -> 1f
                        }
                        weekNightSpans.add(
                            WeekOvernightSpan(
                                startOffset = 6,
                                endOffset = 6,
                                startsAtMidpoint = true,
                                endsAtMidpoint = false,
                                label = "${sh.startText}\\n→",
                                bgRgb = bgRgb,
                                fgColor = fgColor,
                                isOtherLoc = isOtherLoc,
                                isAdded = isAddedFromPlan,
                                isModified = isModifiedShift,
                                isBundled = bundledSh.isBundled,
                                alphaFactor = spanAlpha
                            )
                        )
                    }"""
    if old_night_collect not in text:
        print("  [VIRHE] weekNightSpans-ankkuri puuttuu: NativeShiftsGridRenderer.kt")
        return False
    text = text.replace(old_night_collect, new_night_collect, 1)

    # 3f. Solun tausta + menneen päivän pehmeä himmennys
    old_cell_bg = """            val isCurrentMonth = (date.monthValue == ym.monthValue && date.year == ym.year)
            val contentAlpha = if (isCurrentMonth) 1f else 0.45f
            val isToday = (date == today)
            val isPast = date.isBefore(today)
            val isWeekend = (offset == 5 || offset == 6)
            val holidayName = if (showHolidays) FinnishHolidays.getHolidayName(context, date) else null
            val dayData = weekDayData[offset]
            val dayBalance = weekDayBalances[offset]
            val shortRestMins = if (showShortRest) computeShortRestMinutes(date, combinedMap) else null

            if (isCurrentMonth && dayData != null) {
                for (bundled in ShiftDomainUtils.bundleConsecutiveDisplayShifts(dayData.shifts)) {
                    shiftCount++
                    for (part in bundled.parts) {
                        totalMinutes += ShiftDomainUtils.shiftDurationMinutes(date, part)
                    }
                    when (classifyShift(bundled.primary)) {
                        ShiftDomainUtils.ShiftCategory.NIGHT -> nightCount++
                        ShiftDomainUtils.ShiftCategory.EVENING -> eveningCount++
                        ShiftDomainUtils.ShiftCategory.MORNING -> morningCount++
                    }
                }
            }

            val cellBgColor = when {
                !isCurrentMonth -> otherMonthCellHex
                holidayName != null -> holidayCellHex
                isToday -> todayCellHex
                isPast -> if (isWeekend) pastWeekendCellHex else pastCellHex
                isWeekend -> weekendCellHex
                else -> cardHex
            }"""

    new_cell_bg = """            val isCurrentMonth = (date.monthValue == ym.monthValue && date.year == ym.year)
            val isToday = (date == today)
            val isPast = date.isBefore(today)
            val contentAlpha = when {
                !isCurrentMonth -> 0.42f
                isPast -> 0.64f
                else -> 1f
            }
            val isWeekend = (offset == 5 || offset == 6)
            val holidayName = if (showHolidays) FinnishHolidays.getHolidayName(context, date) else null
            val dayData = weekDayData[offset]
            val dayBalance = weekDayBalances[offset]
            val shortRestMins = if (showShortRest) computeShortRestMinutes(date, combinedMap) else null

            if (isCurrentMonth && dayData != null) {
                for (bundled in ShiftDomainUtils.bundleConsecutiveDisplayShifts(dayData.shifts)) {
                    shiftCount++
                    for (part in bundled.parts) {
                        totalMinutes += ShiftDomainUtils.shiftDurationMinutes(date, part)
                    }
                    when (classifyShift(bundled.primary)) {
                        ShiftDomainUtils.ShiftCategory.NIGHT -> nightCount++
                        ShiftDomainUtils.ShiftCategory.EVENING -> eveningCount++
                        ShiftDomainUtils.ShiftCategory.MORNING -> morningCount++
                    }
                }
            }

            val cellBgColor = when {
                !isCurrentMonth -> otherMonthCellHex
                isToday -> todayCellHex
                holidayName != null -> holidayCellHex
                isWeekend -> weekendCellHex
                else -> cardHex
            }"""
    if old_cell_bg not in text:
        print("  [VIRHE] cellBgColor-ankkuri puuttuu: NativeShiftsGridRenderer.kt")
        return False
    text = text.replace(old_cell_bg, new_cell_bg, 1)

    # 3g. Himmennä menneen päivän numero kevyesti (ei tänään)
    old_num_pad = """                    setPadding(dp(2), 0, 0, 0)
                }
            }"""
    new_num_pad = """                    setPadding(dp(2), 0, 0, 0)
                    if (isCurrentMonth && isPast) alpha = 0.68f
                }
            }"""
    if old_num_pad in text:
        text = text.replace(old_num_pad, new_num_pad, 1)

    # 3h. Poista kommentti-, muistiinpano- ja kertakorvauspallukat yläriviltä (siirtyvät alariviin)
    old_top_dots = """            if (dayData?.hasCommentCircle == true) {
                val dot = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(commentDotColor)
                    }
                    alpha = contentAlpha
                }
                topRow.addView(
                    dot,
                    LayoutParams(dp(6), dp(6)).apply {
                        marginEnd = dp(2)
                    }
                )
            }

            if (DayNotesManager.hasNote(context, date)) {
                val noteDot = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(commentDotColor)
                    }
                    alpha = contentAlpha
                }
                topRow.addView(
                    noteDot,
                    LayoutParams(dp(6), dp(6)).apply {
                        marginEnd = dp(2)
                    }
                )
            }

            if (DayNotesManager.hasCompensation(context, date)) {
                val compDot = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(compDotColor)
                    }
                    alpha = contentAlpha
                }
                topRow.addView(
                    compDot,
                    LayoutParams(dp(6), dp(6)).apply {
                        marginEnd = dp(2)
                    }
                )
            }"""
    if old_top_dots not in text:
        print("  [VIRHE] topRow dots -ankkuri puuttuu: NativeShiftsGridRenderer.kt")
        return False
    text = text.replace(old_top_dots, "", 1)

    # 3i. Päivävuoropalkit ilman tekstietuliitteitä -> puhdas kellonaika + decorateShiftBadgeDrawable
    old_day_badge = """                val timeLines = "${shift.startText}\\n${shift.endText}"
                val prefixParts = mutableListOf<String>()
                if (isOtherLoc) prefixParts.add("↗")
                if (bundled.isBundled) prefixParts.add("(!)")
                if (isAddedFromPlan) prefixParts.add("+")
                else if (isModifiedShift) prefixParts.add("~")
                val label = if (prefixParts.isEmpty()) timeLines else "${prefixParts.joinToString(" ")} $timeLines"
                val baseBadgeBg = UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 6f)
                val badge = TextView(context).apply {
                    text = label
                    setTextColor(fgColor)
                    UiStyleHelper.applyCappedTextSize(this, 10f)
                    setTypeface(typeface, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    maxLines = 2
                    includeFontPadding = false
                    setLineSpacing(dp(1).toFloat(), 1f)
                    UiStyleHelper.applyTabularNums(this)
                    background = if (isOtherLoc) wrapOtherLocationDrawable(context, baseBadgeBg, 6f) else baseBadgeBg
                    setPadding(dp(2), dp(3), dp(2), dp(3))
                    alpha = contentAlpha
                }"""
    new_day_badge = """                val label = "${shift.startText}\\n${shift.endText}"
                val baseBadgeBg = UiStyleHelper.shiftBadgeDrawable(context, bgRgb, 6f)
                val badge = TextView(context).apply {
                    text = label
                    setTextColor(fgColor)
                    UiStyleHelper.applyCappedTextSize(this, 10f)
                    setTypeface(typeface, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    maxLines = 2
                    includeFontPadding = false
                    setLineSpacing(dp(1).toFloat(), 1f)
                    UiStyleHelper.applyTabularNums(this)
                    background = UiStyleHelper.decorateShiftBadgeDrawable(
                        context = context,
                        baseDrawable = baseBadgeBg,
                        radiusDp = 6f,
                        isOtherLoc = isOtherLoc,
                        isAdded = isAddedFromPlan,
                        isModified = isModifiedShift,
                        isBundled = bundled.isBundled
                    )
                    setPadding(dp(2), dp(3), dp(2), dp(3))
                    alpha = contentAlpha
                }"""
    if old_day_badge not in text:
        print("  [VIRHE] day badge -ankkuri puuttuu: NativeShiftsGridRenderer.kt")
        return False
    text = text.replace(old_day_badge, new_day_badge, 1)

    # 3j. Alarivi: toiveet (✦) + yhdistetty kommentti/muistiinpanopallukka + kertakorvauspallukka
    old_marker_row = """            // 4. TOIVEET: pelkkä statusvärillinen ✦-merkki ilman tekstiä tai laatikkoa ruudukossa
            val mergedReqBadges = ShiftRequestsHelper.mergeRequestsForDate(
                date = date,
                displayRequests = dayData?.requests.orEmpty(),
                cachedRequests = cachedUserRequests
            )
            if (mergedReqBadges.isNotEmpty()) {
                val markerRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    setPadding(dp(2), 0, dp(2), dp(2))
                }
                val posColors = UiStyleHelper.positiveColors(context)
                val warnColors = UiStyleHelper.warningColors(context)
                val negColors = UiStyleHelper.negativeColors(context)
                val infoColors = UiStyleHelper.infoColors(context)
                mergedReqBadges.forEach { (_, matchedReq) ->
                    val (_, _, markerFgHex) = when {
                        matchedReq == null -> Triple(reqBg, reqBd, reqFgHex)
                        matchedReq.statusCode == 50 -> posColors
                        matchedReq.statusCode == 40 -> warnColors
                        matchedReq.statusCode == 80 -> negColors
                        else -> infoColors
                    }
                    val starTv = TextView(context).apply {
                        text = "✦"
                        setTextColor(UiStyleHelper.parseColorCached(markerFgHex))
                        UiStyleHelper.applyCappedTextSize(this, 10.5f)
                        setTypeface(typeface, Typeface.BOLD)
                        maxLines = 1
                        includeFontPadding = false
                        setPadding(0, 0, dp(2), 0)
                        alpha = contentAlpha
                    }
                    markerRow.addView(
                        starTv,
                        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
                    )
                }
                cell.addView(
                    markerRow,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                )
            }"""

    new_marker_row = """            // 4. ALARIVIN MERKIT: toiveet (✦), yhdistetty kommentti/muistiinpanopiste sekä kertakorvauspiste
            val mergedReqBadges = ShiftRequestsHelper.mergeRequestsForDate(
                date = date,
                displayRequests = dayData?.requests.orEmpty(),
                cachedRequests = cachedUserRequests
            )
            val hasNoteOrComment = dayData?.hasCommentCircle == true || DayNotesManager.hasNote(context, date)
            val hasComp = DayNotesManager.hasCompensation(context, date)
            if (mergedReqBadges.isNotEmpty() || hasNoteOrComment || hasComp) {
                val markerRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    setPadding(dp(2), dp(1), dp(2), dp(1))
                }
                val posColors = UiStyleHelper.positiveColors(context)
                val warnColors = UiStyleHelper.warningColors(context)
                val negColors = UiStyleHelper.negativeColors(context)
                val infoColors = UiStyleHelper.infoColors(context)
                mergedReqBadges.forEach { (_, matchedReq) ->
                    val (_, _, markerFgHex) = when {
                        matchedReq == null -> Triple(reqBg, reqBd, reqFgHex)
                        matchedReq.statusCode == 50 -> posColors
                        matchedReq.statusCode == 40 -> warnColors
                        matchedReq.statusCode == 80 -> negColors
                        else -> infoColors
                    }
                    val starTv = TextView(context).apply {
                        text = "✦"
                        setTextColor(UiStyleHelper.parseColorCached(markerFgHex))
                        UiStyleHelper.applyCappedTextSize(this, 10f)
                        setTypeface(typeface, Typeface.BOLD)
                        maxLines = 1
                        includeFontPadding = false
                        setPadding(0, 0, dp(2), 0)
                        alpha = contentAlpha
                    }
                    markerRow.addView(
                        starTv,
                        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
                    )
                }
                if (hasNoteOrComment) {
                    val dot = View(context).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(commentDotColor)
                        }
                        alpha = contentAlpha
                    }
                    markerRow.addView(
                        dot,
                        LayoutParams(dp(5), dp(5)).apply {
                            marginEnd = dp(3)
                        }
                    )
                }
                if (hasComp) {
                    val compDot = View(context).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(compDotColor)
                        }
                        alpha = contentAlpha
                    }
                    markerRow.addView(
                        compDot,
                        LayoutParams(dp(5), dp(5)).apply {
                            marginEnd = dp(2)
                        }
                    )
                }
                cell.addView(
                    markerRow,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                )
            }"""
    if old_marker_row not in text:
        print("  [VIRHE] markerRow-ankkuri puuttuu: NativeShiftsGridRenderer.kt")
        return False
    text = text.replace(old_marker_row, new_marker_row, 1)

    # 3k. Yövuoro-overlayn tausta (decorateShiftBadgeDrawable + alphaFactor)
    old_night_bg = """                    background = if (nSpan.isOtherLoc) wrapOtherLocationDrawable(context, baseBg, 6f) else baseBg
                    setPadding(if (isHalfSegment) 0 else dp(2), dp(3), if (isHalfSegment) 0 else dp(2), dp(3))
                    alpha = if (nSpan.hasCurrentMonthDay) 1f else 0.45f"""
    new_night_bg = """                    background = UiStyleHelper.decorateShiftBadgeDrawable(
                        context = context,
                        baseDrawable = baseBg,
                        radiusDp = 6f,
                        isOtherLoc = nSpan.isOtherLoc,
                        isAdded = nSpan.isAdded,
                        isModified = nSpan.isModified,
                        isBundled = nSpan.isBundled
                    )
                    setPadding(if (isHalfSegment) 0 else dp(2), dp(3), if (isHalfSegment) 0 else dp(2), dp(3))
                    alpha = nSpan.alphaFactor"""
    if old_night_bg not in text:
        print("  [VIRHE] nightTv background -ankkuri puuttuu: NativeShiftsGridRenderer.kt")
        return False
    text = text.replace(old_night_bg, new_night_bg, 1)

    # 3l. Rauhoitettu monthSummaryCard
    text = text.replace(
        "monthSummaryCard.background = UiStyleHelper.rippleCardCornerAccentBg(context, cardHex, 16f, accentHex = accentHex, strong = false)",
        "monthSummaryCard.background = UiStyleHelper.rippleHairlineBg(context, cardHex, 16f)",
    )
    text = text.replace(
        "monthSummaryCard.background = UiStyleHelper.cardCornerAccentBg(context, cardHex, 16f, accentHex = accentHex, strong = false)",
        "monthSummaryCard.background = UiStyleHelper.hairlineBg(context, cardHex, 16f)",
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsGridRenderer.kt")
        return True
    return False


# =============================================================================
# 4. NativeStampView.kt & NativeStampAnnouncementsCard.kt (leimaussivun rauhoittaminen)
# =============================================================================

def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if (
        "setTextSize(TypedValue.COMPLEX_UNIT_SP, 27f)" in text
        and "historyCard.background = UiStyleHelper.hairlineBg(context, card, 16f)" in text
        and "MainActivity.refreshStampUnreadBadge(context)" in text
    ):
        print("  [OK - jo sovellettu] NativeStampView.kt")
        return False

    # 4a. Vahvempi typografia hero-korttiin + hengittävämpi edistymispalkki
    old_hero = """        val shiftHeroRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(2))
        }

        txtShiftTimes = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            setTypeface(typeface, Typeface.BOLD)
            setLineSpacing(0f, 0.96f)
            includeFontPadding = false
            UiStyleHelper.applyTabularNums(this)
        }
        shiftHeroRow.addView(txtShiftTimes, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        shiftHeroDivider = View(context).apply {
            visibility = View.GONE
        }
        shiftHeroRow.addView(
            shiftHeroDivider,
            LayoutParams(dp(2), dp(38)).apply {
                marginStart = dp(14)
                marginEnd = dp(14)
            }
        )"""
    new_hero = """        val shiftHeroRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(4))
        }

        txtShiftTimes = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 27f)
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = -0.02f
            setLineSpacing(0f, 0.96f)
            includeFontPadding = false
            UiStyleHelper.applyTabularNums(this)
        }
        shiftHeroRow.addView(txtShiftTimes, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        shiftHeroDivider = View(context).apply {
            visibility = View.GONE
        }
        shiftHeroRow.addView(
            shiftHeroDivider,
            LayoutParams(dp(2), dp(42)).apply {
                marginStart = dp(14)
                marginEnd = dp(14)
            }
        )"""
    if old_hero in text:
        text = text.replace(old_hero, new_hero, 1)

    text = text.replace(
        "shiftProgressContainer.addView(shiftProgressTrack, LayoutParams(LayoutParams.MATCH_PARENT, dp(5)))",
        "shiftProgressContainer.addView(shiftProgressTrack, LayoutParams(LayoutParams.MATCH_PARENT, dp(6)))",
        1,
    )
    text = text.replace(
        """        shiftProgressContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            visibility = View.GONE
            setPadding(0, dp(12), 0, 0)
        }""",
        """        shiftProgressContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            visibility = View.GONE
            setPadding(0, dp(14), 0, 0)
        }""",
        1,
    )

    # 4b. Rauhoita toissijaiset kortit (historia & tiedotteet hairlineBg:ksi -> vain pääkortit korostettuina)
    old_sec_cards = """        historyCard.background = UiStyleHelper.cardCornerAccentBg(
            context = context,
            fillHex = card,
            radiusDp = 16f,
            accentHex = accent,
            strong = false
        )
        bulletinsCard.background = UiStyleHelper.cardCornerAccentBg(
            context = context,
            fillHex = card,
            radiusDp = 16f,
            accentHex = accent,
            strong = false
        )"""
    new_sec_cards = """        historyCard.background = UiStyleHelper.hairlineBg(context, card, 16f)
        bulletinsCard.background = UiStyleHelper.hairlineBg(context, card, 16f)"""
    if old_sec_cards in text:
        text = text.replace(old_sec_cards, new_sec_cards, 1)

    old_app_card_bg = """        appBulletinsCard.background = UiStyleHelper.cardCornerAccentBg(
            context = context,
            fillHex = card,
            radiusDp = 16f,
            accentHex = UiStyleHelper.positiveTextHex(context),
            strong = false
        )"""
    if old_app_card_bg in text:
        text = text.replace(old_app_card_bg, "        appBulletinsCard.background = UiStyleHelper.hairlineBg(context, card, 16f)", 1)

    # 4c. Päivitä alapalkin lukemattoman tiedotteen piste renderAppBulletinsCard-kutsussa
    if "MainActivity.refreshStampUnreadBadge(context)" not in text:
        old_render_end = "        appBulletinsCard.visibility = View.VISIBLE\n    }"
        old_render_del = "    private fun renderAppBulletinsCard() {\n        appAnnouncementsCard.render()\n    }"
        if old_render_del in text:
            text = text.replace(
                old_render_del,
                "    private fun renderAppBulletinsCard() {\n        appAnnouncementsCard.render()\n        MainActivity.refreshStampUnreadBadge(context)\n    }",
                1,
            )
        elif old_render_end in text:
            text = text.replace(
                "        if (items.isEmpty()) {\n            appBulletinsCard.visibility = View.GONE\n            return\n        }",
                "        if (items.isEmpty()) {\n            appBulletinsCard.visibility = View.GONE\n            MainActivity.refreshStampUnreadBadge(context)\n            return\n        }",
                1,
            )
            text = text.replace(
                old_render_end,
                "        appBulletinsCard.visibility = View.VISIBLE\n        MainActivity.refreshStampUnreadBadge(context)\n    }",
                1,
            )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampView.kt")
        return True
    return False


def patch_native_stamp_announcements_card_if_present(path: Path) -> bool:
    if not path.exists():
        return False
    text, nl = read_text_keep_nl(path)
    orig = text
    old_bg = """        rootView.background = UiStyleHelper.cardCornerAccentBg(
            context = context,
            fillHex = card,
            radiusDp = 16f,
            accentHex = UiStyleHelper.positiveTextHex(context),
            strong = false
        )"""
    if old_bg in text:
        text = text.replace(old_bg, "        rootView.background = UiStyleHelper.hairlineBg(context, card, 16f)", 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampAnnouncementsCard.kt")
        return True
    print("  [OK - jo sovellettu] NativeStampAnnouncementsCard.kt")
    return False


# =============================================================================
# 5. NativeStampShiftLogic.kt (aikajana viimeisimmille leimauksille)
# =============================================================================

def patch_stamp_timeline(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "val timelineRail = FrameLayout(context)" in text:
        print("  [OK - jo sovellettu] NativeStampShiftLogic.kt")
        return False

    if "import android.widget.FrameLayout" not in text:
        text = text.replace("import android.widget.LinearLayout\n", "import android.widget.FrameLayout\nimport android.widget.LinearLayout\n", 1)

    old_table = """    for (i in rows.indices) {
        val row = rows[i]
        if (i > 0) {
            val divider = View(context).apply {
                setBackgroundColor(dividerColor)
            }
            stampsListContainer.addView(divider, LayoutParams(LayoutParams.MATCH_PARENT, dp(1)))
        }

        val rowView = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(12), dp(2), dp(12))
            if (row.rowId.isNotEmpty()) {
                background = UiStyleHelper.rippleTransparentBg(context, 10f)
                setOnClickListener { showStampFormSheet(stampId = row.rowId.toLongOrNull()) }
            }
        }

        val rawDayText = row.dayText.trim()
        val parsedDayDate = ShiftDomainUtils.parseFlexibleServerDate(rawDayText)
        val normalizedDayText = if (parsedDayDate != null && rawDayText.contains('.')) {
            parsedDayDate.format(ShiftDomainUtils.FMT_DATE_SINGLE)
        } else {
            rawDayText
        }
        val dayTv = TextView(context).apply {
            text = normalizedDayText
            setTextColor(secondaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            UiStyleHelper.applyTabularNums(this)
        }
        rowView.addView(dayTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))"""

    new_table = """    val normalizedDays = rows.map { r ->
        val raw = r.dayText.trim()
        val parsed = ShiftDomainUtils.parseFlexibleServerDate(raw)
        if (parsed != null && raw.contains('.')) parsed.format(ShiftDomainUtils.FMT_DATE_SINGLE) else raw
    }
    val cardBgColor = UiStyleHelper.parseColorCached(UiStyleHelper.cardHex(context))

    for (i in rows.indices) {
        val row = rows[i]
        val curDayKey = normalizedDays[i]
        val sameAsPrev = i > 0 && normalizedDays[i - 1] == curDayKey && curDayKey.isNotEmpty()
        val sameAsNext = i < rows.lastIndex && normalizedDays[i + 1] == curDayKey && curDayKey.isNotEmpty()

        if (i > 0 && !sameAsPrev) {
            val divider = View(context).apply {
                setBackgroundColor(dividerColor)
            }
            stampsListContainer.addView(
                divider,
                LayoutParams(LayoutParams.MATCH_PARENT, 1).apply {
                    marginStart = dp(26)
                }
            )
        }

        val rowView = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(9), dp(2), dp(9))
            if (row.rowId.isNotEmpty()) {
                background = UiStyleHelper.rippleTransparentBg(context, 10f)
                setOnClickListener { showStampFormSheet(stampId = row.rowId.toLongOrNull()) }
            }
        }

        // Kevyt pystyaikajana: kytkee saman päivän IN/OUT-parit pystyviivalla
        val timelineRail = FrameLayout(context)
        val lineW = dp(2)
        if (sameAsPrev) {
            timelineRail.addView(
                View(context).apply { setBackgroundColor(dividerColor) },
                FrameLayout.LayoutParams(lineW, dp(16), Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            )
        }
        if (sameAsNext) {
            timelineRail.addView(
                View(context).apply { setBackgroundColor(dividerColor) },
                FrameLayout.LayoutParams(lineW, dp(16), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            )
        }
        val dotCol = if (row.isIn) posFgColor else negFgColor
        timelineRail.addView(
            View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(dotCol)
                    setStroke(dp(1), cardBgColor)
                }
            },
            FrameLayout.LayoutParams(dp(9), dp(9), Gravity.CENTER)
        )
        rowView.addView(
            timelineRail,
            LayoutParams(dp(20), dp(32)).apply {
                marginEnd = dp(6)
            }
        )

        val dayTv = TextView(context).apply {
            text = curDayKey
            setTextColor(secondaryColor)
            alpha = if (sameAsPrev) 0.52f else 1f
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            UiStyleHelper.applyTabularNums(this)
        }
        rowView.addView(dayTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))"""

    if old_table not in text:
        print("  [VIRHE] renderStampsTable-ankkuri puuttuu: NativeStampShiftLogic.kt")
        return False
    text = text.replace(old_table, new_table, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampShiftLogic.kt")
        return True
    return False


# =============================================================================
# 6. NativeRequestsView.kt (kuukausiryhmittely + osumapilleri + visuaalinen painotus + chevron)
# =============================================================================

def patch_native_requests_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "val monthGroups = LinkedHashMap<YearMonth?, MutableList<PersonRequestItem>>()" in text:
        print("  [OK - jo sovellettu] NativeRequestsView.kt")
        return False

    if "import java.time.YearMonth" not in text:
        text = text.replace("import java.time.LocalDate\n", "import java.time.LocalDate\nimport java.time.YearMonth\n", 1)
    if "import java.util.Locale" not in text:
        text = text.replace("import java.time.ZoneId\n", "import java.time.ZoneId\nimport java.util.Locale\n", 1)
    if "import kotlin.math.roundToInt" not in text:
        text = text.replace("import java.util.Locale\n", "import java.util.Locale\nimport kotlin.math.roundToInt\n", 1)

    old_loop_start = """        val infoFgColor = UiStyleHelper.parseColorCached(infoColors.third)
        val systemZone = ZoneId.systemDefault()

        for (item in items) {
            val (badgeBg, badgeBorder, badgeFgColor) = when (item.statusCode) {
                50 -> Triple(posColors.first, posColors.second, posFgColor)
                40 -> Triple(warnColors.first, warnColors.second, warnFgColor)
                80 -> Triple(negColors.first, negColors.second, negFgColor)
                else -> Triple(infoColors.first, infoColors.second, infoFgColor)
            }
            val barAccentHex = UiStyleHelper.requestStatusAccentHex(context, item.statusCode)

            val cardOuter = LinearLayout(context).apply {
                orientation = HORIZONTAL
                background = UiStyleHelper.rippleCardCornerAccentBg(
                    context = context,
                    fillHex = cardHex,
                    radiusDp = 16f,
                    accentHex = barAccentHex,
                    strong = true
                )
                setPadding(dp(15), dp(14), dp(15), dp(14))
                setOnClickListener {
                    if (isDemo || baseUrl.isNotBlank()) {
                        openRequestFormSheet(requestId = item.id)
                    }
                }
            }"""

    new_loop_start = """        val infoFgColor = UiStyleHelper.parseColorCached(infoColors.third)
        val mutedHex = UiStyleHelper.textMutedHex(context)
        val systemZone = ZoneId.systemDefault()
        val fullMonths = DemoModeHelper.strArray(context, R.array.months_full)

        val monthGroups = LinkedHashMap<YearMonth?, MutableList<PersonRequestItem>>()
        for (item in items) {
            val ymKey = item.dateFrom?.let { YearMonth.from(it) }
            monthGroups.getOrPut(ymKey) { ArrayList() }.add(item)
        }
        val showGroupHeaders = monthGroups.size > 1 || (monthGroups.size == 1 && monthGroups.keys.first() != null)
        var groupIdx = 0

        for ((ymKey, groupItems) in monthGroups) {
            if (showGroupHeaders && ymKey != null) {
                val monthName = fullMonths.getOrElse(ymKey.monthValue - 1) { "${ymKey.monthValue}" }
                val headerRow = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4), if (groupIdx == 0) dp(2) else dp(8), dp(4), dp(6))
                }
                headerRow.addView(
                    TextView(context).apply {
                        text = "$monthName ${ymKey.year}".uppercase(Locale.getDefault())
                        setTextColor(accentColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTypeface(typeface, Typeface.BOLD)
                        letterSpacing = 0.06f
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                )
                var gApp = 0
                var gPart = 0
                var gRej = 0
                for (gi in groupItems) {
                    when (ShiftRequestsHelper.resolveStatusCode(gi.statusCode, gi.statusDescription)) {
                        50 -> gApp++
                        40 -> gPart++
                        80 -> gRej++
                    }
                }
                val gDec = gApp + gPart + gRej
                if (gDec > 0) {
                    val gPct = (((gApp + gPart * 0.5) / gDec.toDouble()) * 100.0).roundToInt().coerceIn(0, 100)
                    val (pBg, pBd, pFg) = when {
                        gPct >= 75 -> posColors
                        gPct >= 45 -> warnColors
                        else -> negColors
                    }
                    val pillTxt = if (gPart > 0) {
                        DemoModeHelper.str(context, R.string.req_hit_rate_pill_partial, gPct, gApp, gDec)
                    } else {
                        DemoModeHelper.str(context, R.string.req_hit_rate_pill, gPct, gApp, gDec)
                    }
                    headerRow.addView(
                        TextView(context).apply {
                            text = pillTxt
                            setTextColor(UiStyleHelper.parseColorCached(pFg))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            background = UiStyleHelper.hairlineBg(context, pBg, 99f, pBd)
                            setPadding(dp(8), dp(2), dp(8), dp(2))
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                }
                listContainer.addView(headerRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            }
            groupIdx++

            for (item in groupItems) {
            val resolvedCode = ShiftRequestsHelper.resolveStatusCode(item.statusCode, item.statusDescription)
            val isPending = resolvedCode == 10
            val (badgeBg, badgeBorder, badgeFgColor) = when (resolvedCode) {
                50 -> Triple(posColors.first, posColors.second, posFgColor)
                40 -> Triple(warnColors.first, warnColors.second, warnFgColor)
                80 -> Triple(negColors.first, negColors.second, negFgColor)
                else -> Triple(infoColors.first, infoColors.second, infoFgColor)
            }
            val barAccentHex = UiStyleHelper.requestStatusAccentHex(context, resolvedCode)

            val cardOuter = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = if (isPending) {
                    UiStyleHelper.rippleCardCornerAccentBg(
                        context = context,
                        fillHex = cardHex,
                        radiusDp = 16f,
                        accentHex = barAccentHex,
                        strong = true
                    )
                } else {
                    UiStyleHelper.rippleHairlineBg(context, cardHex, 16f)
                }
                alpha = if (isPending) 1f else 0.88f
                setPadding(dp(14), dp(13), dp(12), dp(13))
                setOnClickListener {
                    if (isDemo || baseUrl.isNotBlank()) {
                        openRequestFormSheet(requestId = item.id)
                    }
                }
            }"""

    if old_loop_start not in text:
        print("  [VIRHE] NativeRequestsView item loop -ankkuri puuttuu")
        return False
    text = text.replace(old_loop_start, new_loop_start, 1)

    old_loop_end = """            cardOuter.addView(cardBody, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            listContainer.addView(
                cardOuter,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10)
                }
            )
        }"""

    new_loop_end = """            cardOuter.addView(cardBody, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            if (isDemo || baseUrl.isNotBlank()) {
                val chevron = ImageView(context).apply {
                    setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, mutedHex))
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                }
                cardOuter.addView(
                    chevron,
                    LayoutParams(dp(16), dp(16)).apply {
                        marginStart = dp(8)
                    }
                )
            }
            listContainer.addView(
                cardOuter,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(9)
                }
            )
            }
        }"""

    if old_loop_end not in text:
        print("  [VIRHE] NativeRequestsView cardOuter end -ankkuri puuttuu")
        return False
    text = text.replace(old_loop_end, new_loop_end, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsView.kt")
        return True
    return False


# =============================================================================
# 7. ShiftSummaryCardsHelper.kt (korvaa ">" -> ic_chevron_small)
# =============================================================================

def patch_shift_summary_cards_chevron(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if 'text = ">"' not in text:
        print("  [OK - jo sovellettu] ShiftSummaryCardsHelper.kt")
        return False

    if "import android.widget.ImageView" not in text:
        text = text.replace("import android.widget.LinearLayout\n", "import android.widget.ImageView\nimport android.widget.LinearLayout\n", 1)

    old_arrow = """            if (onRequestClick != null) {
                row.addView(
                    TextView(context).apply {
                        text = ">"
                        setTextColor(itemFgColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setTypeface(typeface, Typeface.BOLD)
                        setPadding(UiStyleHelper.dp(context, 8), 0, 0, 0)
                    }
                )
            }"""
    new_arrow = """            if (onRequestClick != null) {
                row.addView(
                    ImageView(context).apply {
                        setImageDrawable(UiStyleHelper.tintedIconDrawable(context, R.drawable.ic_chevron_small, itemFg))
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                    },
                    LinearLayout.LayoutParams(UiStyleHelper.dp(context, 16), UiStyleHelper.dp(context, 16)).apply {
                        marginStart = UiStyleHelper.dp(context, 6)
                    }
                )
            }"""
    if old_arrow not in text:
        print("  [VIRHE] '>' ankkuri puuttuu: ShiftSummaryCardsHelper.kt")
        return False
    text = text.replace(old_arrow, new_arrow, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftSummaryCardsHelper.kt")
        return True
    return False


# =============================================================================
# 8. activity_main.xml & MainActivity.kt (liukuva alapalkin indikaattori + lukemattoman piste)
# =============================================================================

def patch_activity_main_xml(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if 'android:id="@+id/bottomNavIndicator"' in text and 'android:id="@+id/navStampUnreadDot"' in text:
        print("  [OK - jo sovellettu] layout/activity_main.xml")
        return False

    old_nav = """    <LinearLayout
        android:id="@+id/bottomNavBar"
        android:layout_width="match_parent"
        android:layout_height="64dp"
        android:orientation="horizontal"
        android:paddingStart="6dp"
        android:paddingEnd="6dp"
        android:paddingTop="4dp"
        android:paddingBottom="4dp"
        android:background="#090E16"
        android:gravity="center_vertical">

        <Button
            android:id="@+id/btnNavStamp"
            android:layout_width="0dp"
            android:layout_height="match_parent"
            android:layout_weight="1"
            android:background="@drawable/nav_btn_active" """

    # Etsitään koko bottomNavBar-lohko turvallisesti
    start_tag = '    <LinearLayout\n        android:id="@+id/bottomNavBar"'
    if start_tag not in text:
        print("  [VIRHE] bottomNavBar-ankkuri puuttuu: layout/activity_main.xml")
        return False

    idx = text.index(start_tag)
    end_idx = text.rfind("</LinearLayout>")
    if end_idx == -1:
        print("  [VIRHE] lopetus </LinearLayout> puuttuu: layout/activity_main.xml")
        return False

    nav_block = text[idx:end_idx]
    # Poista taustaväri sisemmästä bottomNavBarista (FrameLayout kantaa sen) ja vaihda nav_btn_active -> nav_btn_inactive
    nav_inner = nav_block.replace('        android:background="#090E16"\n', '        android:background="@android:color/transparent"\n', 1)
    nav_inner = nav_inner.replace('android:background="@drawable/nav_btn_active"', 'android:background="@drawable/nav_btn_inactive"')

    wrapped_nav = (
        '    <FrameLayout\n'
        '        android:id="@+id/bottomNavContainer"\n'
        '        android:layout_width="match_parent"\n'
        '        android:layout_height="64dp"\n'
        '        android:background="#090E16">\n\n'
        '        <View\n'
        '            android:id="@+id/bottomNavIndicator"\n'
        '            android:layout_width="56dp"\n'
        '            android:layout_height="30dp"\n'
        '            android:layout_gravity="top|start"\n'
        '            android:layout_marginTop="8dp"\n'
        '            android:visibility="invisible" />\n\n'
        + nav_inner
        + '\n        <View\n'
        '            android:id="@+id/navStampUnreadDot"\n'
        '            android:layout_width="7dp"\n'
        '            android:layout_height="7dp"\n'
        '            android:layout_gravity="top|start"\n'
        '            android:layout_marginTop="10dp"\n'
        '            android:visibility="gone" />\n'
        '    </FrameLayout>\n'
    )
    text = text[:idx] + wrapped_nav + text[end_idx:]

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] layout/activity_main.xml")
        return True
    return False


def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "bottomNavIndicatorView" in text and "fun updateStampUnreadBadge()" in text:
        print("  [OK - jo sovellettu] MainActivity.kt")
        return False

    if "import android.content.ContextWrapper" not in text:
        text = text.replace("import android.content.Context\n", "import android.content.Context\nimport android.content.ContextWrapper\n", 1)
    if "import android.graphics.drawable.GradientDrawable" not in text:
        text = text.replace("import android.graphics.drawable.ColorDrawable\n", "import android.graphics.drawable.ColorDrawable\nimport android.graphics.drawable.GradientDrawable\n", 1)

    # 8a. Staattinen apufunktio lukemattoman pisteen päivitykseen mistä tahansa näkymästä
    a_comp = "        private val FMT_TIME: DateTimeFormatter = ShiftDomainUtils.FMT_TIME\n    }"
    if a_comp in text and "fun refreshStampUnreadBadge(" not in text:
        text = text.replace(
            a_comp,
            "        private val FMT_TIME: DateTimeFormatter = ShiftDomainUtils.FMT_TIME\n\n"
            "        internal fun refreshStampUnreadBadge(context: Context) {\n"
            "            var cur: Context? = context\n"
            "            while (cur is ContextWrapper) {\n"
            "                if (cur is MainActivity) {\n"
            "                    cur.updateStampUnreadBadge()\n"
            "                    return\n"
            "                }\n"
            "                cur = cur.baseContext\n"
            "            }\n"
            "            (cur as? MainActivity)?.updateStampUnreadBadge()\n"
            "        }\n    }",
            1,
        )

    # 8b. Kentät
    a_fields = "    private var bottomNavBarView: View? = null\n"
    if a_fields not in text:
        print("  [VIRHE] bottomNavBarView-kenttä puuttuu: MainActivity.kt")
        return False
    text = text.replace(
        a_fields,
        a_fields
        + "    private var bottomNavContainerView: View? = null\n"
        + "    private var bottomNavIndicatorView: View? = null\n"
        + "    private var navStampUnreadDotView: View? = null\n"
        + "    private var isNavIndicatorPlaced: Boolean = false\n",
        1,
    )

    # 8c. findViewById + layout-kuuntelija
    a_find = "        bottomNavBarView = findViewById(R.id.bottomNavBar)\n"
    if a_find not in text:
        print("  [VIRHE] findViewById(R.id.bottomNavBar) puuttuu: MainActivity.kt")
        return False
    text = text.replace(
        a_find,
        a_find
        + "        bottomNavContainerView = findViewById(R.id.bottomNavContainer)\n"
        + "        bottomNavIndicatorView = findViewById(R.id.bottomNavIndicator)\n"
        + "        navStampUnreadDotView = findViewById(R.id.navStampUnreadDot)\n"
        + "        bottomNavBarView?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->\n"
        + "            positionNavIndicator(lastActiveNavBtn ?: btnNavStamp, animate = false)\n"
        + "            positionStampUnreadDot()\n"
        + "        }\n",
        1,
    )

    # 8d. Teemavärit alapalkin konttiin, liukuvaan pilleriin ja lukemattoman pisteeseen
    a_theme_bar = "        bottomNavBarView?.setBackgroundColor(bar)\n"
    if a_theme_bar in text:
        text = text.replace(
            a_theme_bar,
            "        bottomNavContainerView?.setBackgroundColor(bar)\n"
            "        bottomNavIndicatorView?.background = UiStyleHelper.navIndicatorBg(this)\n"
            "        navStampUnreadDotView?.background = GradientDrawable().apply {\n"
            "            shape = GradientDrawable.OVAL\n"
            "            setColor(UiStyleHelper.parseColorCached(UiStyleHelper.positiveAccentHex(this@MainActivity)))\n"
            "            setStroke(UiStyleHelper.dp(this@MainActivity, 1), bar)\n"
            "        }\n"
            "        updateStampUnreadBadge()\n",
            1,
        )

    # 8e. setActiveTab -> liukuva indikaattori + apumetodit
    old_set_active = """    private fun setActiveTab(activeBtn: Button) {
        lastActiveNavBtn = activeBtn
        val isLight = UiStyleHelper.isLight(this)
        val activeBg = if (isLight) R.drawable.nav_btn_active_light else R.drawable.nav_btn_active
        val activeText = UiStyleHelper.parseColorCached(UiStyleHelper.textStrongHex(this))
        val activeIcon = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(this))
        val inactiveColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(this))
        val activeIconTint = ColorStateList.valueOf(activeIcon)
        val inactiveIconTint = ColorStateList.valueOf(inactiveColor)
        val tabs = listOf(btnNavStamp, btnNavRequests, btnNavShifts)
        for (btn in tabs) {
            if (btn == activeBtn) {
                btn.setBackgroundResource(activeBg)
                btn.setTextColor(activeText)
                btn.setTypeface(btn.typeface, Typeface.BOLD)
                TextViewCompat.setCompoundDrawableTintList(btn, activeIconTint)
            } else {
                btn.setBackgroundResource(R.drawable.nav_btn_inactive)
                btn.setTextColor(inactiveColor)
                btn.setTypeface(btn.typeface, Typeface.NORMAL)
                TextViewCompat.setCompoundDrawableTintList(btn, inactiveIconTint)
            }
        }
    }"""

    new_set_active = """    private fun positionNavIndicator(targetBtn: Button, animate: Boolean) {
        val ind = bottomNavIndicatorView ?: return
        val bar = bottomNavBarView ?: return
        val btnW = targetBtn.width
        val indW = ind.width.takeIf { it > 0 } ?: UiStyleHelper.dp(this, 56)
        if (btnW <= 0) return
        val targetX = bar.left + targetBtn.left + (btnW - indW) / 2f
        ind.animate().cancel()
        if (!isNavIndicatorPlaced || !animate || !UiStyleHelper.areAnimationsEnabled(this)) {
            ind.translationX = targetX
            ind.visibility = View.VISIBLE
            isNavIndicatorPlaced = true
        } else {
            ind.visibility = View.VISIBLE
            ind.animate()
                .translationX(targetX)
                .setDuration(180L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    private fun positionStampUnreadDot() {
        val dot = navStampUnreadDotView ?: return
        val bar = bottomNavBarView ?: return
        val btnW = btnNavStamp.width
        if (btnW <= 0) return
        val centerX = bar.left + btnNavStamp.left + btnW / 2f
        dot.translationX = centerX + UiStyleHelper.dp(this, 10).toFloat()
    }

    internal fun updateStampUnreadBadge() {
        val dot = navStampUnreadDotView ?: return
        val hasUnread = try {
            AppAnnouncementsHelper.getVisibleAnnouncements(this).any {
                AppAnnouncementsHelper.isUnread(this, it)
            }
        } catch (_: Exception) {
            false
        }
        dot.visibility = if (hasUnread) View.VISIBLE else View.GONE
        if (hasUnread) {
            positionStampUnreadDot()
        }
    }

    private fun setActiveTab(activeBtn: Button, animateIndicator: Boolean = true) {
        val changed = lastActiveNavBtn != activeBtn
        lastActiveNavBtn = activeBtn
        val activeText = UiStyleHelper.parseColorCached(UiStyleHelper.textStrongHex(this))
        val activeIcon = UiStyleHelper.parseColorCached(UiStyleHelper.accentHex(this))
        val inactiveColor = UiStyleHelper.parseColorCached(UiStyleHelper.textMutedHex(this))
        val activeIconTint = ColorStateList.valueOf(activeIcon)
        val inactiveIconTint = ColorStateList.valueOf(inactiveColor)
        val tabs = listOf(btnNavStamp, btnNavRequests, btnNavShifts)
        for (btn in tabs) {
            btn.setBackgroundResource(R.drawable.nav_btn_inactive)
            if (btn == activeBtn) {
                btn.setTextColor(activeText)
                btn.setTypeface(btn.typeface, Typeface.BOLD)
                TextViewCompat.setCompoundDrawableTintList(btn, activeIconTint)
            } else {
                btn.setTextColor(inactiveColor)
                btn.setTypeface(btn.typeface, Typeface.NORMAL)
                TextViewCompat.setCompoundDrawableTintList(btn, inactiveIconTint)
            }
        }
        positionNavIndicator(activeBtn, animate = animateIndicator && changed)
    }"""

    if old_set_active not in text:
        print("  [VIRHE] setActiveTab-ankkuri puuttuu: MainActivity.kt")
        return False
    text = text.replace(old_set_active, new_set_active, 1)

    text = text.replace(
        "        lastActiveNavBtn?.let { setActiveTab(it) }",
        "        lastActiveNavBtn?.let { setActiveTab(it, animateIndicator = false) }",
        1,
    )

    # 8f. Päivitä lukemattoman piste myös onResume-metodissa ja navigateToTabissa
    text = text.replace(
        "        if (lastAppliedThemeKey.isNotEmpty() && (curThemeKey != lastAppliedThemeKey || curLangEn != appliedLangEn)) {\n            applyAppThemeColors()\n        }",
        "        if (lastAppliedThemeKey.isNotEmpty() && (curThemeKey != lastAppliedThemeKey || curLangEn != appliedLangEn)) {\n            applyAppThemeColors()\n        }\n        updateStampUnreadBadge()",
        1,
    )

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt")
        return True
    return False


# =============================================================================
# 9. Vierittyvien korttien yläreunan häivytys (bottom sheetit)
# =============================================================================

def patch_bottom_sheet_scroll_fades(pkg: Path) -> int:
    changed = 0

    # YearlyReportHelper.kt
    p_yrh = pkg / "YearlyReportHelper.kt"
    t, nl = read_text_keep_nl(p_yrh)
    orig = t
    old_yrh = "        root.addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))"
    new_yrh = "        root.addView(UiStyleHelper.wrapScrollWithTopEdgeFade(context, scroll), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))"
    if old_yrh in t:
        t = t.replace(old_yrh, new_yrh, 1)
    if t != orig:
        write_text_keep_nl(p_yrh, t, nl)
        print("  [PÄIVITETTY] YearlyReportHelper.kt")
        changed += 1
    else:
        print("  [OK - jo sovellettu] YearlyReportHelper.kt")

    # YearlyShowcaseHelper.kt (Hall of Fame)
    p_ysh = pkg / "YearlyShowcaseHelper.kt"
    t, nl = read_text_keep_nl(p_ysh)
    orig = t
    if old_yrh in t:
        t = t.replace(old_yrh, new_yrh, 1)
    if t != orig:
        write_text_keep_nl(p_ysh, t, nl)
        print("  [PÄIVITETTY] YearlyShowcaseHelper.kt")
        changed += 1
    else:
        print("  [OK - jo sovellettu] YearlyShowcaseHelper.kt")

    # NativeShiftsWeekListSheet.kt
    p_wls = pkg / "NativeShiftsWeekListSheet.kt"
    t, nl = read_text_keep_nl(p_wls)
    orig = t
    old_wls = "    root.addView(listScroll, LayoutParams(LayoutParams.MATCH_PARENT, listMaxH))"
    new_wls = "    root.addView(UiStyleHelper.wrapScrollWithTopEdgeFade(context, listScroll), LayoutParams(LayoutParams.MATCH_PARENT, listMaxH))"
    if old_wls in t:
        t = t.replace(old_wls, new_wls, 1)
    if t != orig:
        write_text_keep_nl(p_wls, t, nl)
        print("  [PÄIVITETTY] NativeShiftsWeekListSheet.kt")
        changed += 1
    else:
        print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")

    # AppAnnouncementsHelper.kt (Kehitysgalleria, jos asennettu)
    p_aah = pkg / "AppAnnouncementsHelper.kt"
    t, nl = read_text_keep_nl(p_aah)
    orig = t
    if old_yrh in t:
        t = t.replace(old_yrh, new_yrh, 1)
    if t != orig:
        write_text_keep_nl(p_aah, t, nl)
        print("  [PÄIVITETTY] AppAnnouncementsHelper.kt")
        changed += 1
    else:
        print("  [OK - jo sovellettu] AppAnnouncementsHelper.kt")

    return changed


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    res = root / "app/src/main/res"
    changed = 0

    p_xml = res / "layout/activity_main.xml"
    if not p_xml.exists():
        print("[VIRHE] layout/activity_main.xml puuttuu.")
        return 1
    if patch_activity_main_xml(p_xml):
        changed += 1

    for fname, fn in [
        ("UiStyleHelper.kt", patch_ui_style_helper),
        ("SettingsCalendarTabBuilder.kt", patch_settings_calendar_tab),
        ("NativeShiftsGridRenderer.kt", patch_grid_renderer),
        ("NativeStampView.kt", patch_native_stamp_view),
        ("NativeStampShiftLogic.kt", patch_stamp_timeline),
        ("NativeRequestsView.kt", patch_native_requests_view),
        ("ShiftSummaryCardsHelper.kt", patch_shift_summary_cards_chevron),
        ("MainActivity.kt", patch_main_activity),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    if patch_native_stamp_announcements_card_if_present(pkg / "NativeStampAnnouncementsCard.kt"):
        changed += 1

    changed += patch_bottom_sheet_scroll_fades(pkg)

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
