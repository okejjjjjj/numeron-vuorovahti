#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2-with-light-theme) – Haptisen palautteen korjaus (patch_fix_haptics.py):
- UiStyleHelper.kt:
  * Korvaa view.performHapticFeedback(CLOCK_TICK) -kutsun suoralla VibratorManager / Vibrator
    + VibrationEffect.createOneShot -toteutuksella (sama luotettava rajapinta kuin QuickStampActivityssa),
    jolloin kevyt napsaus tuntuu myös OnePlus/OxygenOS-laitteilla ja tilanteissa joissa
    järjestelmän CLOCK_TICK vaimennetaan
  * Poistaa käyttämättömäksi jäävän HapticFeedbackConstants-importin
- NativeStampView.kt:
  * Kytkee pääleimausnapin (btnPunch) käyttämään samaa luotettavaa haptiikkaa (strong = true)
    ja poistaa käyttämättömäksi jäävän HapticFeedbackConstants-importin
- app/build.gradle.kts:
  * Nostaa versionCode +1 ja versionName +1 vain tiedostojen muuttuessa (idempotentti)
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
    if old in content:
        print(f"  [PÄIVITETTY] {label}")
        return content.replace(old, new, 1)
    if new and new in content:
        print(f"  [OK - jo sovellettu] {label}")
        return content
    if not new:
        print(f"  [OK - jo poistettu] {label}")
        return content
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return content


def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    # 1. Lisää Build, VibrationEffect, Vibrator, VibratorManager -importit ja poista käyttämätön HapticFeedbackConstants
    old_tv_imp = "import android.util.TypedValue\n"
    new_tv_imp = (
        "import android.os.Build\n"
        "import android.os.VibrationEffect\n"
        "import android.os.Vibrator\n"
        "import android.os.VibratorManager\n"
        "import android.util.TypedValue\n"
    )
    if "import android.os.VibratorManager\n" not in text:
        text = replace_once(text, old_tv_imp, new_tv_imp, "UiStyleHelper: Vibrator-importit")
    else:
        print("  [OK - jo sovellettu] UiStyleHelper: Vibrator-importit")

    text = replace_once(
        text,
        "import android.view.HapticFeedbackConstants\n",
        "",
        "UiStyleHelper: poistettu käyttämätön HapticFeedbackConstants-import",
    )

    # 2. Päivitä performTickHaptic käyttämään VibratorManager / VibrationEffect -rajapintaa
    old_haptic = """    fun performTickHaptic(view: View) {
        try {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        } catch (_: Exception) {
        }
    }"""

    new_haptic = """    fun performTickHaptic(view: View, strong: Boolean = false) {
        try {
            val ctx = view.context
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator == null || !vibrator.hasVibrator()) return
            val durationMs = if (strong) 26L else 15L
            val amplitude = if (vibrator.hasAmplitudeControl()) {
                if (strong) 185 else 135
            } else {
                VibrationEffect.DEFAULT_AMPLITUDE
            }
            vibrator.vibrate(VibrationEffect.createOneShot(durationMs, amplitude))
        } catch (_: Exception) {
        }
    }"""

    text = replace_once(text, old_haptic, new_haptic, "UiStyleHelper.performTickHaptic: VibratorManager + VibrationEffect")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_punch_haptic = "        btnPunch.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)"
    new_punch_haptic = "        UiStyleHelper.performTickHaptic(btnPunch, strong = true)"
    text = replace_once(text, old_punch_haptic, new_punch_haptic, "NativeStampView: btnPunch luotettava haptiikka")

    if "HapticFeedbackConstants" in text and text.count("HapticFeedbackConstants") == 1:
        text = replace_once(
            text,
            "import android.view.HapticFeedbackConstants\n",
            "",
            "NativeStampView: poistettu käyttämätön HapticFeedbackConstants-import",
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
    missing = 0

    for filename, fn in [
        ("UiStyleHelper.kt", patch_ui_style_helper),
        ("NativeStampView.kt", patch_native_stamp_view),
    ]:
        fpath = find_file(filename)
        if fpath is None:
            print(f"[VIRHE] {filename} ei löytynyt!")
            missing += 1
            continue
        print(f"Käsitellään: {fpath}")
        if fn(fpath):
            changed += 1

    total_changed = changed
    gr_path = find_file("build.gradle.kts")
    if gr_path is not None:
        print(f"Käsitellään: {gr_path}")
        if patch_build_gradle(gr_path, should_bump=(changed > 0)):
            total_changed += 1
    else:
        print("[EI LÖYTYNYT] build.gradle.kts")

    print(f"\nValmis! Muokattuja tiedostoja: {total_changed}.")
    return 1 if missing > 0 else 0


if __name__ == "__main__":
    sys.exit(main())
