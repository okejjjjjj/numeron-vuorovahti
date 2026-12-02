#!/usr/bin/env python3
# Numeron Vuorovahti – Idempotentti patch.py: kalenterivälimuistin debug-tyhjennysnappi

import re
import sys
from pathlib import Path

OLD_NAC_END = '    fun getMonthCacheSavedAtMs(context: Context, year: Int, month: Int): Long {\n        val file = monthCacheFile(context, year, month)\n        return if (file.exists()) file.lastModified() else 0L\n    }\n}'
NEW_NAC_END = '    fun getMonthCacheSavedAtMs(context: Context, year: Int, month: Int): Long {\n        val file = monthCacheFile(context, year, month)\n        return if (file.exists()) file.lastModified() else 0L\n    }\n\n    fun clearCalendarDisplayCache(context: Context): Int {\n        synchronized(cacheIoLock) {\n            var deletedCount = 0\n            val dir = context.cacheDir ?: return 0\n            val files = dir.listFiles() ?: return 0\n            for (f in files) {\n                if (f.isFile && f.name.startsWith("vv_month_") && f.name.endsWith(".json")) {\n                    if (f.delete()) deletedCount++\n                }\n            }\n            return deletedCount\n        }\n    }\n}'

OLD_NSV_REFRESH = '    fun refreshFromCacheAndNetwork() {\n        applyThemeColors(reRenderGrid = false)\n        loadMonth(forceNetwork = true, fromSwipe = false)\n    }'
NEW_NSV_REFRESH = '    fun refreshFromCacheAndNetwork() {\n        applyThemeColors(reRenderGrid = false)\n        loadMonth(forceNetwork = true, fromSwipe = false)\n    }\n\n    fun clearCalendarCacheAndReload(): Int {\n        val deleted = NumeronApiClient.clearCalendarDisplayCache(context)\n        clearMemoryMonths()\n        adjacentDayMap = emptyMap()\n        adjacentLoadedMonths = emptySet()\n        currentMonthLoaded = false\n        lastRenderedRenderKey = null\n        lastRenderedData = null\n        lastRenderedAdjacentMap = null\n        applyThemeColors(reRenderGrid = false)\n        loadMonth(forceNetwork = true, fromSwipe = false)\n        return deleted\n    }'

OLD_SDH_SIG = '    fun showSettingsDialog(\n        context: Context,\n        onManualSync: () -> Unit,\n        onManageChanges: () -> Unit,\n        onTestNotification: (Int) -> Unit,\n        onSaved: () -> Unit\n    ) {'
NEW_SDH_SIG = '    fun showSettingsDialog(\n        context: Context,\n        onManualSync: () -> Unit,\n        onManageChanges: () -> Unit,\n        onTestNotification: (Int) -> Unit,\n        onSaved: () -> Unit,\n        onClearCalendarCache: (() -> Int)? = null\n    ) {'

OLD_SDH_VAR = '        var dialogRef: Dialog? = null'
NEW_SDH_VAR = '        var dialogRef: Dialog? = null\n        var btnClearCacheRef: Button? = null\n        var debugCacheTapCount = 0\n        var lastDebugCacheTapMs = 0L'

OLD_SDH_PRIV = '        authCard.addView(TextView(context).apply {\n            text = if (en) "Read privacy policy →" else "Lue tietoturvaseloste →"\n            textSize = 12.5f\n            setTypeface(null, Typeface.BOLD)\n            setTextColor(accentColor)\n            paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG\n            setPadding(0, dp(4), 0, dp(2))\n            setOnClickListener { openPrivacyPolicy() }\n        })'
NEW_SDH_PRIV = '        authCard.addView(TextView(context).apply {\n            text = if (en) "Read privacy policy →" else "Lue tietoturvaseloste →"\n            textSize = 12.5f\n            setTypeface(null, Typeface.BOLD)\n            setTextColor(accentColor)\n            paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG\n            setPadding(0, dp(4), 0, dp(2))\n            setOnClickListener { openPrivacyPolicy() }\n        })\n        authCard.addView(TextView(context).apply {\n            text = if (en) {\n                "Local cache & diagnostic options are hidden by default."\n            } else {\n                "Paikalliset välimuisti- ja vianmääritysasetukset ovat oletuksena piilossa."\n            }\n            textSize = 11f\n            setTextColor(mutedTextColor)\n            setPadding(0, dp(2), 0, dp(2))\n            setOnClickListener {\n                val now = System.currentTimeMillis()\n                if (now - lastDebugCacheTapMs > 2000L) {\n                    debugCacheTapCount = 0\n                }\n                lastDebugCacheTapMs = now\n                debugCacheTapCount += 1\n                if (debugCacheTapCount >= 5) {\n                    debugCacheTapCount = 0\n                    btnClearCacheRef?.visibility = View.VISIBLE\n                    Toast.makeText(\n                        context,\n                        if (en) {\n                            "Cache clear button revealed at bottom of About tab"\n                        } else {\n                            "Välimuistin tyhjennysnappi avattu Tietoja-välilehden alaosaan"\n                        },\n                        Toast.LENGTH_SHORT\n                    ).show()\n                }\n            }\n        })'

OLD_SDH_ABOUT_END = '        aboutCard.addView(TextView(context).apply {\n            text = if (en) {\n                "This is an independent, unofficial third-party client application. Numeron vuorovahti is not affiliated with Visma, Numeron, or any other entity."\n            } else {\n                "Tämä on itsenäinen, epävirallinen kolmannen osapuolen asiakassovellus. Numeron vuorovahti ei ole millään tavalla sidoksissa Vismaan, Numeroniin tai muihin mahdollisiin tahoihin."\n            }\n            textSize = 11f\n            setTextColor(mutedTextColor)\n            setPadding(0, dp(10), 0, dp(2))\n        })'
NEW_SDH_ABOUT_END = '        aboutCard.addView(TextView(context).apply {\n            text = if (en) {\n                "This is an independent, unofficial third-party client application. Numeron vuorovahti is not affiliated with Visma, Numeron, or any other entity."\n            } else {\n                "Tämä on itsenäinen, epävirallinen kolmannen osapuolen asiakassovellus. Numeron vuorovahti ei ole millään tavalla sidoksissa Vismaan, Numeroniin tai muihin mahdollisiin tahoihin."\n            }\n            textSize = 11f\n            setTextColor(mutedTextColor)\n            setPadding(0, dp(10), 0, dp(2))\n        })\n\n        val btnClearCache = Button(context).apply {\n            text = if (en) "Clear calendar cache (debug)" else "Tyhjennä kalenterivälimuisti (debug)"\n            styleButton(this, themeBtnHex, themeBorderHex, themeWarnIcon)\n            visibility = View.GONE\n            setOnClickListener {\n                UiStyleHelper.performTickHaptic(it)\n                val deletedCount = if (onClearCalendarCache != null) {\n                    onClearCalendarCache.invoke()\n                } else {\n                    NumeronApiClient.clearCalendarDisplayCache(context)\n                }\n                Toast.makeText(\n                    context,\n                    if (en) {\n                        "Cleared calendar cache ($deletedCount files)"\n                    } else {\n                        "Kalenterivälimuisti tyhjennetty ($deletedCount tiedostoa)"\n                    },\n                    Toast.LENGTH_SHORT\n                ).show()\n            }\n        }\n        btnClearCacheRef = btnClearCache\n        aboutCard.addView(btnClearCache)'

OLD_MA_ON_SAVED_END = '                    navigateToTab(currentTab)\n                    requestNeededPermissionsForSettings()\n                }\n            )'
NEW_MA_ON_SAVED_END = '                    navigateToTab(currentTab)\n                    requestNeededPermissionsForSettings()\n                },\n                onClearCalendarCache = {\n                    ensureNativeShiftsView().clearCalendarCacheAndReload()\n                }\n            )'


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


def replace_once(text: str, old: str, new: str, label: str) -> str:
    if old and new and old in new:
        if new in text:
            print(f"  [OK - jo sovellettu] {label}")
            return text
        if old in text:
            print(f"  [PÄIVITETTY] {label}")
            return text.replace(old, new, 1)
    else:
        if old in text:
            print(f"  [PÄIVITETTY] {label}")
            return text.replace(old, new, 1)
        if new and new in text:
            print(f"  [OK - jo sovellettu] {label}")
            return text
    print(f"  [VAROITUS - kohdetta ei löytynyt] {label}")
    return text


def patch_api_client(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    updated = replace_once(text, OLD_NAC_END, NEW_NAC_END, "NumeronApiClient: clearCalendarDisplayCache")
    if updated != text:
        write_text_keep_nl(path, updated, nl)
        return True
    return False


def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    updated = replace_once(text, OLD_NSV_REFRESH, NEW_NSV_REFRESH, "NativeShiftsView: clearCalendarCacheAndReload")
    if updated != text:
        write_text_keep_nl(path, updated, nl)
        return True
    return False


def patch_settings_dialog(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = replace_once(text, OLD_SDH_SIG, NEW_SDH_SIG, "SettingsDialogHelper: onClearCalendarCache-parametri")
    text = replace_once(text, OLD_SDH_VAR, NEW_SDH_VAR, "SettingsDialogHelper: 5 painalluksen laskuri ja nappiviittaus")
    text = replace_once(text, OLD_SDH_PRIV, NEW_SDH_PRIV, "SettingsDialogHelper: 5 painalluksen piiloavaus tietoturvaselosteen alle")
    text = replace_once(text, OLD_SDH_ABOUT_END, NEW_SDH_ABOUT_END, "SettingsDialogHelper: tyhjennysnappi Tietoja-välilehden alimmaksi")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    return False


def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    updated = replace_once(text, OLD_MA_ON_SAVED_END, NEW_MA_ON_SAVED_END, "MainActivity: kytketty clearCalendarCacheAndReload")
    if updated != text:
        write_text_keep_nl(path, updated, nl)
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
    for fn, handler in [
        ("NumeronApiClient.kt", patch_api_client),
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("SettingsDialogHelper.kt", patch_settings_dialog),
        ("MainActivity.kt", patch_main_activity),
    ]:
        p = find_file(fn)
        if p is not None:
            print(f"Käsitellään: {p}")
            if handler(p):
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
