#!/usr/bin/env python3
# Numeron Vuorovahti - Vanhojen versioiden migraatio- ja varapolkujen poisto (patch.py)
#
# 1. SecureCredentialManager.kt:
#    - Poistaa salaamattomien NumeronPrefs-tunnusten migraation (migrateLegacyIfNeeded)
#      ja varaluvun; säilyttää demo_mode=true -asetuksen clearCredentials()-metodissa
# 2. CalendarSyncHelper.kt:
#    - Poistaa vanhan cached_work_shifts_json SharedPreferences -migraation ja
#      legacyShiftsMigrated-lipun (toimii sekä ennen että jälkeen Osa 2 -patchin)
# 3. NumeronCacheStore.kt, BackgroundAuthHelper.kt & DemoModeHelper.kt:
#    - Poistaa vanhan bulletin_request_deadlines_json-avaimen siivouspolun
#      (cleanupLegacyDeadlinesPrefIfNeeded, LEGACY_KEY_BULLETIN_DEADLINES, PREFS_NAME)
# 4. NativeBulletinsSheet.kt:
#    - Poistaa legacyBulletinFingerprint()-funktion ja vanhan muodon sormenjälkitarkistukset
# 5. UiStyleHelper.kt:
#    - Poistaa vanhan amoled_black_theme-booleanin luvun ja kirjoituksen (käytetään pelkkää theme_mode-avainta)
#
# Huom: app/build.gradle.kts-versiota ei koroteta, koska .github/workflows/build.yml hoitaa versionkorotuksen.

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


# 1. SecureCredentialManager.kt
def patch_secure_credential_manager(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace(
        '    private const val LEGACY_PREFS_NAME = "NumeronPrefs"\n',
        '    private const val PREFS_NAME = "NumeronPrefs"\n',
    )

    old_migrate_and_load = """    private fun migrateLegacyIfNeeded(context: Context) {
        val legacyPrefs = context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
        val legacyUser = legacyPrefs.getString("username", null)
        val legacyPass = legacyPrefs.getString("password", null)
        if (!legacyUser.isNullOrEmpty() || !legacyPass.isNullOrEmpty()) {
            val enc = getEncryptedPrefs(context)
            if (enc != null) {
                enc.edit().apply {
                    if (!legacyUser.isNullOrEmpty() && enc.getString(KEY_USERNAME, null).isNullOrEmpty()) {
                        putString(KEY_USERNAME, legacyUser)
                    }
                    if (!legacyPass.isNullOrEmpty() && enc.getString(KEY_PASSWORD, null).isNullOrEmpty()) {
                        putString(KEY_PASSWORD, legacyPass)
                    }
                    apply()
                }
                legacyPrefs.edit().remove("username").remove("password").apply()
            }
        }
    }

    private fun ensureCredentialsLoaded(context: Context) {
        if (credentialsLoaded) return
        synchronized(this) {
            if (credentialsLoaded) return
            migrateLegacyIfNeeded(context)
            val enc = getEncryptedPrefs(context)
            var u = enc?.getString(KEY_USERNAME, null)?.takeIf { it.isNotEmpty() }
            var p = enc?.getString(KEY_PASSWORD, null)?.takeIf { it.isNotEmpty() }
            if (u == null || p == null) {
                val legacyPrefs = context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
                if (u == null) u = legacyPrefs.getString("username", null)?.takeIf { it.isNotEmpty() }
                if (p == null) p = legacyPrefs.getString("password", null)?.takeIf { it.isNotEmpty() }
            }
            cachedUsername = u
            cachedPassword = p
            credentialsLoaded = true
        }
    }"""

    new_load = """    private fun ensureCredentialsLoaded(context: Context) {
        if (credentialsLoaded) return
        synchronized(this) {
            if (credentialsLoaded) return
            val enc = getEncryptedPrefs(context)
            cachedUsername = enc?.getString(KEY_USERNAME, null)?.takeIf { it.isNotEmpty() }
            cachedPassword = enc?.getString(KEY_PASSWORD, null)?.takeIf { it.isNotEmpty() }
            credentialsLoaded = true
        }
    }"""

    if old_migrate_and_load in text:
        text = text.replace(old_migrate_and_load, new_load, 1)

    old_save_legacy = """            context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove("username")
                .remove("password")
                .apply()
"""
    if old_save_legacy in text:
        text = text.replace(old_save_legacy, "", 1)

    old_clear_legacy = """            context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE).edit()
                .remove("username")
                .remove("password")
                .putBoolean("demo_mode", true)
                .apply()"""
    new_clear = """            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putBoolean("demo_mode", true)
                .apply()"""
    if old_clear_legacy in text:
        text = text.replace(old_clear_legacy, new_clear, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SecureCredentialManager.kt: poistettu vanhojen tunnusten migraatio & varaluku")
        return True
    print("  [OK - jo sovellettu] SecureCredentialManager.kt")
    return False


# 2. CalendarSyncHelper.kt
def patch_calendar_sync_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace("    @Volatile\n    private var legacyShiftsMigrated: Boolean = false\n", "")

    for old_clear_legacy in [
        """        if (!legacyShiftsMigrated) {
            try {
                appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .remove("cached_work_shifts_json")
                    .apply()
            } catch (_: Exception) {
            }
            legacyShiftsMigrated = true
        }
""",
        """        try {
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove("cached_work_shifts_json")
                .apply()
        } catch (_: Exception) {
        }
""",
    ]:
        if old_clear_legacy in text:
            text = text.replace(old_clear_legacy, "", 1)

    for old_save_legacy in [
        """        if (!legacyShiftsMigrated) {
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (prefs.contains("cached_work_shifts_json")) {
                prefs.edit().remove("cached_work_shifts_json").apply()
            }
            legacyShiftsMigrated = true
        }
""",
        """        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.contains("cached_work_shifts_json")) {
            prefs.edit().remove("cached_work_shifts_json").apply()
        }
""",
    ]:
        if old_save_legacy in text:
            text = text.replace(old_save_legacy, "", 1)

    for old_has_legacy in [
        """        val file = shiftsCacheFile(appCtx)
        if (file.exists() && file.length() > 2L) return true
        if (legacyShiftsMigrated) return false
        val legacyRaw = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("cached_work_shifts_json", null)
        if (legacyRaw.isNullOrBlank()) {
            legacyShiftsMigrated = true
            return false
        }
        return true""",
        """        val file = shiftsCacheFile(appCtx)
        if (file.exists() && file.length() > 2L) return true
        val legacyRaw = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("cached_work_shifts_json", null)
        return !legacyRaw.isNullOrBlank()""",
    ]:
        if old_has_legacy in text:
            text = text.replace(
                old_has_legacy,
                "        val file = shiftsCacheFile(appCtx)\n        return file.exists() && file.length() > 2L",
                1,
            )

    new_load_else = """            } else {
                cachedShiftsModMs = -1L
                cachedShiftsFileLen = -1L
                cachedShiftsRawJson = null
                cachedShiftsList = null
                null
            }"""

    for old_load_legacy in [
        """            } else if (!legacyShiftsMigrated) {
                // Kertaluontoinen migraatio vanhasta NumeronPrefs-avaimesta omaan JSON-tiedostoon
                val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val legacyRaw = prefs.getString("cached_work_shifts_json", null)
                legacyShiftsMigrated = true
                if (legacyRaw != null) {
                    ShiftDomainUtils.writeFileAtomically(file, legacyRaw)
                    prefs.edit().remove("cached_work_shifts_json").apply()
                    loadedModMs = file.lastModified()
                    loadedFileLen = file.length()
                    if (legacyRaw == cachedShiftsRawJson && cachedShiftsList != null) {
                        cachedShiftsModMs = loadedModMs
                        cachedShiftsFileLen = loadedFileLen
                        return cachedShiftsList
                    }
                    legacyRaw
                } else {
                    cachedShiftsModMs = -1L
                    cachedShiftsFileLen = -1L
                    cachedShiftsRawJson = null
                    cachedShiftsList = null
                    null
                }
            } else {
                cachedShiftsModMs = -1L
                cachedShiftsFileLen = -1L
                cachedShiftsRawJson = null
                cachedShiftsList = null
                null
            }""",
        """            } else {
                // Kertaluontoinen migraatio vanhasta NumeronPrefs-avaimesta omaan JSON-tiedostoon
                val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val legacyRaw = prefs.getString("cached_work_shifts_json", null)
                if (legacyRaw != null) {
                    ShiftDomainUtils.writeFileAtomically(file, legacyRaw)
                    prefs.edit().remove("cached_work_shifts_json").apply()
                    loadedModMs = file.lastModified()
                    loadedFileLen = file.length()
                    if (legacyRaw == cachedShiftsRawJson && cachedShiftsList != null) {
                        cachedShiftsModMs = loadedModMs
                        cachedShiftsFileLen = loadedFileLen
                        return cachedShiftsList
                    }
                    legacyRaw
                } else {
                    cachedShiftsModMs = -1L
                    cachedShiftsFileLen = -1L
                    cachedShiftsRawJson = null
                    cachedShiftsList = null
                    null
                }
            }""",
    ]:
        if old_load_legacy in text:
            text = text.replace(old_load_legacy, new_load_else, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] CalendarSyncHelper.kt: poistettu cached_work_shifts_json-migraatio")
        return True
    print("  [OK - jo sovellettu] CalendarSyncHelper.kt")
    return False


# 3. NumeronCacheStore.kt
def patch_numeron_cache_store(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    for line in [
        '    private const val PREFS_NAME = "NumeronPrefs"\n',
        '    private const val LEGACY_KEY_BULLETIN_DEADLINES = "bulletin_request_deadlines_json"\n',
        "    @Volatile\n    private var legacyDeadlinesCleaned: Boolean = false\n",
        "        cleanupLegacyDeadlinesPrefIfNeeded(context)\n",
        "            cleanupLegacyDeadlinesPrefIfNeeded(context)\n",
    ]:
        text = text.replace(line, "")

    old_fn = """    private fun cleanupLegacyDeadlinesPrefIfNeeded(context: Context) {
        if (legacyDeadlinesCleaned) return
        legacyDeadlinesCleaned = true
        try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (prefs.contains(LEGACY_KEY_BULLETIN_DEADLINES)) {
                prefs.edit().remove(LEGACY_KEY_BULLETIN_DEADLINES).apply()
            }
        } catch (_: Exception) {
        }
    }

"""
    if old_fn in text:
        text = text.replace(old_fn, "", 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronCacheStore.kt: poistettu bulletin_request_deadlines_json-siivous")
        return True
    print("  [OK - jo sovellettu] NumeronCacheStore.kt")
    return False


# 4. NativeBulletinsSheet.kt
def patch_native_bulletins_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    old_legacy_fn = """    private fun legacyBulletinFingerprint(item: BulletinItem): String {
        val d = item.dateText.trim()
        val t = item.title.trim()
        val b = item.htmlBody.trim()
        if (d.isEmpty() && t.isEmpty() && b.isEmpty()) return ""
        return "$d|$t|${b.hashCode()}"
    }

"""
    if old_legacy_fn in text:
        text = text.replace(old_legacy_fn, "", 1)

    text = text.replace(
        "            legacyBulletinFingerprint(item)",
        '            "$d|$t|${b.hashCode()}"',
    )

    replacements = [
        (
            """        return items.filterNot { item ->
            val fp = bulletinFingerprint(item)
            val legacy = legacyBulletinFingerprint(item)
            (fp.isNotEmpty() && fp in hidden) || (legacy.isNotEmpty() && legacy in hidden)
        }""",
            """        return items.filterNot { item ->
            val fp = bulletinFingerprint(item)
            fp.isNotEmpty() && fp in hidden
        }""",
        ),
        (
            """        val fp = bulletinFingerprint(item)
        val legacy = legacyBulletinFingerprint(item)
        return (fp.isNotEmpty() && fp in hidden) || (legacy.isNotEmpty() && legacy in hidden)""",
            """        val fp = bulletinFingerprint(item)
        return fp.isNotEmpty() && fp in hidden""",
        ),
        (
            """            val fp = bulletinFingerprint(item)
            val legacy = legacyBulletinFingerprint(item)
            if ((fp.isNotEmpty() && fp in hidden) || (legacy.isNotEmpty() && legacy in hidden)) {
                count++
            }""",
            """            val fp = bulletinFingerprint(item)
            if (fp.isNotEmpty() && fp in hidden) {
                count++
            }""",
        ),
        (
            """    fun unhideBulletin(context: Context, item: BulletinItem): Boolean {
        val fp = bulletinFingerprint(item)
        val legacy = legacyBulletinFingerprint(item)
        if (fp.isEmpty() && legacy.isEmpty()) return false
        if (DemoModeHelper.isDemoEnabled(context)) {
            return synchronized(hiddenLock) {
                var removed = false
                if (fp.isNotEmpty() && demoHiddenFingerprints.remove(fp)) removed = true
                if (legacy.isNotEmpty() && demoHiddenFingerprints.remove(legacy)) removed = true
                removed
            }
        }
        return synchronized(hiddenLock) {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val current = prefs.getStringSet(PREF_HIDDEN_BULLETINS, null) ?: return@synchronized false
            val updated = HashSet<String>(current)
            var removed = false
            if (fp.isNotEmpty() && updated.remove(fp)) removed = true
            if (legacy.isNotEmpty() && updated.remove(legacy)) removed = true""",
            """    fun unhideBulletin(context: Context, item: BulletinItem): Boolean {
        val fp = bulletinFingerprint(item)
        if (fp.isEmpty()) return false
        if (DemoModeHelper.isDemoEnabled(context)) {
            return synchronized(hiddenLock) {
                demoHiddenFingerprints.remove(fp)
            }
        }
        return synchronized(hiddenLock) {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val current = prefs.getStringSet(PREF_HIDDEN_BULLETINS, null) ?: return@synchronized false
            val updated = HashSet<String>(current)
            val removed = updated.remove(fp)""",
        ),
        (
            """        val activeFps = HashSet<String>(liveItems.size * 2)
        for (item in liveItems) {
            val fp = bulletinFingerprint(item)
            if (fp.isNotEmpty()) activeFps.add(fp)
            val legacy = legacyBulletinFingerprint(item)
            if (legacy.isNotEmpty()) activeFps.add(legacy)
        }""",
            """        val activeFps = HashSet<String>(liveItems.size)
        for (item in liveItems) {
            val fp = bulletinFingerprint(item)
            if (fp.isNotEmpty()) activeFps.add(fp)
        }""",
        ),
        (
            """        val legacy = legacyBulletinFingerprint(item)
        return seen != fp && (legacy.isEmpty() || seen != legacy)""",
            """        return seen != fp""",
        ),
    ]
    for old_s, new_s in replacements:
        if old_s in text:
            text = text.replace(old_s, new_s, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeBulletinsSheet.kt: poistettu legacyBulletinFingerprint()")
        return True
    print("  [OK - jo sovellettu] NativeBulletinsSheet.kt")
    return False


# 5. UiStyleHelper.kt
def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    text = text.replace(
        '            .putBoolean("amoled_black_theme", normalized == THEME_AMOLED)\n',
        "",
    )
    old_amoled_fallback = """        val resolved = if (saved == THEME_SYSTEM || saved == THEME_LIGHT || saved == THEME_DARK || saved == THEME_AMOLED) {
            saved
        } else if (prefs.getBoolean("amoled_black_theme", false)) {
            THEME_AMOLED
        } else {
            THEME_SYSTEM
        }"""
    new_resolved = """        val resolved = if (saved == THEME_SYSTEM || saved == THEME_LIGHT || saved == THEME_DARK || saved == THEME_AMOLED) {
            saved
        } else {
            THEME_SYSTEM
        }"""
    if old_amoled_fallback in text:
        text = text.replace(old_amoled_fallback, new_resolved, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] UiStyleHelper.kt: poistettu vanha amoled_black_theme-avain")
        return True
    print("  [OK - jo sovellettu] UiStyleHelper.kt")
    return False


# 6. BackgroundAuthHelper.kt & DemoModeHelper.kt
def patch_remove_legacy_deadlines_key(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    text = text.replace('                .remove("bulletin_request_deadlines_json")\n', "")
    text = text.replace('            .remove("bulletin_request_deadlines_json")\n', "")
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {path.name}: poistettu bulletin_request_deadlines_json-poisto")
        return True
    print(f"  [OK - jo sovellettu] {path.name}")
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    changed = 0

    for fname, fn in [
        ("SecureCredentialManager.kt", patch_secure_credential_manager),
        ("CalendarSyncHelper.kt", patch_calendar_sync_helper),
        ("NumeronCacheStore.kt", patch_numeron_cache_store),
        ("NativeBulletinsSheet.kt", patch_native_bulletins_sheet),
        ("UiStyleHelper.kt", patch_ui_style_helper),
        ("BackgroundAuthHelper.kt", patch_remove_legacy_deadlines_key),
        ("DemoModeHelper.kt", patch_remove_legacy_deadlines_key),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    print(f"\nValmis! Muokattuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versiota ei korotettu, koska build.yml hoitaa versionkorotuksen.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
