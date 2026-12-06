package ua.touchbridge.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Цвета (решение 06.12.2026: всё приложение — на тёмном фоне): фон #0B0D10, текст белый, второстепенный #A9AFB8.
 * Акцент — синий квадрат логотипа, чуть светлее (#4D82FF), чтобы и он на тёмном, и тёмный текст на нём
 * читались не хуже 4.5:1.
 */
object C {
    const val BG = 0xFF0B0D10.toInt()
    const val CARD = 0xFF15181D.toInt()
    const val CARD2 = 0xFF1A1D23.toInt()
    const val LINE = 0xFF2E3238.toInt()
    const val TEXT = 0xFFFFFFFF.toInt()
    const val DIM = 0xFFA9AFB8.toInt()
    const val FAINT = 0xFF7A848F.toInt()
    const val ACCENT = 0xFF4D82FF.toInt()
    const val OK = 0xFF4BE08A.toInt()
    const val WARN = 0xFFFFC44D.toInt()
    const val BAD = 0xFFFF5A5F.toInt()
}

fun Context.dp(v: Float): Float = v * resources.displayMetrics.density
fun Context.dpi(v: Float): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
fun View.dp(v: Float): Float = context.dp(v)
fun View.dpi(v: Float): Int = context.dpi(v)

/** Значок из IconSet, рисуется контурами в любом размере и цвете. */
class IconDrawable(private val ctx: Context, name: String, var color: Int = C.TEXT, private val sizeDp: Float = 24f) : Drawable() {
    private class Layer(val kind: Char, val path: Path)

    var background: Int = C.BG
    private val layers: List<Layer>
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val scaled = Path()
    private val matrix = android.graphics.Matrix()
    var strokeWidth = 1.7f

    init {
        layers = IconSet.spec(name).split('|').filter { it.length > 2 }.map { l ->
            Layer(l[0], toPath(SvgPath.parse(l.substring(2))))
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val s = minOf(b.width(), b.height()) / 24f
        matrix.reset()
        matrix.setScale(s, s)
        matrix.postTranslate(b.left + (b.width() - 24f * s) / 2f, b.top + (b.height() - 24f * s) / 2f)
        for (l in layers) {
            scaled.reset()
            l.path.transform(matrix, scaled)
            when (l.kind) {
                's' -> { paint.style = Paint.Style.STROKE; paint.strokeWidth = minOf(strokeWidth * s, 2.4f * ctx.resources.displayMetrics.density); paint.color = color }
                'f' -> { paint.style = Paint.Style.FILL; paint.color = color }
                else -> { paint.style = Paint.Style.FILL; paint.color = background }
            }
            paint.alpha = Color.alpha(paint.color) * alphaValue / 255
            canvas.drawPath(scaled, paint)
        }
    }

    override fun getIntrinsicWidth() = ctx.dpi(sizeDp)
    override fun getIntrinsicHeight() = ctx.dpi(sizeDp)
    private var alphaValue = 255
    override fun setAlpha(alpha: Int) { alphaValue = alpha.coerceIn(0, 255); invalidateSelf() }
    override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    companion object {
        fun toPath(segs: List<Seg>): Path {
            val p = Path()
            for (s in segs) when (s) {
                is Seg.Move -> p.moveTo(s.x, s.y)
                is Seg.Line -> p.lineTo(s.x, s.y)
                is Seg.Cubic -> p.cubicTo(s.x1, s.y1, s.x2, s.y2, s.x, s.y)
                is Seg.Quad -> p.quadTo(s.x1, s.y1, s.x, s.y)
                Seg.Close -> p.close()
            }
            return p
        }
    }
}

/** Небольшой набор «кирпичиков» для экранов, собранных кодом (без XML-разметки). */
object Ui {
    /** Поля экрана — одинаковые везде. */
    const val PAD = 20f
    val bold: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    val light: Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    val mono: Typeface = Typeface.MONOSPACE

    fun rounded(color: Int, radiusDp: Float, ctx: Context, strokeColor: Int = 0, strokeDp: Float = 0f) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = ctx.dp(radiusDp)
            if (strokeColor != 0) setStroke(ctx.dpi(strokeDp), strokeColor)
        }

    fun pressable(bg: Drawable): Drawable =
        RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg, null)

    fun text(ctx: Context, s: CharSequence, sizeSp: Float = 15f, color: Int = C.TEXT, face: Typeface? = null) =
        TextView(ctx).apply {
            text = s
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            if (face != null) typeface = face
            setLineSpacing(0f, 1.12f)
            // длинные немецкие/польские слова переносить по слогам, а не рвать посередине
            if (Build.VERSION.SDK_INT >= 23) hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NORMAL
        }

    fun title(ctx: Context, s: CharSequence) = text(ctx, s, 24f, C.TEXT, bold)
    fun caption(ctx: Context, s: CharSequence) = text(ctx, s, 13f, C.DIM)

    fun icon(ctx: Context, name: String, sizeDp: Float = 24f, color: Int = C.TEXT) = ImageView(ctx).apply {
        setImageDrawable(IconDrawable(ctx, name, color, sizeDp))
        layoutParams = LinearLayout.LayoutParams(ctx.dpi(sizeDp), ctx.dpi(sizeDp))
    }

    /** Кнопка: контур, белый текст, необязательный значок слева. */
    fun button(ctx: Context, label: String, icon: String? = null, primary: Boolean = false, onClick: () -> Unit): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = ctx.dpi(48f)
            setPadding(ctx.dpi(16f), ctx.dpi(10f), ctx.dpi(16f), ctx.dpi(10f))
            background = pressable(if (primary) rounded(C.TEXT, 14f, ctx) else rounded(C.CARD, 14f, ctx, C.LINE, 1f))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        val fg = if (primary) C.BG else C.TEXT
        if (icon != null) {
            row.addView(icon(ctx, icon, 20f, fg).apply {
                (layoutParams as LinearLayout.LayoutParams).rightMargin = ctx.dpi(10f)
            })
        }
        row.addView(text(ctx, label, 15f, fg, bold).apply { gravity = Gravity.CENTER })
        return row
    }

    /** Карточка с вертикальным содержимым. */
    fun card(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(C.CARD, 18f, ctx, C.LINE, 1f)
        setPadding(ctx.dpi(16f), ctx.dpi(14f), ctx.dpi(16f), ctx.dpi(14f))
    }

    /** Колонка экрана: поля 20 dp на всех экранах. */
    fun column(ctx: Context, padDp: Float = PAD): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(ctx.dpi(padDp), ctx.dpi(padDp), ctx.dpi(padDp), ctx.dpi(padDp))
    }

    fun scroll(ctx: Context, content: View): ScrollView = ScrollView(ctx).apply {
        isFillViewport = true
        setBackgroundColor(C.BG)
        addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    fun gap(ctx: Context, dp: Float): View = View(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(1, ctx.dpi(dp))
    }

    fun lp(w: Int = ViewGroup.LayoutParams.MATCH_PARENT, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT, weight: Float = 0f) =
        LinearLayout.LayoutParams(w, h, weight)

    fun LinearLayout.add(v: View, topDp: Float = 0f): View {
        val p = (v.layoutParams as? LinearLayout.LayoutParams) ?: lp()
        p.topMargin = context.dpi(topDp)
        addView(v, p)
        return v
    }

    /** Строка «значок — заголовок/описание — стрелка» для меню и списков. */
    @SuppressLint("SetTextI18n")
    fun row(ctx: Context, icon: String?, title: String, sub: String? = null, trailing: View? = null, onClick: (() -> Unit)? = null): LinearLayout {
        val r = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ctx.dpi(56f)
            setPadding(ctx.dpi(4f), ctx.dpi(8f), ctx.dpi(4f), ctx.dpi(8f))
            if (onClick != null) {
                background = pressable(rounded(0, 12f, ctx))
                isClickable = true
                setOnClickListener { onClick() }
            }
        }
        if (icon != null) r.addView(icon(ctx, icon, 22f, C.TEXT).apply {
            (layoutParams as LinearLayout.LayoutParams).rightMargin = ctx.dpi(14f)
        })
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(text(ctx, title, 16f))
        if (!sub.isNullOrEmpty()) texts.addView(text(ctx, sub, 13f, C.DIM).apply {
            maxLines = 6
            ellipsize = TextUtils.TruncateAt.END
        })
        r.addView(texts, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (trailing != null) r.addView(trailing)
        return r
    }

    fun toast(ctx: Context, s: String) = Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show()

    /**
     * Android 15+ при target 35+ рисует окно под строкой состояния и навигацией («от края до края»), цвет полос
     * больше не задаётся. Содержимое отодвигаем на высоту полос и выреза камеры, а снизу — и клавиатуры
     * (adjustResize в этом режиме сам окно не ужимает). Скрытые полосы (полноэкранный пульт) дают отступ 0.
     */
    fun insets(a: Activity) {
        if (Build.VERSION.SDK_INT < 35) return
        val content = a.findViewById<View>(android.R.id.content) ?: return
        content.setOnApplyWindowInsetsListener { v, ins ->
            val bars = ins.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
            val ime = ins.getInsets(android.view.WindowInsets.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            ins
        }
        content.requestApplyInsets()
    }

    /** Системные полосы цвета фона и светлые значки на них. */
    @Suppress("DEPRECATION")
    fun darkBars(a: Activity) {
        a.window.statusBarColor = C.BG
        a.window.navigationBarColor = C.BG
        if (Build.VERSION.SDK_INT >= 23) a.window.decorView.systemUiVisibility = 0
    }
}
