#!/usr/bin/env python3
# Numeron Vuorovahti - Auditointikorjaukset & viikkoluettelon toivepillerin linkitys (patch.py)
#
# 1. SettingsSystemHelper.kt:
#    - Lisää wipeLocalAppData()-metodiin puuttuvat muistivälimuistien tyhjennykset:
#      NumeronApiClient.clearStampPanelCaches(appCtx) & NumeronRequestsApi.clearFormTemplateCache(appCtx)
#    - Siirtää NumeronPrefs.edit().clear().apply() ennen SecureCredentialManager.clearCredentials(appCtx) -kutsua,
#      jotta demo_mode = true jää siististi voimaan ilman turhaa ylikirjoitusta
# 2. values-fi/strings.xml & values/strings.xml:
#    - Poistaa 6 käyttämätöntä merkkijonoa:
#      ui_bc606d4e, ui_8e6557bb, ui_24b39b86, ui_573b3088, ui_c8caa66d, ui_99b60cf4
# 3. NativeShiftsView.kt & MainActivity.kt:
#    - Lisää NativeShiftsView-konstruktoriin onEditRequest: ((Int) -> Unit)? = null -kutsun,
#      joka avaa ensureNativeRequestsView().openRequestFormSheet(requestId = id) muokkaustilassa
# 4. NativeShiftsWeekListSheet.kt:
#    - Linkittää viikkoluettelon toivepillerin suoraan toiveen muokkauslomakkeeseen,
#      kun matchedReq != null && matchedReq.id > 0 (rippleHairlineBg + klikkauskuuntelija)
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


# 1. SettingsSystemHelper.kt
def patch_settings_system_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_block = """        SecureCredentialManager.clearCredentials(appCtx)
        BackgroundAuthHelper.clearSessionCache(appCtx)
        NativeBulletinsSheet.clearDemoState()
        PeriodBalanceManager.clearAllBaselines(appCtx)
        CalendarSyncHelper.clearCachedShifts(appCtx)
        CalendarChangeTracker.clearChanges(appCtx)
        ShiftReminderReceiver.cancelActiveStampNotifications(appCtx)
        appCtx.cacheDir?.listFiles()?.forEach { f ->
            if (f.isFile && (f.name.endsWith(".json") || f.name.endsWith(".tmp"))) {
                try { f.delete() } catch (_: Exception) {}
            }
        }
        NumeronCacheStore.clearMemoryCaches()
        File(appCtx.cacheDir, "shared_schedules").listFiles()?.forEach { f ->
            try { f.delete() } catch (_: Exception) {}
        }
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()"""

    new_block = """        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
        SecureCredentialManager.clearCredentials(appCtx)
        BackgroundAuthHelper.clearSessionCache(appCtx)
        NumeronApiClient.clearStampPanelCaches(appCtx)
        NumeronRequestsApi.clearFormTemplateCache(appCtx)
        NativeBulletinsSheet.clearDemoState()
        PeriodBalanceManager.clearAllBaselines(appCtx)
        CalendarSyncHelper.clearCachedShifts(appCtx)
        CalendarChangeTracker.clearChanges(appCtx)
        ShiftReminderReceiver.cancelActiveStampNotifications(appCtx)
        appCtx.cacheDir?.listFiles()?.forEach { f ->
            if (f.isFile && (f.name.endsWith(".json") || f.name.endsWith(".tmp"))) {
                try { f.delete() } catch (_: Exception) {}
            }
        }
        NumeronCacheStore.clearMemoryCaches()
        File(appCtx.cacheDir, "shared_schedules").listFiles()?.forEach { f ->
            try { f.delete() } catch (_: Exception) {}
        }"""

    if old_block in text:
        text = text.replace(old_block, new_block, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsSystemHelper.kt: muistivälimuistien tyhjennys & prefs-järjestys")
        return True
    print("  [OK - jo sovellettu] SettingsSystemHelper.kt")
    return False


# 2. values-fi/strings.xml & values/strings.xml
UNUSED_KEYS = [
    "ui_bc606d4e",
    "ui_8e6557bb",
    "ui_24b39b86",
    "ui_573b3088",
    "ui_c8caa66d",
    "ui_99b60cf4",
]


def patch_strings(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    for key in UNUSED_KEYS:
        text = re.sub(rf'^[ \t]*<string name="{re.escape(key)}">.*?</string>[ \t]*\n', "", text, flags=re.MULTILINE)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.parent.name}/{path.name}: poistettu 6 käyttämätöntä merkkijonoa")
        return True
    print(f"  [OK - jo sovellettu] {path.parent.name}/{path.name}")
    return False


# 3. NativeShiftsView.kt
def patch_native_shifts_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_ctor = """class NativeShiftsView(
    context: Context,
    internal val scope: CoroutineScope,
    internal val onOpenRequestSheet: (preselectedDate: LocalDate, preselectedTypeId: Int?, title: String) -> Unit
) : LinearLayout(context) {"""

    new_ctor = """class NativeShiftsView(
    context: Context,
    internal val scope: CoroutineScope,
    internal val onOpenRequestSheet: (preselectedDate: LocalDate, preselectedTypeId: Int?, title: String) -> Unit,
    internal val onEditRequest: ((requestId: Int) -> Unit)? = null
) : LinearLayout(context) {"""

    if old_ctor in text:
        text = text.replace(old_ctor, new_ctor, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsView.kt: lisätty onEditRequest-callback")
        return True
    print("  [OK - jo sovellettu] NativeShiftsView.kt")
    return False


# 4. MainActivity.kt
def patch_main_activity(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_init = """        val v = NativeShiftsView(
            context = this,
            scope = scope,
            onOpenRequestSheet = { preselectedDate, preselectedTypeId, _ ->
                ensureNativeRequestsView().openRequestFormSheet(
                    requestId = null,
                    preselectedDate = preselectedDate,
                    preselectedTypeId = preselectedTypeId
                )
            }
        )"""

    new_init = """        val v = NativeShiftsView(
            context = this,
            scope = scope,
            onOpenRequestSheet = { preselectedDate, preselectedTypeId, _ ->
                ensureNativeRequestsView().openRequestFormSheet(
                    requestId = null,
                    preselectedDate = preselectedDate,
                    preselectedTypeId = preselectedTypeId
                )
            },
            onEditRequest = { reqId ->
                ensureNativeRequestsView().openRequestFormSheet(requestId = reqId)
            }
        )"""

    if old_init in text:
        text = text.replace(old_init, new_init, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt: kytketty onEditRequest -> openRequestFormSheet(requestId)")
        return True
    print("  [OK - jo sovellettu] MainActivity.kt")
    return False


# 5. NativeShiftsWeekListSheet.kt
def patch_week_list_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_pill = """                dayCard.addView(
                    TextView(context).apply {
                        text = displayText
                        setTextColor(UiStyleHelper.parseColorCached(rFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(null, Typeface.BOLD)
                        background = UiStyleHelper.hairlineBg(context, rBg, 8f, rBd)
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        UiStyleHelper.applyTabularNums(this)
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )"""

    new_pill = """                val editReqId = matchedReq?.id?.takeIf { it > 0 }
                val canEditReq = editReqId != null && onEditRequest != null
                dayCard.addView(
                    TextView(context).apply {
                        text = displayText
                        setTextColor(UiStyleHelper.parseColorCached(rFg))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTypeface(null, Typeface.BOLD)
                        background = if (canEditReq) {
                            UiStyleHelper.rippleHairlineBg(context, rBg, 8f, strokeHex = rBd)
                        } else {
                            UiStyleHelper.hairlineBg(context, rBg, 8f, rBd)
                        }
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        UiStyleHelper.applyTabularNums(this)
                        if (canEditReq && editReqId != null) {
                            setOnClickListener {
                                UiStyleHelper.performTickHaptic(it)
                                dialog.dismiss()
                                onEditRequest?.invoke(editReqId)
                            }
                        }
                    },
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
                )"""

    if old_pill in text:
        text = text.replace(old_pill, new_pill, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsWeekListSheet.kt: toivepilleri linkitetty muokkauslomakkeeseen")
        return True
    print("  [OK - jo sovellettu] NativeShiftsWeekListSheet.kt")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, fn in [
        ("SettingsSystemHelper.kt", patch_settings_system_helper),
        ("NativeShiftsView.kt", patch_native_shifts_view),
        ("MainActivity.kt", patch_main_activity),
        ("NativeShiftsWeekListSheet.kt", patch_week_list_sheet),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    for rel in [
        "app/src/main/res/values-fi/strings.xml",
        "app/src/main/res/values/strings.xml",
    ]:
        sp = root / rel
        if not sp.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {rel}")
            return 1
        if patch_strings(sp):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
