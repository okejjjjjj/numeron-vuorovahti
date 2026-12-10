package fi.numeron.vuorovahti

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext

class QuickStampTileService : TileService() {

    private var listenJob: Job? = null
    @Volatile
    private var lastKnownDirection: String? = null

    override fun onStartListening() {
        super.onStartListening()
        listenJob?.cancel()
        val appCtx = applicationContext
        listenJob = AppCoroutines.launchIo {
            val direction = resolveStampDirection(appCtx)
            lastKnownDirection = direction
            withContext(Dispatchers.Main) {
                applyTileAppearance(direction)
            }
        }
    }

    override fun onStopListening() {
        listenJob?.cancel()
        listenJob = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        val knownDir = lastKnownDirection
        val isEnding = if (knownDir != null) {
            knownDir == "OUT"
        } else {
            qsTile?.state == Tile.STATE_ACTIVE
        }
        val intent = Intent(this, QuickStampActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("AUTO_STAMP", true)
            putExtra("IS_ENDING", isEnding)
            putExtra("IS_TEST", false)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                7701,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun applyTileAppearance(direction: String?) {
        val tile = qsTile ?: return
        val hasKnownState = direction != null
        val isOutNext = direction == "OUT"

        tile.label = when {
            !hasKnownState -> DemoModeHelper.str(this, R.string.qs_tile_label)
            isOutNext -> DemoModeHelper.str(this, R.string.stamp_btn_clock_out)
            else -> DemoModeHelper.str(this, R.string.stamp_btn_clock_in)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                !hasKnownState -> DemoModeHelper.str(this, R.string.widget_label)
                isOutNext -> DemoModeHelper.str(this, R.string.qs_tile_status_in)
                else -> DemoModeHelper.str(this, R.string.qs_tile_status_out)
            }
        }
        tile.state = if (hasKnownState && isOutNext) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    companion object {
        private const val PREFS_NAME = ShiftDomainUtils.PREFS_NAME

        private fun resolveStampDirection(context: Context): String? {
            if (DemoModeHelper.isDemoEnabled(context)) {
                val isIn = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getBoolean("demo_stamped_in", false)
                return if (isIn) "OUT" else "IN"
            }
            val dir = NumeronCacheStore.loadCachedStampingState(context)?.nextDirection
            return when {
                dir.equals("OUT", ignoreCase = true) -> "OUT"
                dir.equals("IN", ignoreCase = true) -> "IN"
                else -> null
            }
        }

        fun requestTileUpdate(context: Context) {
            try {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, QuickStampTileService::class.java)
                )
            } catch (_: Exception) {
            }
        }
    }
}
