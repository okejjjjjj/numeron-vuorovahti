#!/usr/bin/env python3
# Numeron Vuorovahti – Idempotentti patch.py:
# Korjaa "Poista kaikki tietoni sovelluksesta" -toiminnon viittaukset ja kalenterimerkintöjen kyselyn.

import re
import sys
from pathlib import Path

OLD_COLORS = '        val (themeWarnBg, _, themeWarnFg) = UiStyleHelper.warningColors(context)'
NEW_COLORS = (
    '        val (themeWarnBg, _, themeWarnFg) = UiStyleHelper.warningColors(context)\n'
    '        val (themeNegBg, themeNegBd, themeNegFg) = UiStyleHelper.negativeColors(context)'
)

OLD_CONFIRM_REF = '        var isDialogDismissed = false'
NEW_CONFIRM_REF = (
    '        var isDialogDismissed = false\n'
    '        var openConfirmSheetFn: ((String, String, String, String, Boolean, () -> Unit, () -> Unit) -> Unit)? = null'
)

OLD_CONFIRM_BIND = '            sheet.show()\n        }\n\n        btnSync.setOnClickListener'
NEW_CONFIRM_BIND = (
    '            sheet.show()\n        }\n'
    '        openConfirmSheetFn = { h, m, posL, negL, danger, onPos, onNeg ->\n'
    '            showConfirmSheet(h, m, posL, negL, danger, onPos, onNeg)\n'
    '        }\n\n'
    '        btnSync.setOnClickListener'
)

PRIVACY_MARKER = '            setOnClickListener { openPrivacyPolicy() }\n        })'

WIPE_BLOCK = """

        fun wipeLocalAppData(appCtx: Context) {
            SecureCredentialManager.clearCredentials(appCtx)
            SessionCookieStore.clear(appCtx)
            PeriodBalanceManager.clearAllBaselines(appCtx)
            CalendarChangeTracker.clearChanges(appCtx)
            ShiftReminderReceiver.cancelActiveStampNotifications(appCtx)
            appCtx.cacheDir?.listFiles()?.forEach { f ->
                if (f.isFile && (f.name.endsWith(".json") || f.name.endsWith(".tmp"))) {
                    try { f.delete() } catch (_: Exception) {}
                }
            }
            java.io.File(appCtx.cacheDir, "shared_schedules").listFiles()?.forEach { f ->
                try { f.delete() } catch (_: Exception) {}
            }
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .apply()
            ShiftWidgetProvider.updateAllWidgets(appCtx)
            QuickStampTileService.requestTileUpdate(appCtx)
        }

        val btnDeleteAllData = Button(context).apply {
            text = if (en) "Delete all my data from the app" else "Poista kaikki tietoni sovelluksesta"
            styleButton(this, themeNegBg, themeNegBd, themeNegFg)
            setOnClickListener {
                UiStyleHelper.performTickHaptic(it)
                openConfirmSheetFn?.invoke(
                    if (en) "Delete all app data?" else "Poistetaanko kaikki tiedot?",
                    if (en) {
                        "This deletes saved credentials, session cookies, organization settings, period balance history, and local caches from the app."
                    } else {
                        "Tämä poistaa sovelluksesta tallennetut tunnukset, istuntotiedot, organisaatioasetukset, jaksojen saldohistorian ja paikalliset välimuistit."
                    },
                    if (en) "Delete all data" else "Poista kaikki",
                    if (en) "Cancel" else "Peruuta",
                    true,
                    {
                        val appCtx = context.applicationContext
                        val targetCalId = CalendarSyncHelper.getTargetCalendarId(appCtx)
                        CoroutineScope(Dispatchers.IO).launch {
                            wipeLocalAppData(appCtx)
                            val futureCount = if (targetCalId != null) {
                                CalendarSyncHelper.countFutureSyncedEvents(appCtx, targetCalId)
                            } else {
                                0
                            }
                            withContext(Dispatchers.Main) {
                                val act = context as? Activity
                                if (act != null && (act.isFinishing || act.isDestroyed)) return@withContext
                                fun finishWipe(deletedCalEvents: Boolean = false) {
                                    isDialogDismissed = true
                                    try { dialogRef?.dismiss() } catch (_: Exception) {}
                                    onSaved()
                                    val msg = if (en) {
                                        if (deletedCalEvents) "All app data and synced calendar events deleted"
                                        else "All local app data deleted"
                                    } else {
                                        if (deletedCalEvents) "Kaikki sovellustiedot ja kalenterimerkinnät poistettu"
                                        else "Kaikki sovelluksen paikalliset tiedot poistettu"
                                    }
                                    Toast.makeText(appCtx, msg, Toast.LENGTH_SHORT).show()
                                }
                                if (targetCalId != null && futureCount > 0) {
                                    openConfirmSheetFn?.invoke(
                                        if (en) "Delete calendar events?" else "Poistetaanko kalenterimerkinnät?",
                                        if (en) {
                                            "Do you also want to delete the upcoming shifts added to Google Calendar by this app ($futureCount events)?"
                                        } else {
                                            "Poistetaanko myös tämän sovelluksen Google-kalenteriin lisäämät tulevat työvuorot ($futureCount kpl)?"
                                        },
                                        if (en) "Delete events" else "Poista merkinnät",
                                        if (en) "Keep events" else "Säilytä merkinnät",
                                        true,
                                        {
                                            CoroutineScope(Dispatchers.IO).launch {
                                                CalendarSyncHelper.deleteFutureSyncedEvents(appCtx, targetCalId)
                                                withContext(Dispatchers.Main) {
                                                    finishWipe(deletedCalEvents = true)
                                                }
                                            }
                                        },
                                        { finishWipe(deletedCalEvents = false) }
                                    )
                                } else {
                                    finishWipe(deletedCalEvents = false)
                                }
                            }
                        }
                    },
                    {}
                )
            }
        }
        authCard.addView(
            btnDeleteAllData,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
        )"""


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
    orig = text

    if OLD_COLORS in text:
        text = text.replace(OLD_COLORS, NEW_COLORS, 1)
        print("  [PÄIVITETTY] themeNegBg, themeNegBd, themeNegFg")

    if OLD_CONFIRM_REF in text:
        text = text.replace(OLD_CONFIRM_REF, NEW_CONFIRM_REF, 1)
        print("  [PÄIVITETTY] openConfirmSheetFn-viite")

    if OLD_CONFIRM_BIND in text:
        text = text.replace(OLD_CONFIRM_BIND, NEW_CONFIRM_BIND, 1)
        print("  [PÄIVITETTY] openConfirmSheetFn-kytkentä")

    wipe_start = text.find("\n\n        fun wipeLocalAppData(appCtx: Context)")
    add_view_marker = "        authCard.addView(\n            btnDeleteAllData,"
    if wipe_start != -1:
        add_view_pos = text.find(add_view_marker, wipe_start)
        if add_view_pos != -1:
            lp_end = text.find("\n        )", add_view_pos)
            if lp_end != -1:
                block_end = lp_end + len("\n        )")
                text = text[:wipe_start] + WIPE_BLOCK + text[block_end:]
                print("  [PÄIVITETTY] korvattu btnDeleteAllData-lohko")
    elif PRIVACY_MARKER in text and "fun wipeLocalAppData(appCtx: Context)" not in text:
        text = text.replace(PRIVACY_MARKER, PRIVACY_MARKER + WIPE_BLOCK, 1)
        print("  [PÄIVITETTY] lisätty btnDeleteAllData-lohko")

    if text != orig:
        write_text_keep_nl(path, text, nl)
        return True
    print("  [OK - ei muutoksia]")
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
