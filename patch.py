#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2-with-light-theme) – Yhtenäinen, molemmista päistä häipyvä työvuorolistan reunaviiva:
- NativeShiftsView.kt:
  * Ryhmittelee saman 3 viikon työvuorolistajakson otsikkopalkin ja viikkorivit yhteen
    PeriodAccentGroup-säiliöön
  * Piirtää ohuen (1,5 dp) yhtenäisen kaareutuvan korostusviivan (8 dp kulmasäde), joka kulkee
    katkeamatta pystysuoraan jakson vasenta reunaa, kaartaa otsikkopalkin päälle vaakasuoraan
    ja häipyy pehmeästi molemmista päistään (oikealle otsikon yläreunassa sekä alas jakson
    alareunassa) ilman saumoja (clipRect + kaksi LinearGradientia)
  * Poistaa otsikkopalkin ja yksittäisten viikkonumerosolujen erilliset katkeilevat reunapalkit
    sekä käyttämättömäksi jäävän LayerDrawable-importin
- app/build.gradle.kts:
  * Nostaa versionCode +1 ja versionName +1 vain tiedoston muuttuessa (idempotentti)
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


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Päivitä piirtoimportit (poista käyttämätön LayerDrawable, lisää Canvas/LinearGradient/Paint/Path/RectF/Shader/ceil)
    old_imports = """import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable"""

    new_imports = """import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable"""

    text = replace_once(text, old_imports, new_imports, "NativeShiftsView: grafiikkaimportit")

    old_math_import = "import kotlin.math.abs\n"
    new_math_imports = "import kotlin.math.abs\nimport kotlin.math.ceil\n"
    if "import kotlin.math.ceil\n" not in text:
        text = replace_once(text, old_math_import, new_math_imports, "NativeShiftsView: ceil-import")
    else:
        print("  [OK - jo sovellettu] NativeShiftsView: ceil-import")

    # 2. Lisää PeriodAccentGroup-sisäluokka (yhtenäinen 1,5 dp kaareutuva ja molemmista päistä häipyvä viiva)
    old_class_marker = """    private data class SearchRow(
        val date: LocalDate,
        val title: String,
        val subtitle: String,
        val badgeHex: String
    )"""

    new_class_marker = """    private data class SearchRow(
        val date: LocalDate,
        val title: String,
        val subtitle: String,
        val badgeHex: String
    )

    private class PeriodAccentGroup(
        context: Context,
        accentRgb: Int,
        alphaInt: Int
    ) : LinearLayout(context) {
        private val strokeWidthPx = UiStyleHelper.dpF(context, 1.5f)
        private val cornerRadiusPx = UiStyleHelper.dpF(context, 8f)
        private val verticalFadeTailPx = UiStyleHelper.dpF(context, 58f)
        private val solidColor = Color.argb(
            alphaInt.coerceIn(0, 255),
            Color.red(accentRgb),
            Color.green(accentRgb),
            Color.blue(accentRgb)
        )
        private val transparentColor = Color.argb(
            0,
            Color.red(accentRgb),
            Color.green(accentRgb),
            Color.blue(accentRgb)
        )

        private val borderPath = Path()
        private val arcRect = RectF()
        private var splitX = 0f

        private val verticalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx
            strokeCap = Paint.Cap.BUTT
            strokeJoin = Paint.Join.ROUND
        }
        private val horizontalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx
            strokeCap = Paint.Cap.BUTT
            strokeJoin = Paint.Join.ROUND
        }

        init {
            orientation = VERTICAL
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w <= 0 || h <= 0) return

            val half = strokeWidthPx / 2f
            val r = cornerRadiusPx.coerceAtMost(minOf(w, h) / 2f - half).coerceAtLeast(1f)
            val cornerEndX = half + r
            val cornerEndY = half + r
            splitX = ceil(cornerEndX.toDouble()).toFloat().coerceAtMost(w.toFloat())
            val topEndX = (w * 0.88f).coerceAtLeast(splitX + 1f)
            val bottomEndY = (h - half).coerceAtLeast(cornerEndY + 1f)

            borderPath.reset()
            borderPath.moveTo(half, bottomEndY)
            borderPath.lineTo(half, cornerEndY)
            arcRect.set(half, half, half + 2f * r, half + 2f * r)
            borderPath.arcTo(arcRect, 180f, 90f, false)
            borderPath.lineTo(topEndX, half)

            val armH = (bottomEndY - cornerEndY).coerceAtLeast(1f)
            val fadeTail = minOf(armH * 0.52f, verticalFadeTailPx)
            val vFadeStart = ((armH - fadeTail) / armH).coerceIn(0.35f, 0.78f)
            verticalPaint.shader = LinearGradient(
                0f, cornerEndY,
                0f, bottomEndY,
                intArrayOf(solidColor, solidColor, transparentColor),
                floatArrayOf(0f, vFadeStart, 1f),
                Shader.TileMode.CLAMP
            )

            horizontalPaint.shader = LinearGradient(
                splitX, 0f,
                topEndX, 0f,
                intArrayOf(solidColor, solidColor, transparentColor),
                floatArrayOf(0f, 0.34f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            if (width <= 0 || height <= 0) return

            val saveLeft = canvas.save()
            canvas.clipRect(0f, 0f, splitX, height.toFloat())
            canvas.drawPath(borderPath, verticalPaint)
            canvas.restoreToCount(saveLeft)

            if (splitX < width.toFloat()) {
                val saveTop = canvas.save()
                canvas.clipRect(splitX, 0f, width.toFloat(), height.toFloat())
                canvas.drawPath(borderPath, horizontalPaint)
                canvas.restoreToCount(saveTop)
            }
        }
    }"""

    text = replace_once(text, old_class_marker, new_class_marker, "NativeShiftsView: PeriodAccentGroup-kehysluokka")

    # 3. Ryhmittele jaksojen otsikkopalkit ja viikkorivit PeriodAccentGroup-säiliöön
    old_loop_init = """        var isFirstWeekRow = true

        while (!weekStart.isAfter(endSunday)) {"""

    new_loop_init = """        var isFirstWeekRow = true
        var currentPeriodGroup: LinearLayout? = null

        while (!weekStart.isAfter(endSunday)) {"""

    text = replace_once(text, old_loop_init, new_loop_init, "NativeShiftsView: currentPeriodGroup-alustus")

    old_period_bar_bg = """                val periodBar = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.softPeriodBarBg(
                        context = context,
                        fillHex = if (isPeriodStartRow) periodBarStartHex else periodBarMidHex,
                        leftAccentHex = periodAccentHex
                    )
                    setPadding(dp(10), dp(5), dp(6), dp(5))"""

    new_period_bar_bg = """                val periodGroup = PeriodAccentGroup(
                    context = context,
                    accentRgb = periodAccentColor,
                    alphaInt = if (isPeriodStartRow) 235 else 195
                )
                gridContainer.addView(
                    periodGroup,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        topMargin = if (isFirstWeekRow) dp(6) else dp(8)
                        bottomMargin = dp(2)
                    }
                )
                currentPeriodGroup = periodGroup

                val periodBar = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiStyleHelper.rippleHairlineBg(
                        context = context,
                        fillHex = if (isPeriodStartRow) periodBarStartHex else periodBarMidHex,
                        radiusDp = 8f,
                        strokeHex = null
                    )
                    setPadding(dp(10), dp(6), dp(6), dp(5))"""

    text = replace_once(text, old_period_bar_bg, new_period_bar_bg, "NativeShiftsView: periodGroup & pehmeä periodBar")

    old_period_bar_add = """                gridContainer.addView(
                    periodBar,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        topMargin = if (isFirstWeekRow) dp(6) else dp(8)
                        bottomMargin = dp(3)
                    }
                )
            } else if (!isFirstWeekRow) {
                val weekDivider = View(context).apply { setBackgroundColor(dividerColor) }
                gridContainer.addView(weekDivider, LayoutParams(LayoutParams.MATCH_PARENT, 1))
            }"""

    new_period_bar_add = """                periodGroup.addView(
                    periodBar,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(3)
                    }
                )
            } else if (!isFirstWeekRow) {
                val weekDivider = View(context).apply { setBackgroundColor(dividerColor) }
                val dividerTarget = currentPeriodGroup ?: gridContainer
                dividerTarget.addView(
                    weekDivider,
                    LayoutParams(LayoutParams.MATCH_PARENT, 1).apply {
                        if (currentPeriodGroup != null) marginStart = dp(4)
                    }
                )
            }"""

    text = replace_once(text, old_period_bar_add, new_period_bar_add, "NativeShiftsView: periodBar & weekDivider lisäys periodGroupiin")

    # 4. Poista yksittäisen viikkonumerosolun katkeileva LayerDrawable-reunaraita
    old_wk_tv = """            // Viikkonumero + hento vasen jaksoraita LayerDrawablena (ei View(MATCH_PARENT) -venymistä)
            val weekNum = weekStart.get(weekFields.weekOfWeekBasedYear())
            val wkTv = TextView(context).apply {
                text = weekNum.toString()
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                setTextColor(textMutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setPadding(dp(4), dp(5), dp(2), dp(4))
                UiStyleHelper.applyTabularNums(this)
                if (showShiftPeriods) {
                    val accent = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = UiStyleHelper.dpF(context, 99f)
                        setColor(periodAccentColor)
                        alpha = 190
                    }
                    background = LayerDrawable(arrayOf(accent)).apply {
                        setLayerWidth(0, dp(2))
                        setLayerGravity(0, Gravity.START or Gravity.FILL_VERTICAL)
                        setLayerInsetTop(0, dp(3))
                        setLayerInsetBottom(0, dp(3))
                    }
                }
            }"""

    new_wk_tv = """            // Viikkonumero (yhtenäinen jaksoraita piirretään PeriodAccentGroupin reunaan)
            val weekNum = weekStart.get(weekFields.weekOfWeekBasedYear())
            val wkTv = TextView(context).apply {
                text = weekNum.toString()
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                setTextColor(textMutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setPadding(dp(5), dp(5), dp(2), dp(4))
                UiStyleHelper.applyTabularNums(this)
            }"""

    text = replace_once(text, old_wk_tv, new_wk_tv, "NativeShiftsView: poistettu yksittäinen viikkoraita wkTv:stä")

    # 5. Lisää viikkorivi (row tai weekFrame) nykyiseen periodGroupiin
    old_row_add = """            if (weekSpans.isEmpty()) {
                gridContainer.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            } else {"""

    new_row_add = """            val weekTarget = currentPeriodGroup ?: gridContainer
            if (weekSpans.isEmpty()) {
                weekTarget.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            } else {"""

    text = replace_once(text, old_row_add, new_row_add, "NativeShiftsView: row lisäys periodGroupiin")

    old_frame_add = """                gridContainer.addView(weekFrame, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            }
            weekStart = weekStart.plusWeeks(1)"""

    new_frame_add = """                weekTarget.addView(weekFrame, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            }
            weekStart = weekStart.plusWeeks(1)"""

    text = replace_once(text, old_frame_add, new_frame_add, "NativeShiftsView: weekFrame lisäys periodGroupiin")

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

    nsv_path = find_file("NativeShiftsView.kt")
    if nsv_path is None:
        print("[VIRHE] NativeShiftsView.kt ei löytynyt!")
        return 1

    print(f"Käsitellään: {nsv_path}")
    nsv_changed = patch_native_shifts_view(nsv_path)
    if nsv_changed:
        changed += 1

    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=nsv_changed):
            changed += 1
    else:
        print("[EI LÖYTYNYT] build.gradle.kts")

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
