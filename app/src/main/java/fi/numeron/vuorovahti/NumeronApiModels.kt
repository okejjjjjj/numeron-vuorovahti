package fi.numeron.vuorovahti

import java.time.LocalDate

data class PersonRequestItem(
    val id: Int,
    val type: String,
    val dateFrom: LocalDate?,
    val dateTo: LocalDate?,
    val timeFromText: String,
    val timeToText: String,
    val info: String,
    val statusCode: Int,
    val statusDescription: String,
    val belongsToSeries: Boolean,
    val approvedBy: String,
    val approvedDateMs: Long?
)

data class RequestsFetchResult(
    val items: List<PersonRequestItem>?,
    val fromCache: Boolean = false,
    val errorMessage: String? = null
)

data class StampReasonCode(
    val id: Int,
    val label: String
)

data class StampHistoryRow(
    val rowId: String,
    val dayText: String,
    val timeText: String,
    val directionText: String,
    val isIn: Boolean,
    val typeText: String
)

data class StampingPageState(
    val shiftTimes: String,
    val shiftWorkplace: String,
    val shiftDetails: String,
    val nextDirection: String,
    val punchButtonText: String,
    val defaultReasonCode: Int,
    val reasonCodes: List<StampReasonCode>,
    val latestStamps: List<StampHistoryRow>,
    val hasMoreStamps: Boolean,
    val currentTake: Int,
    val verificationToken: String,
    val saveStampUrl: String,
    val validateStampSaveUrl: String,
    val getMoreStampsUrl: String,
    val fromCache: Boolean = false
)

sealed class StampSubmitResult {
    data class Success(
        val updatedState: StampingPageState?,
        val directionUsed: String,
        val serverMessage: String = ""
    ) : StampSubmitResult()

    data class AlreadyInDirection(val nextDirection: String) : StampSubmitResult()
    data class ValidationRejected(val message: String) : StampSubmitResult()
    data class Failed(val message: String, val fallbackToWebView: Boolean = false) : StampSubmitResult()
}

data class StampEditPanelState(
    val stampId: Long,
    val currentSummary: String,
    val direction: String,
    val reasonCodes: List<StampReasonCode>,
    val selectedReasonCodeId: Int,
    val dateText: String,
    val isDateLocked: Boolean,
    val timeText: String,
    val commentText: String,
    val timeWindowHint: String,
    val canDelete: Boolean,
    val verificationToken: String
)

data class RequestTypeOption(
    val id: Int,
    val label: String
)

data class RequestFormState(
    val actionUrl: String,
    val hiddenFields: Map<String, String>,
    val rowId: Int,
    val statusCode: Int,
    val statusText: String,
    val requestTypes: List<RequestTypeOption>,
    val selectedTypeId: Int,
    val isTypeReadOnly: Boolean,
    val isFullDay: Boolean,
    val showFullDaySwitch: Boolean,
    val isFullDayOnly: Boolean,
    val isOneDayOnly: Boolean,
    val isDateToReadOnly: Boolean,
    val isTimeFromReadOnly: Boolean,
    val isTimeToReadOnly: Boolean,
    val dateFromText: String,
    val timeFromText: String,
    val dateToText: String,
    val timeToText: String,
    val infoText: String,
    val setupMessage: String,
    val paymentLockMessage: String,
    val canSave: Boolean,
    val canDelete: Boolean
)

sealed class RequestSubmitResult {
    data class Success(val message: String = "") : RequestSubmitResult()
    data class Rejected(val message: String) : RequestSubmitResult()
    data class Failed(val message: String) : RequestSubmitResult()
}

data class BulletinItem(
    val title: String,
    val dateText: String,
    val htmlBody: String
)

data class PeriodRequestDeadline(
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
    val deadlineDate: LocalDate,
    val periodLabel: String = ""
)
