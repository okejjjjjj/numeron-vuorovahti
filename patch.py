#!/usr/bin/env python3
# Numeron Vuorovahti - Hienovarainen, pehmeä ja porrastettu metallikiilto mitaleihin (patch.py)
#
# Korjaa HolidayMedalHelper.kt-tiedoston mitalikiillon kolme kohtaa:
# 1. Hienovaraisempi sävy: laskee kiillon huippukirkkautta (128 -> 52 tumma / 62 vaalea),
#    sävyttää kiillon metallisävyyn puhtaan valkoisen sijaan ja käyttää pehmeää 7-pisteistä
#    kellokäyrägradienttia (bandHalf = 0.44r).
# 2. Pehmeä koko kiekon ylitys ilman ennenaikaista töksähdystä: liukuu tasaisella, rauhallisella
#    vauhdilla (1,4 s) kokonaan ylävasemmalta reunan ulkopuolelta (-1.65r) täysin alaoikealle
#    reunan ulkopuolelle (+1.65r), reunahäivytys vasta aivan uloimmalla 10 %:lla.
# 3. Porrastettu aalto usealle mitalille: peräkkäiset mitalit vuosikoosteessa saavat
#    `staggerIndex`-vaihesiirron (~0,67 s välein, sykli 5,6 s), joten mitalit eivät enää
#    välähdä yhtä aikaa samaan tahtiin.
#
# Toimii idempotentisti sekä aiemman kiiltopatchin päällä että suoraan mitalipatchin päällä.
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

import re
import sys
from pathlib import Path


def find_repo_root() -> Path | None:
    for c in [Path("."), Path("numeron-vuorovahti-2-with-light-theme")]:
        if (c / "app/src/main/java/fi/numeron/vuorovahti/HolidayMedalHelper.kt").is_file():
            return c
    for p in Path(".").rglob("HolidayMedalHelper.kt"):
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


NEW_SHINE_FIELDS_AND_ANIM = """        private val shineColor = ColorUtils.blendARGB(metalHighlight, Color.WHITE, 0.55f)
        private val shineTransparent = ColorUtils.setAlphaComponent(shineColor, 0)
        private val maxShineAlpha = if (UiStyleHelper.isLight(context)) 62f else 52f
        private var shineProgress: Float = -1f
        private var wasShiningLastFrame: Boolean = false
        private var animator: ValueAnimator? = null

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (animateEnabled && animator == null) {
                val phaseOffset = 0.06f + (staggerIndex % 6) * 0.12f
                val sweepFraction = 0.25f
                animator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 5600L
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.RESTART
                    interpolator = LinearInterpolator()
                    addUpdateListener {
                        val raw = it.animatedValue as Float
                        val shifted = (raw - phaseOffset + 1f) % 1f
                        if (shifted < sweepFraction) {
                            shineProgress = shifted / sweepFraction
                            wasShiningLastFrame = true
                            invalidate()
                        } else {
                            shineProgress = -1f
                            if (wasShiningLastFrame) {
                                wasShiningLastFrame = false
                                invalidate()
                            }
                        }
                    }
                    start()
                }
            }
        }

        override fun onDetachedFromWindow() {
            animator?.cancel()
            animator = null
            shineProgress = -1f
            wasShiningLastFrame = false
            super.onDetachedFromWindow()
        }"""

NEW_SHINE_DRAW = """            // 5. Hienovarainen, pehmeä viisto metallikiilto (liukuu koko kiekon yli reunasta reunaan)
            if (animateEnabled && shineProgress in 0f..1f) {
                val u = shineProgress
                val smooth = u * u * (3f - 2f * u)
                val motion = 0.85f * u + 0.15f * smooth
                val edgeFade = when {
                    u < 0.10f -> {
                        val t = u / 0.10f
                        t * t * (3f - 2f * t)
                    }
                    u > 0.90f -> {
                        val t = (1f - u) / 0.10f
                        t * t * (3f - 2f * t)
                    }
                    else -> 1f
                }
                val peakAlpha = (maxShineAlpha * edgeFade).toInt().coerceIn(0, 255)
                if (peakAlpha > 1) {
                    val save = canvas.save()
                    tmpPath.reset()
                    tmpPath.addCircle(cx, cy, r, Path.Direction.CW)
                    canvas.clipPath(tmpPath)
                    val dirX = 0.80f
                    val dirY = 0.60f
                    val offset = (-1.65f + 3.30f * motion) * r
                    val bandHalf = 0.44f * r
                    val mx = cx + dirX * offset
                    val my = cy + dirY * offset
                    val midAlpha = (peakAlpha * 0.55f).toInt()
                    val edgeAlpha = (peakAlpha * 0.12f).toInt()
                    shinePaint.shader = LinearGradient(
                        mx - dirX * bandHalf,
                        my - dirY * bandHalf,
                        mx + dirX * bandHalf,
                        my + dirY * bandHalf,
                        intArrayOf(
                            shineTransparent,
                            ColorUtils.setAlphaComponent(shineColor, edgeAlpha),
                            ColorUtils.setAlphaComponent(shineColor, midAlpha),
                            ColorUtils.setAlphaComponent(shineColor, peakAlpha),
                            ColorUtils.setAlphaComponent(shineColor, midAlpha),
                            ColorUtils.setAlphaComponent(shineColor, edgeAlpha),
                            shineTransparent
                        ),
                        floatArrayOf(0f, 0.16f, 0.34f, 0.50f, 0.66f, 0.84f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawCircle(cx, cy, r, shinePaint)
                    canvas.restoreToCount(save)
                }
            }"""


def patch_holiday_medal_helper(path: Path) -> bool:
    if not path.exists():
        print("  [VIRHE] Tiedostoa ei löytynyt: HolidayMedalHelper.kt")
        return False

    text, nl = read_text_keep_nl(path)
    orig = text

    if (
        "private val staggerIndex: Int = 0" in text
        and "val phaseOffset = 0.06f + (staggerIndex % 6) * 0.12f" in text
        and "val bandHalf = 0.44f * r" in text
    ):
        print("  [OK - jo sovellettu] HolidayMedalHelper.kt")
        return False

    # 1. Välitä idx -> staggerIndex vuosikoosteen mitalilistassa
    old_call = "val medalView = HolidayMedalView(context, medal, animateEnabled)"
    new_call = "val medalView = HolidayMedalView(context, medal, animateEnabled, staggerIndex = idx)"
    if new_call not in text:
        if old_call not in text:
            print("  [VIRHE] HolidayMedalView-kutsua ei löytynyt: HolidayMedalHelper.kt")
            return False
        text = text.replace(old_call, new_call, 1)

    # 2. Lisää staggerIndex-parametri HolidayMedalView-luokkaan
    old_ctor = """    private class HolidayMedalView(
        context: Context,
        private val medal: HolidayMedal,
        private val animateEnabled: Boolean
    ) : View(context) {"""
    new_ctor = """    private class HolidayMedalView(
        context: Context,
        private val medal: HolidayMedal,
        private val animateEnabled: Boolean,
        private val staggerIndex: Int = 0
    ) : View(context) {"""
    if "private val staggerIndex: Int = 0" not in text:
        if old_ctor not in text:
            print("  [VIRHE] HolidayMedalView-konstruktoria ei löytynyt: HolidayMedalHelper.kt")
            return False
        text = text.replace(old_ctor, new_ctor, 1)

    # 3. Korvaa kiiltoanimaation kentät, onAttachedToWindow ja onDetachedFromWindow
    anim_pat = re.compile(
        r'        private var shine(?:Phase|Progress): Float = [^\n]+\n'
        r'[\s\S]*?'
        r'        override fun onDetachedFromWindow\(\) \{[\s\S]*?\n        \}'
    )
    if not anim_pat.search(text):
        print("  [VIRHE] Kiiltoanimaation lohkoa ei löytynyt: HolidayMedalHelper.kt")
        return False
    text = anim_pat.sub(lambda _m: NEW_SHINE_FIELDS_AND_ANIM, text, count=1)

    # 4. Korvaa onDraw:n step 5 -kiiltolohko (toimii sekä alkuperäisen että edellisen kiiltopatchin päällä)
    draw_pat = re.compile(
        r'            // 5\. [^\n]+\n'
        r'            if \(animateEnabled && shine(?:Phase|Progress) in [^\n]+\) \{[\s\S]*?\n'
        r'            \}\n'
        r'        \}'
    )
    if not draw_pat.search(text):
        print("  [VIRHE] onDraw step 5 -kiiltolohkoa ei löytynyt: HolidayMedalHelper.kt")
        return False
    text = draw_pat.sub(lambda _m: NEW_SHINE_DRAW + "\n        }", text, count=1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] HolidayMedalHelper.kt")
        return True
    print("  [OK - jo sovellettu] HolidayMedalHelper.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa tai HolidayMedalHelper.kt-tiedostoa ei löytynyt.")
        return 1

    target = root / "app/src/main/java/fi/numeron/vuorovahti/HolidayMedalHelper.kt"
    changed = 1 if patch_holiday_medal_helper(target) else 0
    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
