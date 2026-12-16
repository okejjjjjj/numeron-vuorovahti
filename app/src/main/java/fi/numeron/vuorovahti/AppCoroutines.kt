package fi.numeron.vuorovahti

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Sovelluksen yhteinen taustasäikeiden korutiiniscope.
 * Korvaa irtonaiset taustascopet ja erilliset Executor-poolit.
 */
internal object AppCoroutines {
    val ioScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun launchIo(block: suspend CoroutineScope.() -> Unit): Job = ioScope.launch(block = block)
}
