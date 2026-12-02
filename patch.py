#!/usr/bin/env python3
# Numeron Vuorovahti – Idempotentti patch.py:
# Lisää Asetusten "Kirjautuminen ja yhteys" -osioon napin kaikkien sovellustietojen
# poistamiseen sekä erillisen vahvistuskysymyksen kalenterimerkintöjen poistamisesta.

import re
import sys
from pathlib import Path

OLD_ANCHOR = '        authCard.addView(TextView(context).apply {\n            text = if (en) "Read privacy policy →" else "Lue tietoturvaseloste →"\n            textSize = 12.5f\n            setTypeface(null, Typeface.BOLD)\n            setTextColor(accentColor)\n            paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG\n            setPadding(0, dp(4), 0, dp(2))\n            setOnClickListener { openPrivacyPolicy() }\n        })'
WIPE_BLOCK = '\n\n        fun wipeLocalAppData(appCtx: Context) {\n            SecureCredentialManager.clearCredentials(appCtx)\n            SessionCookieStore.clear(appCtx)\n            PeriodBalanceManager.clearAllBaselines(appCtx)\n            CalendarChangeTracker.clearChanges(appCtx)\n            ShiftReminderReceiver.cancelActiveStampNotifications(appCtx)\n            appCtx.cacheDir?.listFiles()?.forEach { f ->\n                if (f.isFile && (f.name.endsWith(".json") || f.name.endsWith(".tmp"))) {\n                    try { f.delete() } catch (_: Exception) {}\n                }\n            }\n            java.io.File(appCtx.cacheDir, "shared_schedules").listFiles()?.forEach { f ->\n                try { f.delete() } catch (_: Exception) {}\n            }\n            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)\n                .edit()\n                .clear()\n                .apply()\n            ShiftWidgetProvider.updateAllWidgets(appCtx)\n            QuickStampTileService.requestTileUpdate(appCtx)\n        }\n\n        val btnDeleteAllData = Button(context).apply {\n            text = if (en) "Delete all my data from the app" else "Poista kaikki tietoni sovelluksesta"\n            styleButton(this, themeNegBg, themeNegBd, themeNegFg)\n            setOnClickListener {\n                UiStyleHelper.performTickHaptic(it)\n                showConfirmSheet(\n                    header = if (en) "Delete all app data?" else "Poistetaanko kaikki tiedot?",\n                    message = if (en) {\n                        "This deletes saved credentials, session cookies, organization settings, period balance history, and local caches from the app."\n                    } else {\n                        "Tämä poistaa sovelluksesta tallennetut tunnukset, istuntotiedot, organisaatioasetukset, jaksojen saldohistorian ja paikalliset välimuistit."\n                    },\n                    positiveLabel = if (en) "Delete all data" else "Poista kaikki",\n                    negativeLabel = if (en) "Cancel" else "Peruuta",\n                    positiveDanger = true,\n                    onPositive = {\n                        val appCtx = context.applicationContext\n                        val targetCalId = CalendarSyncHelper.getTargetCalendarId(appCtx)\n                        CoroutineScope(Dispatchers.IO).launch {\n                            wipeLocalAppData(appCtx)\n                            val futureCount = if (targetCalId != null) {\n                                CalendarSyncHelper.countFutureSyncedEvents(appCtx, targetCalId)\n                            } else {\n                                0\n                            }\n                            withContext(Dispatchers.Main) {\n                                val act = context as? Activity\n                                if (act != null && (act.isFinishing || act.isDestroyed)) return@withContext\n                                fun finishWipe(deletedCalEvents: Boolean = false) {\n                                    isDialogDismissed = true\n                                    try { dialog.dismiss() } catch (_: Exception) {}\n                                    onSaved()\n                                    val msg = if (en) {\n                                        if (deletedCalEvents) "All app data and synced calendar events deleted"\n                                        else "All local app data deleted"\n                                    } else {\n                                        if (deletedCalEvents) "Kaikki sovellustiedot ja kalenterimerkinnät poistettu"\n                                        else "Kaikki sovelluksen paikalliset tiedot poistettu"\n                                    }\n                                    Toast.makeText(appCtx, msg, Toast.LENGTH_SHORT).show()\n                                }\n                                if (targetCalId != null && futureCount > 0) {\n                                    showConfirmSheet(\n                                        header = if (en) "Delete calendar events?" else "Poistetaanko kalenterimerkinnät?",\n                                        message = if (en) {\n                                            "Do you also want to delete the upcoming shifts added to Google Calendar by this app ($futureCount events)?"\n                                        } else {\n                                            "Poistetaanko myös tämän sovelluksen Google-kalenteriin lisäämät tulevat työvuorot ($futureCount kpl)?"\n                                        },\n                                        positiveLabel = if (en) "Delete events" else "Poista merkinnät",\n                                        negativeLabel = if (en) "Keep events" else "Säilytä merkinnät",\n                                        positiveDanger = true,\n                                        onPositive = {\n                                            CoroutineScope(Dispatchers.IO).launch {\n                                                CalendarSyncHelper.deleteFutureSyncedEvents(appCtx, targetCalId)\n                                                withContext(Dispatchers.Main) {\n                                                    finishWipe(deletedCalEvents = true)\n                                                }\n                                            }\n                                        },\n                                        onNegative = { finishWipe(deletedCalEvents = false) }\n                                    )\n                                } else {\n                                    finishWipe(deletedCalEvents = false)\n                                }\n                            }\n                        }\n                    }\n                )\n            }\n        }\n        authCard.addView(\n            btnDeleteAllData,\n            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {\n                topMargin = dp(10)\n            }\n        )'
MARKER = "fun wipeLocalAppData(appCtx: Context)"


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
    if MARKER in text:
        print("  [OK - jo sovellettu] SettingsDialogHelper: tietojen poistopainike ja kalenterimerkintöjen kysely")
        return False
    if OLD_ANCHOR in text:
        updated = text.replace(OLD_ANCHOR, OLD_ANCHOR + WIPE_BLOCK, 1)
        write_text_keep_nl(path, updated, nl)
        print("  [PÄIVITETTY] SettingsDialogHelper: lisätty tietojen poistopainike ja kalenterimerkintöjen kysely")
        return True
    print("  [VAROITUS - kohdetta ei löytynyt] SettingsDialogHelper")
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
