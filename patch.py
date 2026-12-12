#!/usr/bin/env python3
# Numeron Vuorovahti - Kattava korjaus-, rakenne- ja viimeistelypatchi (patch.py)
#
# Toteuttaa kaikki pyydetyt muutokset idempotentisti:
#
# 1. Bugit ja reunatapaukset (Osio 1):
#    - SecureCredentialManager.kt: välimuistittaa salausavaimen, varmistaa Cipher.init-kelpoisuuden
#      ja palautuu automaattisesti avaimen mitätöityessä (ei hiljaisia kirjoitushäviöitä);
#      suorittaa vanhan Tink-varaston siivouksen vain kerran.
#    - NativeShiftsSearchSheet.kt: tarkistaa edellisen päivän yövuoron (`prevOvernight`) myös
#      `FREE_WEEKENDS`- ja `OFF_STREAK_3`-suodattimissa, ettei nukkumapäivä näy vapaana.
#    - ShiftReminderScheduler.kt: seuraa peräkkäisten ketjutettujen vuorojen todellista alku- ja
#      loppuaikaa (`chainStartMs` / `chainEndMs`), jotta ulosleimauksen tarkistusikkuna pysyy tarkkana.
#    - NumeronApiClient.kt & NativeRequestsFormSheet.kt: lisää `invalidatePeriodRequestCaches()` ja
#      kutsuu sitä toiveen tallennuksen tai poiston yhteydessä.
#    - YearlyReportHelper.kt: kutsuu `HolidayMedalHelper.invalidateCache()` työmatkakilometrien
#      tai yksikköyhdistämisten tallennuksen yhteydessä.
#
# 2. Arkkitehtuuri ja yksikkötestit (Osio 3):
#    - HolidayMedalViews.kt (uusi): eriyttää `HolidayMedalView`- ja `MiniMedalBadgeView`-Canvas-näkymät
#      pois `HolidayMedalHelper.kt`:sta.
#    - Yksikkötestien laajennus: `NumeronParserTest.kt` (`parseMonthForDisplay`),
#      `PeriodBalanceManagerTest.kt` (hyvitetty sairausloma & saldo) ja `HolidayMedalHelperTest.kt`
#      (vuodenvaihde 31.12./1.1. ja Grand Slam).
#
# 3. Kehitysmahdollisuudet (Osiosta 4):
#    - YearlyReportExportHelper.kt: lisää OmaVero-matkakulutiivistelmän (työssäolokuukaudet,
#      matkapäivät ja edestakaiset kilometrit) sekä CSV- että PDF-vientiin.
#    - SettingsBackupManager.kt & MainActivity.kt: lisää varmuuskopion esikatseludialogin
#      (`inspectBackupFromUri` + vahvistusikkuna vientipäivällä ja tietomäärillä ennen palautusta).
#
# 4. Mitalinauhojen ja niihin liittyvien mainintojen poisto:
#    - Poistaa `HonorRibbonRackView`-nauhaston, mitalien yläosan kangasnauhat (`HolidayMedalView`,
#      `MiniMedalBadgeView`, `YearlyShowcaseHelper` PNG-kortti), `HolidayMedalHelper.ribbonStyleKey`
#      ja `UiStyleHelper.medalRibbonColors` (Suomen lipun sininen keskitetty `finnishFlagBlueHex`-metodiin).
#    - Poistaa kaikki nauhamaininnat merkkijonoista (`values/strings.xml`, `values-fi/strings.xml`) ja `README.md`:stä.
#
# Huom: app/build.gradle.kts-versioita ja .github/workflows/build.yml-tiedostoa EI muuteta!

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


SECURE_CREDENTIAL_MANAGER_V2_KT = r'''package fi.numeron.vuorovahti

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
 * Välimuistittaa salausavaimen ja palautuu automaattisesti, jos järjestelmä mitätöi avaimen.
 */
object SecureCredentialManager {

    private const val LEGACY_TINK_PREFS_FILE = "secure_numeron_prefs"
    private const val LEGACY_TINK_KEY_ALIAS = "_androidx_security_master_key_"
    private const val PREF_LEGACY_CLEANED = "legacy_tink_cleaned_v2"
    private const val KEYSTORE_PREFS_FILE = "secure_numeron_keystore_v2"
    private const val KEY_ALIAS = "numeron_vuorovahti_aes_gcm_v2"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val GCM_IV_BYTES = 12
    private const val VALUE_PREFIX = "v2:"

    private const val KEY_USERNAME = "secure_username"
    private const val KEY_PASSWORD = "secure_password"

    private val keyLock = Any()
    @Volatile
    private var cachedSecretKey: SecretKey? = null
    @Volatile
    private var cachedEncryptedPrefs: SharedPreferences? = null
    @Volatile
    private var credentialsLoaded: Boolean = false
    @Volatile
    private var cachedUsername: String? = null
    @Volatile
    private var cachedPassword: String? = null

    internal fun getSharedEncryptedPrefs(context: Context): SharedPreferences? = getEncryptedPrefs(context)

    private fun isKeyUsable(key: SecretKey): Boolean {
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun getOrCreateSecretKey(forceRecreate: Boolean = false): SecretKey? {
        if (!forceRecreate) {
            cachedSecretKey?.let { return it }
        }
        return synchronized(keyLock) {
            if (!forceRecreate) {
                cachedSecretKey?.let { return@synchronized it }
            } else {
                cachedSecretKey = null
            }
            try {
                val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                if (forceRecreate && ks.containsAlias(KEY_ALIAS)) {
                    ks.deleteEntry(KEY_ALIAS)
                }
                if (ks.containsAlias(KEY_ALIAS)) {
                    val existing = (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
                    if (existing != null && isKeyUsable(existing)) {
                        cachedSecretKey = existing
                        return@synchronized existing
                    }
                    ks.deleteEntry(KEY_ALIAS)
                }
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
                val created = kg.generateKey()
                if (created != null && isKeyUsable(created)) {
                    cachedSecretKey = created
                    created
                } else {
                    null
                }
            } catch (_: Exception) {
                cachedSecretKey = null
                null
            }
        }
    }

    private fun encryptWithKey(key: SecretKey, plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + encrypted.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(encrypted, 0, combined, iv.size, encrypted.size)
        return VALUE_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun encryptValue(plainText: String, rawPrefsForRecovery: SharedPreferences? = null): String? {
        try {
            val key = getOrCreateSecretKey() ?: return null
            return encryptWithKey(key, plainText)
        } catch (_: Exception) {
            return try {
                rawPrefsForRecovery?.edit()?.clear()?.apply()
                val freshKey = getOrCreateSecretKey(forceRecreate = true) ?: return null
                encryptWithKey(freshKey, plainText)
            } catch (_: Exception) {
                null
            }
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

    private fun cleanupLegacyTinkStoreOnce(appCtx: Context) {
        val mainPrefs = appCtx.numeronPrefs()
        if (mainPrefs.getBoolean(PREF_LEGACY_CLEANED, false)) return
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
        mainPrefs.edit().putBoolean(PREF_LEGACY_CLEANED, true).apply()
    }

    private fun getEncryptedPrefs(context: Context): SharedPreferences? {
        cachedEncryptedPrefs?.let { return it }
        return synchronized(this) {
            cachedEncryptedPrefs?.let { return@synchronized it }
            val appCtx = context.applicationContext
            cleanupLegacyTinkStoreOnce(appCtx)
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
        override fun edit(): SharedPreferences.Editor = KeystoreEditor(delegate, delegate.edit())
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
            if (listener != null) delegate.registerOnSharedPreferenceChangeListener(listener)
        }
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
            if (listener != null) delegate.unregisterOnSharedPreferenceChangeListener(listener)
        }

        private class KeystoreEditor(
            private val rawPrefs: SharedPreferences,
            private val delegate: SharedPreferences.Editor
        ) : SharedPreferences.Editor {
            override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                if (key == null) return this
                if (value == null) {
                    delegate.remove(key)
                } else {
                    val enc = encryptValue(value, rawPrefs)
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
HOLIDAY_MEDAL_VIEWS_KT = r'''package fi.numeron.vuorovahti

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.graphics.ColorUtils
import fi.numeron.vuorovahti.HolidayMedalHelper.HolidayKind
import fi.numeron.vuorovahti.HolidayMedalHelper.HolidayMedal
import fi.numeron.vuorovahti.HolidayMedalHelper.MedalTier
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Kevyt Canvas-vektorimitali (erotettu HolidayMedalHelper.kt-tiedostosta):
 * - 3D-sävytetty pronssi-/hopea-/kultakiekko ja laakerikehä (Kulta)
 * - mitalikohtainen vektorisymboli, kompakti lukumäärämerkintä ja viisto kiiltopyyhkäisy
 */
internal class HolidayMedalView(
    context: Context,
    private val medal: HolidayMedal,
    private val animateEnabled: Boolean,
    private val staggerIndex: Int = 0
) : View(context) {

    private val metalColor = UiStyleHelper.parseColorCached(UiStyleHelper.medalMetalHex(context, medal.tier.level))
    private val metalHighlight = ColorUtils.blendARGB(metalColor, Color.WHITE, 0.36f)
    private val metalShadow = ColorUtils.blendARGB(metalColor, Color.BLACK, 0.24f)
    private val finnishFlagBlue = UiStyleHelper.parseColorCached(UiStyleHelper.finnishFlagBlueHex(context))
    private val cardColor = UiStyleHelper.parseColorCached(UiStyleHelper.cardHex(context))

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val metalDiscPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        fontFeatureSettings = "tnum"
    }
    private val tmpPath = Path()
    private val tmpRect = RectF()
    private val shineColor = ColorUtils.blendARGB(metalHighlight, Color.WHITE, 0.55f)
    private val shineTransparent = ColorUtils.setAlphaComponent(shineColor, 0)
    private val maxShineAlpha = if (UiStyleHelper.isLight(context)) 62 else 52
    private val shineMatrix = Matrix()
    private var cachedShaderW: Float = 0f
    private var cachedShaderH: Float = 0f
    private var shineBaseShader: LinearGradient? = null
    private var shineProgress: Float = -1f
    private var wasShiningLastFrame: Boolean = false
    private var animator: ValueAnimator? = null

    private fun ensureShadersForSize(w: Float, h: Float, cx: Float, cy: Float, r: Float) {
        if (cachedShaderW == w && cachedShaderH == h && metalDiscPaint.shader != null) return
        cachedShaderW = w
        cachedShaderH = h
        metalDiscPaint.shader = LinearGradient(
            cx - r,
            cy - r,
            cx + r,
            cy + r,
            intArrayOf(metalHighlight, metalColor, metalShadow),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
        val dirX = 0.80f
        val dirY = 0.60f
        val bandHalf = 0.44f * r
        val midAlpha = (maxShineAlpha * 0.55f).toInt()
        val edgeAlpha = (maxShineAlpha * 0.12f).toInt()
        shineBaseShader = LinearGradient(
            -dirX * bandHalf,
            -dirY * bandHalf,
            dirX * bandHalf,
            dirY * bandHalf,
            intArrayOf(
                shineTransparent,
                ColorUtils.setAlphaComponent(shineColor, edgeAlpha),
                ColorUtils.setAlphaComponent(shineColor, midAlpha),
                ColorUtils.setAlphaComponent(shineColor, maxShineAlpha),
                ColorUtils.setAlphaComponent(shineColor, midAlpha),
                ColorUtils.setAlphaComponent(shineColor, edgeAlpha),
                shineTransparent
            ),
            floatArrayOf(0f, 0.16f, 0.34f, 0.50f, 0.66f, 0.84f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (animateEnabled && animator == null) {
            val phaseOffset = 0.06f + (staggerIndex % 6) * 0.12f
            val sweepFraction = 0.25f
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 5600L
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.RESTART
                interpolator = LinearInterpolator()
                addUpdateListener {
                    val raw = it.animatedValue as Float
                    val shifted = (raw - phaseOffset + 1f) % 1f
                    if (shifted < sweepFraction) {
                        shineProgress = shifted / sweepFraction
                        wasShiningLastFrame = true
                        invalidate()
                    } else {
                        shineProgress = -1f
                        if (wasShiningLastFrame) {
                            wasShiningLastFrame = false
                            invalidate()
                        }
                    }
                }
                start()
            }
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        shineProgress = -1f
        wasShiningLastFrame = false
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val s = min(w, h)
        val cx = w / 2f
        val cy = h / 2f
        val r = s * 0.45f

        ensureShadersForSize(w, h, cx, cy, r)
        canvas.drawCircle(cx, cy, r, metalDiscPaint)

        strokePaint.color = ColorUtils.setAlphaComponent(metalShadow, 185)
        strokePaint.strokeWidth = (s * 0.032f).coerceAtLeast(1f)
        canvas.drawCircle(cx, cy, r - strokePaint.strokeWidth * 0.5f, strokePaint)

        strokePaint.color = ColorUtils.setAlphaComponent(cardColor, 175)
        strokePaint.strokeWidth = (s * 0.028f).coerceAtLeast(0.9f)
        canvas.drawCircle(cx, cy, r * 0.82f, strokePaint)

        if (medal.tier == MedalTier.GOLD && s >= UiStyleHelper.dpF(context, 28f)) {
            strokePaint.color = ColorUtils.setAlphaComponent(metalHighlight, 210)
            strokePaint.strokeWidth = (s * 0.026f).coerceAtLeast(0.9f)
            tmpRect.set(cx - r * 0.69f, cy - r * 0.69f, cx + r * 0.69f, cy + r * 0.69f)
            canvas.drawArc(tmpRect, 140f, 80f, false, strokePaint)
            canvas.drawArc(tmpRect, -40f, 80f, false, strokePaint)
        }

        val isLarge = s >= UiStyleHelper.dpF(context, 34f)
        val symY = if (isLarge) cy - r * 0.14f else cy
        val symScale = if (isLarge) r * 0.42f else r * 0.48f
        when (medal.kind) {
            HolidayKind.CHRISTMAS -> drawMiniTree(canvas, cx, symY, symScale)
            HolidayKind.MIDSUMMER -> drawMiniSun(canvas, cx, symY, symScale * 0.90f)
            HolidayKind.NEW_YEAR -> drawStar(canvas, cx, symY, symScale, 8)
            HolidayKind.EASTER -> drawStar(canvas, cx, symY, symScale * 0.95f, 6)
            HolidayKind.MAY_DAY -> drawBalloon(canvas, cx, symY, symScale * 0.92f)
            HolidayKind.INDEPENDENCE -> drawNordicCross(canvas, cx, symY, symScale * 0.90f)
            HolidayKind.LEAP_DAY -> drawDiamond(canvas, cx, symY, symScale * 0.95f)
            HolidayKind.GRAND_SLAM -> drawCrown(canvas, cx, symY, symScale * 0.95f)
            HolidayKind.DOUBLE -> {
                drawStar(canvas, cx - symScale * 0.52f, symY, symScale * 0.62f, 5)
                drawStar(canvas, cx + symScale * 0.52f, symY, symScale * 0.62f, 5)
            }
            HolidayKind.NIGHT_VETERAN -> drawCrescent(canvas, cx, symY, symScale * 0.88f)
            HolidayKind.MARATHON_STREAK -> drawFlame(canvas, cx, symY, symScale * 0.95f)
            HolidayKind.QUICK_TURNAROUND -> drawBolt(canvas, cx, symY, symScale * 0.95f)
            HolidayKind.IRON_HEALTH -> drawShield(canvas, cx, symY, symScale * 0.92f)
            HolidayKind.UNIT_NOMAD -> drawCompassRose(canvas, cx, symY, symScale * 0.95f)
            HolidayKind.RESCUE_ANGEL -> drawHeart(canvas, cx, symY, symScale * 0.92f)
            HolidayKind.ROAD_RUNNER -> drawWingedChevron(canvas, cx, symY, symScale * 0.95f)
        }

        if (isLarge) {
            val badgeTxt = HolidayMedalHelper.compactMedalBadgeText(medal)
            numPaint.textSize = if (badgeTxt.length >= 4) r * 0.40f else r * 0.48f
            numPaint.color = cardColor
            canvas.drawText(badgeTxt, cx, cy + r * 0.66f, numPaint)
        }

        val baseShader = shineBaseShader
        if (animateEnabled && baseShader != null && shineProgress in 0f..1f) {
            val u = shineProgress
            val smooth = u * u * (3f - 2f * u)
            val motion = 0.85f * u + 0.15f * smooth
            val edgeFade = when {
                u < 0.10f -> {
                    val t = u / 0.10f
                    t * t * (3f - 2f * t)
                }
                u > 0.90f -> {
                    val t = (1f - u) / 0.10f
                    t * t * (3f - 2f * t)
                }
                else -> 1f
            }
            val paintAlpha = (255f * edgeFade).toInt().coerceIn(0, 255)
            if (paintAlpha > 4) {
                val save = canvas.save()
                tmpPath.reset()
                tmpPath.addCircle(cx, cy, r, Path.Direction.CW)
                canvas.clipPath(tmpPath)
                val offset = (-1.65f + 3.30f * motion) * r
                val mx = cx + 0.80f * offset
                val my = cy + 0.60f * offset
                shineMatrix.setTranslate(mx, my)
                baseShader.setLocalMatrix(shineMatrix)
                shinePaint.shader = baseShader
                shinePaint.alpha = paintAlpha
                canvas.drawCircle(cx, cy, r, shinePaint)
                canvas.restoreToCount(save)
            }
        }
    }

    private fun drawMiniTree(c: Canvas, cx: Float, cy: Float, size: Float) {
        fillPaint.color = cardColor
        tmpPath.reset()
        tmpPath.moveTo(cx, cy - size * 0.95f)
        tmpPath.lineTo(cx + size * 0.72f, cy + size * 0.05f)
        tmpPath.lineTo(cx + size * 0.34f, cy + size * 0.05f)
        tmpPath.lineTo(cx + size * 0.86f, cy + size * 0.78f)
        tmpPath.lineTo(cx - size * 0.86f, cy + size * 0.78f)
        tmpPath.lineTo(cx - size * 0.34f, cy + size * 0.05f)
        tmpPath.lineTo(cx - size * 0.72f, cy + size * 0.05f)
        tmpPath.close()
        c.drawPath(tmpPath, fillPaint)
    }

    private fun drawMiniSun(c: Canvas, cx: Float, cy: Float, size: Float) {
        fillPaint.color = cardColor
        c.drawCircle(cx, cy, size * 0.44f, fillPaint)
        strokePaint.color = cardColor
        strokePaint.strokeWidth = (size * 0.19f).coerceAtLeast(1.1f)
        for (i in 0 until 8) {
            val a = (i * 45.0) * PI / 180.0
            c.drawLine(
                cx + (cos(a) * size * 0.64f).toFloat(),
                cy + (sin(a) * size * 0.64f).toFloat(),
                cx + (cos(a) * size * 0.98f).toFloat(),
                cy + (sin(a) * size * 0.98f).toFloat(),
                strokePaint
            )
        }
    }

    private fun drawStar(c: Canvas, cx: Float, cy: Float, size: Float, points: Int) {
        fillPaint.color = cardColor
        tmpPath.reset()
        val innerR = size * 0.42f
        val total = points * 2
        for (i in 0 until total) {
            val rad = if (i % 2 == 0) size else innerR
            val angle = -PI / 2.0 + (i * PI / points)
            val px = cx + (cos(angle) * rad).toFloat()
            val py = cy + (sin(angle) * rad).toFloat()
            if (i == 0) tmpPath.moveTo(px, py) else tmpPath.lineTo(px, py)
        }
        tmpPath.close()
        c.drawPath(tmpPath, fillPaint)
    }

    private fun drawCrown(c: Canvas, cx: Float, cy: Float, size: Float) {
        fillPaint.color = cardColor
        tmpPath.reset()
        tmpPath.moveTo(cx - size * 0.85f, cy + size * 0.56f)
        tmpPath.lineTo(cx - size * 0.92f, cy - size * 0.32f)
        tmpPath.lineTo(cx - size * 0.36f, cy + size * 0.08f)
        tmpPath.lineTo(cx, cy - size * 0.68f)
        tmpPath.lineTo(cx + size * 0.36f, cy + size * 0.08f)
        tmpPath.lineTo(cx + size * 0.92f, cy - size * 0.32f)
        tmpPath.lineTo(cx + size * 0.85f, cy + size * 0.56f)
        tmpPath.close()
        c.drawPath(tmpPath, fillPaint)
    }

    private fun drawBalloon(c: Canvas, cx: Float, cy: Float, size: Float) {
        fillPaint.color = cardColor
        tmpRect.set(cx - size * 0.58f, cy - size * 0.88f, cx + size * 0.58f, cy + size * 0.36f)
        c.drawOval(tmpRect, fillPaint)
        strokePaint.color = cardColor
        strokePaint.strokeWidth = (size * 0.16f).coerceAtLeast(1f)
        tmpPath.reset()
        tmpPath.moveTo(cx, cy + size * 0.36f)
        tmpPath.quadTo(cx + size * 0.22f, cy + size * 0.72f, cx - size * 0.12f, cy + size * 0.98f)
        c.drawPath(tmpPath, strokePaint)
    }

    private fun drawNordicCross(c: Canvas, cx: Float, cy: Float, size: Float) {
        val halfW = size * 0.94f
        val halfH = halfW * (11f / 18f)
        val arm = (halfH * 2f) * (3f / 11f)
        val crossX = (cx - halfW) + (halfW * 2f) * (6.5f / 18f)
        val cornerR = size * 0.12f

        tmpRect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
        val save = c.save()
        tmpPath.reset()
        tmpPath.addRoundRect(tmpRect, cornerR, cornerR, Path.Direction.CW)
        c.clipPath(tmpPath)

        fillPaint.color = Color.WHITE
        c.drawRect(tmpRect, fillPaint)

        fillPaint.color = finnishFlagBlue
        c.drawRect(cx - halfW, cy - arm / 2f, cx + halfW, cy + arm / 2f, fillPaint)
        c.drawRect(crossX - arm / 2f, cy - halfH, crossX + arm / 2f, cy + halfH, fillPaint)
        c.restoreToCount(save)

        strokePaint.color = ColorUtils.setAlphaComponent(metalShadow, 175)
        strokePaint.strokeWidth = (size * 0.08f).coerceAtLeast(1f)
        c.drawRoundRect(tmpRect, cornerR, cornerR, strokePaint)
    }

    private fun drawDiamond(c: Canvas, cx: Float, cy: Float, size: Float) {
        fillPaint.color = cardColor
        tmpPath.reset()
        tmpPath.moveTo(cx, cy - size * 0.90f)
        tmpPath.lineTo(cx + size * 0.74f, cy)
        tmpPath.lineTo(cx, cy + size * 0.90f)
        tmpPath.lineTo(cx - size * 0.74f, cy)
        tmpPath.close()
        c.drawPath(tmpPath, fillPaint)
    }

    private fun drawCrescent(c: Canvas, cx: Float, cy: Float, size: Float) {
        fillPaint.color = cardColor
        c.drawCircle(cx, cy, size * 0.76f, fillPaint)
        fillPaint.color = metalColor
        c.drawCircle(cx + size * 0.34f, cy - size * 0.16f, size * 0.62f, fillPaint)
        fillPaint.color = cardColor
        c.drawCircle(cx + size * 0.44f, cy - size * 0.24f, size * 0.16f, fillPaint)
    }

    private fun drawFlame(c: Canvas, cx: Float, cy: Float, size: Float) {
        fillPaint.color = cardColor
        tmpPath.reset()
        tmpPath.moveTo(cx, cy - size * 0.92f)
        tmpPath.quadTo(cx + size * 0.85f, cy - size * 0.05f, cx + size * 0.56f, cy + size * 0.56f)
        tmpPath.quadTo(cx + size * 0.32f, cy + size * 0.88f, cx, cy + size * 0.84f)
        tmpPath.quadTo(cx - size * 0.32f, cy + size * 0.88f, cx - size * 0.56f, cy + size * 0.56f)
        tmpPath.quadTo(cx - size * 0.85f, cy - size * 0.05f, cx, cy - size * 0.92f)
        tmpPath.close()
        c.drawPath(tmpPath, fillPaint)
        fillPaint.color = metalColor
        c.drawCircle(cx, cy + size * 0.32f, size * 0.24f, fillPaint)
    }

    private fun drawBolt(c: Canvas, cx: Float, cy: Float, size: Float) {
        fillPaint.color = cardColor
        tmpPath.reset()
        tmpPath.moveTo(cx + size * 0.14f, cy - size * 0.92f)
        tmpPath.lineTo(cx - size * 0.56f, cy + size * 0.08f)
        tmpPath.lineTo(cx - size * 0.02f, cy + size * 0.08f)
        tmpPath.lineTo(cx - size * 0.20f, cy + size * 0.92f)
        tmpPath.lineTo(cx + size * 0.56f, cy - size * 0.10f)
        tmpPath.lineTo(cx + size * 0.02f, cy - size * 0.10f)
        tmpPath.close()
        c.drawPath(tmpPath, fillPaint)
    }

    private fun drawShield(c: Canvas, cx: Float, cy: Float, size: Float) {
        fillPaint.color = cardColor
        tmpPath.reset()
        tmpPath.moveTo(cx, cy - size * 0.88f)
        tmpPath.lineTo(cx + size * 0.72f, cy - size * 0.52f)
        tmpPath.lineTo(cx + size * 0.62f, cy + size * 0.22f)
        tmpPath.quadTo(cx + size * 0.42f, cy + size * 0.66f, cx, cy + size * 0.90f)
        tmpPath.quadTo(cx - size * 0.42f, cy + size * 0.66f, cx - size * 0.62f, cy + size * 0.22f)
        tmpPath.lineTo(cx - size * 0.72f, cy - size * 0.52f)
        tmpPath.close()
        c.drawPath(tmpPath, fillPaint)
    }

    private fun drawCompassRose(c: Canvas, cx: Float, cy: Float, size: Float) {
        fillPaint.color = cardColor
        tmpPath.reset()
        for (i in 0 until 8) {
            val rad = if (i % 2 == 0) size * 0.95f else size * 0.28f
            val angle = -PI / 2.0 + (i * PI / 4.0)
            val px = cx + (cos(angle) * rad).toFloat()
            val py = cy + (sin(angle) * rad).toFloat()
            if (i == 0) tmpPath.moveTo(px, py) else tmpPath.lineTo(px, py)
        }
        tmpPath.close()
        c.drawPath(tmpPath, fillPaint)
        fillPaint.color = metalColor
        c.drawCircle(cx, cy, size * 0.18f, fillPaint)
    }

    private fun drawHeart(c: Canvas, cx: Float, cy: Float, size: Float) {
        fillPaint.color = cardColor
        tmpPath.reset()
        tmpPath.moveTo(cx, cy + size * 0.82f)
        tmpPath.cubicTo(cx - size * 0.95f, cy + size * 0.20f, cx - size * 0.92f, cy - size * 0.72f, cx, cy - size * 0.22f)
        tmpPath.cubicTo(cx + size * 0.92f, cy - size * 0.72f, cx + size * 0.95f, cy + size * 0.20f, cx, cy + size * 0.82f)
        tmpPath.close()
        c.drawPath(tmpPath, fillPaint)
    }

    private fun drawWingedChevron(c: Canvas, cx: Float, cy: Float, size: Float) {
        strokePaint.color = cardColor
        strokePaint.strokeWidth = (size * 0.24f).coerceAtLeast(1.4f)
        tmpPath.reset()
        tmpPath.moveTo(cx - size * 0.76f, cy - size * 0.08f)
        tmpPath.lineTo(cx, cy - size * 0.58f)
        tmpPath.lineTo(cx + size * 0.76f, cy - size * 0.08f)
        c.drawPath(tmpPath, strokePaint)
        tmpPath.reset()
        tmpPath.moveTo(cx - size * 0.68f, cy + size * 0.42f)
        tmpPath.lineTo(cx, cy - size * 0.06f)
        tmpPath.lineTo(cx + size * 0.68f, cy + size * 0.42f)
        c.drawPath(tmpPath, strokePaint)
    }
}

/**
 * Erittäin kevyt, ei-animoitu 13×13 dp mini-mitalimerkki kalenteriruudukkoon (pelkkä metallikiekko).
 */
internal class MiniMedalBadgeView(
    context: Context,
    medal: HolidayMedal
) : View(context) {

    private val metalColor = UiStyleHelper.parseColorCached(UiStyleHelper.medalMetalHex(context, medal.tier.level))
    private val metalShadow = ColorUtils.blendARGB(metalColor, Color.BLACK, 0.26f)
    private val cardColor = UiStyleHelper.parseColorCached(UiStyleHelper.cardHex(context))
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = min(width, height).toFloat()
        if (s <= 0f) return
        val cx = width / 2f
        val cy = height / 2f
        val r = s * 0.42f

        fillPaint.color = metalColor
        canvas.drawCircle(cx, cy, r, fillPaint)

        strokePaint.color = metalShadow
        strokePaint.strokeWidth = (s * 0.08f).coerceAtLeast(0.8f)
        canvas.drawCircle(cx, cy, r - strokePaint.strokeWidth * 0.5f, strokePaint)

        fillPaint.color = cardColor
        canvas.drawCircle(cx, cy, r * 0.34f, fillPaint)
    }
}
'''
TEST_PERIOD_BALANCE_KT = r'''package fi.numeron.vuorovahti

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class PeriodBalanceManagerTest {

    private fun shift(startMin: Int, endMin: Int, sTxt: String, eTxt: String) =
        CalendarDisplayShift(sTxt, eTxt, startMin, endMin, "Osasto B", "Vuoro", "Hoitaja", "Osasto B")

    @Test
    fun evaluatePeriodBalancePure_creditsFullPlannedHoursOnSickLeave() {
        val start = LocalDate.of(2026, 11, 16)
        val end = LocalDate.of(2026, 12, 6)
        val day1 = start
        val day2 = start.plusDays(1)
        val baseline = PeriodBaseline(
            periodStart = start,
            periodEnd = end,
            plannedDays = mapOf(
                day1 to PlannedDayEntry(480, "7:00", "15:00"),
                day2 to PlannedDayEntry(480, "13:00", "21:00")
            ),
            capturedMonths = setOf("2026-11", "2026-12"),
            updatedAtMs = 1L
        )
        val combined = mapOf(
            day1 to CalendarDisplayDay(day1, listOf(shift(7 * 60, 15 * 60, "7:00", "15:00")), emptyList(), emptyList(), false),
            day2 to CalendarDisplayDay(day2, emptyList(), listOf(CalendarDisplayAbsence("Sairausloma", "sick", 1)), emptyList(), false)
        )

        val res = PeriodBalanceManager.evaluatePeriodBalancePure(
            periodStart = start,
            periodEnd = end,
            baseline = baseline,
            combinedDayMap = combined,
            today = LocalDate.of(2026, 12, 10),
            now = LocalDateTime.of(2026, 12, 10, 12, 0)
        )

        assertEquals(960, res.plannedMinutes)
        assertEquals(960, res.effectiveMinutes)
        assertEquals(0, res.diffMinutes)
        assertEquals(1, res.creditedSickDays)
        assertEquals(480, res.creditedSickMinutes)
        assertTrue(res.dayDetails[day2]?.isCreditedSick == true)
        assertEquals(DayShiftChangeKind.NONE, res.dayDetails[day2]?.changeKind)
    }

    @Test
    fun evaluatePeriodBalancePure_tracksPartialWorkWithSickLeaveAndOvertime() {
        val start = LocalDate.of(2026, 11, 16)
        val end = LocalDate.of(2026, 12, 6)
        val day1 = start
        val day2 = start.plusDays(1)
        val day3 = start.plusDays(2)
        val baseline = PeriodBaseline(
            periodStart = start,
            periodEnd = end,
            plannedDays = mapOf(
                day1 to PlannedDayEntry(480, "7:00", "15:00"),
                day2 to PlannedDayEntry(480, "7:00", "15:00")
            ),
            capturedMonths = setOf("2026-11", "2026-12"),
            updatedAtMs = 1L
        )
        val combined = mapOf(
            day1 to CalendarDisplayDay(
                day1,
                listOf(shift(7 * 60, 11 * 60, "7:00", "11:00")),
                listOf(CalendarDisplayAbsence("Sairausloma", "sick", 1)),
                emptyList(),
                false
            ),
            day2 to CalendarDisplayDay(day2, listOf(shift(7 * 60, 15 * 60 + 30, "7:00", "15:30")), emptyList(), emptyList(), false),
            day3 to CalendarDisplayDay(day3, listOf(shift(7 * 60, 15 * 60, "7:00", "15:00")), emptyList(), emptyList(), false)
        )

        val res = PeriodBalanceManager.evaluatePeriodBalancePure(
            periodStart = start,
            periodEnd = end,
            baseline = baseline,
            combinedDayMap = combined,
            today = LocalDate.of(2026, 12, 10),
            now = LocalDateTime.of(2026, 12, 10, 12, 0)
        )

        assertEquals(960, res.plannedMinutes)
        assertEquals(480 + 510 + 480, res.effectiveMinutes)
        assertEquals(510, res.diffMinutes)
        assertEquals(1, res.creditedSickDays)
        assertEquals(240, res.creditedSickMinutes)
        assertFalse(res.dayDetails[day2]?.isCreditedSick == true)
        assertEquals(DayShiftChangeKind.ADDED, res.dayDetails[day3]?.changeKind)
    }
}
'''
TEST_HOLIDAY_MEDAL_KT = r'''package fi.numeron.vuorovahti

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class HolidayMedalHelperTest {

    private fun shift(startMin: Int, endMin: Int) = CalendarDisplayShift(
        startText = ShiftDomainUtils.formatClockMinutes(startMin),
        endText = ShiftDomainUtils.formatClockMinutes(endMin),
        startMinutes = startMin,
        endMinutes = endMin,
        location = "Osasto B",
        shiftName = "Vuoro",
        role = "Hoitaja",
        rawTitle = "Osasto B"
    )

    private fun monthOf(year: Int, month: Int, vararg entries: Pair<LocalDate, List<CalendarDisplayShift>>): MonthDisplayData {
        val map = entries.associate { (d, sh) ->
            d to CalendarDisplayDay(d, sh, emptyList(), emptyList(), false)
        }
        return MonthDisplayData(year, month, map)
    }

    @Test
    fun evaluateHolidayYearSummary_awardsNewYearStreakAcrossDec31AndJan1() {
        val months = mapOf(
            (2024 to 12) to monthOf(2024, 12, LocalDate.of(2024, 12, 31) to listOf(shift(13 * 60, 21 * 60))),
            (2025 to 1) to monthOf(2025, 1, LocalDate.of(2025, 1, 2) to listOf(shift(7 * 60, 15 * 60))),
            (2025 to 12) to monthOf(2025, 12, LocalDate.of(2025, 12, 31) to listOf(shift(21 * 60, 7 * 60))),
            (2026 to 1) to monthOf(2026, 1, LocalDate.of(2026, 1, 1) to listOf(shift(7 * 60, 15 * 60))),
            (2026 to 12) to monthOf(2026, 12, LocalDate.of(2026, 12, 31) to listOf(shift(13 * 60, 21 * 60))),
            (2027 to 1) to monthOf(2027, 1, LocalDate.of(2027, 1, 3) to listOf(shift(7 * 60, 15 * 60)))
        )

        val summary2026 = HolidayMedalHelper.evaluateHolidayYearSummary(2026) { y, m -> months[y to m] }
        val ny2026 = summary2026.medals.firstOrNull { it.kind == HolidayMedalHelper.HolidayKind.NEW_YEAR }
        assertNotNull(ny2026)
        assertEquals(2, ny2026!!.streakYears)
        assertEquals(HolidayMedalHelper.MedalTier.BRONZE, ny2026.tier)
        assertEquals(HolidayMedalHelper.HolidayKind.NEW_YEAR, summary2026.dateMedals[LocalDate.of(2026, 1, 1)]?.kind)

        val dec31Medal = summary2026.dateMedals[LocalDate.of(2026, 12, 31)]
        assertNotNull(dec31Medal)
        assertEquals(HolidayMedalHelper.HolidayKind.NEW_YEAR, dec31Medal!!.kind)
        assertEquals(3, dec31Medal.streakYears)
        assertEquals(HolidayMedalHelper.MedalTier.SILVER, dec31Medal.tier)
    }

    @Test
    fun evaluateHolidayYearSummary_awardsGrandSlamOnDec31EveForNextYear() {
        val easter2027 = FinnishHolidays.easterSunday(2027)
        val months = mapOf(
            (2026 to 12) to monthOf(2026, 12, LocalDate.of(2026, 12, 31) to listOf(shift(13 * 60, 21 * 60))),
            (2027 to 1) to monthOf(2027, 1, LocalDate.of(2027, 1, 4) to listOf(shift(7 * 60, 15 * 60))),
            (2027 to easter2027.monthValue) to monthOf(2027, easter2027.monthValue, easter2027 to listOf(shift(7 * 60, 15 * 60))),
            (2027 to 6) to monthOf(2027, 6, LocalDate.of(2027, 6, 25) to listOf(shift(7 * 60, 15 * 60))),
            (2027 to 12) to monthOf(2027, 12, LocalDate.of(2027, 12, 24) to listOf(shift(7 * 60, 15 * 60)))
        )

        val summary2026 = HolidayMedalHelper.evaluateHolidayYearSummary(2026) { y, m -> months[y to m] }
        val dec31Medal = summary2026.dateMedals[LocalDate.of(2026, 12, 31)]
        assertNotNull(dec31Medal)
        assertEquals(HolidayMedalHelper.HolidayKind.GRAND_SLAM, dec31Medal!!.kind)
        assertEquals(2027, dec31Medal.year)

        val summary2027 = HolidayMedalHelper.evaluateHolidayYearSummary(2027) { y, m -> months[y to m] }
        assertTrue(summary2027.medals.any { it.kind == HolidayMedalHelper.HolidayKind.GRAND_SLAM })
        assertNull(summary2026.dateMedals[LocalDate.of(2026, 12, 24)])
    }
}
'''
EXTRA_NUMERON_PARSER_TEST_KT = r'''
    @Test
    fun parseMonthForDisplay_parsesShiftsAbsencesRequestsAndComments() {
        val monthHtml = """
            <div id="monthText">Joulukuu 2026</div>
            <table class="month-table">
              <tr>
                <td class="month-day day-different-month"><span class="dayNum">30</span></td>
                <td class="month-day">
                  <span class="dayNum">12</span>
                  <span class="circle"></span>
                  <div class="month-item work">
                    <span class="itemTimes">7:00 - 15:00</span>
                    <span class="itemName">102 Osasto B / Aamu / Hoitaja</span>
                  </div>
                  <div class="month-item request">
                    <span class="itemName">Ei iltavuoroa</span>
                  </div>
                </td>
                <td class="month-day">
                  <span class="dayNum">13</span>
                  <div class="month-item absence" style="width: 200%">
                    <span class="itemName">Vuosiloma, ennalta tiedetty</span>
                  </div>
                </td>
              </tr>
            </table>
        """.trimIndent()

        val display = NumeronParser.parseMonthForDisplay(monthHtml)
        assertTrue(display != null)
        assertEquals(2026, display!!.year)
        assertEquals(12, display.month)

        val dec12 = display.days[LocalDate.of(2026, 12, 12)]!!
        assertTrue(dec12.hasCommentCircle)
        assertEquals(1, dec12.shifts.size)
        assertEquals("7:00", dec12.shifts.first().startText)
        assertEquals("15:00", dec12.shifts.first().endText)
        assertEquals(1, dec12.requests.size)
        assertEquals("Ei iltavuoroa", dec12.requests.first().title)

        val dec13 = display.days[LocalDate.of(2026, 12, 13)]!!
        val dec14 = display.days[LocalDate.of(2026, 12, 14)]!!
        assertEquals("Vuosiloma", dec13.absences.first().title)
        assertEquals("vacation", dec13.absences.first().kind)
        assertEquals(2, dec13.absences.first().spanDays)
        assertEquals("Vuosiloma", dec14.absences.first().title)
    }
}
'''

EN_STRINGS = [
    ("app_ann_test_title", "Medals &amp; year profiles"),
    ("yearly_medals_kicker", "MEDALS"),
    ("dev_gallery_medals_header", "MEDALS"),
    ("backup_preview_title", "RESTORE BACKUP"),
    ("backup_preview_confirm_btn", "Restore now"),
    ("backup_preview_body", "Exported: %1$s\n\nContents:\n• %2$d settings\n• %3$d notes &amp; compensations\n• %4$d balance periods\n• %5$d archived months\n\nExisting local settings will be overwritten."),
    ("backup_preview_unknown_date", "Unknown"),
]

FI_STRINGS = [
    ("app_ann_test_title", "Mitalit ja profiilit"),
    ("yearly_medals_kicker", "MITALIT"),
    ("dev_gallery_medals_header", "MITALIT"),
    ("backup_preview_title", "PALAUTA VARMUUSKOPIO"),
    ("backup_preview_confirm_btn", "Palauta nyt"),
    ("backup_preview_body", "Viety: %1$s\n\nSisältö:\n• %2$d asetusta\n• %3$d muistiinpanoa / korvausta\n• %4$d saldoseurantajaksoa\n• %5$d arkistoitua kuukautta\n\nNykyiset paikalliset asetukset korvataan."),
    ("backup_preview_unknown_date", "Tuntematon"),
]


def patch_strings_xml(path: Path, entries: list[tuple[str, str]], label: str) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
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


def patch_readme(path: Path) -> bool:
    if not path.exists():
        return False
    text, nl = read_text_keep_nl(path)
    orig = text
    text = text.replace("pyhä- ja saavutusmitalit kunnianauhoineen", "pyhä- ja saavutusmitalit")
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] README.md")
        return True
    print("  [OK - jo sovellettu] README.md")
    return False


def patch_ui_style_helper(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "fun finnishFlagBlueHex(" in text and "fun medalRibbonColors(" not in text:
        print("  [OK - jo sovellettu] UiStyleHelper.kt")
        return False

    old_block = """    fun medalRibbonColors(context: Context, styleKey: String, tier: Int): Pair<String, String> = when (styleKey) {
        "independence" -> if (isLight(context)) "#1E5AA8" to "#F2F6FA" else "#3C7FD4" to "#E8F0F8"
        "christmas" -> if (isLight(context)) "#9C3434" to "#DFB654" else "#B84A4A" to "#E8C56B"
        "midsummer" -> if (isLight(context)) "#256E9E" to "#E0B956" else "#3F8CC0" to "#E8C56B"
        "mayday" -> if (isLight(context)) "#7646A6" to "#DFB654" else "#9262C4" to "#E8C56B"
        "royal" -> if (isLight(context)) "#872B42" to "#E2BC5A" else "#A8425B" to "#ECCB72"
        "night" -> if (isLight(context)) "#3F4685" to "#C9D4E8" else "#5A63AD" to "#D3DDF0"
        "health" -> if (isLight(context)) "#246B52" to "#DFB654" else "#3E8F72" to "#E8C56B"
        "fire" -> if (isLight(context)) "#A84E28" to "#E6C165" else "#C76940" to "#ECCC7A"
        else -> when (tier) {
            3 -> if (isLight(context)) "#9E4B4B" to "#E3BC54" else "#C26A6A" to "#E8C56B"
            2 -> if (isLight(context)) "#2B74A6" to "#C8D5E6" else "#4C94C7" to "#DCE6F2"
            else -> if (isLight(context)) "#2D6F56" to "#D49A6E" else "#4B9177" to "#E0AA80"
        }
    }"""
    new_block = """    fun finnishFlagBlueHex(context: Context): String =
        if (isLight(context)) "#003580" else "#1E5AA8\""""
    if old_block not in text:
        print("  [VIRHE] medalRibbonColors-ankkuri puuttuu: UiStyleHelper.kt")
        return False
    text = text.replace(old_block, new_block, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] UiStyleHelper.kt")
        return True
    return False


def patch_app_announcements_comment(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    text = text.replace("// 2. Kaikki mitalit & kunnianauhat + tasosuodatin", "// 2. Kaikki mitalit + tasosuodatin")
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] AppAnnouncementsHelper.kt")
        return True
    print("  [OK - jo sovellettu] AppAnnouncementsHelper.kt")
    return False


def patch_search_sheet_overnight(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "val friOvernight = loadedDaysMap[sat.minusDays(1)]" in text and "val prevOvernight = loadedDaysMap[cur.minusDays(1)]" in text:
        print("  [OK - jo sovellettu] NativeShiftsSearchSheet.kt")
        return False

    old_wknd = """                        val satBusy = (satDay?.shifts?.isNotEmpty() == true) || (satDay?.absences?.isNotEmpty() == true)
                        val sunBusy = (sunDay?.shifts?.isNotEmpty() == true) || (sunDay?.absences?.isNotEmpty() == true)
                        if (!satBusy && !sunBusy) {"""
    new_wknd = """                        val friOvernight = loadedDaysMap[sat.minusDays(1)]?.shifts?.any { ShiftDomainUtils.isOvernightShift(it) } == true
                        val satBusy = friOvernight || (satDay?.shifts?.isNotEmpty() == true) || (satDay?.absences?.isNotEmpty() == true)
                        val sunBusy = (sunDay?.shifts?.isNotEmpty() == true) || (sunDay?.absences?.isNotEmpty() == true)
                        if (!satBusy && !sunBusy) {"""
    if old_wknd not in text:
        print("  [VIRHE] FREE_WEEKENDS satBusy-ankkuri puuttuu: NativeShiftsSearchSheet.kt")
        return False
    text = text.replace(old_wknd, new_wknd, 1)

    old_streak = """                val day = loadedDaysMap[cur]
                val isFree = inSched && day?.shifts.isNullOrEmpty() && day?.absences.isNullOrEmpty()"""
    new_streak = """                val day = loadedDaysMap[cur]
                val prevOvernight = loadedDaysMap[cur.minusDays(1)]?.shifts?.any { ShiftDomainUtils.isOvernightShift(it) } == true
                val isFree = inSched && !prevOvernight && day?.shifts.isNullOrEmpty() && day?.absences.isNullOrEmpty()"""
    if old_streak not in text:
        print("  [VIRHE] OFF_STREAK_3 isFree-ankkuri puuttuu: NativeShiftsSearchSheet.kt")
        return False
    text = text.replace(old_streak, new_streak, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeShiftsSearchSheet.kt")
        return True
    return False


def patch_shift_reminder_scheduler_chain(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "var chainStartMs = current.startMs" in text and "var chainEndMs = current.endMs" in text:
        print("  [OK - jo sovellettu] ShiftReminderScheduler.kt")
        return False

    old_loop = """        for (i in sortedShifts.indices) {
            val current = sortedShifts[i]
            val prev = if (i > 0) sortedShifts[i - 1] else null
            val next = if (i < sortedShifts.lastIndex) sortedShifts[i + 1] else null

            val continuesFromPrev = prev != null && (current.startMs - prev.endMs) in (-maxGapMs)..maxGapMs
            val continuesToNext = next != null && (next.startMs - current.endMs) in (-maxGapMs)..maxGapMs

            val alreadyClockedIn = ShiftReminderReceiver.isShiftAlreadyClockedIn(
                context,
                current.startMs,
                current.endMs,
                preloadedCache = cachedStampingState,
                cachePreloaded = true
            )
            val alreadyClockedOut = ShiftReminderReceiver.isShiftAlreadyClockedOut(
                context,
                current.startMs,
                current.endMs,
                preloadedCache = cachedStampingState,
                cachePreloaded = true
            )

            if (!continuesFromPrev) {
                val startStr = Instant.ofEpochMilli(current.startMs).atZone(zone).toLocalTime().format(FMT_TIME)
                if (remindersEnabled && !alreadyClockedIn && !alreadyClockedOut) {
                    val startTrigger = current.startMs - (minutesBefore * 60_000L)
                    if (startTrigger > now) {
                        val code = setExactAlarmSafe(
                            context,
                            alarmManager,
                            startTrigger,
                            current.displayTitle,
                            startStr,
                            isEnding = false,
                            shiftStartMs = current.startMs,
                            shiftEndMs = current.endMs
                        )
                        newReqCodes.add(code.toString())
                        if (startTrigger < earliestNextTriggerMs) {
                            earliestNextTriggerMs = startTrigger
                            earliestNextLabel = DemoModeHelper.str(context, R.string.next_reminder_in_label, current.displayTitle, startStr)
                        }
                    } else if (now <= current.startMs + 10L * 60_000L && current.endMs - now > 30L * 60_000L) {
                        if (!ShiftReminderReceiver.isShiftReminderAlreadyNotified(context, isEnding = false, shiftStartMs = current.startMs, shiftEndMs = current.endMs)) {
                            ShiftReminderReceiver.markShiftReminderNotified(context, isEnding = false, shiftStartMs = current.startMs, shiftEndMs = current.endMs)
                            ShiftReminderReceiver.showVerifiedReminderNotificationAsync(
                                context = context,
                                shiftTitle = current.displayTitle,
                                timeStr = startStr,
                                isEnding = false,
                                shiftStartMs = current.startMs,
                                shiftEndMs = current.endMs
                            )
                        }
                    }
                }
                if (guardEnabled && !alreadyClockedIn && !alreadyClockedOut) {
                    val guardStartTrigger = current.startMs + (guardDelayMins * 60_000L)
                    if (guardStartTrigger > now) {
                        val gCode = setForgottenGuardAlarmSafe(
                            context,
                            alarmManager,
                            guardStartTrigger,
                            current.displayTitle,
                            startStr,
                            isEnding = false,
                            shiftStartMs = current.startMs,
                            shiftEndMs = current.endMs
                        )
                        newGuardCodes.add(gCode.toString())
                    }
                }
            }

            if (!continuesToNext) {
                val endStr = Instant.ofEpochMilli(current.endMs).atZone(zone).toLocalTime().format(FMT_TIME)
                if (remindersEnabled && !alreadyClockedOut) {
                    val endTrigger = current.endMs - (minutesBefore * 60_000L)
                    if (endTrigger > now) {
                        val code = setExactAlarmSafe(
                            context,
                            alarmManager,
                            endTrigger,
                            current.displayTitle,
                            endStr,
                            isEnding = true,
                            shiftStartMs = current.startMs,
                            shiftEndMs = current.endMs
                        )
                        newReqCodes.add(code.toString())
                        if (endTrigger < earliestNextTriggerMs) {
                            earliestNextTriggerMs = endTrigger
                            earliestNextLabel = DemoModeHelper.str(context, R.string.next_reminder_out_label, current.displayTitle, endStr)
                        }
                    } else if (now <= current.endMs + 10L * 60_000L && now >= current.startMs) {
                        if (!ShiftReminderReceiver.isShiftReminderAlreadyNotified(context, isEnding = true, shiftStartMs = current.startMs, shiftEndMs = current.endMs)) {
                            ShiftReminderReceiver.markShiftReminderNotified(context, isEnding = true, shiftStartMs = current.startMs, shiftEndMs = current.endMs)
                            ShiftReminderReceiver.showVerifiedReminderNotificationAsync(
                                context = context,
                                shiftTitle = current.displayTitle,
                                timeStr = endStr,
                                isEnding = true,
                                shiftStartMs = current.startMs,
                                shiftEndMs = current.endMs
                            )
                        }
                    }
                }
                if (guardEnabled && !alreadyClockedOut) {
                    val guardEndTrigger = current.endMs + (guardDelayMins * 60_000L)
                    if (guardEndTrigger > now) {
                        val gCode = setForgottenGuardAlarmSafe(
                            context,
                            alarmManager,
                            guardEndTrigger,
                            current.displayTitle,
                            endStr,
                            isEnding = true,
                            shiftStartMs = current.startMs,
                            shiftEndMs = current.endMs
                        )
                        newGuardCodes.add(gCode.toString())
                    }
                }
            }
        }"""

    new_loop = """        for (i in sortedShifts.indices) {
            val current = sortedShifts[i]
            val prev = if (i > 0) sortedShifts[i - 1] else null
            val next = if (i < sortedShifts.lastIndex) sortedShifts[i + 1] else null

            val continuesFromPrev = prev != null && (current.startMs - prev.endMs) in (-maxGapMs)..maxGapMs
            val continuesToNext = next != null && (next.startMs - current.endMs) in (-maxGapMs)..maxGapMs

            // Selvitetään ketjutetun vuoron todellinen alku- ja loppuaika tarkkaa leimaustarkistusta varten
            var chainStartMs = current.startMs
            var backIdx = i
            while (backIdx > 0) {
                val p = sortedShifts[backIdx - 1]
                val c = sortedShifts[backIdx]
                if ((c.startMs - p.endMs) in (-maxGapMs)..maxGapMs) {
                    chainStartMs = p.startMs
                    backIdx--
                } else {
                    break
                }
            }
            var chainEndMs = current.endMs
            var fwdIdx = i
            while (fwdIdx < sortedShifts.lastIndex) {
                val c = sortedShifts[fwdIdx]
                val n = sortedShifts[fwdIdx + 1]
                if ((n.startMs - c.endMs) in (-maxGapMs)..maxGapMs) {
                    if (n.endMs > chainEndMs) chainEndMs = n.endMs
                    fwdIdx++
                } else {
                    break
                }
            }

            val alreadyClockedIn = ShiftReminderReceiver.isShiftAlreadyClockedIn(
                context,
                chainStartMs,
                chainEndMs,
                preloadedCache = cachedStampingState,
                cachePreloaded = true
            )
            val alreadyClockedOut = ShiftReminderReceiver.isShiftAlreadyClockedOut(
                context,
                chainStartMs,
                chainEndMs,
                preloadedCache = cachedStampingState,
                cachePreloaded = true
            )

            if (!continuesFromPrev) {
                val startStr = Instant.ofEpochMilli(chainStartMs).atZone(zone).toLocalTime().format(FMT_TIME)
                if (remindersEnabled && !alreadyClockedIn && !alreadyClockedOut) {
                    val startTrigger = chainStartMs - (minutesBefore * 60_000L)
                    if (startTrigger > now) {
                        val code = setExactAlarmSafe(
                            context,
                            alarmManager,
                            startTrigger,
                            current.displayTitle,
                            startStr,
                            isEnding = false,
                            shiftStartMs = chainStartMs,
                            shiftEndMs = chainEndMs
                        )
                        newReqCodes.add(code.toString())
                        if (startTrigger < earliestNextTriggerMs) {
                            earliestNextTriggerMs = startTrigger
                            earliestNextLabel = DemoModeHelper.str(context, R.string.next_reminder_in_label, current.displayTitle, startStr)
                        }
                    } else if (now <= chainStartMs + 10L * 60_000L && chainEndMs - now > 30L * 60_000L) {
                        if (!ShiftReminderReceiver.isShiftReminderAlreadyNotified(context, isEnding = false, shiftStartMs = chainStartMs, shiftEndMs = chainEndMs)) {
                            ShiftReminderReceiver.markShiftReminderNotified(context, isEnding = false, shiftStartMs = chainStartMs, shiftEndMs = chainEndMs)
                            ShiftReminderReceiver.showVerifiedReminderNotificationAsync(
                                context = context,
                                shiftTitle = current.displayTitle,
                                timeStr = startStr,
                                isEnding = false,
                                shiftStartMs = chainStartMs,
                                shiftEndMs = chainEndMs
                            )
                        }
                    }
                }
                if (guardEnabled && !alreadyClockedIn && !alreadyClockedOut) {
                    val guardStartTrigger = chainStartMs + (guardDelayMins * 60_000L)
                    if (guardStartTrigger > now) {
                        val gCode = setForgottenGuardAlarmSafe(
                            context,
                            alarmManager,
                            guardStartTrigger,
                            current.displayTitle,
                            startStr,
                            isEnding = false,
                            shiftStartMs = chainStartMs,
                            shiftEndMs = chainEndMs
                        )
                        newGuardCodes.add(gCode.toString())
                    }
                }
            }

            if (!continuesToNext) {
                val endStr = Instant.ofEpochMilli(chainEndMs).atZone(zone).toLocalTime().format(FMT_TIME)
                if (remindersEnabled && !alreadyClockedOut) {
                    val endTrigger = chainEndMs - (minutesBefore * 60_000L)
                    if (endTrigger > now) {
                        val code = setExactAlarmSafe(
                            context,
                            alarmManager,
                            endTrigger,
                            current.displayTitle,
                            endStr,
                            isEnding = true,
                            shiftStartMs = chainStartMs,
                            shiftEndMs = chainEndMs
                        )
                        newReqCodes.add(code.toString())
                        if (endTrigger < earliestNextTriggerMs) {
                            earliestNextTriggerMs = endTrigger
                            earliestNextLabel = DemoModeHelper.str(context, R.string.next_reminder_out_label, current.displayTitle, endStr)
                        }
                    } else if (now <= chainEndMs + 10L * 60_000L && now >= chainStartMs) {
                        if (!ShiftReminderReceiver.isShiftReminderAlreadyNotified(context, isEnding = true, shiftStartMs = chainStartMs, shiftEndMs = chainEndMs)) {
                            ShiftReminderReceiver.markShiftReminderNotified(context, isEnding = true, shiftStartMs = chainStartMs, shiftEndMs = chainEndMs)
                            ShiftReminderReceiver.showVerifiedReminderNotificationAsync(
                                context = context,
                                shiftTitle = current.displayTitle,
                                timeStr = endStr,
                                isEnding = true,
                                shiftStartMs = chainStartMs,
                                shiftEndMs = chainEndMs
                            )
                        }
                    }
                }
                if (guardEnabled && !alreadyClockedOut) {
                    val guardEndTrigger = chainEndMs + (guardDelayMins * 60_000L)
                    if (guardEndTrigger > now) {
                        val gCode = setForgottenGuardAlarmSafe(
                            context,
                            alarmManager,
                            guardEndTrigger,
                            current.displayTitle,
                            endStr,
                            isEnding = true,
                            shiftStartMs = chainStartMs,
                            shiftEndMs = chainEndMs
                        )
                        newGuardCodes.add(gCode.toString())
                    }
                }
            }
        }"""

    if old_loop not in text:
        print("  [VIRHE] sortedShifts-silmukka puuttuu: ShiftReminderScheduler.kt")
        return False
    text = text.replace(old_loop, new_loop, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] ShiftReminderScheduler.kt")
        return True
    return False


def patch_numeron_api_client_invalidate(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "fun invalidatePeriodRequestCaches()" in text:
        print("  [OK - jo sovellettu] NumeronApiClient.kt")
        return False

    anchor = """    fun invalidateStampEditPanelCache() {
        synchronized(stampPanelCacheLock) {
            cachedEditPanelsById.clear()
            cachedReasonCodesByKey.clear()
        }
    }"""
    new_fn = anchor + """

    fun invalidatePeriodRequestCaches() {
        synchronized(periodOtherReqLock) {
            periodOtherReqCache.clear()
            dayListWeekCache.clear()
        }
    }"""
    if anchor not in text:
        print("  [VIRHE] invalidateStampEditPanelCache-ankkuri puuttuu: NumeronApiClient.kt")
        return False
    text = text.replace(anchor, new_fn, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NumeronApiClient.kt")
        return True
    return False


def patch_native_requests_form_sheet(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "NumeronApiClient.invalidatePeriodRequestCaches()" in text:
        print("  [OK - jo sovellettu] NativeRequestsFormSheet.kt")
        return False

    old_save = """                    is RequestSubmitResult.Success -> {
                        UiStyleHelper.performStampSuccessHaptic(context)
                        dialog.dismiss()
                        refreshAfterWebEdit()
                        onRequestSaved?.invoke()"""
    new_save = """                    is RequestSubmitResult.Success -> {
                        NumeronApiClient.invalidatePeriodRequestCaches()
                        UiStyleHelper.performStampSuccessHaptic(context)
                        dialog.dismiss()
                        refreshAfterWebEdit()
                        onRequestSaved?.invoke()"""
    if old_save not in text:
        print("  [VIRHE] RequestSubmitResult.Success save-ankkuri puuttuu: NativeRequestsFormSheet.kt")
        return False
    text = text.replace(old_save, new_save, 1)

    old_del = """                            is RequestSubmitResult.Success -> {
                                UiStyleHelper.performStampSuccessHaptic(context)
                                dialog.dismiss()
                                refreshAfterWebEdit()
                                onRequestSaved?.invoke()"""
    new_del = """                            is RequestSubmitResult.Success -> {
                                NumeronApiClient.invalidatePeriodRequestCaches()
                                UiStyleHelper.performStampSuccessHaptic(context)
                                dialog.dismiss()
                                refreshAfterWebEdit()
                                onRequestSaved?.invoke()"""
    if old_del not in text:
        print("  [VIRHE] RequestSubmitResult.Success delete-ankkuri puuttuu: NativeRequestsFormSheet.kt")
        return False
    text = text.replace(old_del, new_del, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] NativeRequestsFormSheet.kt")
        return True
    return False


def patch_yearly_report_helper_medals_inv(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if text.count("HolidayMedalHelper.invalidateCache()") >= 2:
        print("  [OK - jo sovellettu] YearlyReportHelper.kt")
        return False

    old_merge = """        if (obj.length() == 0) {
            editor.remove(mergePrefKey(context))
        } else {
            editor.putString(mergePrefKey(context), obj.toString())
        }
        editor.apply()
    }"""
    new_merge = """        if (obj.length() == 0) {
            editor.remove(mergePrefKey(context))
        } else {
            editor.putString(mergePrefKey(context), obj.toString())
        }
        editor.apply()
        HolidayMedalHelper.invalidateCache()
    }"""
    if old_merge not in text:
        print("  [VIRHE] saveUnitMergeMap-ankkuri puuttuu: YearlyReportHelper.kt")
        return False
    text = text.replace(old_merge, new_merge, 1)

    old_comm = """        if (obj.length() == 0) {
            editor.remove(commutePrefKey(context))
        } else {
            editor.putString(commutePrefKey(context), obj.toString())
        }
        editor.apply()
    }"""
    new_comm = """        if (obj.length() == 0) {
            editor.remove(commutePrefKey(context))
        } else {
            editor.putString(commutePrefKey(context), obj.toString())
        }
        editor.apply()
        HolidayMedalHelper.invalidateCache()
    }"""
    if old_comm not in text:
        print("  [VIRHE] setUnitCommuteKm-ankkuri puuttuu: YearlyReportHelper.kt")
        return False
    text = text.replace(old_comm, new_comm, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyReportHelper.kt")
        return True
    return False


def patch_yearly_report_export_omavero(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "R.string.yearly_tax_months_days" in text and "workedMonthsPdf" in text:
        print("  [OK - jo sovellettu] YearlyReportExportHelper.kt")
        return False

    old_csv = """                    val grandKm = commuteRows.sumOf { it.third }
                    sb.appendLine("${DemoModeHelper.str(appCtx, R.string.yearly_commute_total_label)};;;${YearlyReportHelper.formatKm(grandKm, en)}")
                }"""
    new_csv = """                    val grandKm = commuteRows.sumOf { it.third }
                    val workedMonthsCsv = report.extras?.monthlyMinutes?.count { it > 0 }?.takeIf { it > 0 }
                        ?: report.coveredMonths.coerceAtLeast(1)
                    val commuteDaysCsv = commuteRows.sumOf { it.first.workedDays }
                    val taxDetailCsv = DemoModeHelper.str(appCtx, R.string.yearly_tax_months_days, workedMonthsCsv, commuteDaysCsv)
                    sb.appendLine("${DemoModeHelper.str(appCtx, R.string.yearly_commute_total_label)};$commuteDaysCsv;;${YearlyReportHelper.formatKm(grandKm, en)}")
                    sb.appendLine("${csvEscape(DemoModeHelper.str(appCtx, R.string.yearly_tax_header))};${csvEscape(taxDetailCsv)};;${YearlyReportHelper.formatKm(grandKm, en)}")
                }"""
    if old_csv not in text:
        print("  [VIRHE] CSV commute-ankkuri puuttuu: YearlyReportExportHelper.kt")
        return False
    text = text.replace(old_csv, new_csv, 1)

    old_pdf = """                        val rowH = 24f
                        val totalBarH = 32f
                        val neededTotal = 26f + commutePdfRows.size * rowH + totalBarH + 10f"""
    new_pdf = """                        val rowH = 24f
                        val totalBarH = 44f
                        val neededTotal = 26f + commutePdfRows.size * rowH + totalBarH + 10f"""
    if old_pdf not in text:
        print("  [VIRHE] PDF totalBarH-ankkuri puuttuu: YearlyReportExportHelper.kt")
        return False
    text = text.replace(old_pdf, new_pdf, 1)

    old_pdf_tot = """                        val totBaseline = cyRow + totalBarH / 2f + 4f
                        canvas.drawText(
                            DemoModeHelper.str(appCtx, R.string.yearly_commute_total_label),
                            margin + 14f,
                            totBaseline,
                            boldPaint
                        )
                        canvas.drawText(YearlyReportHelper.formatKm(grandKmPdf, en), rightEdge - 14f, totBaseline, totalValuePaint)"""
    new_pdf_tot = """                        val totBaseline = cyRow + 17f
                        canvas.drawText(
                            DemoModeHelper.str(appCtx, R.string.yearly_commute_total_label),
                            margin + 14f,
                            totBaseline,
                            boldPaint
                        )
                        canvas.drawText(YearlyReportHelper.formatKm(grandKmPdf, en), rightEdge - 14f, totBaseline, totalValuePaint)
                        val workedMonthsPdf = report.extras?.monthlyMinutes?.count { it > 0 }?.takeIf { it > 0 }
                            ?: report.coveredMonths.coerceAtLeast(1)
                        val commuteDaysPdf = commutePdfRows.sumOf { it.first.workedDays }
                        val taxLinePdf = "${DemoModeHelper.str(appCtx, R.string.yearly_tax_header)}: " +
                            DemoModeHelper.str(appCtx, R.string.yearly_tax_months_days, workedMonthsPdf, commuteDaysPdf)
                        canvas.drawText(
                            ellipsize(taxLinePdf, mutedPaint, contentW - 28f),
                            margin + 14f,
                            cyRow + 34f,
                            mutedPaint
                        )"""
    if old_pdf_tot not in text:
        print("  [VIRHE] PDF totBaseline-ankkuri puuttuu: YearlyReportExportHelper.kt")
        return False
    text = text.replace(old_pdf_tot, new_pdf_tot, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyReportExportHelper.kt")
        return True
    return False


def patch_settings_backup_preview(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "data class BackupPreview(" in text and "fun inspectBackupFromUri(" in text:
        print("  [OK - jo sovellettu] SettingsBackupManager.kt")
        return False

    a_res = """    data class ImportResult(
        val success: Boolean,
        val prefsCount: Int = 0,
        val notesCount: Int = 0,
        val periodsCount: Int = 0,
        val errorMessage: String? = null
    )"""
    new_res = a_res + """

    data class BackupPreview(
        val valid: Boolean,
        val exportedAtMs: Long = 0L,
        val prefsCount: Int = 0,
        val notesCount: Int = 0,
        val periodsCount: Int = 0,
        val archivedMonthsCount: Int = 0,
        val errorMessage: String? = null
    )"""
    if a_res not in text:
        print("  [VIRHE] ImportResult-ankkuri puuttuu: SettingsBackupManager.kt")
        return False
    text = text.replace(a_res, new_res, 1)

    a_import = "    fun importFromUri(context: Context, uri: Uri): ImportResult {"
    inspect_fn = """    fun inspectBackupFromUri(context: Context, uri: Uri): BackupPreview {
        return try {
            val raw = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: return BackupPreview(false, errorMessage = DemoModeHelper.str(context, R.string.backup_import_read_error))
            val root = JSONObject(raw)
            val ver = root.optInt("formatVersion", 0)
            if (ver <= 0 || (!root.has("prefs") && !root.has("dayNotes") && !root.has("periodBaselines"))) {
                return BackupPreview(false, errorMessage = DemoModeHelper.str(context, R.string.backup_import_invalid))
            }
            var prefsCount = 0
            val prefsObj = root.optJSONObject("prefs")
            if (prefsObj != null) {
                val keys = prefsObj.keys()
                while (keys.hasNext()) {
                    val rawKey = keys.next()
                    val k = LEGACY_KEY_MAP[rawKey] ?: rawKey
                    if (k in SAFE_PREF_KEYS && prefsObj.optJSONObject(rawKey) != null) {
                        prefsCount++
                    }
                }
            }
            val notesCount = (root.optJSONObject("dayNotes")?.length() ?: 0) +
                (root.optJSONObject("dayCompensations")?.length() ?: 0)
            val periodsCount = root.optJSONArray("periodBaselines")?.length() ?: 0
            val archivedMonthsCount = root.optJSONObject("yearlyArchive")?.optJSONObject("months")?.length() ?: 0
            BackupPreview(
                valid = true,
                exportedAtMs = root.optLong("exportedAtMs", 0L),
                prefsCount = prefsCount,
                notesCount = notesCount,
                periodsCount = periodsCount,
                archivedMonthsCount = archivedMonthsCount
            )
        } catch (_: Exception) {
            BackupPreview(false, errorMessage = DemoModeHelper.str(context, R.string.backup_import_invalid))
        }
    }

"""
    if a_import not in text:
        print("  [VIRHE] importFromUri-ankkuri puuttuu: SettingsBackupManager.kt")
        return False
    text = text.replace(a_import, inspect_fn + a_import, 1)

    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] SettingsBackupManager.kt")
        return True
    return False


def patch_main_activity_backup_preview(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "SettingsBackupManager.inspectBackupFromUri(" in text:
        print("  [OK - jo sovellettu] MainActivity.kt")
        return False

    for imp in ["import java.time.Instant", "import java.time.ZoneId"]:
        if imp not in text:
            text = text.replace("import java.time.LocalTime\n", f"import java.time.LocalTime\n{imp}\n", 1)

    old_launcher = """    private val backupImportLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val appCtx = applicationContext
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                SettingsBackupManager.importFromUri(appCtx, uri)
            }
            if (isFinishing || isDestroyed) return@launch
            if (res.success) {
                Toast.makeText(
                    this@MainActivity,
                    DemoModeHelper.str(this@MainActivity, R.string.backup_import_ok, res.prefsCount, res.notesCount, res.periodsCount),
                    Toast.LENGTH_LONG
                ).show()
                AppCoroutines.launchIo {
                    ShiftReminderScheduler.scheduleShiftReminders(appCtx)
                    ShiftWidgetProvider.updateAllWidgets(appCtx)
                    QuickStampTileService.requestTileUpdate(appCtx)
                }
                if (!applyAppThemeColors()) {
                    navigateToTab(currentTab)
                }
            } else {
                Toast.makeText(
                    this@MainActivity,
                    res.errorMessage ?: DemoModeHelper.str(this@MainActivity, R.string.backup_import_invalid),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }"""

    new_launcher = """    private val backupImportLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val appCtx = applicationContext
        scope.launch {
            val preview = withContext(Dispatchers.IO) {
                SettingsBackupManager.inspectBackupFromUri(appCtx, uri)
            }
            if (isFinishing || isDestroyed) return@launch
            if (!preview.valid) {
                Toast.makeText(
                    this@MainActivity,
                    preview.errorMessage ?: DemoModeHelper.str(this@MainActivity, R.string.backup_import_invalid),
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            }
            val dateText = if (preview.exportedAtMs > 0L) {
                val zdt = Instant.ofEpochMilli(preview.exportedAtMs).atZone(ZoneId.systemDefault())
                "${zdt.toLocalDate().format(ShiftDomainUtils.FMT_DATE_SINGLE)} ${zdt.toLocalTime().format(FMT_TIME)}"
            } else {
                DemoModeHelper.str(this@MainActivity, R.string.backup_preview_unknown_date)
            }
            val bodyMsg = DemoModeHelper.str(
                this@MainActivity,
                R.string.backup_preview_body,
                dateText,
                preview.prefsCount,
                preview.notesCount,
                preview.periodsCount,
                preview.archivedMonthsCount
            )
            UiStyleHelper.showConfirmBottomSheet(
                context = this@MainActivity,
                header = DemoModeHelper.str(this@MainActivity, R.string.backup_preview_title),
                message = bodyMsg,
                positiveLabel = DemoModeHelper.str(this@MainActivity, R.string.backup_preview_confirm_btn),
                style = UiStyleHelper.ConfirmStyle.ACCENT,
                onPositive = {
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            SettingsBackupManager.importFromUri(appCtx, uri)
                        }
                        if (isFinishing || isDestroyed) return@launch
                        if (res.success) {
                            Toast.makeText(
                                this@MainActivity,
                                DemoModeHelper.str(this@MainActivity, R.string.backup_import_ok, res.prefsCount, res.notesCount, res.periodsCount),
                                Toast.LENGTH_LONG
                            ).show()
                            AppCoroutines.launchIo {
                                ShiftReminderScheduler.scheduleShiftReminders(appCtx)
                                ShiftWidgetProvider.updateAllWidgets(appCtx)
                                QuickStampTileService.requestTileUpdate(appCtx)
                            }
                            if (!applyAppThemeColors()) {
                                navigateToTab(currentTab)
                            }
                        } else {
                            Toast.makeText(
                                this@MainActivity,
                                res.errorMessage ?: DemoModeHelper.str(this@MainActivity, R.string.backup_import_invalid),
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            )
        }
    }"""

    if old_launcher not in text:
        print("  [VIRHE] backupImportLauncher-ankkuri puuttuu: MainActivity.kt")
        return False
    text = text.replace(old_launcher, new_launcher, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] MainActivity.kt")
        return True
    return False


def patch_period_balance_pure_eval(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "internal fun evaluatePeriodBalancePure(" in text:
        print("  [OK - jo sovellettu] PeriodBalanceManager.kt")
        return False

    old_calc = """        val today = LocalDate.now()
        val now = LocalDateTime.now()

        var totalPlanned = 0
        var totalEffective = 0
        var creditedSickDays = 0
        var creditedSickMinutes = 0
        val dayDetails = LinkedHashMap<LocalDate, DayBalanceInfo>()

        var d = periodStart
        while (!d.isAfter(periodEnd)) {
            val plannedEntry = baseline.plannedDays[d]
            val plannedMin = plannedEntry?.minutes ?: 0
            val currentDay = combinedDayMap[d]
            val shifts = currentDay?.shifts.orEmpty()
            val actualMin = shifts.sumOf { shiftDurationMinutes(d, it) }
            val hasSick = currentDay?.absences?.any { it.kind == "sick" } == true
            val hasOtherAbsence = currentDay?.absences?.any { it.kind != "sick" } == true

            val effectiveMin: Int
            var isCreditedSick = false
            var isCreditedOther = false

            if (hasSick && plannedMin > 0) {
                effectiveMin = maxOf(actualMin, plannedMin)
                if (actualMin < plannedMin) {
                    isCreditedSick = true
                    creditedSickDays++
                    creditedSickMinutes += (plannedMin - actualMin)
                }
            } else if (hasOtherAbsence && plannedMin > 0 && actualMin < plannedMin) {
                effectiveMin = plannedMin
                isCreditedOther = true
            } else if (d == today && plannedMin > 0 && actualMin in 1 until plannedMin) {
                val plannedEnd = parsePlannedEndDateTime(d, plannedEntry)
                effectiveMin = if (plannedEnd == null || now.isBefore(plannedEnd)) plannedMin else actualMin
            } else {
                effectiveMin = actualMin
            }

            val diff = effectiveMin - plannedMin
            totalPlanned += plannedMin
            totalEffective += effectiveMin

            val firstActual = shifts.minByOrNull { it.startMinutes }
            val lastActual = shifts.maxByOrNull { s ->
                if (s.endMinutes < s.startMinutes) s.endMinutes + 24 * 60 else s.endMinutes
            }
            val actualStartText = firstActual?.startText.orEmpty()
            val actualEndText = lastActual?.endText.orEmpty()
            val hasAnyAbsence = hasSick || hasOtherAbsence
            val changeKind = when {
                isCreditedSick || isCreditedOther -> DayShiftChangeKind.NONE
                plannedMin > 0 && actualMin == 0 && !hasAnyAbsence -> DayShiftChangeKind.REMOVED
                plannedMin == 0 && actualMin > 0 -> DayShiftChangeKind.ADDED
                plannedMin > 0 && actualMin > 0 && plannedEntry != null &&
                    isSignificantShiftChange(plannedEntry, shifts, actualMin) -> DayShiftChangeKind.CHANGED
                else -> DayShiftChangeKind.NONE
            }

            if (plannedMin > 0 || actualMin > 0 || isCreditedSick || isCreditedOther) {
                dayDetails[d] = DayBalanceInfo(
                    date = d,
                    plannedMinutes = plannedMin,
                    plannedStartText = plannedEntry?.startText.orEmpty(),
                    plannedEndText = plannedEntry?.endText.orEmpty(),
                    actualMinutes = actualMin,
                    effectiveMinutes = effectiveMin,
                    diffMinutes = diff,
                    isCreditedSick = isCreditedSick,
                    isCreditedOtherAbsence = isCreditedOther,
                    changeKind = changeKind,
                    actualStartText = actualStartText,
                    actualEndText = actualEndText
                )
            }
            d = d.plusDays(1)
        }

        pairPossibleMovedShifts(dayDetails)

        val totalDiff = totalEffective - totalPlanned
        if (periodEnd.isBefore(today)) {
            updateCachedOutcomeIfChanged(
                context = context,
                periodStart = periodStart,
                plannedMinutes = totalPlanned,
                effectiveMinutes = totalEffective,
                diffMinutes = totalDiff,
                creditedSickDays = creditedSickDays,
                creditedSickMinutes = creditedSickMinutes
            )
        }

        return PeriodBalanceResult(
            periodStart = periodStart,
            periodEnd = periodEnd,
            plannedMinutes = totalPlanned,
            effectiveMinutes = totalEffective,
            diffMinutes = totalDiff,
            creditedSickDays = creditedSickDays,
            creditedSickMinutes = creditedSickMinutes,
            dayDetails = dayDetails,
            isFrozenSummary = false
        )
    }"""

    new_calc = """        val today = LocalDate.now()
        val now = LocalDateTime.now()
        val result = evaluatePeriodBalancePure(
            periodStart = periodStart,
            periodEnd = periodEnd,
            baseline = baseline,
            combinedDayMap = combinedDayMap,
            today = today,
            now = now
        )
        if (periodEnd.isBefore(today)) {
            updateCachedOutcomeIfChanged(
                context = context,
                periodStart = periodStart,
                plannedMinutes = result.plannedMinutes,
                effectiveMinutes = result.effectiveMinutes,
                diffMinutes = result.diffMinutes,
                creditedSickDays = result.creditedSickDays,
                creditedSickMinutes = result.creditedSickMinutes
            )
        }
        return result
    }

    internal fun evaluatePeriodBalancePure(
        periodStart: LocalDate,
        periodEnd: LocalDate,
        baseline: PeriodBaseline,
        combinedDayMap: Map<LocalDate, CalendarDisplayDay>,
        today: LocalDate = LocalDate.now(),
        now: LocalDateTime = LocalDateTime.now()
    ): PeriodBalanceResult {
        var totalPlanned = 0
        var totalEffective = 0
        var creditedSickDays = 0
        var creditedSickMinutes = 0
        val dayDetails = LinkedHashMap<LocalDate, DayBalanceInfo>()

        var d = periodStart
        while (!d.isAfter(periodEnd)) {
            val plannedEntry = baseline.plannedDays[d]
            val plannedMin = plannedEntry?.minutes ?: 0
            val currentDay = combinedDayMap[d]
            val shifts = currentDay?.shifts.orEmpty()
            val actualMin = shifts.sumOf { shiftDurationMinutes(d, it) }
            val hasSick = currentDay?.absences?.any { it.kind == "sick" } == true
            val hasOtherAbsence = currentDay?.absences?.any { it.kind != "sick" } == true

            val effectiveMin: Int
            var isCreditedSick = false
            var isCreditedOther = false

            if (hasSick && plannedMin > 0) {
                effectiveMin = maxOf(actualMin, plannedMin)
                if (actualMin < plannedMin) {
                    isCreditedSick = true
                    creditedSickDays++
                    creditedSickMinutes += (plannedMin - actualMin)
                }
            } else if (hasOtherAbsence && plannedMin > 0 && actualMin < plannedMin) {
                effectiveMin = plannedMin
                isCreditedOther = true
            } else if (d == today && plannedMin > 0 && actualMin in 1 until plannedMin) {
                val plannedEnd = parsePlannedEndDateTime(d, plannedEntry)
                effectiveMin = if (plannedEnd == null || now.isBefore(plannedEnd)) plannedMin else actualMin
            } else {
                effectiveMin = actualMin
            }

            val diff = effectiveMin - plannedMin
            totalPlanned += plannedMin
            totalEffective += effectiveMin

            val firstActual = shifts.minByOrNull { it.startMinutes }
            val lastActual = shifts.maxByOrNull { s ->
                if (s.endMinutes < s.startMinutes) s.endMinutes + 24 * 60 else s.endMinutes
            }
            val actualStartText = firstActual?.startText.orEmpty()
            val actualEndText = lastActual?.endText.orEmpty()
            val hasAnyAbsence = hasSick || hasOtherAbsence
            val changeKind = when {
                isCreditedSick || isCreditedOther -> DayShiftChangeKind.NONE
                plannedMin > 0 && actualMin == 0 && !hasAnyAbsence -> DayShiftChangeKind.REMOVED
                plannedMin == 0 && actualMin > 0 -> DayShiftChangeKind.ADDED
                plannedMin > 0 && actualMin > 0 && plannedEntry != null &&
                    isSignificantShiftChange(plannedEntry, shifts, actualMin) -> DayShiftChangeKind.CHANGED
                else -> DayShiftChangeKind.NONE
            }

            if (plannedMin > 0 || actualMin > 0 || isCreditedSick || isCreditedOther) {
                dayDetails[d] = DayBalanceInfo(
                    date = d,
                    plannedMinutes = plannedMin,
                    plannedStartText = plannedEntry?.startText.orEmpty(),
                    plannedEndText = plannedEntry?.endText.orEmpty(),
                    actualMinutes = actualMin,
                    effectiveMinutes = effectiveMin,
                    diffMinutes = diff,
                    isCreditedSick = isCreditedSick,
                    isCreditedOtherAbsence = isCreditedOther,
                    changeKind = changeKind,
                    actualStartText = actualStartText,
                    actualEndText = actualEndText
                )
            }
            d = d.plusDays(1)
        }

        pairPossibleMovedShifts(dayDetails)

        val totalDiff = totalEffective - totalPlanned
        return PeriodBalanceResult(
            periodStart = periodStart,
            periodEnd = periodEnd,
            plannedMinutes = totalPlanned,
            effectiveMinutes = totalEffective,
            diffMinutes = totalDiff,
            creditedSickDays = creditedSickDays,
            creditedSickMinutes = creditedSickMinutes,
            dayDetails = dayDetails,
            isFrozenSummary = false
        )
    }"""

    if old_calc not in text:
        print("  [VIRHE] computePeriodBalance-ankkuri puuttuu: PeriodBalanceManager.kt")
        return False
    text = text.replace(old_calc, new_calc, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] PeriodBalanceManager.kt")
        return True
    return False


def patch_holiday_medal_helper_and_split(pkg: Path) -> int:
    hmh_p = pkg / "HolidayMedalHelper.kt"
    views_p = pkg / "HolidayMedalViews.kt"
    changed = 0

    if write_file_idempotent(views_p, HOLIDAY_MEDAL_VIEWS_KT, "HolidayMedalViews.kt"):
        changed += 1

    text, nl = read_text_keep_nl(hmh_p)
    orig = text
    if (
        "internal fun evaluateHolidayYearSummary(" in text
        and "HonorRibbonRackView" not in text
        and "private class HolidayMedalView(" not in text
        and "ribbonStyleKey" not in text
    ):
        print("  [OK - jo sovellettu] HolidayMedalHelper.kt")
        return changed

    text = text.replace(
        " * Pyhäpäiväputkien ja vuorotyön saavutusten mitalit sekä kunnianauhat vuosikoosteeseen,\n"
        " * viikkonäkymään ja kalenteriruudukkoon.\n"
        " *\n"
        " * Piirtää kevyet Canvas-vektorimitalit ja kunnianauharivistön (0 Kt kuvatiedostoja,\n"
        " * 100 % UiStyleHelper-teemavärit vaaleaan, tummaan ja AMOLED-teemaan).",
        " * Pyhäpäiväputkien ja vuorotyön saavutusten mitalit vuosikoosteeseen,\n"
        " * viikkonäkymään ja kalenteriruudukkoon (piirtonäkymät eriytetty tiedostoon HolidayMedalViews.kt).",
        1,
    )

    text = text.replace("    private data class YearMedalSummary(", "    internal data class YearMedalSummary(", 1)

    old_rib_key = """    internal fun ribbonStyleKey(kind: HolidayKind): String = when (kind) {
        HolidayKind.INDEPENDENCE -> "independence"
        HolidayKind.CHRISTMAS -> "christmas"
        HolidayKind.MIDSUMMER -> "midsummer"
        HolidayKind.MAY_DAY -> "mayday"
        HolidayKind.GRAND_SLAM, HolidayKind.DOUBLE, HolidayKind.LEAP_DAY -> "royal"
        HolidayKind.NIGHT_VETERAN -> "night"
        HolidayKind.IRON_HEALTH -> "health"
        HolidayKind.MARATHON_STREAK, HolidayKind.QUICK_TURNAROUND -> "fire"
        else -> "default"
    }

"""
    text = text.replace(old_rib_key, "", 1)

    old_check_sig = """    private fun checkWorkedHoliday(
        context: Context,
        year: Int,
        kind: HolidayKind,
        isDemo: Boolean,
        demoShifts: Lazy<List<WorkShift>>,
        fallbackShifts: Lazy<List<WorkShift>>,
        monthMemo: HashMap<Long, MonthDisplayData?>
    ): Boolean? {
        fun getMonth(y: Int, m: Int): MonthDisplayData? {
            val key = (y.toLong() shl 4) or m.toLong()
            return if (monthMemo.containsKey(key)) {
                monthMemo[key]
            } else {
                loadMonthForMedals(context, y, m, isDemo, demoShifts, fallbackShifts).also {
                    monthMemo[key] = it
                }
            }
        }"""
    new_check_sig = """    private fun checkWorkedHoliday(
        year: Int,
        kind: HolidayKind,
        monthProvider: (Int, Int) -> MonthDisplayData?
    ): Boolean? {
        fun getMonth(y: Int, m: Int): MonthDisplayData? = monthProvider(y, m)"""
    if old_check_sig not in text:
        print("  [VIRHE] checkWorkedHoliday-ankkuri puuttuu: HolidayMedalHelper.kt")
        return changed
    text = text.replace(old_check_sig, new_check_sig, 1)

    old_comp_head = """        fun getCachedMonth(y: Int, m: Int): MonthDisplayData? {
            val key = (y.toLong() shl 4) or m.toLong()
            return if (monthMemo.containsKey(key)) {
                monthMemo[key]
            } else {
                loadMonthForMedals(context, y, m, isDemo, demoShifts, fallbackShifts).also {
                    monthMemo[key] = it
                }
            }
        }

        val earnedMedals = ArrayList<HolidayMedal>(9)
        val dateMedals = HashMap<LocalDate, HolidayMedal>()

        fun computeStreak(kind: HolidayKind): Int {
            val workedThisYear = checkWorkedHoliday(context, year, kind, isDemo, demoShifts, fallbackShifts, monthMemo)
            if (workedThisYear != true) return 0
            var streak = 1
            for (back in 1 until MAX_STREAK_LOOKBACK_YEARS) {
                val prevWorked = checkWorkedHoliday(context, year - back, kind, isDemo, demoShifts, fallbackShifts, monthMemo)
                if (prevWorked == true) {
                    streak++
                } else {
                    break
                }
            }
            return streak
        }"""

    new_comp_head = """        fun getCachedMonth(y: Int, m: Int): MonthDisplayData? {
            val key = (y.toLong() shl 4) or m.toLong()
            return if (monthMemo.containsKey(key)) {
                monthMemo[key]
            } else {
                loadMonthForMedals(context, y, m, isDemo, demoShifts, fallbackShifts).also {
                    monthMemo[key] = it
                }
            }
        }

        val summary = evaluateHolidayYearSummary(year) { y, m -> getCachedMonth(y, m) }
        if (yearCache.size >= MAX_YEAR_CACHE_SIZE) {
            yearCache.clear()
        }
        yearCache[cacheKey] = summary
        return summary
    }

    internal fun evaluateHolidayYearSummary(
        year: Int,
        monthProvider: (Int, Int) -> MonthDisplayData?
    ): YearMedalSummary {
        fun getCachedMonth(y: Int, m: Int): MonthDisplayData? = monthProvider(y, m)

        val earnedMedals = ArrayList<HolidayMedal>(9)
        val dateMedals = HashMap<LocalDate, HolidayMedal>()

        fun computeStreak(kind: HolidayKind): Int {
            val workedThisYear = checkWorkedHoliday(year, kind, monthProvider)
            if (workedThisYear != true) return 0
            var streak = 1
            for (back in 1 until MAX_STREAK_LOOKBACK_YEARS) {
                val prevWorked = checkWorkedHoliday(year - back, kind, monthProvider)
                if (prevWorked == true) {
                    streak++
                } else {
                    break
                }
            }
            return streak
        }"""

    if old_comp_head not in text:
        print("  [VIRHE] computeYearSummary-ankkuri puuttuu: HolidayMedalHelper.kt")
        return changed
    text = text.replace(old_comp_head, new_comp_head, 1)

    text = re.sub(
        r"checkWorkedHoliday\(context,\s*([^,]+),\s*([^,]+),\s*isDemo,\s*demoShifts,\s*fallbackShifts,\s*monthMemo\)",
        r"checkWorkedHoliday(\1, \2, monthProvider)",
        text,
    )

    old_eval_tail = """        val summary = YearMedalSummary(
            year = year,
            medals = earnedMedals,
            dateMedals = dateMedals
        )
        if (yearCache.size >= MAX_YEAR_CACHE_SIZE) {
            yearCache.clear()
        }
        yearCache[cacheKey] = summary
        return summary
    }"""
    new_eval_tail = """        return YearMedalSummary(
            year = year,
            medals = earnedMedals,
            dateMedals = dateMedals
        )
    }"""
    if old_eval_tail not in text:
        print("  [VIRHE] evaluateHolidayYearSummary loppuankkuri puuttuu: HolidayMedalHelper.kt")
        return changed
    text = text.replace(old_eval_tail, new_eval_tail, 1)

    text = text.replace("    private fun compactMedalBadgeText(medal: HolidayMedal):", "    internal fun compactMedalBadgeText(medal: HolidayMedal):", 1)

    text = text.replace(
        "     * Lisää komean Mitalit & kunnianauhat -kortin vuosikoosteen VUODEN NIPPELIT -osioon (profiilikortin alle).",
        "     * Lisää Mitalit-kortin vuosikoosteen VUODEN NIPPELIT -osioon (profiilikortin alle).",
    )
    old_rack = """        // Kunnianauharivistö (Ribbon Rack), kun ansaittuja mitaleja on vähintään 2
        if (medals.size >= 2) {
            val rackRows = ((medals.size - 1) / 5) + 1
            val rackHeightDp = rackRows * 20 + (rackRows - 1) * 5 + 10
            val rackBox = LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER
                background = UiStyleHelper.hairlineBg(context, UiStyleHelper.cardHex(context), 10f)
                setPadding(dp(8), dp(6), dp(8), dp(6))
            }
            rackBox.addView(
                HonorRibbonRackView(context, medals),
                LayoutParams(LayoutParams.MATCH_PARENT, dp(rackHeightDp))
            )
            card.addView(
                rackBox,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
            )
        }

"""
    if old_rack in text:
        text = text.replace(old_rack, "", 1)

    text = text.replace("LayoutParams(dp(46), dp(50)).apply { marginEnd = dp(10) }", "LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(10) }", 1)
    text = text.replace("LayoutParams(dp(32), dp(34)).apply { marginEnd = dp(8) }", "LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(8) }", 1)

    cut_marker = "\n    /**\n     * Komea kunnianauharivistö (Ribbon Rack)"
    cut_idx = text.find(cut_marker)
    if cut_idx == -1:
        print("  [VIRHE] HonorRibbonRackView-leikkausankkuri puuttuu: HolidayMedalHelper.kt")
        return changed
    text = text[:cut_idx].rstrip() + "\n}\n"

    text = prune_unused_imports(text)

    if text != orig:
        write_text_keep_nl(hmh_p, text, nl)
        print("  [PÄIVITETTY] HolidayMedalHelper.kt")
        changed += 1
    return changed


def patch_yearly_showcase_remove_ribbons(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "medalRibbonColors" not in text and "ribbonStyleKey" not in text and "kunnianauha" not in text.lower():
        print("  [OK - jo sovellettu] YearlyShowcaseHelper.kt")
        return False

    text = text.replace("// 3. Koko uran mitalivitriini ja kunnianauharivistö", "// 3. Koko uran mitalivitriini", 1)
    text = text.replace("// 5. Alakortti: Kunnianauharivistö + Suomen työmatkakartta (ei toimipistenimiä)", "// 5. Alakortti: Vuoden mitalit + Suomen työmatkakartta (ei toimipistenimiä)", 1)

    old_ribbons = """        if (medals.isNotEmpty()) {
            val maxCols = 4
            val tileW = ((leftHalfW - 40f - (maxCols - 1) * 14f) / maxCols).coerceAtMost(112f)
            val tileH = 38f
            val rRect = RectF()
            val showMedals = medals.take(8)
            showMedals.forEachIndexed { idx, m ->
                val rc = idx % maxCols
                val rr = idx / maxCols
                val rx = pad + 28f + rc * (tileW + 14f)
                val ry = y + 64f + rr * (tileH + 14f)
                val styleKey = HolidayMedalHelper.ribbonStyleKey(m.kind)
                val (mainH, stripeH) = UiStyleHelper.medalRibbonColors(context, styleKey, m.tier.level)
                val metalC = UiStyleHelper.parseColorCached(UiStyleHelper.medalMetalHex(context, m.tier.level))
                rRect.set(rx, ry, rx + tileW, ry + tileH)
                val save = canvas.save()
                val clip = Path().apply { addRoundRect(rRect, 7f, 7f, Path.Direction.CW) }
                canvas.clipPath(clip)
                fillPaint.color = UiStyleHelper.parseColorCached(mainH)
                canvas.drawRect(rRect, fillPaint)
                fillPaint.color = UiStyleHelper.parseColorCached(stripeH)
                canvas.drawRect(rx + tileW * 0.12f, ry, rx + tileW * 0.23f, ry + tileH, fillPaint)
                canvas.drawRect(rx + tileW * 0.77f, ry, rx + tileW * 0.88f, ry + tileH, fillPaint)
                canvas.drawRect(rx + tileW * 0.39f, ry, rx + tileW * 0.61f, ry + tileH, fillPaint)
                val pips = m.tier.level
                val pipGap = 12f
                val pipStartX = rRect.centerX() - ((pips - 1) * pipGap) / 2f
                for (p in 0 until pips) {
                    fillPaint.color = metalC
                    canvas.drawCircle(pipStartX + p * pipGap, rRect.centerY(), 4.8f, fillPaint)
                }
                canvas.restoreToCount(save)
                canvas.drawRoundRect(rRect, 7f, 7f, strokePaint)
            }"""

    new_medallions = """        if (medals.isNotEmpty()) {
            val maxCols = 4
            val medalR = 23f
            val colStep = ((leftHalfW - 40f) / maxCols).coerceAtMost(84f)
            val rowStep = 56f
            val badgeNumPaint = Paint(subPaint).apply {
                textAlign = Paint.Align.CENTER
                color = cardCol
                textSize = 18f
            }
            val medalRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.5f
            }
            val showMedals = medals.take(8)
            showMedals.forEachIndexed { idx, m ->
                val rc = idx % maxCols
                val rr = idx / maxCols
                val mcx = pad + 28f + medalR + rc * colStep
                val mcy = y + 66f + medalR + rr * rowStep
                val metalC = UiStyleHelper.parseColorCached(UiStyleHelper.medalMetalHex(context, m.tier.level))
                fillPaint.color = metalC
                canvas.drawCircle(mcx, mcy, medalR, fillPaint)
                medalRingPaint.color = ColorUtils.setAlphaComponent(cardCol, 180)
                canvas.drawCircle(mcx, mcy, medalR * 0.78f, medalRingPaint)
                val bTxt = HolidayMedalHelper.compactMedalBadgeText(m)
                badgeNumPaint.textSize = if (bTxt.length >= 4) 13.5f else 17f
                canvas.drawText(bTxt, mcx, mcy + 6f, badgeNumPaint)
            }"""

    if old_ribbons not in text:
        print("  [VIRHE] YearlyShowcaseHelper ribbon-ankkuri puuttuu")
        return False
    text = text.replace(old_ribbons, new_medallions, 1)
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] YearlyShowcaseHelper.kt")
        return True
    return False


def patch_numeron_parser_test(path: Path) -> bool:
    text, nl = read_text_keep_nl(path)
    orig = text
    if "fun parseMonthForDisplay_parsesShiftsAbsencesRequestsAndComments()" in text:
        print("  [OK - jo sovellettu] test/NumeronParserTest.kt")
        return False

    last_brace = text.rfind("}")
    if last_brace == -1:
        print("  [VIRHE] loppusulku puuttuu: test/NumeronParserTest.kt")
        return False
    text = text[:last_brace] + EXTRA_NUMERON_PARSER_TEST_KT
    if text != orig:
        write_text_keep_nl(path, text, nl)
        print("  [PÄIVITETTY] test/NumeronParserTest.kt")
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

    if patch_readme(root / "README.md"):
        changed += 1

    if write_file_idempotent(pkg / "SecureCredentialManager.kt", SECURE_CREDENTIAL_MANAGER_V2_KT, "SecureCredentialManager.kt"):
        changed += 1

    if write_file_idempotent(test_pkg / "PeriodBalanceManagerTest.kt", TEST_PERIOD_BALANCE_KT, "test/PeriodBalanceManagerTest.kt"):
        changed += 1
    if write_file_idempotent(test_pkg / "HolidayMedalHelperTest.kt", TEST_HOLIDAY_MEDAL_KT, "test/HolidayMedalHelperTest.kt"):
        changed += 1
    if (test_pkg / "NumeronParserTest.kt").exists():
        if patch_numeron_parser_test(test_pkg / "NumeronParserTest.kt"):
            changed += 1

    for fname, fn in [
        ("UiStyleHelper.kt", patch_ui_style_helper),
        ("AppAnnouncementsHelper.kt", patch_app_announcements_comment),
        ("NativeShiftsSearchSheet.kt", patch_search_sheet_overnight),
        ("ShiftReminderScheduler.kt", patch_shift_reminder_scheduler_chain),
        ("NumeronApiClient.kt", patch_numeron_api_client_invalidate),
        ("NativeRequestsFormSheet.kt", patch_native_requests_form_sheet),
        ("YearlyReportHelper.kt", patch_yearly_report_helper_medals_inv),
        ("YearlyReportExportHelper.kt", patch_yearly_report_export_omavero),
        ("SettingsBackupManager.kt", patch_settings_backup_preview),
        ("MainActivity.kt", patch_main_activity_backup_preview),
        ("PeriodBalanceManager.kt", patch_period_balance_pure_eval),
        ("YearlyShowcaseHelper.kt", patch_yearly_showcase_remove_ribbons),
    ]:
        p = pkg / fname
        if not p.exists():
            print(f"[VIRHE] Tiedostoa ei löytynyt: {fname}")
            return 1
        if fn(p):
            changed += 1

    changed += patch_holiday_medal_helper_and_split(pkg)

    print(f"\nValmis! Muokattuja/luotuja tiedostoja: {changed}.")
    print("Huom: app/build.gradle.kts-versioita ja .github/workflows/build.yml-tiedostoa ei muutettu.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
