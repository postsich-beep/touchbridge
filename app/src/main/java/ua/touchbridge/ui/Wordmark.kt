package ua.touchbridge.ui

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.widget.TextView

/**
 * Название «Too-Touch» как в логотипе: Space Grotesk Bold, дефис серый (решение 06.12.2026).
 * Шрифт урезан до букв названия (assets/fonts, лицензия SIL OFL 1.1 — рядом); не открылся — обычный жирный.
 */
object Wordmark {
    const val NAME = "Too-Touch"
    const val HYPHEN = 0xFF6B717B.toInt()
    private const val FONT = "fonts/space_grotesk_bold.ttf"

    @Volatile private var face: Typeface? = null

    fun typeface(ctx: Context): Typeface = face
        ?: (try { Typeface.createFromAsset(ctx.assets, FONT) } catch (_: Exception) { Ui.bold }).also { face = it }

    /** «Too-Touch» с серым дефисом. */
    fun text(): CharSequence = SpannableString(NAME).apply {
        val i = NAME.indexOf('-')
        setSpan(ForegroundColorSpan(HYPHEN), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    fun view(ctx: Context, sizeSp: Float): TextView = Ui.text(ctx, text(), sizeSp, C.TEXT, typeface(ctx)).apply {
        letterSpacing = -0.02f
        contentDescription = NAME
    }
}
