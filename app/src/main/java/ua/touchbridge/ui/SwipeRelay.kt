package ua.touchbridge.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Свайп, начатый не на поверхности, — поверхности (1.8). Касание началось на плитке, на переключателе режимов,
 * на строке сверху или (в скрытом режиме) на ☀ / 👁 — как только первый палец ушёл дальше CATCH_DP, кнопке
 * приходит «отмена», а касание целиком — с точки, где палец лёг, — уходит поверхности. Тап по кнопке остаётся
 * тапом. Ось решается один раз, при первом выходе за порог: verticalOnly — вбок не перехватываем (листание
 * плиток вбок остаётся листанием, а позже свернувший палец уже не перехватывается).
 *
 * Жалоба 07.12.2026: «в ленте свайп не срабатывает»; «в режиме глаза весь экран должен быть сенсорной
 * панелью». Большой палец лежит внизу — на плитках; свайп оттуда раньше пропадал целиком.
 */
class SwipeRelay(private val host: ViewGroup, private val verticalOnly: Boolean) {
    /** Поверхность для касания, начатого в точке (x, y) слоя; null — не следить за этим касанием. */
    var target: ((Float, Float) -> TouchpadView?)? = null

    private val d = host.resources.displayMetrics.density
    /** Следим за касанием: не свайп ли это. */
    private var tracking = false
    /** Свайп пойман: всё касание идёт поверхности. */
    private var caught = false
    private var pid = -1
    private var downX = 0f
    private var downY = 0f
    private var pad: TouchpadView? = null
    private val off = FloatArray(2)

    /** Сдвиг вида v относительно слоя (v может лежать глубже — в горизонтальном пульте). */
    private fun offsetOf(v: View): Boolean {
        var x = 0f
        var y = 0f
        var c: View = v
        while (c !== host) {
            x += c.left - c.scrollX
            y += c.top - c.scrollY
            c = c.parent as? View ?: return false
        }
        off[0] = x; off[1] = y
        return true
    }

    /** Точка слоя (x, y) лежит на виде v. */
    fun inside(v: View, x: Float, y: Float): Boolean =
        v.isAttachedToWindow && v.isShown && offsetOf(v) && x >= off[0] && x < off[0] + v.width && y >= off[1] && y < off[1] + v.height

    private fun begin(e: MotionEvent) {
        caught = false
        pid = e.getPointerId(0)
        downX = e.x; downY = e.y
        val p = target?.invoke(e.x, e.y)
        tracking = p != null && p.isAttachedToWindow && p.isShown
        pad = if (tracking) p else null
    }

    /** Первый палец ушёл за порог: по нужной оси — отдать касание поверхности. true — поймали. */
    private fun tryCatch(e: MotionEvent): Boolean {
        if (!tracking || caught) return false
        // второй палец до решения — не свайп с кнопки; первый палец пропал — тоже
        val i = e.findPointerIndex(pid)
        if (e.pointerCount != 1 || i < 0) { tracking = false; return false }
        val x = e.getX(i)
        val y = e.getY(i)
        val dx = x - downX
        val dy = y - downY
        if (hypot(dx, dy) < CATCH_DP * d) return false
        // ось — один раз: вбок (наклон шага ленты, ≈39° от горизонтали) — не наше до конца касания
        if (verticalOnly && abs(dy) < SLOPE * abs(dx)) { tracking = false; return false }
        val p = pad ?: return false
        if (!offsetOf(p)) { tracking = false; return false }
        caught = true
        // поверхность получает касание с начала — с точки, где палец лёг, — и сразу текущую точку
        // (без истории сенсора: в ней мог быть ход вбок, который движок принял бы за шаг вбок)
        val down = MotionEvent.obtain(e.downTime, e.downTime, MotionEvent.ACTION_DOWN, downX - off[0], downY - off[1], 0)
        p.dispatchTouchEvent(down)
        down.recycle()
        val mv = MotionEvent.obtain(e.downTime, e.eventTime, MotionEvent.ACTION_MOVE, x - off[0], y - off[1], 0)
        p.dispatchTouchEvent(mv)
        mv.recycle()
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

    /** Из onInterceptTouchEvent слоя. */
    fun intercept(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> begin(e)
            MotionEvent.ACTION_POINTER_DOWN -> if (!caught) tracking = false
            // кнопка взяла касание: ловим поверх неё (ей придёт «отмена»)
            MotionEvent.ACTION_MOVE -> if (tryCatch(e)) return true
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (!caught) tracking = false
        }
        return false
    }

    /** Из onTouchEvent слоя: true / false — ответ, null — пусть решает сам слой. */
    fun touch(e: MotionEvent): Boolean? {
        if (caught) {
            forward(e)
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) finish()
            return true
        }
        // касание на пустом месте (поля, промежутки): его никто не взял — следим сами
        if (!tracking) return null
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> tryCatch(e)
            MotionEvent.ACTION_POINTER_DOWN -> tracking = false
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> finish()
        }
        return true
    }

    companion object {
        /** Первый палец ушёл на столько — это свайп, а не нажатие кнопки (плитка сама отпускает на 16, ☀ / 👁 — на 12). */
        private const val CATCH_DP = 10f
        private const val SLOPE = 0.8f
    }
}

/** Пульт целиком (padBox): в ③ «Лента» вертикальный свайп с плиток, переключателя и строки сверху — поверхности. */
class FeedCatchLayout(ctx: Context) : LinearLayout(ctx) {
    val relay = SwipeRelay(this, verticalOnly = true)

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean = relay.intercept(e)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean = relay.touch(e) ?: super.onTouchEvent(e)
}

/** Окно пульта (root): в скрытом режиме свайп, начатый на ☀ / 👁 (они лежат поверх поверхности), — поверхности. */
class CatchFrame(ctx: Context) : FrameLayout(ctx) {
    val relay = SwipeRelay(this, verticalOnly = false)

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean = relay.intercept(e)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean = relay.touch(e) ?: super.onTouchEvent(e)
}
