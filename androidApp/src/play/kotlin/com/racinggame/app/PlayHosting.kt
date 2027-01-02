package com.racinggame.app

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.android.billingclient.api.BillingClient.ProductType
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams

/**
 * Sells hosting through Google Play, once per Google account. The phone remembers it, because friends also race where
 * there is no internet. Google's answers can come on any thread, so each one moves to the main thread first.
 */
internal class PlayHosting(context: Context) : Hosting {
    private val settings = context.applicationContext.getSharedPreferences("hosting", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private var product: ProductDetails? = null
    private var connecting = false
    private val waiting = mutableListOf<(BillingResult) -> Unit>()

    override var isUnlocked by mutableStateOf(settings.getBoolean(UNLOCKED, false)); private set
    override var price by mutableStateOf(""); private set
    override var note by mutableStateOf(""); private set

    private val client = BillingClient.newBuilder(context.applicationContext)
        .setListener { result, purchases -> main.post { bought(result, purchases.orEmpty()) } }
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    override fun refresh() {
        note = ""
        whenConnected { result ->
            if (!result.isOk) return@whenConnected
            findPurchase(tell = false)
            if (!isUnlocked) findProduct {}
        }
    }

    override fun restore() {
        note = LOOKING
        whenConnected { if (it.isOk) findPurchase(tell = true) else note = explain(it) }
    }

    override fun buy(activity: Activity) {
        note = ""
        whenConnected { connected ->
            if (!connected.isOk) {
                note = explain(connected)
                return@whenConnected
            }
            findProduct { found ->
                val product = product
                val offer = product?.oneTimePurchaseOfferDetailsList?.firstOrNull()
                if (product == null || offer == null) {
                    note = if (found.isOk) "Google Play doesn't sell this here yet. Try again later." else explain(found)
                    return@findProduct
                }
                if (activity.isFinishing || activity.isDestroyed) return@findProduct
                val choice = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(product)
                offer.offerToken?.let(choice::setOfferToken)
                val flow = BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(choice.build())).build()
                val started = client.launchBillingFlow(activity, flow)
                if (!started.isOk) bought(started, emptyList())
            }
        }
    }

    private fun whenConnected(action: (BillingResult) -> Unit) {
        if (client.isReady) return action(OK)
        waiting += action
        if (connecting) return
        connecting = true
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                main.post { connected(result) }
            }

            // The client connects again by itself. Someone may still wait for the first answer.
            override fun onBillingServiceDisconnected() {
                main.post { connected(BillingResult.newBuilder().setResponseCode(BillingResponseCode.SERVICE_DISCONNECTED).build()) }
            }
        })
    }

    private fun connected(result: BillingResult) {
        connecting = false
        val actions = waiting.toList()
        waiting.clear()
        actions.forEach { it(result) }
    }

    private fun findProduct(then: (BillingResult) -> Unit) {
        val wanted = QueryProductDetailsParams.Product.newBuilder().setProductId(PRODUCT).setProductType(ProductType.INAPP).build()
        client.queryProductDetailsAsync(QueryProductDetailsParams.newBuilder().setProductList(listOf(wanted)).build()) { result, found ->
            main.post {
                if (result.isOk) {
                    product = found.productDetailsList.firstOrNull()
                    price = product?.oneTimePurchaseOfferDetailsList?.firstOrNull()?.formattedPrice.orEmpty()
                } else Log.w("Racing", "Hosting: ${result.debugMessage}")
                then(result)
            }
        }
    }

    private fun findPurchase(tell: Boolean) {
        client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(ProductType.INAPP).build()) { result, purchases ->
            main.post {
                if (!result.isOk) {
                    if (tell) note = explain(result)
                    return@post
                }
                // Google Play answers from its own memory when the phone is offline. An empty answer means another
                // account or a refund.
                if (purchases.none { it.isHosting && it.isPaid }) unlock(false)
                take(purchases)
                if (tell && !isUnlocked && note == LOOKING) note = "No payment found for the Google account on this phone."
            }
        }
    }

    private fun bought(result: BillingResult, purchases: List<Purchase>) {
        when (result.responseCode) {
            BillingResponseCode.OK -> take(purchases)
            BillingResponseCode.USER_CANCELED -> {}
            BillingResponseCode.ITEM_ALREADY_OWNED -> restore()
            else -> note = explain(result)
        }
    }

    /** Google gives the money back after three days when the game doesn't confirm a payment. */
    private fun take(purchases: List<Purchase>) {
        for (purchase in purchases.filter { it.isHosting }) {
            if (!purchase.isPaid) {
                note = "Your payment isn't finished yet. Hosting opens by itself after that."
                continue
            }
            unlock(true)
            note = ""
            if (purchase.isAcknowledged) continue
            val confirm = AcknowledgePurchaseParams.newBuilder().setPurchaseToken(purchase.purchaseToken).build()
            // When this fails, the next look at the purchases tries again.
            client.acknowledgePurchase(confirm) { if (!it.isOk) Log.w("Racing", "Hosting: ${it.debugMessage}") }
        }
    }

    private fun unlock(on: Boolean) {
        if (isUnlocked == on) return
        isUnlocked = on
        settings.edit().putBoolean(UNLOCKED, on).apply()
    }

    private fun explain(result: BillingResult): String {
        Log.w("Racing", "Hosting: ${result.responseCode} ${result.debugMessage}")
        return when (result.responseCode) {
            BillingResponseCode.NETWORK_ERROR, BillingResponseCode.SERVICE_UNAVAILABLE, BillingResponseCode.SERVICE_DISCONNECTED ->
                "Can't reach Google Play. Check your internet and try again."
            BillingResponseCode.BILLING_UNAVAILABLE -> "Google Play can't take payments on this phone. Check that you are signed in to the Play Store."
            else -> "That didn't work. Try again, or tap \"I already paid\". (Code ${result.responseCode})"
        }
    }

    private val BillingResult.isOk get() = responseCode == BillingResponseCode.OK
    private val Purchase.isHosting get() = productsList.any { it.productId == PRODUCT }
    private val Purchase.isPaid get() = purchaseState == Purchase.PurchaseState.PURCHASED

    private companion object {
        /** The one-time product in Play Console. */
        const val PRODUCT = "host_races"
        const val UNLOCKED = "unlocked"
        const val LOOKING = "Looking for your payment..."
        val OK: BillingResult = BillingResult.newBuilder().setResponseCode(BillingResponseCode.OK).build()
    }
}
