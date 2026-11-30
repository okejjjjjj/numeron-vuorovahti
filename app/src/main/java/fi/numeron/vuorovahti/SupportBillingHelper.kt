package fi.numeron.vuorovahti

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.ConsumeParams
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class SupportBillingHelper(
    private val context: Context,
    private val onProductsLoaded: (List<ProductDetails>) -> Unit,
    private val onStatusMessage: (String, Boolean) -> Unit
) : PurchasesUpdatedListener {

    companion object {
        // Luo nämä kertaluonteiset kulutustuotteet (In-app products) Google Play Consolessa
        val TIP_PRODUCT_IDS = listOf(
            "vuorovahti_tip_small",
            "vuorovahti_tip_medium",
            "vuorovahti_tip_large"
        )
    }

    private val appContext: Context = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pendingConsumes = AtomicInteger(0)
    private val inFlightPurchaseTokens = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var isDestroyed = false

    private val billingClient: BillingClient = BillingClient.newBuilder(appContext)
        .setListener(this)
        .enablePendingPurchases(
            PendingPurchasesParams.newBuilder()
                .enableOneTimeProducts()
                .build()
        )
        .build()

    private fun isEn(): Boolean = DemoModeHelper.isEnglish(appContext)

    fun startConnection() {
        if (isDestroyed) return
        if (billingClient.isReady) {
            queryTipProducts()
            return
        }
        if (billingClient.connectionState == BillingClient.ConnectionState.CONNECTING) {
            return
        }

        billingClient.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(billingResult: BillingResult) {
                if (isDestroyed) return
                if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    queryTipProducts()
                    consumeUnfinishedPurchases()
                } else {
                    postStatus(
                        if (isEn()) "Google Play Billing is not available in this installation."
                        else "Google Play -laskutus ei ole käytettävissä tässä asennuksessa.",
                        false
                    )
                }
            }

            override fun onBillingServiceDisconnected() {
                // Yhteys muodostetaan uudelleen tarvittaessa käyttäjän painaessa nappia
            }
        })
    }

    private fun queryTipProducts() {
        val productList = TIP_PRODUCT_IDS.map { productId ->
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(productId)
                .setProductType(BillingClient.ProductType.INAPP)
                .build()
        }

        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(productList)
            .build()

        // Play Billing Library 8.0.0 palauttaa QueryProductDetailsResult-olion
        billingClient.queryProductDetailsAsync(params) { billingResult, queryProductDetailsResult ->
            if (isDestroyed) return@queryProductDetailsAsync
            val productDetailsList = queryProductDetailsResult.productDetailsList
            if (billingResult.responseCode == BillingClient.BillingResponseCode.OK && productDetailsList.isNotEmpty()) {
                val sorted = productDetailsList.sortedBy {
                    it.oneTimePurchaseOfferDetails?.priceAmountMicros ?: 0L
                }
                mainHandler.post {
                    if (!isDestroyed) {
                        onProductsLoaded(sorted)
                    }
                }
            } else {
                postStatus(
                    if (isEn()) "Support options are not available on Google Play yet."
                    else "Tukivaihtoehtoja ei löytynyt vielä Google Playsta.",
                    false
                )
            }
        }
    }

    fun launchPurchase(productDetails: ProductDetails) {
        val activity = findActivity(context)
        if (activity == null) {
            postStatus(
                if (isEn()) "Could not open payment dialog." else "Maksuikkunaa ei voitu avata.",
                false
            )
            return
        }
        if (!billingClient.isReady) {
            postStatus(
                if (isEn()) "Connecting to Google Play, please try again in a moment."
                else "Yhdistetään Google Playhin, yritä hetken kuluttua uudelleen.",
                false
            )
            startConnection()
            return
        }

        val productDetailsParams = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(productDetails)
            .build()

        val flowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(productDetailsParams))
            .build()

        billingClient.launchBillingFlow(activity, flowParams)
    }

    override fun onPurchasesUpdated(billingResult: BillingResult, purchases: MutableList<Purchase>?) {
        if (isDestroyed) return
        when (billingResult.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                purchases?.forEach { handlePurchase(it) }
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> {
                // Käyttäjä peruutti maksun – ei näytetä virheilmoitusta
            }
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                consumeUnfinishedPurchases()
                postStatus(
                    if (isEn()) "Finalizing a previous tip – you can support again in a moment."
                    else "Keskeneräinen tuki vahvistetaan – voit tukea uudelleen hetken kuluttua.",
                    true
                )
            }
            else -> {
                postStatus(
                    if (isEn()) "Payment interrupted (code ${billingResult.responseCode})."
                    else "Maksutapahtuma keskeytyi (koodi ${billingResult.responseCode}).",
                    false
                )
            }
        }
    }

    private fun handlePurchase(purchase: Purchase) {
        if (purchase.purchaseState == Purchase.PurchaseState.PURCHASED) {
            val token = purchase.purchaseToken
            if (!inFlightPurchaseTokens.add(token)) return

            // Kulutetaan ostos heti, jotta tukeminen on mahdollista uudelleen myöhemmin
            // eikä Google Play palauta kuittaamatonta maksua automaattisesti
            val consumeParams = ConsumeParams.newBuilder()
                .setPurchaseToken(token)
                .build()

            pendingConsumes.incrementAndGet()
            billingClient.consumeAsync(consumeParams) { billingResult, _ ->
                try {
                    if (!isDestroyed) {
                        if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                            postStatus(
                                if (isEn()) "Thank you so much for your support! ☕" else "Lämmin kiitos tuestasi! ☕",
                                true
                            )
                        } else {
                            postStatus(
                                if (isEn()) "Support recorded, but acknowledgement was delayed (code ${billingResult.responseCode})."
                                else "Tuki rekisteröitiin, mutta kuittaus viivästyi (koodi ${billingResult.responseCode}).",
                                false
                            )
                        }
                    }
                } finally {
                    inFlightPurchaseTokens.remove(token)
                    if (pendingConsumes.decrementAndGet() <= 0 && isDestroyed) {
                        endConnectionSafe()
                    }
                }
            }
        } else if (purchase.purchaseState == Purchase.PurchaseState.PENDING) {
            postStatus(
                if (isEn()) "Payment is waiting for Google Play confirmation..."
                else "Maksu odottaa Google Playn vahvistusta...",
                false
            )
        }
    }

    private fun consumeUnfinishedPurchases() {
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.INAPP)
            .build()

        billingClient.queryPurchasesAsync(params) { billingResult, purchases ->
            if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                purchases.forEach { handlePurchase(it) }
            }
        }
    }

    private fun postStatus(message: String, isSuccess: Boolean) {
        mainHandler.post {
            if (!isDestroyed) {
                onStatusMessage(message, isSuccess)
            }
        }
    }

    private fun findActivity(ctx: Context): Activity? {
        var current: Context? = ctx
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return null
    }

    private fun endConnectionSafe() {
        try {
            if (billingClient.connectionState != BillingClient.ConnectionState.CLOSED) {
                billingClient.endConnection()
            }
        } catch (_: Exception) {
        }
    }

    fun destroy() {
        isDestroyed = true
        mainHandler.removeCallbacksAndMessages(null)
        if (pendingConsumes.get() <= 0) {
            endConnectionSafe()
        }
    }
}
