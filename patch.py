#!/usr/bin/env python3
"""
Numeron Vuorovahti (V2-with-light-theme) – Leimaustuloksen selkeät värinäpalautteet (patch_stamp_result_haptics.py):
- UiStyleHelper.kt:
  * Keskittää värinämoottorin haun getVibrator()-apufunktioon (toimii riippumatta siitä, onko
    patch_fix_haptics.py ajettu etukäteen vai ei)
  * Lisää selvästi toisistaan erottuvat leimaustuloksen värinäkuviot:
    - performStampSuccessHaptic(): napakka vahvistusvärinä (42 ms, amplitudi 210)
    - performStampInfoHaptic(): kevyt kaksoisnapsaus "jo leimattu" -tilanteille (32 + 32 ms)
    - performStampErrorHaptic(): selkeä, erottuva kolmoispulssi epäonnistumisille ja hylkäyksille
      (80 + 80 + 120 ms, amplitudit 245 / 245 / 255)
- NativeStampView.kt:
  * Lisää värinäpalautteen kaikkiin leimaustuloksiin (executePunchNow ja performAutoStamp, ml. demotila):
    onnistuminen -> vahvistusvärinä, jo leimattu -> info-värinä, hylätty tai epäonnistui -> selvä virhevärinä
  * Varmistaa samalla btnPunch-painikkeen suoran Vibrator-haptiikan
- QuickStampActivity.kt:
  * Ohjaa showFinalState()-tuloshaptiikan samoihin UiStyleHelper-funktioihin (selkeä kolmoispulssi
    WARNING- ja ERROR-virhetiloissa, info-kaksoisnapsaus INFO-tilassa, napakka vahvistus SUCCESS-tilassa)
  * Siivoaa päällekkäisen paikallisen performResultHaptic()-metodin ja käyttämättömiksi jäävät importit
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

    old_haptic_v1 = """    fun performTickHaptic(view: View) {
        try {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        } catch (_: Exception) {
        }
    }"""

    old_haptic_v2 = """    fun performTickHaptic(view: View, strong: Boolean = false) {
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

    new_haptic_block = """    private fun getVibrator(context: Context): Vibrator? {
        return try {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator != null && vibrator.hasVibrator()) vibrator else null
        } catch (_: Exception) {
            null
        }
    }

    fun performTickHaptic(view: View, strong: Boolean = false) {
        try {
            val vibrator = getVibrator(view.context) ?: return
            val durationMs = if (strong) 26L else 15L
            val amplitude = if (vibrator.hasAmplitudeControl()) {
                if (strong) 185 else 135
            } else {
                VibrationEffect.DEFAULT_AMPLITUDE
            }
            vibrator.vibrate(VibrationEffect.createOneShot(durationMs, amplitude))
        } catch (_: Exception) {
        }
    }

    fun performStampSuccessHaptic(context: Context) {
        try {
            val vibrator = getVibrator(context) ?: return
            val amplitude = if (vibrator.hasAmplitudeControl()) 210 else VibrationEffect.DEFAULT_AMPLITUDE
            vibrator.vibrate(VibrationEffect.createOneShot(42L, amplitude))
        } catch (_: Exception) {
        }
    }

    fun performStampInfoHaptic(context: Context) {
        try {
            val vibrator = getVibrator(context) ?: return
            val timings = longArrayOf(0L, 32L, 55L, 32L)
            val effect = if (vibrator.hasAmplitudeControl()) {
                VibrationEffect.createWaveform(timings, intArrayOf(0, 160, 0, 160), -1)
            } else {
                VibrationEffect.createWaveform(timings, -1)
            }
            vibrator.vibrate(effect)
        } catch (_: Exception) {
        }
    }

    fun performStampErrorHaptic(context: Context) {
        try {
            val vibrator = getVibrator(context) ?: return
            val timings = longArrayOf(0L, 80L, 65L, 80L, 65L, 120L)
            val effect = if (vibrator.hasAmplitudeControl()) {
                VibrationEffect.createWaveform(timings, intArrayOf(0, 245, 0, 245, 0, 255), -1)
            } else {
                VibrationEffect.createWaveform(timings, -1)
            }
            vibrator.vibrate(effect)
        } catch (_: Exception) {
        }
    }"""

    if new_haptic_block in text:
        print("  [OK - jo sovellettu] UiStyleHelper: leimaustuloksen värinäfunktiot")
    elif old_haptic_v2 in text:
        text = text.replace(old_haptic_v2, new_haptic_block, 1)
        print("  [PÄIVITETTY] UiStyleHelper: leimaustuloksen värinäfunktiot (v2 -> v3)")
    elif old_haptic_v1 in text:
        text = text.replace(old_haptic_v1, new_haptic_block, 1)
        print("  [PÄIVITETTY] UiStyleHelper: leimaustuloksen värinäfunktiot (v1 -> v3)")
    else:
        print("  [VAROITUS - kohdetta ei löytynyt] UiStyleHelper: performTickHaptic")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_punch_haptic = "        btnPunch.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)"
    new_punch_haptic = "        UiStyleHelper.performTickHaptic(btnPunch, strong = true)"
    if old_punch_haptic in text:
        text = replace_once(text, old_punch_haptic, new_punch_haptic, "NativeStampView: btnPunch luotettava haptiikka")
    if "import android.view.HapticFeedbackConstants\n" in text and len(re.findall(r"\bHapticFeedbackConstants\b", text)) == 1:
        text = replace_once(
            text,
            "import android.view.HapticFeedbackConstants\n",
            "",
            "NativeStampView: poistettu käyttämätön HapticFeedbackConstants-import",
        )

    old_auto_demo = """            if (wantIn != currentlyIn) {
                recordDemoStamp(wantIn)
                ShiftReminderReceiver.cancelActiveStampNotifications(context)
                ShiftWidgetProvider.updateAllWidgets(context)
                QuickStampTileService.requestTileUpdate(context)
                Toast.makeText(
                    context,
                    if (en) "Demo mode: Clocked $dirLabel" else "Demotila: Leimattu ($dirLabel)",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                Toast.makeText(
                    context,
                    if (en) "Demo mode: Already clocked $dirLabel" else "Demotila: Olet jo leimannut tilaan $dirLabel",
                    Toast.LENGTH_SHORT
                ).show()
            }"""

    new_auto_demo = """            if (wantIn != currentlyIn) {
                recordDemoStamp(wantIn)
                UiStyleHelper.performStampSuccessHaptic(context)
                ShiftReminderReceiver.cancelActiveStampNotifications(context)
                ShiftWidgetProvider.updateAllWidgets(context)
                QuickStampTileService.requestTileUpdate(context)
                Toast.makeText(
                    context,
                    if (en) "Demo mode: Clocked $dirLabel" else "Demotila: Leimattu ($dirLabel)",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                UiStyleHelper.performStampInfoHaptic(context)
                Toast.makeText(
                    context,
                    if (en) "Demo mode: Already clocked $dirLabel" else "Demotila: Olet jo leimannut tilaan $dirLabel",
                    Toast.LENGTH_SHORT
                ).show()
            }"""

    text = replace_once(text, old_auto_demo, new_auto_demo, "NativeStampView.performAutoStamp: demo-värinäpalaute")

    old_auto_when = """            when (res) {
                is StampSubmitResult.Success -> {
                    val nowMs = System.currentTimeMillis()
                    lastSuccessfulStampMs = nowMs
                    lastNetworkFetchMs = nowMs
                    res.updatedState?.let {
                        currentState = it
                        selectedReasonCodeId = it.defaultReasonCode
                        renderStateIfChanged(it, forceRender = true)
                    }
                    ShiftReminderReceiver.cancelActiveStampNotifications(context)
                    ShiftWidgetProvider.updateAllWidgets(context)
                    QuickStampTileService.requestTileUpdate(context)
                    Toast.makeText(
                        context,
                        if (en) "Stamp confirmed ($dirLabel)" else "Leimaus vahvistettu ($dirLabel)",
                        Toast.LENGTH_SHORT
                    ).show()
                    postDelayed(onFinished, 1200L)
                }
                is StampSubmitResult.AlreadyInDirection -> {
                    ShiftReminderReceiver.cancelActiveStampNotifications(context)
                    Toast.makeText(
                        context,
                        if (en) "Already clocked $dirLabel" else "Olet jo leimannut tilaan: $dirLabel",
                        Toast.LENGTH_LONG
                    ).show()
                    loadState(forceNetwork = true, fromSwipe = false)
                    postDelayed(onFinished, 1400L)
                }
                is StampSubmitResult.ValidationRejected -> {
                    Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
                    loadState(forceNetwork = true, fromSwipe = false)
                }
                is StampSubmitResult.Failed -> {
                    Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
                    loadState(forceNetwork = true, fromSwipe = false)
                }
            }"""

    new_auto_when = """            when (res) {
                is StampSubmitResult.Success -> {
                    UiStyleHelper.performStampSuccessHaptic(context)
                    val nowMs = System.currentTimeMillis()
                    lastSuccessfulStampMs = nowMs
                    lastNetworkFetchMs = nowMs
                    res.updatedState?.let {
                        currentState = it
                        selectedReasonCodeId = it.defaultReasonCode
                        renderStateIfChanged(it, forceRender = true)
                    }
                    ShiftReminderReceiver.cancelActiveStampNotifications(context)
                    ShiftWidgetProvider.updateAllWidgets(context)
                    QuickStampTileService.requestTileUpdate(context)
                    Toast.makeText(
                        context,
                        if (en) "Stamp confirmed ($dirLabel)" else "Leimaus vahvistettu ($dirLabel)",
                        Toast.LENGTH_SHORT
                    ).show()
                    postDelayed(onFinished, 1200L)
                }
                is StampSubmitResult.AlreadyInDirection -> {
                    UiStyleHelper.performStampInfoHaptic(context)
                    ShiftReminderReceiver.cancelActiveStampNotifications(context)
                    Toast.makeText(
                        context,
                        if (en) "Already clocked $dirLabel" else "Olet jo leimannut tilaan: $dirLabel",
                        Toast.LENGTH_LONG
                    ).show()
                    loadState(forceNetwork = true, fromSwipe = false)
                    postDelayed(onFinished, 1400L)
                }
                is StampSubmitResult.ValidationRejected -> {
                    UiStyleHelper.performStampErrorHaptic(context)
                    Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
                    loadState(forceNetwork = true, fromSwipe = false)
                }
                is StampSubmitResult.Failed -> {
                    UiStyleHelper.performStampErrorHaptic(context)
                    Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
                    loadState(forceNetwork = true, fromSwipe = false)
                }
            }"""

    text = replace_once(text, old_auto_when, new_auto_when, "NativeStampView.performAutoStamp: tulosten värinäpalautteet")

    old_exec_demo = """            recordDemoStamp(wantIn)
            editComment.setText("")"""
    new_exec_demo = """            recordDemoStamp(wantIn)
            UiStyleHelper.performStampSuccessHaptic(context)
            editComment.setText("")"""
    text = replace_once(text, old_exec_demo, new_exec_demo, "NativeStampView.executePunchNow: demo-vahvistusvärinä")

    old_exec_when = """            when (result) {
                is StampSubmitResult.Success -> {
                    lastSuccessfulStampMs = System.currentTimeMillis()"""
    new_exec_when = """            when (result) {
                is StampSubmitResult.Success -> {
                    UiStyleHelper.performStampSuccessHaptic(context)
                    lastSuccessfulStampMs = System.currentTimeMillis()"""
    text = replace_once(text, old_exec_when, new_exec_when, "NativeStampView.executePunchNow: Success-värinä")

    old_exec_already = """                is StampSubmitResult.AlreadyInDirection -> {
                    ShiftReminderReceiver.cancelActiveStampNotifications(context)
                    loadState(forceNetwork = true, fromSwipe = false)
                }
                is StampSubmitResult.ValidationRejected -> {
                    val root = LinearLayout(context).apply {"""
    new_exec_already = """                is StampSubmitResult.AlreadyInDirection -> {
                    UiStyleHelper.performStampInfoHaptic(context)
                    ShiftReminderReceiver.cancelActiveStampNotifications(context)
                    loadState(forceNetwork = true, fromSwipe = false)
                }
                is StampSubmitResult.ValidationRejected -> {
                    UiStyleHelper.performStampErrorHaptic(context)
                    val root = LinearLayout(context).apply {"""
    text = replace_once(text, old_exec_already, new_exec_already, "NativeStampView.executePunchNow: AlreadyInDirection & ValidationRejected -värinät")

    old_exec_failed = """                is StampSubmitResult.Failed -> {
                    Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                    loadState(forceNetwork = true, fromSwipe = false)
                }"""
    new_exec_failed = """                is StampSubmitResult.Failed -> {
                    UiStyleHelper.performStampErrorHaptic(context)
                    Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                    loadState(forceNetwork = true, fromSwipe = false)
                }"""
    text = replace_once(text, old_exec_failed, new_exec_failed, "NativeStampView.executePunchNow: Failed-virhevärinä")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_quick_stamp_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_call = """        val isSuccess = (style == ResultStyle.SUCCESS)
        performResultHaptic(isSuccess = isSuccess)"""
    new_call = """        val isSuccess = (style == ResultStyle.SUCCESS)
        when (style) {
            ResultStyle.SUCCESS -> UiStyleHelper.performStampSuccessHaptic(this)
            ResultStyle.INFO -> UiStyleHelper.performStampInfoHaptic(this)
            ResultStyle.WARNING, ResultStyle.ERROR -> UiStyleHelper.performStampErrorHaptic(this)
        }"""
    text = replace_once(text, old_call, new_call, "QuickStampActivity.showFinalState: yhtenäiset tuloshaptiikat")

    old_local_fn = """
    private fun performResultHaptic(isSuccess: Boolean) {
        try {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator == null || !vibrator.hasVibrator()) return
            if (isSuccess) {
                vibrator.vibrate(VibrationEffect.createOneShot(38L, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0L, 45L, 70L, 55L), -1))
            }
        } catch (_: Exception) {
        }
    }
"""
    text = replace_once(text, old_local_fn, "", "QuickStampActivity: poistettu päällekkäinen performResultHaptic()")

    if "performResultHaptic" not in text:
        for imp in [
            "import android.os.VibrationEffect\n",
            "import android.os.VibratorManager\n",
            "import android.os.Vibrator\n",
        ]:
            short = imp.strip().split(".")[-1]
            if imp in text and len(re.findall(rf"\b{re.escape(short)}\b", text)) == 1:
                text = replace_once(text, imp, "", f"QuickStampActivity: poistettu käyttämätön {short}-import")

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
        ("QuickStampActivity.kt", patch_quick_stamp_activity),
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
