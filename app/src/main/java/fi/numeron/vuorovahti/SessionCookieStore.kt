package fi.numeron.vuorovahti

import android.content.Context
import org.json.JSONObject
import java.net.URL
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Kevyt natiivi evästevarasto HTTP-kutsuille.
 */
object SessionCookieStore {

    private const val KEY_HOST = "vv_session_cookie_host"
    private const val KEY_JSON = "vv_session_cookie_json"

    private val lock = Any()
    private var loadedFromDisk: Boolean = false
    private var cachedHost: String = ""
    private val cachedCookies = LinkedHashMap<String, String>()

    @Volatile
    var sessionEpoch: Long = 0L
        private set

    private fun normalizeHost(baseUrl: String): String {
        val clean = baseUrl.trim()
        if (clean.isEmpty()) return ""
        return try {
            val u = URL(clean)
            val portPart = if (u.port > 0 && u.port != u.defaultPort) ":${u.port}" else ""
            "${u.host.lowercase()}$portPart"
        } catch (_: Exception) {
            clean.trimEnd('/').lowercase()
        }
    }

    private fun ensureLoadedLocked(context: Context) {
        if (loadedFromDisk) return
        loadedFromDisk = true
        try {
            val enc = SecureCredentialManager.getSharedEncryptedPrefs(context) ?: return
            val host = enc.getString(KEY_HOST, "").orEmpty()
            val rawJson = enc.getString(KEY_JSON, "").orEmpty()
            if (host.isNotEmpty() && rawJson.startsWith("{")) {
                val obj = JSONObject(rawJson)
                cachedHost = host
                cachedCookies.clear()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k, "")
                    if (k.isNotBlank() && v.isNotEmpty()) {
                        cachedCookies[k] = v
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun persistLocked(context: Context) {
        try {
            val enc = SecureCredentialManager.getSharedEncryptedPrefs(context) ?: return
            if (cachedHost.isEmpty() || cachedCookies.isEmpty()) {
                enc.edit().remove(KEY_HOST).remove(KEY_JSON).apply()
            } else {
                val obj = JSONObject()
                for ((k, v) in cachedCookies) {
                    obj.put(k, v)
                }
                enc.edit()
                    .putString(KEY_HOST, cachedHost)
                    .putString(KEY_JSON, obj.toString())
                    .apply()
            }
        } catch (_: Exception) {
        }
    }

    fun getCookieHeader(context: Context, baseUrl: String): String? {
        val host = normalizeHost(baseUrl)
        if (host.isEmpty()) return null
        return synchronized(lock) {
            ensureLoadedLocked(context)
            if (cachedHost != host || cachedCookies.isEmpty()) return@synchronized null
            cachedCookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
        }
    }

    fun getCookieMap(context: Context, baseUrl: String): MutableMap<String, String> {
        val host = normalizeHost(baseUrl)
        if (host.isEmpty()) return LinkedHashMap()
        return synchronized(lock) {
            ensureLoadedLocked(context)
            if (cachedHost != host || cachedCookies.isEmpty()) {
                LinkedHashMap()
            } else {
                LinkedHashMap(cachedCookies)
            }
        }
    }

    fun replaceAll(context: Context, baseUrl: String, cookies: Map<String, String>) {
        val host = normalizeHost(baseUrl)
        if (host.isEmpty()) return
        synchronized(lock) {
            ensureLoadedLocked(context)
            val filtered = LinkedHashMap<String, String>()
            for ((k, v) in cookies) {
                if (k.isNotBlank() && v.isNotEmpty()) {
                    filtered[k] = v
                }
            }
            if (cachedHost == host && cachedCookies == filtered) return
            val hostChanged = cachedHost.isNotEmpty() && cachedHost != host
            cachedHost = host
            cachedCookies.clear()
            cachedCookies.putAll(filtered)
            if (hostChanged) {
                sessionEpoch++
            }
            persistLocked(context)
        }
    }

    private val COOKIE_EXPIRES_DASH_REGEX = Regex("(\\d{1,2})-([A-Za-z]{3})-(\\d{2,4})")
    private val COOKIE_EXPIRES_UTC_REGEX = Regex("\\bUTC$", RegexOption.IGNORE_CASE)

    private fun isCookieExpiredByExpires(rawExpiresValue: String, now: Instant): Boolean {
        val clean = rawExpiresValue.trim()
        if (clean.isEmpty()) return false
        val normalized = COOKIE_EXPIRES_DASH_REGEX.replace(clean) { m ->
            val rawYr = m.groupValues[3]
            val yr = if (rawYr.length == 2) {
                val n = rawYr.toIntOrNull()
                if (n != null && n >= 70) "19$rawYr" else "20$rawYr"
            } else {
                rawYr
            }
            "${m.groupValues[1]} ${m.groupValues[2]} $yr"
        }.replace(COOKIE_EXPIRES_UTC_REGEX, "GMT")
        return try {
            val expiresInstant = ZonedDateTime.parse(normalized, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
            !expiresInstant.isAfter(now)
        } catch (_: Exception) {
            false
        }
    }

    fun applySetCookieHeadersToMap(
        target: MutableMap<String, String>,
        rawHeaders: Collection<String>
    ): Boolean {
        var changed = false
        val now = Instant.now()
        for (raw in rawHeaders) {
            val pair = raw.substringBefore(";").trim()
            val eqIdx = pair.indexOf('=')
            if (eqIdx <= 0) continue
            val name = pair.substring(0, eqIdx).trim()
            val value = pair.substring(eqIdx + 1).trim()
            val attrs = raw.substringAfter(";", "")
            val isExpired = attrs.split(";").any { attr ->
                val trimmed = attr.trim()
                when {
                    trimmed.equals("Max-Age=0", ignoreCase = true) ||
                        trimmed.startsWith("Max-Age=-", ignoreCase = true) -> true
                    trimmed.startsWith("Expires=", ignoreCase = true) ->
                        isCookieExpiredByExpires(trimmed.substringAfter("="), now)
                    else -> false
                }
            }
            if (value.isEmpty() || isExpired) {
                if (target.remove(name) != null) changed = true
            } else if (target[name] != value) {
                target[name] = value
                changed = true
            }
        }
        return changed
    }

    fun mergeFromSetCookieHeaders(
        context: Context,
        baseUrl: String,
        rawHeaders: Collection<String>
    ) {
        if (rawHeaders.isEmpty()) return
        val host = normalizeHost(baseUrl)
        if (host.isEmpty()) return
        synchronized(lock) {
            ensureLoadedLocked(context)
            var changed = false
            if (cachedHost.isNotEmpty() && cachedHost != host) {
                cachedCookies.clear()
                sessionEpoch++
                changed = true
            }
            cachedHost = host
            if (applySetCookieHeadersToMap(cachedCookies, rawHeaders)) {
                changed = true
            }
            if (changed) {
                persistLocked(context)
            }
        }
    }

    fun bumpSessionEpoch() {
        synchronized(lock) {
            sessionEpoch++
        }
    }

    fun isEnglishCulture(context: Context, baseUrl: String): Boolean {
        val host = normalizeHost(baseUrl)
        if (host.isEmpty()) return false
        return synchronized(lock) {
            ensureLoadedLocked(context)
            if (cachedHost != host) return@synchronized false
            val culture = cachedCookies.entries
                .firstOrNull { it.key.equals("IntraCulture", ignoreCase = true) }
                ?.value
                ?.lowercase()
                .orEmpty()
            culture.contains("culture=en")
        }
    }

    fun matchesDesiredCulture(context: Context, baseUrl: String, wantEn: Boolean): Boolean {
        val host = normalizeHost(baseUrl)
        if (host.isEmpty()) return true
        return synchronized(lock) {
            ensureLoadedLocked(context)
            if (cachedHost != host || cachedCookies.isEmpty()) return@synchronized true
            val culture = cachedCookies.entries
                .firstOrNull { it.key.equals("IntraCulture", ignoreCase = true) }
                ?.value
                ?.lowercase()
                .orEmpty()
            if (wantEn) culture.contains("culture=en") else culture.contains("culture=fi")
        }
    }

    fun clear(context: Context) {
        synchronized(lock) {
            loadedFromDisk = true
            cachedHost = ""
            cachedCookies.clear()
            persistLocked(context)
            sessionEpoch++
        }
    }

}
