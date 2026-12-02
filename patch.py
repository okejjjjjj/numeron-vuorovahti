#!/usr/bin/env python3
# Numeron Vuorovahti – Idempotentti patch.py:
# Nimeää sisäkkäiset @launch-etiketit yksilöllisiksi NativeStampView.kt-tiedostossa
# ja korottaa versionCode +1 sekä versionName +1 app/build.gradle.kts-tiedostossa vain muutosten yhteydessä.

import re
import sys
from pathlib import Path

OLD_SAVE_LAUNCH = '                scope.launch {\n                    val res = NumeronApiClient.saveEditedOrMissingStamp(\n                        context = context,\n                        stampId = panelState.stampId,\n                        direction = selectedDir,\n                        reasonCodeId = selectedRcId,\n                        date = selectedDate,\n                        time = selectedTime,\n                        comment = note\n                    )\n                    if (!dialog.isShowing) return@launch'
NEW_SAVE_LAUNCH = '                scope.launch saveStampJob@{\n                    val res = NumeronApiClient.saveEditedOrMissingStamp(\n                        context = context,\n                        stampId = panelState.stampId,\n                        direction = selectedDir,\n                        reasonCodeId = selectedRcId,\n                        date = selectedDate,\n                        time = selectedTime,\n                        comment = note\n                    )\n                    if (!dialog.isShowing) return@saveStampJob'

OLD_DEL_LAUNCH = '                        scope.launch {\n                            val delRes = NumeronApiClient.deleteStamp(context, panelState.stampId, note)\n                            if (!dialog.isShowing) return@launch'
NEW_DEL_LAUNCH = '                        scope.launch deleteStampJob@{\n                            val delRes = NumeronApiClient.deleteStamp(context, panelState.stampId, note)\n                            if (!dialog.isShowing) return@deleteStampJob'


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
    nl = "\r\n" if "\r\n" in raw else "\n"
    return raw.replace("\r\n", "\n"), nl


def write_text_keep_nl(path: Path, content: str, nl: str) -> None:
    out = content.replace("\r\n", "\n")
    if nl == "\r\n":
        out = out.replace("\n", "\r\n")
    path.write_bytes(out.encode("utf-8"))


def replace_once(text: str, old: str, new: str, label: str) -> tuple[str, bool]:
    if old in text:
        print(f"  [PÄIVITETTY] {label}")
        return text.replace(old, new, 1), True
    if new in text:
        print(f"  [OK - jo sovellettu] {label}")
        return text, False
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return text, False


def patch_native_stamp_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    text, c1 = replace_once(text, OLD_SAVE_LAUNCH, NEW_SAVE_LAUNCH, "NativeStampView: yksilöity @saveStampJob-etiketti")
    text, c2 = replace_once(text, OLD_DEL_LAUNCH, NEW_DEL_LAUNCH, "NativeStampView: yksilöity @deleteStampJob-etiketti")
    if c1 or c2:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_build_gradle(path: Path, should_bump: bool) -> bool:
    if not should_bump:
        print("  [OK] Ei muutoksia, versiota ei koroteta")
        return False
    text, nl = read_text_keep_nl(path)
    orig = text
    m_code = re.search(r"versionCode\s*=\s*(\d+)", text)
    if m_code:
        old_v = int(m_code.group(1))
        text = text[:m_code.start()] + f"versionCode = {old_v + 1}" + text[m_code.end():]
        print(f"  [PÄIVITETTY] versionCode {old_v} -> {old_v + 1}")
    m_name = re.search(r'versionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"', text)
    if m_name:
        maj, minor, patch_n = int(m_name.group(1)), int(m_name.group(2)), int(m_name.group(3))
        text = text[:m_name.start()] + f'versionName = "{maj}.{minor}.{patch_n + 1}"' + text[m_name.end():]
        print(f'  [PÄIVITETTY] versionName "{maj}.{minor}.{patch_n}" -> "{maj}.{minor}.{patch_n + 1}"')
    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def main() -> int:
    changed = 0
    nsv_p = find_file("NativeStampView.kt")
    if nsv_p is None:
        print("[VIRHE] NativeStampView.kt ei löytynyt")
        return 1
    print(f"Käsitellään: {nsv_p}")
    if patch_native_stamp_view(nsv_p):
        changed += 1

    gr_p = find_file("build.gradle.kts")
    if gr_p is not None:
        print(f"Käsitellään: {gr_p}")
        if patch_build_gradle(gr_p, should_bump=(changed > 0)):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
