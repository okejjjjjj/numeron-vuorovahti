#!/usr/bin/env python3
# Numeron Vuorovahti – Idempotentti patch.py:
# Poistaa välimuistin tyhjennysnapin piilotetun 5x-napautuslohkon SettingsDialogHelper.kt:stä
# ja korottaa versionCode +1 sekä versionName +1 app/build.gradle.kts-tiedostossa vain muutosten yhteydessä.

import re
import sys
from pathlib import Path

OLD_BLOCK = '        authCard.addView(TextView(context).apply {\n            text = if (en) {\n                " "\n            } else {\n                " "\n            }\n            textSize = 11f\n            setTextColor(mutedTextColor)\n            setPadding(0, dp(2), 0, dp(2))\n            setOnClickListener {\n                val now = System.currentTimeMillis()\n                if (now - lastDebugCacheTapMs > 2000L) {\n                    debugCacheTapCount = 0\n                }\n                lastDebugCacheTapMs = now\n                debugCacheTapCount += 1\n                if (debugCacheTapCount >= 5) {\n                    debugCacheTapCount = 0\n                    btnClearCacheRef?.visibility = View.VISIBLE\n                    Toast.makeText(\n                        context,\n                        if (en) {\n                            "Cache clear button revealed at bottom of About tab"\n                        } else {\n                            "Välimuistin tyhjennysnappi avattu Tietoja-välilehden alaosaan"\n                        },\n                        Toast.LENGTH_SHORT\n                    ).show()\n                }\n            }\n        })\n'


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


def patch_settings_dialog_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    if OLD_BLOCK in text:
        updated = text.replace(OLD_BLOCK, "", 1)
        write_text_keep_nl(path, updated, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper: poistettu piilotetun välimuistinapin jäänne")
        return True
    print("  [OK - jo poistettu] SettingsDialogHelper: piilotetun välimuistinapin jäänne")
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
    sdh_p = find_file("SettingsDialogHelper.kt")
    if sdh_p is None:
        print("[VIRHE] SettingsDialogHelper.kt ei löytynyt")
        return 1
    print(f"Käsitellään: {sdh_p}")
    if patch_settings_dialog_helper(sdh_p):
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
