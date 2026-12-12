package ua.touchbridge.store

import android.app.Activity
import android.content.Context
import ua.touchbridge.BuildConfig
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams

/**
 * Сборка для Google Play: Pro — разовая покупка «touchbridge_pro» (Play Console → Монетизация →
 * Товары → Разовые продукты; вариант покупки «Buy», не аренда). Покупку подтверждаем (acknowledge), иначе Play
 * вернёт деньги через 3 дня. Проверка — на телефоне через Play: сервера у приложения нет, данные покупки никуда
 * не уходят. Купленный Pro после переустановки возвращает queryPurchasesAsync (тот же аккаунт Google).
 *
 * Пока продажа выключена (tbProSales=false в gradle.properties, решение 12.12.2026 — до апреля 2027), сборка ведёт
 * себя как github: FREE = true, Pro включён всем, к Play Billing не подключаемся, пробный не начинается. Когда продажу
 * включат, пробные 10 дней начнутся у каждого с первого запуска обновлённой версии.
 */
object Store {
    /** Pro бесплатен для всех: продажа выключена флагом сборки tbProSales. */
    val FREE: Boolean = !BuildConfig.PRO_SALES
    const val PRODUCT = "touchbridge_pro"

    private var client: BillingClient? = null
    private var details: ProductDetails? = null
    /** Предложение, которое покупаем: вариант «Buy» (без аренды и предзаказа), из доступных — самое дешёвое. */
    private var offer: ProductDetails.OneTimePurchaseOfferDetails? = null
    private var app: Context? = null

    val ready: Boolean get() = client?.isReady == true && details != null

    fun start(ctx: Context) {
        app = ctx
        if (FREE || client != null) return
        val c = try {
            BillingClient.newBuilder(ctx)
                .setListener { r, list -> onPurchases(r, list) }
                .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
                .enableAutoServiceReconnection()
                .build()
        } catch (_: Exception) { return }
        client = c
        try {
            c.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(r: BillingResult) {
                    if (r.responseCode == BillingClient.BillingResponseCode.OK) { refresh(ctx); loadDetails() }
                }
                override fun onBillingServiceDisconnected() {}
            })
        } catch (_: Exception) {}
    }

    /** Слои пробного периода, кроме файла: Block Store в Google Play services (BlockStoreTrial). */
    fun trialClouds(ctx: Context): List<TrialCloud> = listOf(BlockStoreTrial(ctx))

    fun refresh(ctx: Context) {
        if (FREE) return
        val c = client ?: run { start(ctx); return }
        if (!c.isReady) return
        if (details == null) loadDetails()
        try {
            c.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()) { r, list ->
                if (r.responseCode != BillingClient.BillingResponseCode.OK) return@queryPurchasesAsync
                val mine = list.filter { PRODUCT in it.products }
                val owned = mine.any { it.purchaseState == Purchase.PurchaseState.PURCHASED }
                val waiting = mine.any { it.purchaseState == Purchase.PurchaseState.PENDING }
                Pro.set(ctx, owned, waiting)
                mine.forEach { ack(it) }
            }
        } catch (_: Exception) {}
    }

    private fun loadDetails() {
        val c = client ?: return
        val params = QueryProductDetailsParams.newBuilder().setProductList(listOf(
            QueryProductDetailsParams.Product.newBuilder().setProductId(PRODUCT).setProductType(BillingClient.ProductType.INAPP).build(),
        )).build()
        try {
            c.queryProductDetailsAsync(params) { r, res ->
                if (r.responseCode != BillingClient.BillingResponseCode.OK) return@queryProductDetailsAsync
                val d = res.productDetailsList.firstOrNull { it.productId == PRODUCT } ?: return@queryProductDetailsAsync
                val o = pickOffer(d)
                details = d
                offer = o
                Pro.price = o?.formattedPrice
                Pro.changed()
            }
        } catch (_: Exception) {}
    }

    /**
     * Разовые товары с Billing 8 — «варианты покупки» (Buy / Rent) и предложения (скидка, предзаказ). Полный список
     * доступных человеку — getOneTimePurchaseOfferDetailsList(); старый getOneTimePurchaseOfferDetails() отдаёт только
     * вариант, помеченный «совместимым со старыми версиями». Берём «Buy» навсегда: без аренды и предзаказа; если Play
     * предлагает скидку — она дешевле и выберется сама.
     */
    private fun pickOffer(d: ProductDetails): ProductDetails.OneTimePurchaseOfferDetails? =
        d.oneTimePurchaseOfferDetailsList.orEmpty()
            .filter { it.rentalDetails == null && it.preorderDetails == null }
            .minByOrNull { it.priceAmountMicros }
            ?: d.oneTimePurchaseOfferDetails

    fun buy(a: Activity): Boolean {
        if (FREE) return false
        val c = client ?: return false
        val d = details ?: run { loadDetails(); return false }
        val pp = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(d)
        // токен выбранного предложения обязателен при нескольких вариантах покупки
        offer?.offerToken?.takeIf { it.isNotEmpty() }?.let { pp.setOfferToken(it) }
        val p = BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(pp.build())).build()
        return try { c.launchBillingFlow(a, p).responseCode == BillingClient.BillingResponseCode.OK } catch (_: Exception) { false }
    }

    private fun onPurchases(r: BillingResult, list: List<Purchase>?) {
        val ctx = app ?: return
        when (r.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                val mine = list.orEmpty().filter { PRODUCT in it.products }
                val owned = mine.any { it.purchaseState == Purchase.PurchaseState.PURCHASED }
                val waiting = mine.any { it.purchaseState == Purchase.PurchaseState.PENDING }
                if (owned || waiting) Pro.set(ctx, owned, waiting)
                mine.forEach { ack(it) }
            }
            // уже куплено (например, на другом телефоне с тем же аккаунтом) — просто перечитать
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> refresh(ctx)
            else -> Pro.changed()
        }
    }

    private fun ack(p: Purchase) {
        if (p.purchaseState != Purchase.PurchaseState.PURCHASED || p.isAcknowledged) return
        try {
            client?.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(p.purchaseToken).build()) {}
        } catch (_: Exception) {}
    }
}
