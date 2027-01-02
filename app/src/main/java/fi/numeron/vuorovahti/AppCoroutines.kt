package fi.numeron.vuorovahti

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.util.concurrent.TimeUnit

/**
 * Sovelluksen yhteinen taustasäikeiden korutiiniscope.
 * Korvaa irtonaiset taustascopet ja erilliset Executor-poolit.
 */
internal object AppCoroutines {
    private val ioExceptionHandler = CoroutineExceptionHandler { _, _ -> }

    val ioScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + ioExceptionHandler)

    fun launchIo(block: suspend CoroutineScope.() -> Unit): Job = ioScope.launch(block = block)

    internal val FORM_MEDIA_TYPE: MediaType =
        "application/x-www-form-urlencoded; charset=UTF-8".toMediaType()

    internal val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(15L, TimeUnit.SECONDS)
            .readTimeout(15L, TimeUnit.SECONDS)
            .writeTimeout(15L, TimeUnit.SECONDS)
            .connectionPool(ConnectionPool(6, 5L, TimeUnit.MINUTES))
            .retryOnConnectionFailure(true)
            .build()
    }

    internal inline fun <T> executeCancellableCall(
        request: Request,
        parentJob: Job?,
        block: (Response) -> T
    ): T {
        if (parentJob?.isCancelled == true) {
            throw CancellationException("HTTP request cancelled")
        }
        val call: Call = httpClient.newCall(request)
        val handle = parentJob?.invokeOnCompletion {
            if (parentJob.isCancelled) {
                try {
                    call.cancel()
                } catch (_: Exception) {
                }
            }
        }
        return try {
            call.execute().use { response ->
                block(response)
            }
        } finally {
            handle?.dispose()
        }
    }
}
