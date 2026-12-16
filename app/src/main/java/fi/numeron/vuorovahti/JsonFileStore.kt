package fi.numeron.vuorovahti

import android.os.Looper
import org.json.JSONObject
import java.io.File

/**
 * Yhteinen kevyt apuluokka paikallisten JSON-tiedostojen turvalliseen lukemiseen,
 * atomiseen tallentamiseen ja taustasäikeessä ajoitettuun kirjoitukseen.
 */
internal object JsonFileStore {

    fun readJsonObject(file: File): JSONObject? {
        return try {
            if (!file.exists()) return null
            val raw = file.readText(Charsets.UTF_8)
            if (raw.isBlank()) null else JSONObject(raw)
        } catch (_: Exception) {
            null
        }
    }

    fun writeAtomically(file: File, content: String): Boolean {
        return try {
            ShiftDomainUtils.writeFileAtomically(file, content)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun persistAsyncOrSync(lock: Any, block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            AppCoroutines.launchIo {
                synchronized(lock) {
                    block()
                }
            }
        } else {
            block()
        }
    }
}
