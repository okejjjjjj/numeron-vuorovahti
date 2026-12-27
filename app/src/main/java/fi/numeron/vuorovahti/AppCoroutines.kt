package fi.numeron.vuorovahti

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.net.HttpURLConnection

/**
 * Sovelluksen yhteinen taustasäikeiden korutiiniscope.
 * Korvaa irtonaiset taustascopet ja erilliset Executor-poolit.
 */
internal object AppCoroutines {
    private val ioExceptionHandler = CoroutineExceptionHandler { _, _ -> }

    val ioScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + ioExceptionHandler)

    fun launchIo(block: suspend CoroutineScope.() -> Unit): Job = ioScope.launch(block = block)

    internal inline fun <T> withCancellableHttp(
        conn: HttpURLConnection,
        parentJob: Job?,
        block: (HttpURLConnection) -> T
    ): T {
        if (parentJob?.isCancelled == true) {
            try {
                conn.disconnect()
            } catch (_: Exception) {
            }
            throw CancellationException("HTTP request cancelled")
        }
        val handle = parentJob?.invokeOnCompletion {
            if (parentJob?.isCancelled == true) {
                try {
                    conn.disconnect()
                } catch (_: Exception) {
                }
            }
        }
        return try {
            block(conn)
        } finally {
            handle?.dispose()
            try {
                conn.disconnect()
            } catch (_: Exception) {
            }
        }
    }
}
