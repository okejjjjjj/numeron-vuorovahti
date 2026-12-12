#!/usr/bin/env python3
# Numeron Vuorovahti - Kattava auditointi-, korjaus- ja kehityspatchi (osiot 1–3 + kehitysmahdollisuudet 1–5)
#
# Osio 1 (Bugit & ajatusvirheet):
# - NativeStampAnnouncementsCard.kt: päivittää alapalkin lukemattoman tiedotteen pisteen
#   (`MainActivity.refreshStampUnreadBadge`) aina korttia renderöitäessä ja piilotettaessa.
# - NativeRequestsView.kt: piilottaa kuukauden osumaprosenttipillerin, kun tilasuodatin
#   (`statusFilterCode != null`) on päällä, jotta suodatus ei vääristä prosenttia.
# - NativeStampShiftLogic.kt: korjaa leimausaikajanan pystyviivan 18 dp katkoksen saman päivän
#   sisään/ulos-parien välillä (MATCH_PARENT-pystyraide + sisällön pystypadding).
# - QuickStampTileService.kt: lisää `CONFIRM_OFF_HOURS = true` pika-asetusruudun leimaukseen.
# - NumeronApiClient.kt: tyhjentää `periodOtherReqCache`- ja `dayListWeekCache`-välimuistit
#   `clearStampPanelCaches`-kutsun yhteydessä.
# - NativeShiftsDialogs.kt: piilottaa tyhjän julkaisemattoman jakson jako-painikkeet (`stats.shiftCount == 0`).
#
# Osio 2 (Julkaisuhygienia & kuolleet tiedostot):
# - AppAnnouncementsHelper.kt: kytkee `ENABLE_TEST_MENU = false`.
# - .github/workflows/build.yml: estää `patch.py`:n ajon ja automaattisen git pushin `release`-buildissa.
# - Poistaa käyttämättömät resurssit (`nav_btn_active.xml`, `nav_btn_active_light.xml` sekä
#   merkkijonot `grid_plan_hours`, `grid_sick_credited_tag`, `ui_9a72d734`).
# - Poistaa käyttämättömät metodit `UiStyleHelper.kt`:sta (`pastCellHex`, `pastWeekendCellHex`, `medalRibbonHex`).
# - Päivittää `README.md` ja `privacy.md` vastaamaan nykyisiä ominaisuuksia.
#
# Osio 3 (Tekninen velka & arkkitehtuuri):
# - SecureCredentialManager.kt + app/build.gradle.kts + app/proguard-rules.pro:
#   korvaa vanhentuvan `androidx.security:security-crypto`-kirjaston natiivilla Android Keystore
#   AES-256-GCM -toteutuksella (säilyttää `getSharedEncryptedPrefs`-rajapinnan ennallaan) ja lisää JUnit4:n.
# - app/src/test/java/fi/numeron/vuorovahti/: lisää 3 puhdasta JVM-yksikkötestiluokkaa
#   (`ShiftDomainUtilsTest`, `ShiftAllowanceAndHolidayTest`, `NumeronParserTest`).
# - Pilkkoo `ShiftReminderReceiver.kt` kolmeen tiedostoon: `ShiftReminderReceiver.kt`,
#   `ShiftNotificationHelper.kt` ja `ShiftBackgroundSyncWorker.kt` (WorkManager-luokkanimi säilyy).
#
# Osio 4 (Kehitysmahdollisuudet 1–5):
# 1. NumeronParser.kt & NumeronApiClient.kt: yhteinen 5 min muistivälimuisti muiden toiveille ja
#    viikkonäkymälle (`dayListWeekCache`), jolloin päivän avaaminen jaksoyhteenvedosta on välitöntä.
# 2. ShiftWidgetProvider.kt + bg_notif_btn_neutral.xml: kotinäytön widgetin ulosleimausnappi
#    harmaantuu sisäänleimauksen jälkeen ja palautuu punaiseksi 1,5 h ennen vuoron loppua.
# 3. NativeShiftsGridRenderer.kt: kompakti `+SL`-pilleri kalenterin jakso-otsikkopalkkiin
#    hyvitetystä sairauslomasta.
# 4. NativeShiftsSearchSheet.kt: pikahakusirut (*3+ pv vapaa*, *Yöputket*, *Vapaat pyhät*).
# 5. YearlyReportHelper.kt: OmaVero-matkakuluyhteenveto (työssäolokuukaudet, matkapäivät,
#    edestakaiset kilometrit + yhden napautuksen kopiointi leikepöydälle).
#
# Huom: app/build.gradle.kts-tiedoston `versionCode`- ja `versionName`-arvoja EI koskaan muuteta!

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


def write_file_idempotent(path: Path, content: str, label: str) -> bool:
    norm_new = content.replace("\r\n", "\n")
    path.parent.mkdir(parents=True, exist_ok=True)
    if path.exists():
        cur, nl = read_text_keep_nl(path)
        if cur == norm_new:
            print(f"  [OK - jo sovellettu] {label}")
            return False
        write_text_keep_nl(path, norm_new, nl)
        print(f"  [PÄIVITETTY] {label}")
        return True
    path.write_text(norm_new, encoding="utf-8", newline="\n")
    print(f"  [LUOTU] {label}")
    return True


def remove_file_idempotent(path: Path, label: str) -> bool:
    if path.exists():
        path.unlink()
        print(f"  [POISTETTU] {label}")
        return True
    print(f"  [OK - jo poistettu] {label}")
    return False


SECURE_CREDENTIAL_MANAGER_KT = r'''package fi.numeron.vuorovahti

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Tallentaa kirjautumistiedot ja istuntoevästeet laitteistopohjaisella Android Keystore
 * AES-256-GCM -salauksella ilman vanhentuvaa androidx.security:security-crypto -kirjastoa.
 */
object SecureCredentialManager {

    private const val LEGACY_TINK_PREFS_FILE = "secure_numeron_prefs"
    private const val LEGACY_TINK_KEY_ALIAS = "_androidx_security_master_key_"
    private const val KEYSTORE_PREFS_FILE = "secure_numeron_keystore_v2"
    private const val KEY_ALIAS = "numeron_vuorovahti_aes_gcm_v2"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val GCM_IV_BYTES = 12
    private const val VALUE_PREFIX = "v2:"

    private const val KEY_USERNAME = "secure_username"
    private const val KEY_PASSWORD = "secure_password"

    @Volatile
    private var cachedEncryptedPrefs: SharedPreferences? = null
    @Volatile
    private var credentialsLoaded: Boolean = false
    @Volatile
    private var cachedUsername: String? = null
    @Volatile
    private var cachedPassword: String? = null

    internal fun getSharedEncryptedPrefs(context: Context): SharedPreferences? = getEncryptedPrefs(context)

    private fun getOrCreateSecretKey(forceRecreate: Boolean = false): SecretKey? {
        return try {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (forceRecreate && ks.containsAlias(KEY_ALIAS)) {
                ks.deleteEntry(KEY_ALIAS)
            }
            if (ks.containsAlias(KEY_ALIAS)) {
                (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
            } else {
                val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
                val spec = KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
                kg.init(spec)
                kg.generateKey()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun encryptValue(plainText: String): String? {
        return try {
            val key = getOrCreateSecretKey() ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(iv.size + encrypted.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(encrypted, 0, combined, iv.size, encrypted.size)
            VALUE_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
        } catch (_: Exception) {
            null
        }
    }

    private fun decryptValue(encoded: String?): String? {
        if (encoded.isNullOrEmpty() || !encoded.startsWith(VALUE_PREFIX)) return null
        return try {
            val raw = Base64.decode(encoded.removePrefix(VALUE_PREFIX), Base64.NO_WRAP)
            if (raw.size <= GCM_IV_BYTES) return null
            val iv = raw.copyOfRange(0, GCM_IV_BYTES)
            val cipherBytes = raw.copyOfRange(GCM_IV_BYTES, raw.size)
            val key = getOrCreateSecretKey() ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    private fun cleanupLegacyTinkStore(appCtx: Context) {
        try {
            appCtx.deleteSharedPreferences(LEGACY_TINK_PREFS_FILE)
        } catch (_: Exception) {
        }
        try {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (ks.containsAlias(LEGACY_TINK_KEY_ALIAS)) {
                ks.deleteEntry(LEGACY_TINK_KEY_ALIAS)
            }
        } catch (_: Exception) {
        }
    }

    private fun getEncryptedPrefs(context: Context): SharedPreferences? {
        cachedEncryptedPrefs?.let { return it }
        return synchronized(this) {
            cachedEncryptedPrefs?.let { return@synchronized it }
            val appCtx = context.applicationContext
            cleanupLegacyTinkStore(appCtx)
            val rawPrefs = appCtx.getSharedPreferences(KEYSTORE_PREFS_FILE, Context.MODE_PRIVATE)
            val key = getOrCreateSecretKey()
            if (key == null) {
                rawPrefs.edit().clear().apply()
                getOrCreateSecretKey(forceRecreate = true) ?: return@synchronized null
            }
            KeystoreEncryptedPrefs(rawPrefs).also { cachedEncryptedPrefs = it }
        }
    }

    private fun ensureCredentialsLoaded(context: Context) {
        if (credentialsLoaded) return
        synchronized(this) {
            if (credentialsLoaded) return
            val enc = getEncryptedPrefs(context)
            cachedUsername = enc?.getString(KEY_USERNAME, null)?.takeIf { it.isNotEmpty() }
            cachedPassword = enc?.getString(KEY_PASSWORD, null)?.takeIf { it.isNotEmpty() }
            credentialsLoaded = true
        }
    }

    fun saveCredentials(context: Context, username: String, password: String) {
        synchronized(this) {
            cachedUsername = username.takeIf { it.isNotEmpty() }
            cachedPassword = password.takeIf { it.isNotEmpty() }
            credentialsLoaded = true
            getEncryptedPrefs(context)?.edit()?.apply {
                if (username.isEmpty()) remove(KEY_USERNAME) else putString(KEY_USERNAME, username)
                if (password.isEmpty()) remove(KEY_PASSWORD) else putString(KEY_PASSWORD, password)
                apply()
            }
        }
    }

    fun getUsername(context: Context): String? {
        ensureCredentialsLoaded(context)
        return cachedUsername
    }

    fun getPassword(context: Context): String? {
        ensureCredentialsLoaded(context)
        return cachedPassword
    }

    fun clearCredentials(context: Context) {
        synchronized(this) {
            cachedUsername = null
            cachedPassword = null
            credentialsLoaded = true
            getEncryptedPrefs(context)?.edit()
                ?.remove(KEY_USERNAME)
                ?.remove(KEY_PASSWORD)
                ?.apply()
            context.numeronPrefs().edit()
                .putBoolean("demo_mode", true)
                .apply()
        }
        SessionCookieStore.clear(context)
    }

    private class KeystoreEncryptedPrefs(
        private val delegate: SharedPreferences
    ) : SharedPreferences {

        override fun getAll(): MutableMap<String, *> {
            val out = LinkedHashMap<String, Any?>()
            for ((k, v) in delegate.all) {
                if (v is String) {
                    val dec = decryptValue(v)
                    if (dec != null) out[k] = dec
                }
            }
            return out
        }

        override fun getString(key: String?, defValue: String?): String? {
            if (key == null) return defValue
            val raw = delegate.getString(key, null) ?: return defValue
            return decryptValue(raw) ?: defValue
        }

        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = getString(key, null)?.toIntOrNull() ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = getString(key, null)?.toLongOrNull() ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = getString(key, null)?.toFloatOrNull() ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = getString(key, null)?.toBooleanStrictOrNull() ?: defValue
        override fun contains(key: String?): Boolean = key != null && delegate.contains(key)
        override fun edit(): SharedPreferences.Editor = KeystoreEditor(delegate.edit())
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
            if (listener != null) delegate.registerOnSharedPreferenceChangeListener(listener)
        }
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
            if (listener != null) delegate.unregisterOnSharedPreferenceChangeListener(listener)
        }

        private class KeystoreEditor(
            private val delegate: SharedPreferences.Editor
        ) : SharedPreferences.Editor {
            override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                if (key == null) return this
                if (value == null) {
                    delegate.remove(key)
                } else {
                    val enc = encryptValue(value)
                    if (enc != null) delegate.putString(key, enc)
                }
                return this
            }

            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = this
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = putString(key, value.toString())
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = putString(key, value.toString())
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = putString(key, value.toString())
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = putString(key, value.toString())
            override fun remove(key: String?): SharedPreferences.Editor {
                if (key != null) delegate.remove(key)
                return this
            }
            override fun clear(): SharedPreferences.Editor {
                delegate.clear()
                return this
            }
            override fun commit(): Boolean = delegate.commit()
            override fun apply() {
                delegate.apply()
            }
        }
    }
}
'''
TEST_SHIFT_DOMAIN_UTILS_KT = r'''package fi.numeron.vuorovahti

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ShiftDomainUtilsTest {

    private val helsinkiZone = ZoneId.of("Europe/Helsinki")

    @Test
    fun shiftDurationMinutes_handlesSameDayAndOvernight() {
        assertEquals(480, ShiftDomainUtils.shiftDurationMinutes(7 * 60, 15 * 60))
        assertEquals(600, ShiftDomainUtils.shiftDurationMinutes(21 * 60, 7 * 60))
    }

    @Test
    fun shiftDurationMinutes_handlesHelsinkiDstTransitions() {
        val springEve = LocalDate.of(2026, 3, 28)
        assertEquals(540, ShiftDomainUtils.shiftDurationMinutes(springEve, 21 * 60, 7 * 60, helsinkiZone))

        val autumnEve = LocalDate.of(2026, 10, 24)
        assertEquals(660, ShiftDomainUtils.shiftDurationMinutes(autumnEve, 21 * 60, 7 * 60, helsinkiZone))
    }

    @Test
    fun classifyShift_distinguishesMorningEveningAndNight() {
        assertEquals(ShiftDomainUtils.ShiftCategory.MORNING, ShiftDomainUtils.classifyShift(7 * 60, 15 * 60))
        assertEquals(ShiftDomainUtils.ShiftCategory.EVENING, ShiftDomainUtils.classifyShift(13 * 60, 21 * 60))
        assertEquals(ShiftDomainUtils.ShiftCategory.NIGHT, ShiftDomainUtils.classifyShift(21 * 60, 7 * 60))
    }

    @Test
    fun bundleConsecutiveDisplayShifts_mergesTouchingParts() {
        val part1 = CalendarDisplayShift("7:00", "11:00", 7 * 60, 11 * 60, "Osasto A", "Aamu", "Hoitaja", "Osasto A")
        val part2 = CalendarDisplayShift("11:00", "15:00", 11 * 60, 15 * 60, "Osasto B", "Aamu", "Hoitaja", "Osasto B")
        val bundled = ShiftDomainUtils.bundleConsecutiveDisplayShifts(listOf(part2, part1))
        assertEquals(1, bundled.size)
        assertTrue(bundled.first().isBundled)
        assertEquals("7:00", bundled.first().primary.startText)
        assertEquals("15:00", bundled.first().primary.endText)
        assertEquals(2, bundled.first().parts.size)
    }

    @Test
    fun isOtherLocation_detectsDifferentUnitAndIgnoresSameUnit() {
        assertFalse(ShiftDomainUtils.isOtherLocation("Osasto B", "1234 Osasto B"))
        assertTrue(ShiftDomainUtils.isOtherLocation("Osasto B", "Osasto C"))
    }

    @Test
    fun formatHelpers_formatDecimalsAndClockMinutes() {
        assertEquals("1 234,5", ShiftDomainUtils.formatDecimal(1234.5, en = false, decimals = 1))
        assertEquals("1 234.5", ShiftDomainUtils.formatDecimal(1234.5, en = true, decimals = 1))
        assertEquals("7:05", ShiftDomainUtils.formatClockMinutes(7 * 60 + 5))
        assertEquals("0:00", ShiftDomainUtils.formatClockMinutes(24 * 60))
    }

    @Test
    fun resolvePeriodRange_spansExactly21Days() {
        val anchor = LocalDate.of(2026, 1, 5)
        val range = ShiftDomainUtils.resolvePeriodRange(LocalDate.of(2026, 1, 18), anchor)
        assertEquals(LocalDate.of(2026, 1, 5), range.start)
        assertEquals(LocalDate.of(2026, 1, 25), range.end)
    }
}
'''
TEST_ALLOWANCES_AND_HOLIDAYS_KT = r'''package fi.numeron.vuorovahti

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ShiftAllowanceAndHolidayTest {

    private val helsinkiZone = ZoneId.of("Europe/Helsinki")

    @Test
    fun easterSunday_matchesKnownCalendarDates() {
        assertEquals(LocalDate.of(2024, 3, 31), FinnishHolidays.easterSunday(2024))
        assertEquals(LocalDate.of(2025, 4, 20), FinnishHolidays.easterSunday(2025))
        assertEquals(LocalDate.of(2026, 4, 5), FinnishHolidays.easterSunday(2026))
        assertEquals(LocalDate.of(2027, 3, 28), FinnishHolidays.easterSunday(2027))
    }

    @Test
    fun holidayAndEveDetection_matchesFinnishSoteTesRules() {
        assertTrue(ShiftAllowanceHelper.isSundayOrOfficialHoliday(LocalDate.of(2026, 12, 6)))
        assertTrue(ShiftAllowanceHelper.isSundayOrOfficialHoliday(LocalDate.of(2026, 12, 25)))
        assertFalse(ShiftAllowanceHelper.isSundayOrOfficialHoliday(LocalDate.of(2026, 12, 24)))
        assertTrue(ShiftAllowanceHelper.isEveOfSundayOrHoliday(LocalDate.of(2026, 12, 24)))
    }

    @Test
    fun computeRangeAllowances_calculatesEveningSaturdayAndSundayCorrectly() {
        val sat = LocalDate.of(2026, 12, 12)
        val shift = CalendarDisplayShift("13:00", "21:00", 13 * 60, 21 * 60, "Osasto B", "Ilta", "Hoitaja", "Osasto B")
        val dayMap = mapOf(
            sat to CalendarDisplayDay(sat, listOf(shift), emptyList(), emptyList(), false)
        )
        val summary = ShiftAllowanceHelper.computeRangeAllowances(sat, sat, dayMap, helsinkiZone)
        assertEquals(1, summary.shiftCount)
        assertEquals(480, summary.totalMinutes)
        assertEquals(180, summary.eveningMinutes)
        assertEquals(0, summary.nightMinutes)
        assertEquals(300, summary.saturdayMinutes)
        assertEquals(180, summary.sundayMinutes)
        assertEquals(0, summary.dstAdjustmentMinutes)
    }

    @Test
    fun computeRangeAllowances_tracksAutumnDstExtraHour() {
        val autumnEve = LocalDate.of(2026, 10, 24)
        val nightShift = CalendarDisplayShift("21:00", "7:00", 21 * 60, 7 * 60, "Osasto B", "Yö", "Hoitaja", "Osasto B")
        val dayMap = mapOf(
            autumnEve to CalendarDisplayDay(autumnEve, listOf(nightShift), emptyList(), emptyList(), false)
        )
        val summary = ShiftAllowanceHelper.computeRangeAllowances(autumnEve, autumnEve, dayMap, helsinkiZone)
        assertEquals(660, summary.totalMinutes)
        assertEquals(60, summary.dstAdjustmentMinutes)
        assertEquals(60, summary.eveningMinutes)
        assertEquals(600, summary.nightMinutes)
    }
}
'''
TEST_NUMERON_PARSER_KT = r'''package fi.numeron.vuorovahti

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class NumeronParserTest {

    @Test
    fun parseDayListRangeHtml_parsesShiftsCommentsAndColleagueRequests() {
        val sampleHtml = """
            <div class="schedule-day-container" date="12-19-2026">
              <div class="schedule-item-container schedule-item-work">
                <span class="schedule-item-times">7:00 - 15:00</span>
                <div class="schedule-item-description-heading">102 Osasto B / Aamu / Hoitaja</div>
                <div class="schedule-item-comment">Muista iltapäiväpalaveri</div>
              </div>
              <div class="schedule-requests-summary">
                <span class="requests-summary-title-text">Toiveet osastolla 102 Osasto B</span>
                <div class="request-summary-reqtype-container">
                  <span class="request-summary-reqtype">Vapaapäivä</span>
                  <span class="request-summary-reqcount">3</span>
                  <a onclick="openReq('requestTypeId=12')"></a>
                </div>
                <div class="request-summary-reqtype-container">
                  <span class="request-summary-reqtype">Aamuvuoro</span>
                  <span class="request-summary-reqcount">2</span>
                </div>
              </div>
            </div>
        """.trimIndent()

        val parsed = NumeronParser.parseDayListRangeHtml(sampleHtml)
        assertEquals(1, parsed.size)
        val entry = parsed.first()
        assertEquals(LocalDate.of(2026, 12, 19), entry.date)
        assertEquals(1, entry.shifts.size)
        assertEquals("7:00", entry.shifts.first().startText)
        assertEquals("15:00", entry.shifts.first().endText)
        assertEquals(listOf("Muista iltapäiväpalaveri"), entry.comments)
        assertEquals(2, entry.otherRequests.size)
        assertEquals(5, entry.otherRequests.sumOf { it.count })
        assertEquals(12, entry.otherRequests.first().requestTypeId)
        assertTrue(entry.otherDepartmentTitle.contains("Osasto B"))
    }
}
'''
BG_NOTIF_BTN_NEUTRAL_XML = r'''<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <solid android:color="#475569" />
    <corners android:radius="10dp" />
</shape>
'''
UPDATED_PROGUARD = r'''# R8 / ProGuard -säännöt Numeron Vuorovahdille
# Natiivi AndroidKeyStore + AES-GCM -salaus ei vaadi ulkoisia Tink-ohituksia.
'''
UPDATED_README_MD = r'''<img width="30%" alt="ce6afa41-f027-45d4-b00d-bf38bf814866-1_all_7070" src="https://github.com/user-attachments/assets/afea843b-0c23-4729-9201-29de75a930a2" />
<img width="30%" alt="ce6afa41-f027-45d4-b00d-bf38bf814866-1_all_7072" src="https://github.com/user-attachments/assets/14d7f51d-3556-4ad8-802c-7c8f3040380e" />
<img width="30%" alt="ce6afa41-f027-45d4-b00d-bf38bf814866-1_all_7071" src="https://github.com/user-attachments/assets/65fd8a3f-0224-4684-9fbb-6d8088a13d16" />

# Numeron Vuorovahti

Moderni ja kevyt Android-sovellus Numeron WFM -työaikaseurantaan. Numeron Vuorovahti nopeuttaa työaikaleimauksia, synkronoi työvuorot ja lomat Google Kalenteriin sekä kokoaa työvuorot, saldot, lisät, toiveet ja vuositilastot selkeään natiivikäyttöliittymään.

**Saatavilla Google Playssa:** [Numeron Vuorovahti Google Play -kaupassa](https://play.google.com/store/apps/details?id=com.numeron_vuorovahti)

## Tärkeimmät ominaisuudet

* **Dynaaminen organisaatiotuki ja demotila:** Toimii millä tahansa Numeron WFM -alustalla syöttämällä organisaation osoite tai tunnus asetuksista (esim. `demo` tai `https://demo.numeronwfm.com`). Sisäänrakennetulla demotilalla sovellusta voi kokeilla ilman oikeita tunnuksia.
* **Natiivi työaikaleimaus:** Leimaa sisään ja ulos, valitse syykoodi, lisää lisätieto, muokkaa leimauksia tai lisää puuttuvia leimauksia suoraan sovelluksesta. Sisältää suojat vahinkotuplaleimauksia ja ennenaikaista leimausta vastaan, pystyaikajanan viimeisimmille leimauksille sekä ulosleimausnapin rauhoittavan harmaannuksen 1,5 h saakka ennen vuoron loppua.
* **Työvuorokalenteri, jaksot, kuormitus ja saldoseuranta:** Kuukausi- ja viikkonäkymä, 3 viikon jaksot, jakson kuormitusmittari, tuntisaldon vertailu julkaistuun jaksoon (ml. hyvitetty sairausloma `+SL`), SOTE-TES-haittatyölisät ja todellinen keskituntiansio (KTA), Suomen arkipyhät, lyhyen lepoajan (< 11 h) varoitus, muun yksikön vuorojen korostus, pikahakusuodattimet (vapaat viikonloput, 3+ pv vapaat, yöputket, vapaat pyhät) sekä jakson tai kuukauden jakaminen kuvana (PNG) tai tekstinä.
* **Toiveet, muiden toiveet ja tiedotteet:** Selaa, lisää, muokkaa ja poista työvuoro- ja lomatoiveita kuukausiryhmittelyllä ja osumaprosentilla, näe muiden jättämät toiveet julkaisemattomilla jaksoilla ruuhkakorostuksineen sekä lue Numeronin tiedotteet automaattisella toiveiden jättöajan tunnistuksella.
* **Vuosikooste, Hall of Fame ja mitalit:** Pysyvä paikallinen vuosiarkisto, 24 tunnin vuorokello, 52 viikon vuoden värikartta, listojen elämisindeksi, työmatkojen OmaVero-yhteenveto ja Suomen matkakartta, pyhä- ja saavutusmitalit kunnianauhoineen, kaikkien aikojen Hall of Fame sekä CSV-, PDF- ja anonyymi "Vuosi kuvana" PNG-vienti.
* **Automaattinen kalenterisynkronointi:** Vie tulevat työvuorot ja monipäiväiset lomat valittuun Google Kalenteriin. Tukee jaettujen kalenterien henkilötunnistetta sekä synkronoitujen muutosten tarkastelua, muokkausta ja perumista.
* **Älykkäät muistutukset, turvavahti ja pikaleimaus:** Ennakkomuistutukset ennen vuoron alkua ja loppua, *"Unohditko leimata?"* -turvavahti, pikaleimaus suoraan ilmoituksesta, aloitusnäytön widget, pika-asetusten ruutu (Quick Settings Tile) sekä Android 16+ Live Updates -lähtölaskentailmoitus.
* **Teemat, kielet ja paikallinen varmuuskopiointi:** Järjestelmä-, Vaalea-, Tumma- ja AMOLED-teemat, valittavat vuorovärit ja sävytetyt/täytetyt vuoropalkit, suomen- ja englanninkielinen käyttöliittymä sekä asetusten, muistiinpanojen, saldopohjien ja vuosiarkiston paikallinen JSON-varmuuskopiointi.
* **Tietoturva ja yksityisyys:** Kirjautumistiedot ja istuntoevästeet tallennetaan vain käyttäjän omalle laitteelle laitteistopohjaisella Android Keystore AES-256-GCM -salauksella, ja pilvivarmuuskopiointi on estetty.

## Teknologiat ja vaatimukset

* **Android:** Android 8.0 (API 26) tai uudempi (kohde-SDK Android 16 / API 36)
* **Kieli:** Kotlin & Kotlin Coroutines
* **Käyttöliittymä:** Natiivit Android-näkymät (`AndroidX AppCompat`, `Core KTX`, `SwipeRefreshLayout`)
* **Taustatehtävät & verkko:** `AndroidX WorkManager`, `Jsoup`, HTTPS-istunnot
* **Tietoturva:** Natiivi `Android Keystore` (`AES-256-GCM`)
* **Google Play -integraatiot:** Google Play In-App Updates & vapaaehtoinen kertaluonteinen kehitystuki (Google Play Billing)

## Tietosuoja ja vastuuvapauslauseke

Katso yksityiskohtainen tietosuojaseloste: [privacy.md](privacy.md).

Numeron Vuorovahti on itsenäinen, epävirallinen kolmannen osapuolen asiakassovellus. Sovellus ei ole millään tavalla sidoksissa Vismaan, Numeroniin tai muihin tahoihin, eikä se kerää tai välitä käyttäjätietoja kehittäjälle tai kolmansille osapuolille.
'''
UPDATED_PRIVACY_MD = r'''# Tietosuojaseloste – Numeron Vuorovahti

*Päivitetty: 12.12.2026*  
*English version below — [Privacy Policy](#privacy-policy--numeron-vuorovahti)*

Numeron Vuorovahti on itsenäinen kolmannen osapuolen asiakassovellus. Sovellus ei kerää, tallenna omille palvelimille tai luovuta käyttäjien henkilökohtaisia tietoja kehittäjälle tai kolmansille osapuolille.

## Käsiteltävät tiedot ja paikallinen tallennus

* **Kirjautumistiedot ja istuntoevästeet:** Käyttäjätunnus, salasana ja kirjautumisistunto tallennetaan ainoastaan käyttäjän omalle laitteelle laitteistopohjaisella `Android Keystore` -salauksella (AES-256-GCM). Sovelluksen pilvivarmuuskopiointi ja laitesiirto on estetty (`allowBackup="false"`), eikä tietoihin ole pääsyä sovelluksen ulkopuolelta.
* **Paikallinen välimuisti, vuosiarkisto ja asetukset:** Työvuorot, leimaushistoria, toiveet, tiedotteet, 3 viikon jaksojen saldovertailut, omat muistiinpanot ja kertakorvaukset, pysyvä vuosiarkisto (`vv_yearly_archive.json`), vuosikohtainen listamuutosloki, työmatkakilometrit ja palkka-asetukset tallennetaan vain laitteen yksityiseen sovellusmuistiin.
* **Paikallinen varmuuskopiointi ja viennit:** Käyttäjä voi halutessaan viedä asetuksensa, muistiinpanonsa, saldopohjansa ja vuosiarkistonsa paikallisena JSON-varmuuskopiona (ilman salasanoja, käyttäjätunnuksia tai istuntoevästeitä) tai jakaa työvuoro- ja vuosikoosteita CSV-, PDF- tai PNG-muodossa. Väliaikaiset jakotiedostot luodaan sovelluksen omaan välimuistiin (`FileProvider`), jaetaan vain käyttäjän valitsemalle kohteelle ja vanhat jakotiedostot siivotaan automaattisesti.

## Käyttöoikeudet

* **Kalenteri (`READ_CALENDAR`, `WRITE_CALENDAR`):** Valinnainen lupa. Sovellus lukee ja kirjoittaa merkintöjä vain käyttäjän valitsemaan kalenteriin työvuorojen ja lomien synkronointia sekä muutosten hallintaa ja perumista varten.
* **Ilmoitukset ja hälytykset (`POST_NOTIFICATIONS`, `SCHEDULE_EXACT_ALARM`, `POST_PROMOTED_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `VIBRATE`):** Käytetään paikallisesti työvuorojen leimausmuistutuksiin, *"Unohditko leimata?"* -turvavahtiin, toiveiden käsittelyilmoituksiin, kalenterimuutosilmoituksiin sekä Android 16+ Live Updates -lähtölaskentailmoituksiin.
* **Verkkoyhteys (`INTERNET`):** Sovellus kommunikoi suoraan käyttäjän organisaation Numeron WFM -järjestelmän kanssa yksinomaan salatun HTTPS-yhteyden yli (`usesCleartextTraffic="false"`) ilman välikäsiä tai kehittäjän omia palvelimia.

## Google Play -palvelut

Sovellus voi tarkistaa saatavilla olevat sovelluspäivitykset Google Playsta (Google Play In-App Updates) ja tarjoaa halukkaille vapaaehtoisen kertaluonteisen kehitystuen Google Play Billing -laskutuksen kautta. Mahdolliset vapaaehtoiset tukimaksut käsittelee Google Play oman tietosuojakäytäntönsä mukaisesti, eikä kehittäjä saa käyttäjän maksutietoja.

Sovellus ei sisällä mainoksia eikä käytä analytiikka-, telemetria- tai seurantatyökaluja. Sovellus on tarkoitettu työikäisille käyttäjille, eikä sitä ole suunnattu lapsille.

## Tietojen poistaminen

Käyttäjä voi poistaa kaikki laitteelle tallennetut tiedot, välimuistit, vuosiarkiston, saldohistorian ja kirjautumistiedot milloin tahansa:

1. Sovelluksen sisältä: **Asetukset → Yleiset → Poista kaikki tietoni sovelluksesta** (samalla voi halutessaan poistaa sovelluksen Google Kalenteriin lisäämät tulevat merkinnät).
2. Laitteen asetuksista tyhjentämällä sovelluksen tiedot tai poistamalla sovelluksen laitteesta.

## Yhteystiedot

* **Sovellus:** Numeron Vuorovahti (`com.numeron_vuorovahti`)
* **Kehittäjä:** Musju
* **Sähköposti:** jukka.mustonen[at]gmail.com
* **Päivitetty:** 12.12.2026

---

# Privacy Policy – Numeron Vuorovahti

*Last updated: December 12, 2026*

Numeron Vuorovahti is an independent third-party client application. The app does not collect, store on developer servers, or share users' personal data with the developer or third parties.

## Data Processed & Local Storage

* **Login credentials and session cookies:** Your username, password, and session data are stored exclusively on your own device encrypted with hardware-backed `Android Keystore` (AES-256-GCM). Cloud backups and device-to-device data transfers are disabled (`allowBackup="false"`), and this data cannot be accessed from outside the app.
* **Local cache, yearly archive, and settings:** Work shifts, stamp history, shift requests, bulletins, 3-week period balance baselines, personal day notes and compensations, the persistent yearly shift archive (`vv_yearly_archive.json`), yearly schedule change log, commute distances, and salary settings are stored solely in the app's private on-device storage.
* **Local backups and exports:** You may optionally export your settings, notes, balance baselines, and yearly archive as a local JSON backup (never including passwords, usernames, or session cookies), or export shift schedules and yearly reports as CSV, PDF, or PNG files. Temporary share files are created in the app's private cache (`FileProvider`), shared only with the target you choose, and cleaned up automatically.

## Permissions

* **Calendar (`READ_CALENDAR`, `WRITE_CALENDAR`):** Optional permission. The app reads and writes entries solely in the calendar selected by the user to synchronize work shifts and leave, and to manage or revert synced changes.
* **Notifications and alarms (`POST_NOTIFICATIONS`, `SCHEDULE_EXACT_ALARM`, `POST_PROMOTED_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `VIBRATE`):** Used locally for shift stamp reminders, the forgot-to-stamp safety check, processed request alerts, calendar change alerts, and Android 16+ Live Updates countdown notifications.
* **Network access (`INTERNET`):** The app communicates directly with your organization's Numeron WFM system strictly over encrypted HTTPS (`usesCleartextTraffic="false"`), with no intermediaries or developer-operated servers.

## Google Play Services

The app may check for available app updates via Google Play (In-App Updates) and offers optional, voluntary one-time support tips processed via Google Play Billing. Any voluntary payments are handled solely by Google Play under its privacy policy, and the developer does not receive your payment details.

The app contains no advertisements and does not use analytics, telemetry, or tracking tools. The app is intended for working-age users and is not directed at children.

## Data Deletion

You can delete all locally stored data, caches, yearly archive, balance history, and login credentials at any time:

1. Inside the app: **Settings → General → Delete all my data from the app** (with an option to also remove upcoming events synced to Google Calendar).
2. Via Android device settings by clearing app storage or uninstalling the application.

## Contact Information

* **Application:** Numeron Vuorovahti (`com.numeron_vuorovahti`)
* **Developer:** Musju
* **Email:** jukka.mustonen[at]gmail.com
* **Last updated:** December 12, 2026
'''

OBSOLETE_STRINGS = [
    "grid_plan_hours",
    "grid_sick_credited_tag",
    "ui_9a72d734",
]

EN_STRINGS = [
    ("grid_sick_badge_short", "+SL"),
    ("search_filter_off_streak", "3+ days off"),
    ("search_filter_night_streaks", "Night streaks"),
    ("search_filter_free_holidays", "Free holidays"),
    ("search_off_streak_sub", "%1$d consecutive days off"),
    ("search_night_streak_sub", "%1$d consecutive night shifts"),
    ("search_free_holiday_sub", "Day off • %1$s"),
    ("search_empty_off_streak", "No 3+ day breaks found in this range."),
    ("search_empty_night_streaks", "No night shift streaks found in this range."),
    ("search_empty_free_holidays", "No free public holidays found in this range."),
    ("yearly_tax_header", "TAX DEDUCTION SUMMARY"),
    ("yearly_tax_copy_btn", "Copy"),
    ("yearly_tax_months_days", "%1$d active mo • %2$d commute days"),
    ("yearly_tax_copied_toast", "Commute summary copied to clipboard"),
    ("yearly_tax_copy_text", "Commute %1$d: %2$d active months, %3$d commute days, total %4$s (round trip)"),
]

FI_STRINGS = [
    ("grid_sick_badge_short", "+SL"),
    ("search_filter_off_streak", "3+ pv vapaa"),
    ("search_filter_night_streaks", "Yöputket"),
    ("search_filter_free_holidays", "Vapaat pyhät"),
    ("search_off_streak_sub", "%1$d peräkkäistä vapaapäivää"),
    ("search_night_streak_sub", "%1$d peräkkäistä yövuoroa"),
    ("search_free_holiday_sub", "Vapaa • %1$s"),
    ("search_empty_off_streak", "Ei vähintään 3 päivän vapaaputkia tällä aikavälillä."),
    ("search_empty_night_streaks", "Ei yövuoroputkia tällä aikavälillä."),
    ("search_empty_free_holidays", "Ei vapaita arkipyhiä tällä aikavälillä."),
    ("yearly_tax_header", "OMAVERO-YHTEENVETO"),
    ("yearly_tax_copy_btn", "Kopioi"),
    ("yearly_tax_months_days", "%1$d työssäolokk • %2$d matkapäivää"),
    ("yearly_tax_copied_toast", "Matkakuluyhteenveto kopioitu leikepöydälle"),
    ("yearly_tax_copy_text", "Työmatkat %1$d: %2$d työssäolokk, %3$d matkapäivää, yhteensä %4$s (edestakaisin)"),
]


def patch_strings_xml(path: Path, entries: list[tuple[str, str]], label: str) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text

    for old_k in OBSOLETE_STRINGS:
        pat_old = re.compile(rf'^[ \t]*<string name="{re.escape(old_k)}"[^>]*>.*?</string>[ \t]*\n?', re.MULTILINE | re.DOTALL)
        text = pat_old.sub("", text)

    to_append = []
    for k, v in entries:
        line = f'    <string name="{k}">{v}</string>'
        pat = re.compile(rf'^[ \t]*<string name="{re.escape(k)}"[^>]*>.*?</string>[ \t]*$', re.MULTILINE | re.DOTALL)
        if pat.search(text):
            text = pat.sub(lambda _m, rep=line: rep, text, count=1)
        else:
            to_append.append(line + "\n")
    if to_append:
        if "</resources>" not in text:
            print(f"  [VIRHE] </resources> puuttuu: {label}")
            return False
        text = text.replace("</resources>", "".join(to_append) + "</resources>", 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print(f"  [PÄIVITETTY] {label}")
        return True
    print(f"  [OK - jo sovellettu] {label}")
    return False


def patch_announcements_card(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "MainActivity.refreshStampUnreadBadge(context)" in text:
        print("  [OK - jo sovellettu] NativeStampAnnouncementsCard.kt")
        return False

    old_hide = """    fun hide() {
        rootView.visibility = View.GONE
    }"""
    new_hide = """    fun hide() {
        rootView.visibility = View.GONE
        MainActivity.refreshStampUnreadBadge(context)
    }"""
    if old_hide in text:
        text = text.replace(old_hide, new_hide, 1)

    old_empty = """        if (items.isEmpty()) {
            rootView.visibility = View.GONE
            return
        }"""
    new_empty = """        if (items.isEmpty()) {
            rootView.visibility = View.GONE
            MainActivity.refreshStampUnreadBadge(context)
            return
        }"""
    if old_empty in text:
        text = text.replace(old_empty, new_empty, 1)

    old_vis = """        rootView.visibility = View.VISIBLE
    }"""
    new_vis = """        rootView.visibility = View.VISIBLE
        MainActivity.refreshStampUnreadBadge(context)
    }"""
    if old_vis in text:
        text = text.replace(old_vis, new_vis, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampAnnouncementsCard.kt")
        return True
    return False


def patch_native_requests_view(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "if (gDec > 0 && statusFilterCode == null)" in text:
        print("  [OK - jo sovellettu] NativeRequestsView.kt")
        return False

    old_cond = "                if (gDec > 0) {"
    new_cond = "                if (gDec > 0 && statusFilterCode == null) {"
    if old_cond not in text:
        print("  [VIRHE] if (gDec > 0) ankkuri puuttuu: NativeRequestsView.kt")
        return False
    text = text.replace(old_cond, new_cond, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsView.kt")
        return True
    return False


def patch_stamp_timeline_gap(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "val railTrack = LinearLayout(context).apply {" in text:
        print("  [OK - jo sovellettu] NativeStampShiftLogic.kt")
        return False

    old_block = """        val rowView = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(9), dp(2), dp(9))
            if (row.rowId.isNotEmpty()) {
                background = UiStyleHelper.rippleTransparentBg(context, 10f)
                setOnClickListener { showStampFormSheet(stampId = row.rowId.toLongOrNull()) }
            }
        }

        // Kevyt pystyaikajana: kytkee saman päivän IN/OUT-parit pystyviivalla
        val timelineRail = FrameLayout(context)
        val lineW = dp(2)
        if (sameAsPrev) {
            timelineRail.addView(
                View(context).apply { setBackgroundColor(dividerColor) },
                FrameLayout.LayoutParams(lineW, dp(16), Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            )
        }
        if (sameAsNext) {
            timelineRail.addView(
                View(context).apply { setBackgroundColor(dividerColor) },
                FrameLayout.LayoutParams(lineW, dp(16), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            )
        }
        val dotCol = if (row.isIn) posFgColor else negFgColor
        timelineRail.addView(
            View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(dotCol)
                    setStroke(dp(1), cardBgColor)
                }
            },
            FrameLayout.LayoutParams(dp(9), dp(9), Gravity.CENTER)
        )
        rowView.addView(
            timelineRail,
            LayoutParams(dp(20), dp(32)).apply {
                marginEnd = dp(6)
            }
        )

        val dayTv = TextView(context).apply {
            text = curDayKey
            setTextColor(secondaryColor)
            alpha = if (sameAsPrev) 0.52f else 1f
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            UiStyleHelper.applyTabularNums(this)
        }
        rowView.addView(dayTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))"""

    new_block = """        val rowView = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), 0)
            minimumHeight = dp(48)
            if (row.rowId.isNotEmpty()) {
                background = UiStyleHelper.rippleTransparentBg(context, 10f)
                setOnClickListener { showStampFormSheet(stampId = row.rowId.toLongOrNull()) }
            }
        }

        // Saumaton pystyaikajana: ulottuu täyteen rivikorkeuteen ilman rakoa saman päivän parissa
        val timelineRail = FrameLayout(context)
        val lineW = dp(2)
        val railTrack = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        railTrack.addView(
            View(context).apply {
                if (sameAsPrev) setBackgroundColor(dividerColor)
            },
            LayoutParams(lineW, 0, 1f)
        )
        railTrack.addView(
            View(context).apply {
                if (sameAsNext) setBackgroundColor(dividerColor)
            },
            LayoutParams(lineW, 0, 1f)
        )
        timelineRail.addView(
            railTrack,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )
        val dotCol = if (row.isIn) posFgColor else negFgColor
        timelineRail.addView(
            View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(dotCol)
                    setStroke(dp(1), cardBgColor)
                }
            },
            FrameLayout.LayoutParams(dp(9), dp(9), Gravity.CENTER)
        )
        rowView.addView(
            timelineRail,
            LayoutParams(dp(20), LayoutParams.MATCH_PARENT).apply {
                marginEnd = dp(6)
            }
        )

        val dayTv = TextView(context).apply {
            text = curDayKey
            setTextColor(secondaryColor)
            alpha = if (sameAsPrev) 0.52f else 1f
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setPadding(0, dp(10), 0, dp(10))
            UiStyleHelper.applyTabularNums(this)
        }
        rowView.addView(dayTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))"""

    if old_block not in text:
        print("  [VIRHE] timelineRail-ankkuri puuttuu: NativeStampShiftLogic.kt")
        return False
    text = text.replace(old_block, new_block, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeStampShiftLogic.kt")
        return True
    return False


def patch_quick_stamp_tile_service(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if 'putExtra("CONFIRM_OFF_HOURS", true)' in text:
        print("  [OK - jo sovellettu] QuickStampTileService.kt")
        return False

    anchor = '            putExtra("IS_TEST", false)\n'
    if anchor not in text:
        print("  [VIRHE] IS_TEST-ankkuri puuttuu: QuickStampTileService.kt")
        return False
    text = text.replace(anchor, anchor + '            putExtra("CONFIRM_OFF_HOURS", true)\n', 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] QuickStampTileService.kt")
        return True
    return False


def patch_native_shifts_dialogs_empty_share(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "if (stats.shiftCount > 0) {\n        val shareRow =" in text:
        print("  [OK - jo sovellettu] NativeShiftsDialogs.kt")
        return False

    old_share = """    val shareRow = LinearLayout(context).apply {
        orientation = HORIZONTAL
    }
    val btnShareImg = Button(context).apply {
        text = DemoModeHelper.str(context, R.string.ui_11049dad)
        isAllCaps = false
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        setTypeface(typeface, Typeface.BOLD)
        background = UiStyleHelper.primaryButtonBg(context, 12f)
        UiStyleHelper.attachPressScale(this)
        setOnClickListener {
            dialog.dismiss()
            ScheduleShareHelper.sharePeriodDirectly(context, periodStart, periodEnd, combinedMap, asImage = true)
        }
    }
    val btnShareTxt = Button(context).apply {
        text = DemoModeHelper.str(context, R.string.ui_5405c6fd)
        isAllCaps = false
        setTextColor(UiStyleHelper.parseColorCached(UiStyleHelper.textSoftHex(context)))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        setTypeface(typeface, Typeface.BOLD)
        background = UiStyleHelper.rippleHairlineBg(context, btnBg, 12f)
        setOnClickListener {
            dialog.dismiss()
            ScheduleShareHelper.sharePeriodDirectly(context, periodStart, periodEnd, combinedMap, asImage = false)
        }
    }
    shareRow.addView(btnShareImg, LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
    shareRow.addView(btnShareTxt, LayoutParams(0, dp(44), 1f))
    root.addView(shareRow)"""

    new_share = (
        "    if (stats.shiftCount > 0) {\n"
        + "\n".join("    " + l for l in old_share.splitlines())
        + "\n    }"
    )
    if old_share not in text:
        print("  [VIRHE] shareRow-ankkuri puuttuu: NativeShiftsDialogs.kt")
        return False
    text = text.replace(old_share, new_share, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsDialogs.kt")
        return True
    return False


def patch_app_announcements_disable_test(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "const val ENABLE_TEST_MENU = false" in text:
        print("  [OK - jo sovellettu] AppAnnouncementsHelper.kt")
        return False
    text = text.replace("const val ENABLE_TEST_MENU = true", "const val ENABLE_TEST_MENU = false", 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] AppAnnouncementsHelper.kt")
        return True
    return False


def patch_build_yml(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    old_run = """      - name: Run patch.py if present
        run: |
          if [ -f "patch.py" ]; then
            python3 patch.py
          fi"""
    new_run = """      - name: Run patch.py if present
        if: inputs.build_type != 'release'
        run: |
          if [ -f "patch.py" ]; then
            python3 patch.py
          fi"""
    if old_run in text:
        text = text.replace(old_run, new_run, 1)

    old_commit = """      - name: Commit and push changes
        run: |"""
    new_commit = """      - name: Commit and push changes
        if: inputs.build_type != 'release'
        run: |"""
    if old_commit in text:
        text = text.replace(old_commit, new_commit, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] .github/workflows/build.yml")
        return True
    print("  [OK - jo sovellettu] .github/workflows/build.yml")
    return False


def patch_ui_style_helper_cleanup(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    text = text.replace('    fun pastCellHex(context: Context): String = pickSurface(context, "#F1F5F9", "#030508", "#0C131D")\n', "", 1)
    text = text.replace('    fun pastWeekendCellHex(context: Context): String = pickSurface(context, "#E8F0FC", "#05080D", "#0E1621")\n', "", 1)
    old_rib = """    fun medalRibbonHex(context: Context, tier: Int): String = when (tier) {
        3 -> if (isLight(context)) "#9E4B4B" else "#C97878"
        2 -> if (isLight(context)) "#2B74A6" else "#5CA4D6"
        else -> if (isLight(context)) "#2D6F56" else "#63A689"
    }

"""
    text = text.replace(old_rib, "", 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] UiStyleHelper.kt")
        return True
    print("  [OK - jo sovellettu] UiStyleHelper.kt")
    return False


def patch_app_build_gradle(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    text = text.replace('    implementation("androidx.security:security-crypto:1.1.0-alpha06")\n', "", 1)
    if 'testImplementation("junit:junit:4.13.2")' not in text:
        anchor = '    implementation("com.google.android.play:app-update:2.1.0")\n'
        if anchor not in text:
            print("  [VIRHE] dependencies-ankkuri puuttuu: app/build.gradle.kts")
            return False
        text = text.replace(anchor, anchor + '    testImplementation("junit:junit:4.13.2")\n', 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] app/build.gradle.kts (vain riippuvuudet, versio koskematon)")
        return True
    print("  [OK - jo sovellettu] app/build.gradle.kts")
    return False


def split_shift_reminder_receiver(pkg: Path) -> int:
    srr_p = pkg / "ShiftReminderReceiver.kt"
    notif_p = pkg / "ShiftNotificationHelper.kt"
    worker_p = pkg / "ShiftBackgroundSyncWorker.kt"

    text, nl = read_text_keep_nl(srr_p)
    orig = text
    if notif_p.exists() and worker_p.exists() and "ShiftNotificationHelper.postLiveUpdateStampNotification(" in text:
        print("  [OK - jo sovellettu] ShiftReminderReceiver.kt / ShiftNotificationHelper.kt / ShiftBackgroundSyncWorker.kt")
        return 0

    changed = 0

    def prune_unused_imports(code: str) -> str:
        lines = code.splitlines()
        body = "\n".join(l for l in lines if not l.startswith("import "))
        out_lines = []
        for l in lines:
            m = re.match(r"^import\s+([\w.]+)$", l)
            if m:
                sym = m.group(1).split(".")[-1]
                if not re.search(rf"\b{re.escape(sym)}\b", body):
                    continue
            out_lines.append(l)
        return "\n".join(out_lines) + "\n"

    # 1. Irrota BackgroundSyncWorker -> ShiftBackgroundSyncWorker.kt
    worker_marker = "\nclass BackgroundSyncWorker("
    w_idx = text.find(worker_marker)
    if w_idx == -1:
        print("  [VIRHE] class BackgroundSyncWorker ankkuri puuttuu: ShiftReminderReceiver.kt")
        return 0
    worker_body = text[w_idx + 1:].strip() + "\n"
    head_before_worker = text[:w_idx].rstrip() + "\n"

    worker_kt = prune_unused_imports("""package fi.numeron.vuorovahti

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/**
 * WorkManager-taustasynkronointi työvuoroille, kalenterimuutoksille, toiveille ja tiedotteille.
 * Erotettu ShiftReminderReceiver.kt-tiedostosta (luokkanimi ja paketti säilytetty WorkManager-yhteensopivuuden vuoksi).
 */
""" + worker_body)

    if write_file_idempotent(worker_p, worker_kt, "ShiftBackgroundSyncWorker.kt"):
        changed += 1

    # 2. Irrota ilmoitusten rakennus ja Live Updates -logiikka -> ShiftNotificationHelper.kt
    notif_start_marker = "        private fun ensureNotificationChannel(context: Context, nm: NotificationManager) {"
    notif_end_marker = "\n        fun computeNextOfficeHourSyncMs("
    ns_idx = head_before_worker.find(notif_start_marker)
    ne_idx = head_before_worker.find(notif_end_marker)
    if ns_idx == -1 or ne_idx == -1 or ne_idx <= ns_idx:
        print("  [VIRHE] notif-lohkon ankkurit puuttuvat: ShiftReminderReceiver.kt")
        return changed

    notif_block = head_before_worker[ns_idx:ne_idx]

    req_start_marker = "        fun showRequestDecisionNotification(context: Context, title: String, body: String, id: Int) {"
    req_end_marker = "\n        suspend fun syncRequestsAndNotify("
    rs_idx = head_before_worker.find(req_start_marker)
    re_idx = head_before_worker.find(req_end_marker)
    if rs_idx == -1 or re_idx == -1 or re_idx <= rs_idx:
        print("  [VIRHE] showRequestDecisionNotification-ankkuri puuttuu: ShiftReminderReceiver.kt")
        return changed
    req_notif_block = head_before_worker[rs_idx:re_idx]

    def dedent_4(block: str) -> str:
        return "\n".join(l[4:] if l.startswith("    ") else l for l in block.splitlines())

    notif_methods = dedent_4(notif_block) + "\n\n" + dedent_4(req_notif_block)

    for fn_name in [
        "ensureNotificationChannel",
        "postLiveUpdateStampNotification",
        "rescheduleRemindersAsyncSafe",
        "showReminderNotificationInternal",
        "showForgottenStampGuardNotificationInternal",
    ]:
        notif_methods = notif_methods.replace(f"    private fun {fn_name}(", f"    internal fun {fn_name}(", 1)

    for sym in [
        "ACTION_DISMISS_STAMP_NOTIF",
        "ACTION_LIVE_PILL_UPDATE",
        "ACTION_REVERT_ALL_CALENDAR_CHANGES",
        "NOTIF_ID_REMINDER_IN",
        "NOTIF_ID_REMINDER_OUT",
        "NOTIF_ID_REMINDER_TEST",
        "NOTIF_ID_FORGOTTEN_GUARD_IN",
        "NOTIF_ID_FORGOTTEN_GUARD_OUT",
        "NOTIF_ID_CALENDAR_CHANGES",
        "InternalReceiver::class.java",
        "isLivePillEnabled(",
        "canPostPromotedNotifications(",
    ]:
        notif_methods = notif_methods.replace(sym, f"ShiftReminderReceiver.{sym}")
    notif_methods = notif_methods.replace("ShiftReminderReceiver.ShiftReminderReceiver.", "ShiftReminderReceiver.")

    notif_kt = prune_unused_imports("""package fi.numeron.vuorovahti

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * Ilmoituskanavat, muistutus- ja turvavahti-ilmoitukset, Android 16+ Live Updates -kortit
 * sekä kalenteri- ja toiveilmoitukset. Erotettu ShiftReminderReceiver.kt-tiedostosta.
 */
internal object ShiftNotificationHelper {

    private const val CHANNEL_ID = "numeron_vuorovahti_reminders"
    private const val CHANNEL_ID_LIVE_PILL = "numeron_vuorovahti_live_pill"
    private const val LIVE_PILL_COUNTDOWN_WINDOW_MS = 5L * 60_000L

""" + notif_methods + "\n}\n")

    if write_file_idempotent(notif_p, notif_kt, "ShiftNotificationHelper.kt"):
        changed += 1

    # 3. Kokoa kevennetty ShiftReminderReceiver.kt delegaateilla
    delegates_mid = """        internal fun cancelLivePillUpdateAlarm(context: Context, notifId: Int) =
            ShiftNotificationHelper.cancelLivePillUpdateAlarm(context, notifId)

        fun canPostNotifications(context: Context): Boolean =
            ShiftNotificationHelper.canPostNotifications(context)

        fun showCalendarChangesNotification(context: Context, changes: List<CalendarChangeItem>) =
            ShiftNotificationHelper.showCalendarChangesNotification(context, changes)

"""
    delegate_req = """        fun showRequestDecisionNotification(context: Context, title: String, body: String, id: Int) =
            ShiftNotificationHelper.showRequestDecisionNotification(context, title, body, id)
"""
    slim_srr = (
        head_before_worker[:ns_idx]
        + delegates_mid
        + head_before_worker[ne_idx + 1:rs_idx]
        + delegate_req
        + head_before_worker[re_idx:]
    )

    slim_srr = slim_srr.replace(
        "postLiveUpdateStampNotification(",
        "ShiftNotificationHelper.postLiveUpdateStampNotification(",
    )
    slim_srr = slim_srr.replace(
        "showReminderNotificationInternal(",
        "ShiftNotificationHelper.showReminderNotificationInternal(",
    )
    slim_srr = slim_srr.replace(
        "showForgottenStampGuardNotificationInternal(",
        "ShiftNotificationHelper.showForgottenStampGuardNotificationInternal(",
    )
    slim_srr = slim_srr.replace(
        "rescheduleRemindersAsyncSafe(",
        "ShiftNotificationHelper.rescheduleRemindersAsyncSafe(",
    )
    for const_line in [
        '        private const val CHANNEL_ID = "numeron_vuorovahti_reminders"\n',
        '        private const val CHANNEL_ID_LIVE_PILL = "numeron_vuorovahti_live_pill"\n',
        '        private const val LIVE_PILL_COUNTDOWN_WINDOW_MS = 5L * 60_000L\n',
    ]:
        slim_srr = slim_srr.replace(const_line, "", 1)

    slim_srr = prune_unused_imports(slim_srr)
    if slim_srr != orig:
        write_text_keep_nl(srr_p, slim_srr, nl)
        print("  [PÄIVITETTY] ShiftReminderReceiver.kt")
        changed += 1

    return changed


def patch_numeron_parser_shared_cache(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "data class PeriodDayListResult(" in text and "suspend fun fetchPeriodDayListWithOtherRequests(" in text:
        print("  [OK - jo sovellettu] NumeronParser.kt")
        return False

    a_model = """data class PeriodOtherRequestsSummary(
    val departmentTitle: String,
    val days: List<PeriodOtherRequestDay>
)"""
    new_model = a_model + """

data class PeriodDayListResult(
    val summary: PeriodOtherRequestsSummary,
    val entriesByWeekMonday: Map<LocalDate, List<DayListEntry>>
)"""
    if a_model not in text:
        print("  [VIRHE] PeriodOtherRequestsSummary-ankkuri puuttuu: NumeronParser.kt")
        return False
    text = text.replace(a_model, new_model, 1)

    old_fn = """    suspend fun fetchPeriodOtherRequests(
        context: Context,
        baseUrl: String,
        periodStart: LocalDate,
        periodEnd: LocalDate
    ): PeriodOtherRequestsSummary? {
        if (baseUrl.isBlank()) return null
        val mondays = ArrayList<LocalDate>(4)
        var mon = periodStart.with(DayOfWeek.MONDAY)
        while (!mon.isAfter(periodEnd)) {
            mondays.add(mon)
            mon = mon.plusWeeks(1)
        }
        val urls = mondays.map { buildListUrl(baseUrl, it) }
        val pages = BackgroundAuthHelper.fetchAuthenticatedPagesAllowPartial(context, urls)
            ?: return null

        val countsByDate = LinkedHashMap<LocalDate, Int>()
        var deptTitle = ""
        for (html in pages) {
            if (html.isNullOrBlank()) continue
            val entries = parseDayListRangeHtml(html)
            for (entry in entries) {
                if (entry.date.isBefore(periodStart) || entry.date.isAfter(periodEnd)) continue
                if (deptTitle.isEmpty() && entry.otherDepartmentTitle.isNotBlank()) {
                    deptTitle = entry.otherDepartmentTitle
                }
                val sum = entry.otherRequests.sumOf { it.count }
                if (sum > 0) {
                    countsByDate[entry.date] = maxOf(countsByDate[entry.date] ?: 0, sum)
                }
            }
        }
        val sortedDays = countsByDate.entries
            .sortedBy { it.key }
            .map { PeriodOtherRequestDay(date = it.key, totalCount = it.value) }
        return PeriodOtherRequestsSummary(
            departmentTitle = deptTitle,
            days = sortedDays
        )
    }"""

    new_fn = """    suspend fun fetchPeriodDayListWithOtherRequests(
        context: Context,
        baseUrl: String,
        periodStart: LocalDate,
        periodEnd: LocalDate
    ): PeriodDayListResult? {
        if (baseUrl.isBlank()) return null
        val mondays = ArrayList<LocalDate>(4)
        var mon = periodStart.with(DayOfWeek.MONDAY)
        while (!mon.isAfter(periodEnd)) {
            mondays.add(mon)
            mon = mon.plusWeeks(1)
        }
        val urls = mondays.map { buildListUrl(baseUrl, it) }
        val pages = BackgroundAuthHelper.fetchAuthenticatedPagesAllowPartial(context, urls)
            ?: return null

        val countsByDate = LinkedHashMap<LocalDate, Int>()
        val entriesByWeekMonday = LinkedHashMap<LocalDate, List<DayListEntry>>()
        var deptTitle = ""
        pages.forEachIndexed { idx, html ->
            if (html.isNullOrBlank()) return@forEachIndexed
            val wkMon = mondays.getOrNull(idx) ?: return@forEachIndexed
            val wkSun = wkMon.plusDays(6)
            val parsed = parseDayListRangeHtml(html)
            val weekEntries = parsed
                .filter { !it.date.isBefore(wkMon) && !it.date.isAfter(wkSun) }
                .sortedBy { it.date }
            if (weekEntries.isNotEmpty()) {
                entriesByWeekMonday[wkMon] = weekEntries
            }
            for (entry in parsed) {
                if (entry.date.isBefore(periodStart) || entry.date.isAfter(periodEnd)) continue
                if (deptTitle.isEmpty() && entry.otherDepartmentTitle.isNotBlank()) {
                    deptTitle = entry.otherDepartmentTitle
                }
                val sum = entry.otherRequests.sumOf { it.count }
                if (sum > 0) {
                    countsByDate[entry.date] = maxOf(countsByDate[entry.date] ?: 0, sum)
                }
            }
        }
        val sortedDays = countsByDate.entries
            .sortedBy { it.key }
            .map { PeriodOtherRequestDay(date = it.key, totalCount = it.value) }
        return PeriodDayListResult(
            summary = PeriodOtherRequestsSummary(
                departmentTitle = deptTitle,
                days = sortedDays
            ),
            entriesByWeekMonday = entriesByWeekMonday
        )
    }

    suspend fun fetchPeriodOtherRequests(
        context: Context,
        baseUrl: String,
        periodStart: LocalDate,
        periodEnd: LocalDate
    ): PeriodOtherRequestsSummary? =
        fetchPeriodDayListWithOtherRequests(context, baseUrl, periodStart, periodEnd)?.summary"""

    if old_fn not in text:
        print("  [VIRHE] fetchPeriodOtherRequests-ankkuri puuttuu: NumeronParser.kt")
        return False
    text = text.replace(old_fn, new_fn, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronParser.kt")
        return True
    return False


def patch_numeron_api_client_caches(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "private val dayListWeekCache =" in text and "periodOtherReqCache.clear()" in text:
        print("  [OK - jo sovellettu] NumeronApiClient.kt")
        return False

    a_cache = "    private val periodOtherReqCache = LinkedHashMap<String, Pair<PeriodOtherRequestsSummary, Long>>()\n"
    if "private val dayListWeekCache =" not in text:
        if a_cache not in text:
            print("  [VIRHE] periodOtherReqCache-ankkuri puuttuu: NumeronApiClient.kt")
            return False
        text = text.replace(
            a_cache,
            a_cache + "    private val dayListWeekCache = LinkedHashMap<String, Pair<List<DayListEntry>, Long>>()\n",
            1,
        )

    a_clear_end = """            cachedEditPanelsById.clear()
            cachedReasonCodesByKey.clear()
        }"""
    new_clear_end = """            cachedEditPanelsById.clear()
            cachedReasonCodesByKey.clear()
        }
        synchronized(periodOtherReqLock) {
            periodOtherReqCache.clear()
            dayListWeekCache.clear()
        }"""
    if "periodOtherReqCache.clear()" not in text:
        if a_clear_end not in text:
            print("  [VIRHE] clearStampPanelCaches-ankkuri puuttuu: NumeronApiClient.kt")
            return False
        text = text.replace(a_clear_end, new_clear_end, 1)

    old_fetch_day = """        if (!DemoModeHelper.isDemoEnabled(context)) {
            val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
            if (baseUrl.isNotBlank() && !BackgroundAuthHelper.isCredentialBlocked(context)) {
                val liveEntries = NumeronParser.fetchDayListRange(context, baseUrl, anchorDate)
                if (liveEntries.isNotEmpty()) {
                    byDate.clear()
                    for (entry in liveEntries) {
                        byDate[entry.date] = entry
                    }
                }
            }
        }"""
    new_fetch_day = """        if (!DemoModeHelper.isDemoEnabled(context)) {
            val cachedWeek = getCachedDayListWeek(weekMonday)
            if (cachedWeek != null) {
                byDate.clear()
                for (entry in cachedWeek) {
                    byDate[entry.date] = entry
                }
            } else {
                val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
                if (baseUrl.isNotBlank() && !BackgroundAuthHelper.isCredentialBlocked(context)) {
                    val liveEntries = NumeronParser.fetchDayListRange(context, baseUrl, anchorDate)
                    if (liveEntries.isNotEmpty()) {
                        putCachedDayListWeek(weekMonday, liveEntries)
                        byDate.clear()
                        for (entry in liveEntries) {
                            byDate[entry.date] = entry
                        }
                    }
                }
            }
        }"""
    if old_fetch_day in text:
        text = text.replace(old_fetch_day, new_fetch_day, 1)

    old_period_fetch = """        val fetched = NumeronParser.fetchPeriodOtherRequests(context, baseUrl, periodStart, periodEnd)
            ?: return@withContext null
        val key = periodOtherReqKey(context, periodStart, periodEnd)
        synchronized(periodOtherReqLock) {
            periodOtherReqCache[key] = fetched to System.currentTimeMillis()
            while (periodOtherReqCache.size > 12) {
                val oldest = periodOtherReqCache.keys.firstOrNull() ?: break
                periodOtherReqCache.remove(oldest)
            }
        }
        fetched"""
    new_period_fetch = """        val result = NumeronParser.fetchPeriodDayListWithOtherRequests(context, baseUrl, periodStart, periodEnd)
            ?: return@withContext null
        val fetched = result.summary
        val nowMs = System.currentTimeMillis()
        val key = periodOtherReqKey(context, periodStart, periodEnd)
        synchronized(periodOtherReqLock) {
            periodOtherReqCache[key] = fetched to nowMs
            while (periodOtherReqCache.size > 12) {
                val oldest = periodOtherReqCache.keys.firstOrNull() ?: break
                periodOtherReqCache.remove(oldest)
            }
            for ((wkMon, entries) in result.entriesByWeekMonday) {
                if (entries.isNotEmpty()) {
                    dayListWeekCache[dayListWeekKey(wkMon)] = entries to nowMs
                }
            }
            while (dayListWeekCache.size > 18) {
                val oldest = dayListWeekCache.keys.firstOrNull() ?: break
                dayListWeekCache.remove(oldest)
            }
        }
        fetched"""
    if old_period_fetch in text:
        text = text.replace(old_period_fetch, new_period_fetch, 1)

    a_period_key = "    private fun periodOtherReqKey(context: Context, periodStart: LocalDate, periodEnd: LocalDate): String ="
    if "private fun getCachedDayListWeek(" not in text and a_period_key in text:
        week_cache_helpers = """    private fun dayListWeekKey(weekMonday: LocalDate): String =
        "$weekMonday|${SessionCookieStore.sessionEpoch}"

    private fun getCachedDayListWeek(weekMonday: LocalDate): List<DayListEntry>? {
        val key = dayListWeekKey(weekMonday)
        val nowMs = System.currentTimeMillis()
        synchronized(periodOtherReqLock) {
            val entry = dayListWeekCache[key] ?: return null
            if (nowMs - entry.second <= PERIOD_OTHER_REQ_TTL_MS) {
                return entry.first
            }
            dayListWeekCache.remove(key)
            return null
        }
    }

    private fun putCachedDayListWeek(weekMonday: LocalDate, entries: List<DayListEntry>) {
        if (entries.isEmpty()) return
        val key = dayListWeekKey(weekMonday)
        synchronized(periodOtherReqLock) {
            dayListWeekCache[key] = entries to System.currentTimeMillis()
            while (dayListWeekCache.size > 18) {
                val oldest = dayListWeekCache.keys.firstOrNull() ?: break
                dayListWeekCache.remove(oldest)
            }
        }
    }

"""
        text = text.replace(a_period_key, week_cache_helpers + a_period_key, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronApiClient.kt")
        return True
    return False


def patch_shift_widget_provider(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "R.drawable.bg_notif_btn_neutral" in text:
        print("  [OK - jo sovellettu] ShiftWidgetProvider.kt")
        return False

    old_bg = "            val btnBg = if (isClockedIn) R.drawable.bg_notif_btn_out else R.drawable.bg_notif_btn_in"
    new_bg = """            val isEarlyClockOut = isClockedIn && !isDemo && ongoingShift != null &&
                Duration.between(now, ongoingShift.end).toMinutes() in 91L..(16L * 60L)
            val btnBg = when {
                isEarlyClockOut -> R.drawable.bg_notif_btn_neutral
                isClockedIn -> R.drawable.bg_notif_btn_out
                else -> R.drawable.bg_notif_btn_in
            }"""
    if old_bg not in text:
        print("  [VIRHE] btnBg-ankkuri puuttuu: ShiftWidgetProvider.kt")
        return False
    text = text.replace(old_bg, new_bg, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftWidgetProvider.kt")
        return True
    return False


def patch_grid_renderer_sick_badge(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "R.string.grid_sick_badge_short" in text:
        print("  [OK - jo sovellettu] NativeShiftsGridRenderer.kt")
        return False

    old_bal = """                    rightBox.addView(
                        balPill,
                        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                            marginStart = dp(5)
                        }
                    )
                }"""
    new_bal = """                    rightBox.addView(
                        balPill,
                        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                            marginStart = dp(5)
                        }
                    )
                    if (periodBalance.creditedSickDays > 0) {
                        val (sBg, sBd, sFg) = UiStyleHelper.negativeColors(context)
                        val slPill = TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.grid_sick_badge_short)
                            setTextColor(UiStyleHelper.parseColorCached(sFg))
                            UiStyleHelper.applyCappedTextSize(this, 9f)
                            setTypeface(typeface, Typeface.BOLD)
                            maxLines = 1
                            background = UiStyleHelper.hairlineBg(context, sBg, 99f, sBd)
                            setPadding(dp(5), dp(1), dp(5), dp(1))
                        }
                        rightBox.addView(
                            slPill,
                            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                                marginStart = dp(4)
                            }
                        )
                    }
                }"""
    if old_bal not in text:
        print("  [VIRHE] balPill-ankkuri puuttuu: NativeShiftsGridRenderer.kt")
        return False
    text = text.replace(old_bal, new_bal, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsGridRenderer.kt")
        return True
    return False


def patch_search_sheet_quick_chips(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if '"OFF_STREAK_3"' in text and '"NIGHT_STREAK"' in text and '"FREE_HOLIDAYS"' in text:
        print("  [OK - jo sovellettu] NativeShiftsSearchSheet.kt")
        return False

    old_defs = """    val filterDefs = listOf(
        "FREE_WEEKENDS" to DemoModeHelper.str(context, R.string.ui_fba74a9e),
        "MORNING" to DemoModeHelper.str(context, R.string.ui_7aa8f1bd),"""
    new_defs = """    val filterDefs = listOf(
        "FREE_WEEKENDS" to DemoModeHelper.str(context, R.string.ui_fba74a9e),
        "OFF_STREAK_3" to DemoModeHelper.str(context, R.string.search_filter_off_streak),
        "NIGHT_STREAK" to DemoModeHelper.str(context, R.string.search_filter_night_streaks),
        "FREE_HOLIDAYS" to DemoModeHelper.str(context, R.string.search_filter_free_holidays),
        "MORNING" to DemoModeHelper.str(context, R.string.ui_7aa8f1bd),"""
    if old_defs not in text:
        print("  [VIRHE] filterDefs-ankkuri puuttuu: NativeShiftsSearchSheet.kt")
        return False
    text = text.replace(old_defs, new_defs, 1)

    old_branch = '        } else if (selectedFilter == "LEAVES") {'
    new_branches = """        } else if (selectedFilter == "OFF_STREAK_3") {
            val anchorMonday = ShiftDomainUtils.resolvePeriodAnchorMonday(context)
            val scheduledPeriodIndices = HashSet<Long>()
            var minStart: LocalDate? = null
            var maxEnd: LocalDate? = null
            for ((d, day) in loadedDaysMap) {
                if (day.shifts.isNotEmpty() || day.absences.isNotEmpty()) {
                    val pr = resolvePeriodRange(d, anchorMonday)
                    scheduledPeriodIndices.add(pr.index)
                    if (minStart == null || pr.start.isBefore(minStart)) minStart = pr.start
                    if (maxEnd == null || pr.end.isAfter(maxEnd)) maxEnd = pr.end
                }
            }
            val startBound = minStart ?: today
            val endBound = maxEnd ?: maxKnownDate
            val streaks = mutableListOf<Triple<LocalDate, LocalDate, Int>>()
            var runStart: LocalDate? = null
            var runLen = 0
            var cur = startBound
            while (!cur.isAfter(endBound)) {
                val pr = resolvePeriodRange(cur, anchorMonday)
                val inSched = pr.index in scheduledPeriodIndices && YearMonth.from(cur) in loadedYearMonths
                val day = loadedDaysMap[cur]
                val isFree = inSched && day?.shifts.isNullOrEmpty() && day?.absences.isNullOrEmpty()
                if (isFree) {
                    if (runStart == null) runStart = cur
                    runLen++
                } else {
                    val rs = runStart
                    if (rs != null && runLen >= 3) {
                        streaks.add(Triple(rs, cur.minusDays(1), runLen))
                    }
                    runStart = null
                    runLen = 0
                }
                cur = cur.plusDays(1)
            }
            val rsTail = runStart
            if (rsTail != null && runLen >= 3) {
                streaks.add(Triple(rsTail, endBound, runLen))
            }
            val scoped = streaks.filter { (s, e, _) -> matchesRangeScope(s, e) }
            val ordered = if (selectedScope == "UPCOMING") scoped else scoped.asReversed()
            for ((s, e, len) in ordered.take(maxListRows)) {
                val dowS = weekdaysShort[s.dayOfWeek.value - 1]
                val dowE = weekdaysShort[e.dayOfWeek.value - 1]
                val title = "$dowS ${s.format(FMT_SHORT_DATE)} – $dowE ${e.format(FMT_DATE_SINGLE)}"
                val sub = DemoModeHelper.str(context, R.string.search_off_streak_sub, len)
                rows.add(SearchRow(s, title, sub, UiStyleHelper.positiveAccentHex(context)))
            }
        } else if (selectedFilter == "NIGHT_STREAK") {
            val nightDates = loadedDaysMap.entries
                .filter { (_, day) -> day.shifts.any { classifyShift(it) == ShiftDomainUtils.ShiftCategory.NIGHT } }
                .map { it.key }
                .sorted()
            val chains = mutableListOf<Triple<LocalDate, LocalDate, Int>>()
            var i = 0
            while (i < nightDates.size) {
                val s = nightDates[i]
                var e = s
                var cnt = 1
                var j = i + 1
                while (j < nightDates.size && nightDates[j] == e.plusDays(1)) {
                    e = nightDates[j]
                    cnt++
                    j++
                }
                if (cnt >= 2 && matchesRangeScope(s, e)) {
                    chains.add(Triple(s, e, cnt))
                }
                i = j
            }
            val ordered = if (selectedScope == "UPCOMING") chains else chains.asReversed()
            val nightHex = String.format(Locale.US, "#%06X", 0xFFFFFF and nightRgb)
            for ((s, e, cnt) in ordered.take(maxListRows)) {
                val dowS = weekdaysShort[s.dayOfWeek.value - 1]
                val dowE = weekdaysShort[e.dayOfWeek.value - 1]
                val title = "$dowS ${s.format(FMT_SHORT_DATE)} – $dowE ${e.format(FMT_DATE_SINGLE)}"
                val sub = DemoModeHelper.str(context, R.string.search_night_streak_sub, cnt)
                rows.add(SearchRow(s, title, sub, nightHex))
            }
        } else if (selectedFilter == "FREE_HOLIDAYS") {
            val anchorMonday = ShiftDomainUtils.resolvePeriodAnchorMonday(context)
            val scheduledPeriodIndices = HashSet<Long>()
            val yearsToCheck = HashSet<Int>()
            for ((d, day) in loadedDaysMap) {
                if (day.shifts.isNotEmpty() || day.absences.isNotEmpty()) {
                    scheduledPeriodIndices.add(resolvePeriodRange(d, anchorMonday).index)
                    yearsToCheck.add(d.year)
                }
            }
            val freeHols = mutableListOf<Pair<LocalDate, String>>()
            for (y in yearsToCheck.sorted()) {
                for ((hd, hName) in FinnishHolidays.getHolidaysForYear(context, y)) {
                    if (!matchesDateScope(hd)) continue
                    val inSched = resolvePeriodRange(hd, anchorMonday).index in scheduledPeriodIndices &&
                        YearMonth.from(hd) in loadedYearMonths
                    if (!inSched) continue
                    val day = loadedDaysMap[hd]
                    val prevOvernight = loadedDaysMap[hd.minusDays(1)]?.shifts?.any { ShiftDomainUtils.isOvernightShift(it) } == true
                    if (day?.shifts.isNullOrEmpty() && !prevOvernight) {
                        freeHols.add(hd to hName)
                    }
                }
            }
            val sortedHols = if (selectedScope == "UPCOMING") {
                freeHols.sortedBy { it.first }
            } else {
                freeHols.sortedByDescending { it.first }
            }
            val holHex = UiStyleHelper.holidayTextHex(context)
            for ((hd, hName) in sortedHols.take(maxListRows)) {
                val dow = weekdaysShort[hd.dayOfWeek.value - 1]
                val title = "$dow ${hd.format(FMT_DATE_SINGLE)}"
                val sub = DemoModeHelper.str(context, R.string.search_free_holiday_sub, hName)
                rows.add(SearchRow(hd, title, sub, holHex))
            }
        } else if (selectedFilter == "LEAVES") {"""

    if old_branch not in text:
        print("  [VIRHE] LEAVES-haara puuttuu: NativeShiftsSearchSheet.kt")
        return False
    text = text.replace(old_branch, new_branches, 1)

    old_empty = '                    "FREE_WEEKENDS" -> R.string.search_empty_free_weekends\n'
    new_empty = (
        old_empty
        + '                    "OFF_STREAK_3" -> R.string.search_empty_off_streak\n'
        + '                    "NIGHT_STREAK" -> R.string.search_empty_night_streaks\n'
        + '                    "FREE_HOLIDAYS" -> R.string.search_empty_free_holidays\n'
    )
    if old_empty not in text:
        print("  [VIRHE] emptyRes-ankkuri puuttuu: NativeShiftsSearchSheet.kt")
        return False
    text = text.replace(old_empty, new_empty, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsSearchSheet.kt")
        return True
    return False


def patch_yearly_report_omavero(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "R.string.yearly_tax_header" in text:
        print("  [OK - jo sovellettu] YearlyReportHelper.kt")
        return False

    for imp in ["import android.content.ClipData", "import android.content.ClipboardManager"]:
        if imp not in text:
            text = text.replace("import android.content.Context\n", f"import android.content.Context\n{imp}\n", 1)

    old_commute_end = """                    commuteBox.addView(totalRow)
                    contentHost.addView(commuteBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })"""

    new_commute_end = """                    commuteBox.addView(totalRow)

                    // OmaVero-matkakuluyhteenveto (työssäolokuukaudet, matkapäivät ja kokonaiskilometrit + kopiointi)
                    val workedMonths = report.extras?.monthlyMinutes?.count { it > 0 }?.takeIf { it > 0 }
                        ?: report.coveredMonths.coerceAtLeast(1)
                    val commuteDays = commuteEntries.sumOf { it.first.workedDays }
                    val grandKmStr = formatKm(grandTotalKm, en)
                    val (taxBg, taxBd, taxFg) = UiStyleHelper.infoColors(context)
                    val taxFgCol = UiStyleHelper.parseColorCached(taxFg)
                    val taxBox = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = UiStyleHelper.hairlineBg(context, taxBg, 9f, taxBd)
                        setPadding(dp(10), dp(7), dp(8), dp(7))
                    }
                    val taxCol = LinearLayout(context).apply { orientation = VERTICAL }
                    taxCol.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.yearly_tax_header)
                            setTextColor(taxFgCol)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            isAllCaps = true
                            letterSpacing = 0.05f
                        }
                    )
                    taxCol.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.yearly_tax_months_days, workedMonths, commuteDays) + " • $grandKmStr"
                            setTextColor(primaryColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            setPadding(0, dp(2), 0, 0)
                            UiStyleHelper.applyTabularNums(this)
                        }
                    )
                    taxBox.addView(taxCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
                    taxBox.addView(
                        TextView(context).apply {
                            text = DemoModeHelper.str(context, R.string.yearly_tax_copy_btn)
                            setTextColor(taxFgCol)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            setTypeface(typeface, Typeface.BOLD)
                            background = UiStyleHelper.rippleHairlineBg(context, UiStyleHelper.cardHex(context), 99f, strokeHex = taxBd)
                            setPadding(dp(9), dp(4), dp(9), dp(4))
                            setOnClickListener {
                                UiStyleHelper.performTickHaptic(it)
                                val copyTxt = DemoModeHelper.str(
                                    context,
                                    R.string.yearly_tax_copy_text,
                                    report.year,
                                    workedMonths,
                                    commuteDays,
                                    grandKmStr
                                )
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("OmaVero", copyTxt))
                                Toast.makeText(
                                    context,
                                    DemoModeHelper.str(context, R.string.yearly_tax_copied_toast),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    )
                    commuteBox.addView(
                        taxBox,
                        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
                    )
                    contentHost.addView(commuteBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })"""

    if old_commute_end not in text:
        print("  [VIRHE] commuteBox.addView(totalRow) puuttuu: YearlyReportHelper.kt")
        return False
    text = text.replace(old_commute_end, new_commute_end, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyReportHelper.kt")
        return True
    return False


def main() -> int:
    root = find_repo_root()
    if root is None:
        print("[VIRHE] Projektin juurihakemistoa ei löytynyt.")
        return 1

    pkg = root / "app/src/main/java/fi/numeron/vuorovahti"
    res = root / "app/src/main/res"
    test_pkg = root / "app/src/test/java/fi/numeron/vuorovahti"
    changed = 0

    for rel, entries in [
        ("values/strings.xml", EN_STRINGS),
        ("values-fi/strings.xml", FI_STRINGS),
    ]:
        if patch_strings_xml(res / rel, entries, rel):
            changed += 1

    if remove_file_idempotent(res / "drawable/nav_btn_active.xml", "drawable/nav_btn_active.xml"):
        changed += 1
    if remove_file_idempotent(res / "drawable/nav_btn_active_light.xml", "drawable/nav_btn_active_light.xml"):
        changed += 1
    if write_file_idempotent(res / "drawable/bg_notif_btn_neutral.xml", BG_NOTIF_BTN_NEUTRAL_XML, "drawable/bg_notif_btn_neutral.xml"):
        changed += 1

    if write_file_idempotent(root / "README.md", UPDATED_README_MD, "README.md"):
        changed += 1
    if write_file_idempotent(root / "privacy.md", UPDATED_PRIVACY_MD, "privacy.md"):
        changed += 1
    if write_file_idempotent(root / "app/proguard-rules.pro", UPDATED_PROGUARD, "app/proguard-rules.pro"):
        changed += 1
    if patch_app_build_gradle(root / "app/build.gradle.kts"):
        changed += 1
    if (root / ".github/workflows/build.yml").exists():
        if patch_build_yml(root / ".github/workflows/build.yml"):
            changed += 1

    if write_file_idempotent(pkg / "SecureCredentialManager.kt", SECURE_CREDENTIAL_MANAGER_KT, "SecureCredentialManager.kt"):
        changed += 1
    for tname, tcode in [
        ("ShiftDomainUtilsTest.kt", TEST_SHIFT_DOMAIN_UTILS_KT),
        ("ShiftAllowanceAndHolidayTest.kt", TEST_ALLOWANCES_AND_HOLIDAYS_KT),
        ("NumeronParserTest.kt", TEST_NUMERON_PARSER_KT),
    ]:
        if write_file_idempotent(test_pkg / tname, tcode, f"test/{tname}"):
            changed += 1

    for fname, fn in [
        ("NativeStampAnnouncementsCard.kt", patch_announcements_card),
        ("NativeRequestsView.kt", patch_native_requests_view),
        ("NativeStampShiftLogic.kt", patch_stamp_timeline_gap),
        ("QuickStampTileService.kt", patch_quick_stamp_tile_service),
        ("NativeShiftsDialogs.kt", patch_native_shifts_dialogs_empty_share),
        ("AppAnnouncementsHelper.kt", patch_app_announcements_disable_test),
        ("UiStyleHelper.kt", patch_ui_style_helper_cleanup),
        ("NumeronParser.kt", patch_numeron_parser_shared_cache),
        ("NumeronApiClient.kt", patch_numeron_api_client_caches),
        ("ShiftWidgetProvider.kt", patch_shift_widget_provider),
        ("NativeShiftsGridRenderer.kt", patch_grid_renderer_sick_badge),
        ("NativeShiftsSearchSheet.kt", patch_search_sheet_quick_chips),
        ("YearlyReportHelper.kt", patch_yearly_report_omavero),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    changed += split_shift_reminder_receiver(pkg)

    print(f"\nValmis! Muokattuja/luotuja/poistettuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versioita (versionCode/versionName) ei muutettu.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
