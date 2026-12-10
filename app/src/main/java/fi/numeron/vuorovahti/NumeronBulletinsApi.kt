package fi.numeron.vuorovahti

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Etusivun tiedotteiden widget-tunnistus ja haku (/InfraDashboardNew.aspx & /Widget/GetBulletinsData).
 * Erotettu NumeronApiClient.kt-tiedostosta.
 */
internal object NumeronBulletinsApi {

    private const val PREFS_NAME = ShiftDomainUtils.PREFS_NAME
    private val BULLETINS_WIDGET_BLOCK_REGEX = Regex(
        "\\{\\s*\"Model\"\\s*:\\s*\\{[^}]*\"WidgetName\"\\s*:\\s*\"Bulletins\"[^}]*\\}[^}]*\\}",
        RegexOption.IGNORE_CASE
    )
    private val WIDGET_ID_IN_BLOCK_REGEX = Regex("\"WidgetId\"\\s*:\\s*(\\d+)", RegexOption.IGNORE_CASE)
    private val WIDGET_URL_IN_BLOCK_REGEX = Regex("\"url\"\\s*:\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE)

    fun parseBulletinsJson(jsonStr: String): List<BulletinItem>? {
        val trimmed = jsonStr.trim()
        if (trimmed.isEmpty()) return null
        return try {
            val arr: JSONArray = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> {
                    val root = JSONObject(trimmed)
                    root.optJSONArray("Data")
                        ?: root.optJSONArray("data")
                        ?: root.optJSONArray("Bulletins")
                        ?: root.optJSONArray("bulletins")
                        ?: root.optJSONArray("items")
                        ?: return null
                }
                else -> return null
            }
            val result = ArrayList<BulletinItem>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val title = NumeronApiClient.optCleanString(obj, "Name")
                    .ifEmpty { NumeronApiClient.optCleanString(obj, "Title") }
                    .ifEmpty { NumeronApiClient.optCleanString(obj, "name") }
                    .ifEmpty { NumeronApiClient.optCleanString(obj, "title") }
                val dateText = NumeronApiClient.optCleanString(obj, "Date")
                    .ifEmpty { NumeronApiClient.optCleanString(obj, "date") }
                val htmlBody = NumeronApiClient.optCleanString(obj, "Comment")
                    .ifEmpty { NumeronApiClient.optCleanString(obj, "Description") }
                    .ifEmpty { NumeronApiClient.optCleanString(obj, "Body") }
                    .ifEmpty { NumeronApiClient.optCleanString(obj, "comment") }
                if (title.isNotEmpty() || htmlBody.isNotEmpty()) {
                    result.add(
                        BulletinItem(
                            title = title,
                            dateText = dateText,
                            htmlBody = htmlBody
                        )
                    )
                }
            }
            result
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun discoverBulletinsWidget(context: Context, baseUrl: String): Pair<Int, String>? {
        val dashUrl = "$baseUrl/InfraDashboardNew.aspx"
        val dashHtml = BackgroundAuthHelper.fetchAuthenticatedPages(context, listOf(dashUrl))?.firstOrNull()
            ?: return null
        NumeronApiClient.extractAndSaveMaxSessionTime(context, dashHtml)

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val block = BULLETINS_WIDGET_BLOCK_REGEX.find(dashHtml)?.value
        if (block != null) {
            val widgetId = WIDGET_ID_IN_BLOCK_REGEX.find(block)?.groupValues?.getOrNull(1)?.toIntOrNull()
            val widgetUrl = WIDGET_URL_IN_BLOCK_REGEX.find(block)?.groupValues?.getOrNull(1)
                ?.ifBlank { "/Widget/GetBulletinsData" }
                ?: "/Widget/GetBulletinsData"
            if (widgetId != null && widgetId > 0) {
                prefs.edit()
                    .putString("bulletins_widget_base_url", baseUrl)
                    .putInt("bulletins_widget_id", widgetId)
                    .putString("bulletins_widget_url", widgetUrl)
                    .putLong("bulletins_widget_checked_ms", System.currentTimeMillis())
                    .apply()
                return widgetId to widgetUrl
            }
        }

        val validDashboard = dashHtml.contains("InfraDashboardNew", ignoreCase = true) ||
            dashHtml.contains("ReactDOM.render", ignoreCase = true) ||
            dashHtml.contains("navbar-brand", ignoreCase = true)
        if (validDashboard) {
            prefs.edit()
                .putString("bulletins_widget_base_url", baseUrl)
                .putInt("bulletins_widget_id", -1)
                .putLong("bulletins_widget_checked_ms", System.currentTimeMillis())
                .apply()
            return -1 to "/Widget/GetBulletinsData"
        }
        return null
    }

    suspend fun fetchBulletins(context: Context): List<BulletinItem>? = withContext(Dispatchers.IO) {
        if (DemoModeHelper.isDemoEnabled(context)) return@withContext null
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank() || BackgroundAuthHelper.isCredentialBlocked(context)) return@withContext null

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val cachedBase = prefs.getString("bulletins_widget_base_url", "").orEmpty()
        var widgetId = if (cachedBase == baseUrl) prefs.getInt("bulletins_widget_id", 0) else 0
        var widgetUrl = if (cachedBase == baseUrl) {
            prefs.getString("bulletins_widget_url", "/Widget/GetBulletinsData").orEmpty()
                .ifBlank { "/Widget/GetBulletinsData" }
        } else {
            "/Widget/GetBulletinsData"
        }
        val checkedMs = if (cachedBase == baseUrl) prefs.getLong("bulletins_widget_checked_ms", 0L) else 0L
        val nowMs = System.currentTimeMillis()

        if (widgetId == -1 && (nowMs - checkedMs) < 24L * 60L * 60L * 1000L) {
            return@withContext emptyList()
        }

        var rediscovered = false
        if (widgetId <= 0) {
            val found = discoverBulletinsWidget(context, baseUrl) ?: return@withContext null
            widgetId = found.first
            widgetUrl = found.second
            rediscovered = true
            if (widgetId == -1) {
                NumeronCacheStore.saveCachedBulletins(context, emptyList())
                NativeBulletinsSheet.pruneHiddenBulletins(context, emptyList())
                return@withContext emptyList()
            }
        }

        if (!NumeronApiClient.isSessionLikelyValid(context, baseUrl, isAutoStamping = false)) {
            BackgroundAuthHelper.ensureAuthenticatedSession(context)
        }

        fun postBulletins(id: Int, path: String): NumeronApiClient.SimpleHttpResponse? {
            return NumeronApiClient.executeAjaxPost(
                context = context,
                baseUrl = baseUrl,
                urlString = NumeronApiClient.resolveAbsoluteUrl(baseUrl, path),
                body = "widgetId=$id",
                accept = "application/json, text/javascript, */*; q=0.01",
                refererPath = "/InfraDashboardNew.aspx"
            )
        }

        var resp = postBulletins(widgetId, widgetUrl)
        if (NumeronApiClient.isSessionExpiredResponse(resp)) {
            if (BackgroundAuthHelper.ensureAuthenticatedSession(context, forceRefresh = true)) {
                resp = postBulletins(widgetId, widgetUrl)
            }
        }

        var parsed = if (resp != null && resp.statusCode == 200) parseBulletinsJson(resp.body) else null
        if (parsed == null && !rediscovered) {
            val found = discoverBulletinsWidget(context, baseUrl)
            if (found != null) {
                if (found.first == -1) {
                    NumeronCacheStore.saveCachedBulletins(context, emptyList())
                    NativeBulletinsSheet.pruneHiddenBulletins(context, emptyList())
                    return@withContext emptyList()
                }
                if (found.first > 0) {
                    val retryResp = postBulletins(found.first, found.second)
                    if (retryResp != null && retryResp.statusCode == 200) {
                        parsed = parseBulletinsJson(retryResp.body)
                    }
                }
            }
        }

        if (parsed != null) {
            NumeronCacheStore.saveCachedBulletins(context, parsed)
            NativeBulletinsSheet.pruneHiddenBulletins(context, parsed)
        }
        parsed
    }
}
