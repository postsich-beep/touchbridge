package ua.touchbridge.store

import android.app.Activity
import android.content.Context

/** Сборка с GitHub: магазина нет, Pro включён для всех (свои и тестировщики), пробного периода нет. */
object Store {
    const val FREE = true
    val ready: Boolean get() = false
    fun start(ctx: Context) {}
    fun refresh(ctx: Context) {}
    fun buy(a: Activity): Boolean = false
    /** Слоёв пробного периода нет: пробного в этой сборке нет. */
    fun trialClouds(ctx: Context): List<TrialCloud> = emptyList()
}
