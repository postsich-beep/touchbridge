package ua.touchbridge.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import kotlin.math.abs

/**
 * Пульт целиком (1.8). В режиме ③ «Лента» свайп вверх или вниз засчитывается в любом месте экрана пульта,
 * а не только на поверхности: палец начал на плитках, на переключателе режимов или на строке сверху —
 * как только он явно пошёл по вертикали, плитка отпускается (ей приходит «отмена»), а касание целиком,
 * с той точки, где палец лёг, уходит поверхности. Тап по плитке остаётся тапом, листание плиток вбок —
 * листанием: перехватывается только вертикальный ход.
 *
 * Жалоба 07.12.2026: «в ленте плохая чувствительность, свайп не срабатывает». Большой палец лежит внизу —
 * на плитках и переключателе; свайп оттуда раньше пропадал целиком.
 */
class FeedCatchLayout(ctx: Context) : LinearLayout(ctx) {
    /** Куда отдавать пойманный свайп; null — ловить не нужно (не «Лента», скрытый экран, нет связи). */
    var target: (() -> TouchpadView?)? = null

    private val d = resources.displayMetrics.density
    /** Касание началось не на поверхности — следим, не свайп ли это. */
    private var tracking = false
    /** Свайп пойман: всё касание идёт поверхности. */
    private var caught = false
    private var downX = 0f
    private var downY = 0f
    private var pad: TouchpadView? = null
    private val off = FloatArray(2)

    /** Сдвиг поверхности относительно этого слоя (она может лежать глубже — в горизонтальном пульте). */
    private fun offsetOf(v: View): Boolean {
        var x = 0f
        var y = 0f
        var c: View = v
        while (c !== this) {
            x += c.left - c.scrollX
            y += c.top - c.scrollY
            c = c.parent as? View ?: return false
        }
        off[0] = x; off[1] = y
        return true
    }

    private fun inside(v: View, x: Float, y: Float): Boolean =
        offsetOf(v) && x >= off[0] && x < off[0] + v.width && y >= off[1] && y < off[1] + v.height

    private fun begin(e: MotionEvent) {
        caught = false
        val p = target?.invoke()
        // на самой поверхности касание и так её — ничего не делаем
        tracking = p != null && p.isAttachedToWindow && p.isShown && !inside(p, e.x, e.y)
        pad = if (tracking) p else null
        downX = e.x; downY = e.y
    }

    /** Палец явно пошёл по вертикали — отдать касание поверхности. true — поймали. */
    private fun tryCatch(e: MotionEvent): Boolean {
        if (!tracking || caught || e.pointerCount != 1) return false
        val dx = e.x - downX
        val dy = e.y - downY
        // тот же наклон, что у шага ленты (≈39° от горизонтали): вбок — это листание плиток
        if (abs(dy) < CATCH_DP * d || abs(dy) < SLOPE * abs(dx)) return false
        val p = pad ?: return false
        if (!offsetOf(p)) return false
        caught = true
        // поверхность получает касание с самого начала — с точки, где палец лёг
        val down = MotionEvent.obtain(e.downTime, e.downTime, MotionEvent.ACTION_DOWN, downX - off[0], downY - off[1], 0)
        p.dispatchTouchEvent(down)
        down.recycle()
        forward(e)
        return true
    }

    private fun forward(e: MotionEvent) {
        val p = pad ?: return
        if (!offsetOf(p)) return
        val c = MotionEvent.obtain(e)
        c.offsetLocation(-off[0], -off[1])
        p.dispatchTouchEvent(c)
        c.recycle()
    }

    private fun finish() { caught = false; tracking = false; pad = null }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> begin(e)
            // плитка или переключатель взяли касание: ловим поверх них (им придёт «отмена»)
            MotionEvent.ACTION_MOVE -> if (tryCatch(e)) return true
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (!caught) tracking = false
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (caught) {
            forward(e)
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) finish()
            return true
        }
        // касание на пустом месте (поля, промежутки): никто его не взял — следим сами
        return when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> tracking || super.onTouchEvent(e)
            MotionEvent.ACTION_MOVE -> { tryCatch(e); tracking || super.onTouchEvent(e) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { val was = tracking; finish(); was || super.onTouchEvent(e) }
            else -> tracking || super.onTouchEvent(e)
        }
    }

    companion object {
        /** Палец ушёл по вертикали на столько — это свайп ленты, а не нажатие плитки (плитка сама отпускает на 16). */
        private const val CATCH_DP = 10f
        private const val SLOPE = 0.8f
    }
}
