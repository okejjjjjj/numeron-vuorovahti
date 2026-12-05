package fi.numeron.vuorovahti

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.jsoup.Jsoup
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * Toiveiden listahaku, lomakkeen parsinta ja tallennus (/PersonRequests).
 * Erotettu NumeronApiClient.kt-tiedostosta.
 */
internal object NumeronRequestsApi {

    private const val PREFS_NAME = "NumeronPrefs"

    private val DOTNET_DATE_REGEX = Regex("/Date\\((-?\\d+)\\)/")
    private val ISO_DATE_PREFIX_REGEX = Regex("^(\\d{4}-\\d{2}-\\d{2})")

    private fun parseRequestFormHtml(html: String, fallbackUrl: String): RequestFormState? {
        val doc = Jsoup.parse(html)
        if (doc.selectFirst("#LoginForm") != null) return null
        val form = doc.selectFirst("form[action*=/PersonRequests/Edit], form") ?: return null

        val actionUrl = form.attr("action").trim().ifEmpty { fallbackUrl }
        val hiddenFields = LinkedHashMap<String, String>()
        form.select("input[type=hidden]").forEach { inp ->
            val name = inp.attr("name").trim()
            if (name.isNotEmpty()) {
                hiddenFields[name] = inp.attr("value")
            }
        }

        val rowId = hiddenFields["RowId"]?.toIntOrNull() ?: 0
        val statusCode = hiddenFields["Status"]?.toIntOrNull() ?: 10

        val statusPrimary = NumeronApiClient.normalizeSpaces(doc.selectFirst(".status-panel .status-primary-content")?.text())
        val statusSecondary = NumeronApiClient.normalizeSpaces(doc.selectFirst(".status-panel .status-secondary-content")?.text())
        val statusText = listOf(statusPrimary, statusSecondary).filter { it.isNotEmpty() }.joinToString(" • ")

        val typeSelect = form.selectFirst("#PersonRequestTypeId")
        val isTypeReadOnly = typeSelect?.hasAttr("readonly") == true || typeSelect?.hasAttr("disabled") == true
        val requestTypes = mutableListOf<RequestTypeOption>()
        var selectedTypeId = 0
        typeSelect?.select("option")?.forEach { opt ->
            val id = opt.attr("value").trim().toIntOrNull() ?: 0
            val label = NumeronApiClient.normalizeSpaces(opt.text())
            if (id > 0 && label.isNotEmpty()) {
                requestTypes.add(RequestTypeOption(id, label))
                if (opt.hasAttr("selected")) {
                    selectedTypeId = id
                }
            }
        }
        if (selectedTypeId == 0) {
            selectedTypeId = doc.selectFirst("script[id='PersonRequestData.js']")?.attr("data-type-rowid")?.toIntOrNull()
                ?: requestTypes.firstOrNull()?.id
                ?: 0
        }

        val dataScript = doc.selectFirst("script[id='PersonRequestData.js']")
        val isFullDayOnly = dataScript?.attr("data-type-fulldayonly")?.equals("True", ignoreCase = true) == true
        val isOneDayOnly = dataScript?.attr("data-type-onedayonly")?.equals("True", ignoreCase = true) == true
        val setupFullDayOn = dataScript?.attr("data-setup-fulldayswitchbuttonon")?.equals("True", ignoreCase = true) == true
        val setupFullDayCss = dataScript?.attr("data-setup-fulldayswitchbuttoncssclass").orEmpty()
        val setupTimeFromRo = dataScript?.attr("data-setup-timefromreadonly")?.equals("True", ignoreCase = true) == true
        val setupDateToRo = dataScript?.attr("data-setup-datetoreadonly")?.equals("True", ignoreCase = true) == true
        val setupTimeToRo = dataScript?.attr("data-setup-timetoreadonly")?.equals("True", ignoreCase = true) == true
        val setupMessage = NumeronApiClient.normalizeSpaces(dataScript?.attr("data-setup-message"))
        val paymentLockMessage = NumeronApiClient.normalizeSpaces(dataScript?.attr("data-payment-lockmessage"))

        val fullDayContainerHidden = form.selectFirst("#FullDaySwitchContainer")?.hasClass("hidden") == true
        val fullDaySwitchEl = form.selectFirst("#FullDaySwitch")
        val isFullDay = isFullDayOnly ||
            setupFullDayOn ||
            hiddenFields["FullDayStatusInView"]?.equals("True", ignoreCase = true) == true ||
            fullDaySwitchEl?.hasClass("active") == true

        val showFullDaySwitch = !isFullDayOnly &&
            !fullDayContainerHidden &&
            !setupFullDayCss.contains("hidden", ignoreCase = true)

        val dateFromInput = form.selectFirst("#DateFromInput")
        val timeFromInput = form.selectFirst("#TimeFromInput")
        val dateToInput = form.selectFirst("#DateToInput")
        val timeToInput = form.selectFirst("#TimeToInput")
        val infoArea = form.selectFirst("#InfoTextArea")

        val dateFromText = dateFromInput?.attr("value")?.trim().orEmpty()
        val rawTimeFrom = timeFromInput?.attr("value")?.trim().orEmpty()
        val dateToText = dateToInput?.attr("value")?.trim().orEmpty()
        val rawTimeTo = timeToInput?.attr("value")?.trim().orEmpty()

        fun trimSeconds(t: String): String {
            val parts = t.split(":")
            return if (parts.size >= 2) "${parts[0].padStart(2, '0')}:${parts[1].padStart(2, '0')}" else t
        }

        val isDateToReadOnly = isOneDayOnly || setupDateToRo || dateToInput?.hasAttr("readonly") == true
        val isTimeFromReadOnly = setupTimeFromRo || timeFromInput?.hasAttr("readonly") == true
        val isTimeToReadOnly = setupTimeToRo || timeToInput?.hasAttr("readonly") == true

        val saveBtn = form.selectFirst("#SaveSingleRequestBtn")
        val removeBtn = form.selectFirst("#RemoveSingleRequestBtn")
        val canSave = saveBtn != null && !saveBtn.hasClass("disabled") && !isTypeReadOnly
        val canDelete = rowId > 0 && removeBtn != null && !removeBtn.hasClass("hidden") && !removeBtn.hasClass("disabled")

        return RequestFormState(
            actionUrl = actionUrl,
            hiddenFields = hiddenFields,
            rowId = rowId,
            statusCode = statusCode,
            statusText = statusText,
            requestTypes = requestTypes,
            selectedTypeId = selectedTypeId,
            isTypeReadOnly = isTypeReadOnly,
            isFullDay = isFullDay,
            showFullDaySwitch = showFullDaySwitch,
            isFullDayOnly = isFullDayOnly,
            isOneDayOnly = isOneDayOnly,
            isDateToReadOnly = isDateToReadOnly,
            isTimeFromReadOnly = isTimeFromReadOnly,
            isTimeToReadOnly = isTimeToReadOnly,
            dateFromText = dateFromText,
            timeFromText = trimSeconds(rawTimeFrom).ifEmpty { "08:00" },
            dateToText = dateToText.ifEmpty { dateFromText },
            timeToText = trimSeconds(rawTimeTo).ifEmpty { "16:00" },
            infoText = infoArea?.text().orEmpty(),
            setupMessage = setupMessage,
            paymentLockMessage = paymentLockMessage,
            canSave = canSave,
            canDelete = canDelete
        )
    }

    suspend fun fetchRequestFormState(
        context: Context,
        requestId: Int? = null,
        preselectedDate: LocalDate? = null,
        preselectedTypeId: Int? = null
    ): RequestFormState? = withContext(Dispatchers.IO) {
        if (DemoModeHelper.isDemoEnabled(context)) return@withContext null
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank() || BackgroundAuthHelper.isCredentialBlocked(context)) return@withContext null

        val targetUrl = if (requestId != null && requestId > 0) {
            "$baseUrl/PersonRequests/Edit/$requestId"
        } else {
            val params = mutableListOf<String>()
            if (preselectedDate != null) {
                params.add("calendarView=Month")
                params.add("returnValue=$preselectedDate")
            }
            if (preselectedTypeId != null && preselectedTypeId > 0) {
                params.add("requestTypeId=$preselectedTypeId")
            }
            if (params.isEmpty()) "$baseUrl/PersonRequests/Edit"
            else "$baseUrl/PersonRequests/Edit?${params.joinToString("&")}"
        }

        val html = BackgroundAuthHelper.fetchAuthenticatedPages(context, listOf(targetUrl))?.firstOrNull()
            ?: return@withContext null
        parseRequestFormHtml(html, targetUrl)
    }

    suspend fun submitRequestForm(
        context: Context,
        formState: RequestFormState,
        selectedTypeId: Int,
        isFullDay: Boolean,
        dateFromText: String,
        timeFromText: String,
        dateToText: String,
        timeToText: String,
        infoText: String,
        isDelete: Boolean = false
    ): RequestSubmitResult = withContext(Dispatchers.IO) {
        val en = DemoModeHelper.isEnglish(context)
        val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
        if (baseUrl.isBlank()) {
            return@withContext RequestSubmitResult.Failed(if (en) "Organization not configured" else "Organisaatiotunnus puuttuu")
        }

        fun ensureSeconds(hhmm: String, fallback: String): String {
            val clean = hhmm.trim().ifEmpty { fallback }
            val parts = clean.split(":")
            return when {
                parts.size >= 3 -> clean
                parts.size == 2 -> "${parts[0].padStart(2, '0')}:${parts[1].padStart(2, '0')}:00"
                else -> "$fallback:00"
            }
        }

        val effectiveDateTo = if (formState.isOneDayOnly) dateFromText else dateToText
        val fullDayBoolStr = if (isFullDay) "true" else "false"
        val fullDayCapStr = if (isFullDay) "True" else "False"

        val params = mutableListOf<Pair<String, String>>()
        for ((k, v) in formState.hiddenFields) {
            if (k == "FullDayStatusInView") {
                params.add(k to fullDayCapStr)
            } else {
                params.add(k to v)
            }
        }

        params.add("PersonRequestTypeId" to selectedTypeId.toString())
        params.add("VacationYearId" to "0")
        params.add("SeriesRequest" to "false")
        params.add("SeriesDateFrom" to (formState.hiddenFields["SeriesDateFrom"] ?: "01.01.0001"))
        params.add("SeriesDateTo" to (formState.hiddenFields["SeriesDateTo"] ?: "02.01.0001"))
        params.add("Monday" to "false")
        params.add("Tuesday" to "false")
        params.add("Wednesday" to "false")
        params.add("Thursday" to "false")
        params.add("Friday" to "false")
        params.add("Saturday" to "false")
        params.add("Sunday" to "false")
        params.add("SeriesWeekRecurrence" to "0")
        params.add("FullDay" to fullDayBoolStr)
        params.add("DateFrom" to dateFromText)
        params.add("TimeFrom" to if (isFullDay) "00:00:00" else ensureSeconds(timeFromText, "08:00"))
        params.add("DateTo" to effectiveDateTo)
        params.add("TimeTo" to if (isFullDay) "00:00:00" else ensureSeconds(timeToText, "16:00"))
        params.add("Info" to infoText)
        if (isDelete) {
            params.add("action:Remove" to "Poista")
        } else {
            params.add("action:Edit" to "Tallenna")
        }

        val postUrl = NumeronApiClient.resolveAbsoluteUrl(baseUrl, formState.actionUrl)
        val encoded = NumeronApiClient.formEncode(params)

        var resp = NumeronApiClient.executeAjaxPost(
            context = context,
            baseUrl = baseUrl,
            urlString = postUrl,
            body = encoded,
            accept = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            refererPath = formState.actionUrl
        )
        if (NumeronApiClient.isSessionExpiredResponse(resp)) {
            val reauthed = BackgroundAuthHelper.ensureAuthenticatedSession(context, forceRefresh = true)
            if (!reauthed) {
                return@withContext RequestSubmitResult.Failed(if (en) "Session expired" else "Istunto vanhentunut")
            }
            val refreshedForm = fetchRequestFormState(
                context = context,
                requestId = formState.rowId.takeIf { it > 0 }
            )
            val freshToken = refreshedForm?.hiddenFields?.get("__RequestVerificationToken")
            if (freshToken.isNullOrBlank()) {
                return@withContext RequestSubmitResult.Failed(if (en) "Session expired" else "Istunto vanhentunut")
            }
            val retriedParams = params.map { (k, v) ->
                if (k == "__RequestVerificationToken") k to freshToken else k to v
            }
            resp = NumeronApiClient.executeAjaxPost(
                context = context,
                baseUrl = baseUrl,
                urlString = postUrl,
                body = NumeronApiClient.formEncode(retriedParams),
                accept = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                refererPath = formState.actionUrl
            )
        }

        if (resp == null) {
            return@withContext RequestSubmitResult.Failed(if (en) "Network error" else "Verkkovirhe")
        }

        if (NumeronApiClient.isSessionExpiredResponse(resp)) {
            return@withContext RequestSubmitResult.Failed(if (en) "Session expired" else "Istunto vanhentunut")
        }

        if (resp.statusCode in 300..399 && !resp.location.contains("/Login", ignoreCase = true)) {
            return@withContext RequestSubmitResult.Success()
        }

        if (resp.statusCode in 200..299) {
            val doc = Jsoup.parse(resp.body)
            if (doc.selectFirst("#PersonRequestTypeId") == null) {
                return@withContext RequestSubmitResult.Success()
            }
            val errSelectors = listOf(
                ".alert-danger",
                "#ValidatorForStartEndMessageDiv",
                "#OrgLockMessageDiv",
                "#PublishedPeriodsMessageDiv",
                "#PaymentLockMessageDiv",
                "#ValidatorForPersonRequestTypeDiv",
                ".validation-summary-errors",
                ".field-validation-error"
            )
            val errors = mutableListOf<String>()
            for (sel in errSelectors) {
                doc.select(sel).forEach { el ->
                    el.select("button.close").remove()
                    val t = NumeronApiClient.normalizeSpaces(el.text())
                    if (t.isNotEmpty() && t != "Pakollinen kenttä)" && t !in errors) {
                        errors.add(t)
                    }
                }
            }
            val errMsg = errors.joinToString("\n")
                .ifEmpty { if (en) "Could not save request. Check dates and type." else "Toivetta ei voitu tallentaa. Tarkista päivät ja toivetyyppi." }
            return@withContext RequestSubmitResult.Rejected(errMsg)
        }

        RequestSubmitResult.Failed(if (en) "Server error (${resp.statusCode})" else "Palvelinvirhe (${resp.statusCode})")
    }

    suspend fun fetchRequests(context: Context, filter: String = "active"): RequestsFetchResult =
        withContext(Dispatchers.IO) {
            val en = DemoModeHelper.isEnglish(context)
            val baseUrl = UrlNormalizer.getSavedBaseUrl(context)
            if (baseUrl.isBlank()) {
                return@withContext RequestsFetchResult(
                    null,
                    errorMessage = if (en) "Organization not configured" else "Organisaatio puuttuu"
                )
            }
            if (BackgroundAuthHelper.isCredentialBlocked(context)) {
                return@withContext RequestsFetchResult(
                    null,
                    errorMessage = if (en) "Check credentials in Settings" else "Tarkista tunnukset asetuksista"
                )
            }

            if (!NumeronApiClient.isSessionLikelyValid(context, baseUrl, isAutoStamping = false)) {
                BackgroundAuthHelper.ensureAuthenticatedSession(context)
            }

            var json = executeRequestsPost(context, baseUrl, filter)
            if (json == null) {
                val reauthed = BackgroundAuthHelper.ensureAuthenticatedSession(context, forceRefresh = true)
                if (reauthed) {
                    json = executeRequestsPost(context, baseUrl, filter)
                }
            }

            if (json == null) {
                val cached = NumeronCacheStore.loadCachedRequests(context, filter)
                return@withContext if (cached != null) {
                    RequestsFetchResult(
                        cached,
                        fromCache = true,
                        errorMessage = if (en) "Showing cached data" else "Näytetään välimuisti"
                    )
                } else {
                    RequestsFetchResult(
                        null,
                        errorMessage = if (en) "Failed to load requests" else "Toiveiden haku epäonnistui"
                    )
                }
            }

            val parsed = parseRequestsJson(context, json)
            if (parsed != null) {
                NumeronCacheStore.saveCachedRequestsJson(context, filter, json, parsed)
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putLong("last_valid_session_ms", System.currentTimeMillis())
                    .apply()
                RequestsFetchResult(parsed, fromCache = false)
            } else {
                RequestsFetchResult(
                    null,
                    errorMessage = if (en) "Failed to parse response" else "Vastauksen lukeminen epäonnistui"
                )
            }
        }

    private fun executeRequestsPost(context: Context, baseUrl: String, filter: String): String? {
        val safeFilter = ShiftDomainUtils.normalizeRequestFilter(filter)
        val resp = NumeronApiClient.executeAjaxPost(
            context = context,
            baseUrl = baseUrl,
            urlString = "$baseUrl/PersonRequests/Read",
            body = "sort=&page=1&pageSize=100&group=&filter=&selectedFilter=$safeFilter",
            accept = "application/json, text/javascript, */*; q=0.01",
            refererPath = "/PersonRequests/List"
        ) ?: return null
        if (resp.statusCode != 200) return null
        return if (resp.body.trim().startsWith("{")) resp.body else null
    }

    fun parseRequestsJson(context: Context, jsonStr: String): List<PersonRequestItem>? {
        return try {
            val root = JSONObject(jsonStr)
            val dataArray = root.optJSONArray("data") ?: root.optJSONArray("Data") ?: return emptyList()
            val en = DemoModeHelper.isEnglish(context)
            val list = ArrayList<PersonRequestItem>(dataArray.length())

            for (i in 0 until dataArray.length()) {
                val item = dataArray.optJSONObject(i) ?: continue
                val id = item.optInt("Id", -1).let { if (it > 0) it else item.optInt("RowId", -1) }
                if (id <= 0) continue

                val rawStatus = NumeronApiClient.optCleanString(item, "Status").toIntOrNull()
                    ?: NumeronApiClient.optCleanString(item, "StatusId").toIntOrNull()
                    ?: item.optInt("Status", -1).let { if (it > 0) it else item.optInt("StatusId", -1) }
                val rawDesc = NumeronApiClient.optCleanString(item, "StatusDescription")
                val statusCode = resolveStatusCode(rawStatus, rawDesc)
                val statusDesc = rawDesc.ifEmpty { fallbackStatusLabel(statusCode, en) }

                val type = NumeronApiClient.optCleanString(item, "Type", if (en) "Request" else "Toive")
                val dateFrom = parseLocalDate(NumeronApiClient.optCleanString(item, "DateFrom"))
                val dateTo = parseLocalDate(NumeronApiClient.optCleanString(item, "DateTo"))
                val timeFromText = parseTimeSpan(item.optJSONObject("TimeFromTimeSpan"))
                val timeToText = parseTimeSpan(item.optJSONObject("TimeToTimeSpan"))
                val info = NumeronApiClient.optCleanString(item, "Info")
                val belongsToSeries = item.optBoolean("BelongsToSeries", false)
                val approvedBy = NumeronApiClient.optCleanString(item, "ApprovedBy")
                val approvedDateMs = parseDotNetDateMs(NumeronApiClient.optCleanString(item, "ApprovedDate"))

                list.add(
                    PersonRequestItem(
                        id = id,
                        type = type,
                        dateFrom = dateFrom,
                        dateTo = dateTo,
                        timeFromText = timeFromText,
                        timeToText = timeToText,
                        info = info,
                        statusCode = statusCode,
                        statusDescription = statusDesc,
                        belongsToSeries = belongsToSeries,
                        approvedBy = approvedBy,
                        approvedDateMs = approvedDateMs
                    )
                )
            }
            list
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveStatusCode(rawStatus: Int, statusDesc: String): Int {
        if (rawStatus == 10 || rawStatus == 40 || rawStatus == 50 || rawStatus == 80) return rawStatus
        val lower = statusDesc.trim().lowercase()
        if (lower.isEmpty()) return rawStatus
        return when {
            lower.contains("odottaa") || lower.contains("pending") || lower.contains("waiting") || lower.contains("väntar") -> 10
            lower.contains("osittain") || lower.contains("partial") || lower.contains("delvis") -> 40
            lower.contains("hylätty") || lower.contains("reject") || lower.contains("denied") || lower.contains("avslag") -> 80
            lower.contains("hyväksytty") || lower.contains("approved") || lower.contains("godkänd") -> 50
            else -> rawStatus
        }
    }

    private fun fallbackStatusLabel(statusId: Int, en: Boolean): String = when (statusId) {
        10 -> if (en) "Pending" else "Odottaa käsittelyä"
        40 -> if (en) "Partially approved" else "Osittain hyväksytty"
        50 -> if (en) "Approved" else "Hyväksytty"
        80 -> if (en) "Rejected" else "Hylätty"
        else -> ""
    }

    private fun parseDotNetDateMs(raw: String): Long? {
        val match = DOTNET_DATE_REGEX.find(raw.trim()) ?: return null
        return match.groupValues[1].toLongOrNull()
    }

    private fun parseLocalDate(raw: String): LocalDate? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true)) return null
        val ms = parseDotNetDateMs(trimmed)
        if (ms != null) {
            return Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
        }
        val iso = ISO_DATE_PREFIX_REGEX.find(trimmed)?.groupValues?.get(1)
        if (iso != null) {
            return try {
                LocalDate.parse(iso)
            } catch (_: Exception) {
                null
            }
        }
        return null
    }

    private fun parseTimeSpan(obj: JSONObject?): String {
        if (obj == null) return ""
        val hours = obj.optInt("Hours", 0)
        val minutes = obj.optInt("Minutes", 0)
        if (hours == 0 && minutes == 0) return ""
        return String.format(Locale.US, "%02d:%02d", hours, minutes)
    }
}
