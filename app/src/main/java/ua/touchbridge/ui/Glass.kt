package ua.touchbridge.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.widget.ImageView
import android.widget.LinearLayout

/**
 * Стекло (1.6): тёмный фон с мягким синим и оранжевым свечением (цвета логотипа), поверх — полупрозрачные
 * поверхности с тонкой светлой кромкой и бликом сверху. Свечение просвечивает сквозь «стекло», поэтому
 * панели не плоские, а текст на них остаётся белым на тёмном — контраст тот же, что в 1.5.
 */
object Glass {
    /** Оранжевый — второй цвет логотипа: сигнал и действие на пиктограммах. */
    const val ORANGE = 0xFFFF7A3D.toInt()
    const val BLUE = 0xFF2F6BFF.toInt()

    /** Поверхность «стекла»: [strong] — для кнопок и выбранного (чуть светлее). */
    fun surface(ctx: Context, radiusDp: Float, strong: Boolean = false): Drawable = GlassDrawable(ctx, radiusDp, strong)

    /** Фон экрана со свечением. */
    fun backdrop(ctx: Context): Drawable = BackdropDrawable()

    /** Пиктограмма (PictoSet) как ImageView нужного размера. */
    fun picto(ctx: Context, name: String, sizeDp: Float, dim: Boolean = false): ImageView = ImageView(ctx).apply {
        setImageDrawable(PictoDrawable(ctx, name, sizeDp).also { it.dim = dim })
        layoutParams = LinearLayout.LayoutParams(ctx.dpi(sizeDp), ctx.dpi(sizeDp))
        importantForAccessibility = ImageView.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
}

/** Полупрозрачная поверхность: заливка сверху светлее (блик), кромка в 1 dp. */
class GlassDrawable(ctx: Context, radiusDp: Float, private val strong: Boolean) : Drawable() {
    private val r = ctx.dp(radiusDp)
    private val edge = ctx.dp(1f)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = edge }
    private val rect = RectF()
    private var alphaValue = 255

    override fun onBoundsChange(b: android.graphics.Rect) {
        super.onBoundsChange(b)
        val top = if (strong) 0x2EFFFFFF else 0x1CFFFFFF
        val bottom = if (strong) 0x17FFFFFF else 0x0AFFFFFF
        fill.shader = LinearGradient(0f, b.top.toFloat(), 0f, b.bottom.toFloat(), top, bottom, Shader.TileMode.CLAMP)
        line.shader = LinearGradient(0f, b.top.toFloat(), 0f, b.bottom.toFloat(), if (strong) 0x52FFFFFF else 0x38FFFFFF, 0x0FFFFFFF, Shader.TileMode.CLAMP)
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        rect.set(b.left + edge / 2, b.top + edge / 2, b.right - edge / 2, b.bottom - edge / 2)
        fill.alpha = alphaValue
        line.alpha = alphaValue
        canvas.drawRoundRect(rect, r, r, fill)
        canvas.drawRoundRect(rect, r, r, line)
    }

    override fun setAlpha(alpha: Int) { alphaValue = alpha; invalidateSelf() }
    override fun setColorFilter(cf: ColorFilter?) { fill.colorFilter = cf; line.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Фон: #0B0D10 и два больших мягких пятна света — синее слева сверху, оранжевое справа снизу. */
class BackdropDrawable : Drawable() {
    private val blue = Paint()
    private val orange = Paint()

    override fun onBoundsChange(b: android.graphics.Rect) {
        super.onBoundsChange(b)
        val w = b.width().toFloat().coerceAtLeast(1f)
        val h = b.height().toFloat().coerceAtLeast(1f)
        val big = maxOf(w, h)
        blue.shader = RadialGradient(b.left + w * 0.12f, b.top + h * 0.16f, big * 0.62f,
            intArrayOf(0x4D2F6BFF, 0x1A2F6BFF, 0x002F6BFF), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        orange.shader = RadialGradient(b.left + w * 0.95f, b.top + h * 0.92f, big * 0.55f,
            intArrayOf(0x30FF7A3D, 0x10FF7A3D, 0x00FF7A3D), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
    }

    override fun draw(canvas: Canvas) {
        canvas.drawColor(C.BG)
        canvas.drawRect(bounds, blue)
        canvas.drawRect(bounds, orange)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}

/**
 * Пиктограмма из [PictoSet]: заливки и линии с круглыми концами; «вырезы» (k) — настоящая прозрачность,
 * поэтому сквозь экран телефона на рисунке видно стекло под ним. [dim] — неактивный этап (приглушена).
 */
class PictoDrawable(private val ctx: Context, name: String, private val sizeDp: Float) : Drawable() {
    private class L(val kind: Char, val color: Int, val width: Float, val path: Path, val clear: Boolean)

    var dim = false
        set(v) { field = v; invalidateSelf() }

    private val layers: List<L> = (PictoSet.all[name] ?: emptyList()).map { l ->
        val c = when (l.color) {
            'b' -> C.ACCENT
            'o' -> Glass.ORANGE
            'g' -> C.DIM
            'w' -> C.TEXT
            else -> Color.BLACK
        }
        L(l.kind, c, l.width, IconDrawable.toPath(SvgPath.parse(l.d)), l.color == 'k')
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val clear = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    private val m = Matrix()
    private val tmp = Path()
    private var alphaValue = 255

    override fun draw(canvas: Canvas) {
        val b = bounds
        val s = minOf(b.width(), b.height()) / 96f
        m.reset()
        m.setScale(s, s)
        m.postTranslate(b.left + (b.width() - 96f * s) / 2f, b.top + (b.height() - 96f * s) / 2f)
        // отдельный слой: вырезы стирают только рисунок, а не то, что под ним
        val save = canvas.saveLayer(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), null)
        for (l in layers) {
            tmp.reset()
            l.path.transform(m, tmp)
            paint.xfermode = if (l.clear) clear else null
            paint.color = l.color
            if (dim && !l.clear) paint.color = Color.argb(255, Color.red(C.FAINT), Color.green(C.FAINT), Color.blue(C.FAINT))
            paint.alpha = (if (dim && !l.clear) 140 else 255) * alphaValue / 255
            if (l.kind == 's') { paint.style = Paint.Style.STROKE; paint.strokeWidth = l.width * s }
            else paint.style = Paint.Style.FILL
            canvas.drawPath(tmp, paint)
        }
        paint.xfermode = null
        canvas.restoreToCount(save)
    }

    override fun getIntrinsicWidth() = ctx.dpi(sizeDp)
    override fun getIntrinsicHeight() = ctx.dpi(sizeDp)
    override fun setAlpha(alpha: Int) { alphaValue = alpha; invalidateSelf() }
    override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
