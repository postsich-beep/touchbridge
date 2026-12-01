package ua.touchbridge.screen

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import ua.touchbridge.core.Field

/**
 * Текст в поле ввода на экране: вставка диктовки, «зеркало» клавиатуры тач-панели, удаление, Enter.
 * Работает через фокус ввода: сначала нажмите на поле (двойной тап), потом диктуйте или печатайте.
 */
class TextOps(private val svc: AccessibilityService) {
    private var undoText: String? = null

    fun focused(): AccessibilityNodeInfo? {
        val n = try { svc.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } catch (_: Exception) { null }
        return n?.takeIf { it.isEditable }
    }

    private fun currentText(n: AccessibilityNodeInfo): String {
        if (Build.VERSION.SDK_INT >= 26 && n.isShowingHintText) return ""
        // поле пароля не читаем и на пульт не отправляем
        if (n.isPassword) return ""
        return n.text?.toString() ?: ""
    }

    fun state(): Field {
        val n = focused() ?: return Field.NONE
        val t = currentText(n)
        var s = n.textSelectionStart
        var e = n.textSelectionEnd
        if (s < 0 || s > t.length) s = t.length
        if (e < 0 || e > t.length) e = s
        val hint = if (Build.VERSION.SDK_INT >= 26) n.hintText?.toString() ?: "" else ""
        return Field(true, t, s, e, hint)
    }

    private fun setText(n: AccessibilityNodeInfo, text: String, cursor: Int, cursorEnd: Int = cursor): Boolean {
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (ok) {
            val sel = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursor.coerceIn(0, text.length))
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursorEnd.coerceIn(0, text.length))
            }
            n.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)
        }
        return ok
    }

    /** Вставить в позицию курсора, с пробелом и заглавной буквой там, где они нужны. Возвращает текст ошибки или null. */
    fun insert(raw: String, enter: Boolean): String? {
        val n = focused() ?: return NO_FIELD
        val cur = currentText(n)
        var s = n.textSelectionStart
        var e = n.textSelectionEnd
        if (s < 0 || s > cur.length) s = cur.length
        if (e < s || e > cur.length) e = s
        var ins = raw
        val before = cur.substring(0, s)
        if (before.isNotEmpty() && !before.last().isWhitespace() && ins.isNotEmpty() && ins.first().isLetterOrDigit()) ins = " $ins"
        val trimmed = before.trimEnd()
        if ((trimmed.isEmpty() || trimmed.last() in ".!?") && ins.trimStart().isNotEmpty()) {
            val i = ins.indexOfFirst { !it.isWhitespace() }
            if (i >= 0) ins = ins.substring(0, i) + ins[i].uppercaseChar() + ins.substring(i + 1)
        }
        val result = before + ins + cur.substring(e)
        undoText = cur
        val ok = setText(n, result, s + ins.length) || paste(n, ins)
        if (!ok) return tr2("Поле не принимает текст", "Поле не приймає текст", "The field does not accept text")
        if (enter) enter()
        return null
    }

    /** Полная замена текста поля (зеркало клавиатуры тач-панели). */
    fun set(text: String, selStart: Int, selEnd: Int): String? {
        val n = focused() ?: return NO_FIELD
        if (currentText(n) == text) {
            val sel = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, selStart.coerceIn(0, text.length))
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, selEnd.coerceIn(0, text.length))
            }
            n.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)
            return null
        }
        return if (setText(n, text, selStart, selEnd)) null else tr2("Поле не принимает текст", "Поле не приймає текст", "The field does not accept text")
    }

    /** Стереть символ (word=false) или слово перед курсором. */
    fun delete(word: Boolean): String? {
        val n = focused() ?: return NO_FIELD
        val cur = currentText(n)
        var s = n.textSelectionStart
        var e = n.textSelectionEnd
        if (s < 0 || s > cur.length) s = cur.length
        if (e < s || e > cur.length) e = s
        if (s != e) { setText(n, cur.substring(0, s) + cur.substring(e), s); return null }
        if (s == 0) return null
        var from = s - 1
        if (word) {
            while (from > 0 && cur[from].isWhitespace()) from--
            while (from > 0 && !cur[from - 1].isWhitespace()) from--
        }
        undoText = cur
        setText(n, cur.substring(0, from) + cur.substring(s), from)
        return null
    }

    fun undo(): String? {
        val t = undoText ?: return null
        val n = focused() ?: return NO_FIELD
        undoText = null
        setText(n, t, t.length)
        return null
    }

    /** Enter / «Отправить» в поле ввода (Android 11+). */
    fun enter(): String? {
        if (Build.VERSION.SDK_INT < 30) return tr2("Enter доступен на Android 11+", "Enter доступний на Android 11+", "Enter needs Android 11+")
        val n = focused() ?: return NO_FIELD
        val ok = n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        return if (ok) null else tr2("Поле не поддерживает Enter", "Поле не підтримує Enter", "The field has no Enter action")
    }

    private fun paste(n: AccessibilityNodeInfo, text: String): Boolean = try {
        val cm = svc.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("TouchBridge", text))
        n.performAction(AccessibilityNodeInfo.ACTION_PASTE)
    } catch (_: Exception) { false }

    companion object {
        val NO_FIELD: String get() = tr2(
            "Нет активного поля ввода — дважды тапните по полю",
            "Немає активного поля — двічі тапніть по полю",
            "No active text field — double-tap a field first",
        )

        private fun tr2(ru: String, uk: String, en: String) = ua.touchbridge.core.tr(ru, uk, en)
    }
}
