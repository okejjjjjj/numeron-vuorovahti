package fi.numeron.vuorovahti

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.Looper

/**
 * Yhteinen apuobjekti aloitusnäytön widgeteille (ShiftWidgetProvider & ShiftWeekStripWidgetProvider):
 * taustapäivityksen ajoitus, goAsync()-elinkaari ja teemakohtainen korttitausta.
 */
internal object ShiftWidgetHelper {

    fun hasAnyActiveWidget(context: Context): Boolean {
        return try {
            val appCtx = context.applicationContext
            val mgr = AppWidgetManager.getInstance(appCtx)
            mgr.getAppWidgetIds(ComponentName(appCtx, ShiftWidgetProvider::class.java)).isNotEmpty() ||
                mgr.getAppWidgetIds(ComponentName(appCtx, ShiftWeekStripWidgetProvider::class.java)).isNotEmpty()
        } catch (_: Exception) {
            false
        }
    }

    fun widgetCardBgRes(context: Context): Int = when {
        UiStyleHelper.isLight(context) -> R.drawable.bg_widget_card_light
        UiStyleHelper.isAmoled(context) -> R.drawable.bg_widget_card_amoled
        else -> R.drawable.bg_widget_card
    }

    fun runOnIoOrCurrent(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            AppCoroutines.launchIo { block() }
        } else {
            block()
        }
    }

    fun <T> runWidgetUpdateAsync(
        provider: AppWidgetProvider,
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
        buildSnapshot: (Context) -> T,
        applySnapshot: (Context, AppWidgetManager, Int, T) -> Unit
    ) {
        if (appWidgetIds.isEmpty()) return
        val appCtx = context.applicationContext
        val idsCopy = appWidgetIds.copyOf()
        val pendingResult = provider.goAsync()
        AppCoroutines.launchIo {
            try {
                val snapshot = buildSnapshot(appCtx)
                for (id in idsCopy) {
                    applySnapshot(appCtx, appWidgetManager, id, snapshot)
                }
                ShiftReminderScheduler.scheduleMidnightWidgetRefresh(appCtx)
            } catch (_: Exception) {
            } finally {
                pendingResult.finish()
            }
        }
    }

    fun <T> updateProviderWidgetsSync(
        appCtx: Context,
        providerClass: Class<out AppWidgetProvider>,
        buildSnapshot: (Context) -> T,
        applySnapshot: (Context, AppWidgetManager, Int, T) -> Unit
    ) {
        try {
            val manager = AppWidgetManager.getInstance(appCtx)
            val ids = manager.getAppWidgetIds(ComponentName(appCtx, providerClass))
            if (ids.isEmpty()) return
            val snapshot = buildSnapshot(appCtx)
            for (id in ids) {
                applySnapshot(appCtx, manager, id, snapshot)
            }
        } catch (_: Exception) {
        }
    }
}
