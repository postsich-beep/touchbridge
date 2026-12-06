package ua.touchbridge.ui

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Build
import android.text.TextPaint
import android.util.TypedValue
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import ua.touchbridge.core.Act
import ua.touchbridge.core.tr
import ua.touchbridge.core.trf
import ua.touchbridge.store.Pro

/**
 * Проверки Pro во всём приложении — одинаково: заблокированное не прячем, а показываем с маленькой меткой
 * «Pro»; нажатие открывает окно Pro (ProSheet). Сами по себе окна не всплывают и рекламы нет. Что бесплатно,
 * а что в Pro, — таблица FreePro. В сборке с GitHub Pro.unlocked = true — ничего не блокируется.
 */
object ProGate {
    /** Pro сейчас включён: куплен, идёт пробный или сборка с GitHub. */
    val pro: Boolean get() = Pro.unlocked

    fun allowed(f: FreePro.F): Boolean = FreePro.allowed(f, pro)

    /** Плитка / жест / голосовая команда пульта доступна без окна Pro. */
    fun allowedAct(a: Act): Boolean = FreePro.actAllowed(a, pro)

    /** Можно — true. Нельзя — открыть окно Pro и вернуть false. */
    fun check(a: Activity, f: FreePro.F): Boolean {
        if (allowed(f)) return true
        ua.touchbridge.core.Events.log("pro", "locked", "feature" to f.name)
        ProSheet.show(a)
        return false
    }

    /** То же для действия пульта (VOICE, KEYBOARD — Pro, остальное — бесплатно). */
    fun checkAct(a: Activity, act: Act): Boolean = FreePro.actFeature(act)?.let { check(a, it) } ?: true

    /** Маленькая метка «Pro» для строк настроек (на фоне экрана). */
    fun badge(ctx: Context): TextView = Ui.text(ctx, ProBadge.LABEL, 11f, C.DIM, Ui.bold).apply {
        background = Ui.rounded(C.CARD2, 8f, ctx)
        setPadding(ctx.dpi(6f), ctx.dpi(1f), ctx.dpi(6f), ctx.dpi(1f))
        contentDescription = "Too-Touch Pro"
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = ctx.dpi(8f) }
    }

    /**
     * Метка «Pro» в правом верхнем углу кнопки (поверх, без перестройки разметки). fill — цвет метки: на
     * кнопке-поверхности (#1F232A) — цвет фона экрана, чтобы метку было видно. Значок кнопки тогда приглушён.
     */
    fun mark(v: View, locked: Boolean, fill: Int = C.BG) {
        if (v is ImageView) v.imageAlpha = if (locked) 128 else 255
        // у любого View «передний план» есть только с Android 6; заблокировано бывает только в сборке для Play (minSdk 23)
        if (Build.VERSION.SDK_INT >= 23) v.foreground = if (locked) ProBadgeDrawable(v.context, fill, corner = true) else null
    }

    /**
     * Строка настроек с проверкой: доступно — обычная строка (trailing и onClick как есть); нет — та же строка,
     * справа метка «Pro», нажатие открывает окно Pro.
     */
    fun row(a: Activity, f: FreePro.F, icon: String?, title: String, sub: String?, trailing: View?, onClick: () -> Unit): LinearLayout =
        if (allowed(f)) Ui.row(a, icon, title, sub, trailing, onClick)
        else Ui.row(a, icon, title, sub, badge(a)) { check(a, f) }

    /** Состояние Pro одной строкой: «Включено» / «Пробный Pro: осталось N дн.» / «Бесплатная версия». */
    fun statusText(): String = when (FreePro.status(Pro.unlocked, Pro.inTrial, Pro.pending)) {
        FreePro.Status.FULL -> tr("Включено", "Увімкнено", "On")
        FreePro.Status.TRIAL -> trialText(Pro.trialDaysLeft)
        FreePro.Status.PENDING -> tr("Оплата ещё идёт — Pro включится сам, когда Play её подтвердит.", "Оплата ще триває — Pro увімкнеться сам, коли Play її підтвердить.", "Payment is still in progress — Pro turns on once Play confirms it.")
        FreePro.Status.FREE -> tr("Бесплатная версия", "Безкоштовна версія", "Free version")
    }

    /** «Пробный Pro: осталось N дн.»; в последний день — «последний день» (без склонений по числу). */
    fun trialText(days: Int): String =
        if (days <= 1) tr("Пробный Pro: последний день", "Пробний Pro: останній день", "Pro trial: last day")
        else trf("Пробный Pro: осталось {0} дн.", "Пробний Pro: залишилося {0} дн.", "Pro trial: {0} days left", days)

    /** Ненавязчивая строка «Too-Touch Pro · состояние» для экранов настроек; нажатие — окно Pro. */
    fun statusRow(a: Activity): LinearLayout =
        Ui.row(a, "sparkle", "Too-Touch Pro", statusText(), Ui.icon(a, "chevron", 20f, C.DIM)) { ProSheet.show(a) }

    /**
     * При входе в роль: пробный только что закончился — один раз спокойно сказать, что базовые функции остаются
     * бесплатными (окно Pro в виде «пробный закончился»). Больше не показывается (Pro.markTrialEndSeen).
     */
    fun noticeTrialEnd(a: Activity) {
        if (!Pro.trialEndedUnseen || a.isFinishing) return
        Pro.markTrialEndSeen(a)
        ua.touchbridge.core.Events.log("pro", "trial end shown")
        if (FreePro.status(Pro.unlocked, Pro.inTrial, Pro.pending) == FreePro.Status.FREE) ProSheet.show(a, notice = true)
    }
}

/** Рисует метку «Pro»: текст 11 sp, без рамки, скругление 8. Для своих View (плитки) и ProBadgeDrawable. */
class ProBadge(ctx: Context, var fill: Int = C.CARD2) {
    private val d = ctx.resources.displayMetrics.density
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f, ctx.resources.displayMetrics)
        typeface = Ui.bold
        color = C.DIM
        textAlign = Paint.Align.CENTER
    }
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    val width: Float get() = text.measureText(LABEL) + 12 * d
    val height: Float get() = text.descent() - text.ascent() + 2 * d

    /** Метка с центром в (cx, cy). */
    fun draw(c: Canvas, cx: Float, cy: Float, alpha: Int = 255) {
        val w = width
        val h = height
        r.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
        bg.color = fill
        bg.alpha = alpha
        c.drawRoundRect(r, 8 * d, 8 * d, bg)
        text.alpha = alpha
        c.drawText(LABEL, cx, cy - (text.descent() + text.ascent()) / 2, text)
    }

    companion object {
        /** Название покупки не переводится. */
        const val LABEL = "Pro"
    }
}

/** Метка «Pro» как Drawable: corner — в правом верхнем углу (для View.foreground), иначе — по своим размерам. */
class ProBadgeDrawable(ctx: Context, fill: Int, private val corner: Boolean) : Drawable() {
    private val badge = ProBadge(ctx, fill)
    private val inset = 3 * ctx.resources.displayMetrics.density
    private var a = 255

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (corner) badge.draw(canvas, b.right - inset - badge.width / 2, b.top + inset + badge.height / 2, a)
        else badge.draw(canvas, b.exactCenterX(), b.exactCenterY(), a)
    }

    override fun getIntrinsicWidth(): Int = if (corner) -1 else Math.round(badge.width)
    override fun getIntrinsicHeight(): Int = if (corner) -1 else Math.round(badge.height)
    override fun setAlpha(alpha: Int) { a = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
