package ua.touchbridge.screen

import android.content.Context
import android.content.Intent
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import java.io.ByteArrayOutputStream

/** Приложения на экране: список для тач-панели, значки, запуск по имени («открой тикток»). */
class AppCatalog(private val ctx: Context) {
    class App(val pkg: String, val label: String)

    fun list(): List<App> {
        val pm = ctx.packageManager
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val res: List<ResolveInfo> = try { pm.queryIntentActivities(i, 0) } catch (_: Exception) { emptyList() }
        return res.asSequence()
            .filter { it.activityInfo.packageName != ctx.packageName }
            .map { App(it.activityInfo.packageName, it.loadLabel(pm)?.toString() ?: it.activityInfo.packageName) }
            .distinctBy { it.pkg }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    fun iconPng(pkg: String, sizePx: Int = 72): ByteArray? = try {
        val d = ctx.packageManager.getApplicationIcon(pkg)
        val b = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        d.setBounds(0, 0, sizePx, sizePx)
        d.draw(c)
        val out = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.PNG, 100, out)
        b.recycle()
        out.toByteArray()
    } catch (_: Exception) { null }

    fun launch(pkg: String): Boolean {
        return try {
            val i = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            ctx.startActivity(i)
            true
        } catch (_: Exception) { false }
    }

    /** Лучшее совпадение по названию: учитываем латиницу/кириллицу («тикток» = «TikTok»). */
    fun find(name: String): App? {
        val q = query(name)
        if (q.isEmpty()) return null
        val apps = list()
        var best: App? = null
        var bestScore = 0
        for (a in apps) {
            val score = score(norm(a.label), q)
            if (score > bestScore) { bestScore = score; best = a }
        }
        return best
    }

    companion object {
        /** Как часто называют приложения вслух — когда транслитерация не дотягивает («ватсап» ≠ «WhatsApp»). */
        private val spoken: Map<String, String> by lazy { mapOf(
            "ватсап" to "whatsapp", "вотсап" to "whatsapp", "вацап" to "whatsapp", "фейсбук" to "facebook",
            "джимейл" to "gmail", "гмейл" to "gmail", "ютуб" to "youtube", "ютьюб" to "youtube", "телега" to "telegram",
            "инста" to "instagram", "инстаграм" to "instagram", "інстаграм" to "instagram", "хром" to "chrome",
            "гугл хром" to "chrome", "вайбер" to "viber", "нетфликс" to "netflix", "спотифай" to "spotify",
            "гугл карты" to "maps", "карты" to "maps", "мапи" to "maps", "ютуб музыка" to "youtube music",
        ).mapKeys { norm(it.key) } }

        /** Запрос → строка для сравнения (с учётом привычных названий вслух). */
        fun query(name: String): String { val q = norm(name); return spoken[q]?.let { norm(it) } ?: q }

        /** Насколько название подходит к запросу (0 — не подходит). */
        fun score(l: String, q: String): Int = when {
            l == q -> 100
            l.startsWith(q) -> 80
            l.contains(q) -> 60
            q.contains(l) && l.length >= 3 -> 50
            else -> {
                val d = distance(l, q)
                if (d <= maxOf(1, q.length / 4)) 40 - d else 0
            }
        }

        private val translit = mapOf(
            'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'ґ' to "g", 'д' to "d", 'е' to "e", 'є' to "e", 'ё' to "e",
            'ж' to "zh", 'з' to "z", 'и' to "i", 'і' to "i", 'ї' to "i", 'й' to "i", 'к' to "k", 'л' to "l", 'м' to "m",
            'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u", 'ф' to "f", 'х' to "h",
            'ц' to "c", 'ч' to "ch", 'ш' to "sh", 'щ' to "sh", 'ъ' to "", 'ы' to "y", 'ь' to "", 'э' to "e", 'ю' to "u",
            'я' to "ya",
        )

        /** Нижний регистр, только буквы и цифры, кириллица → латиница; «ph/w/x» сводим к звучанию. */
        fun norm(s: String): String {
            val sb = StringBuilder()
            for (ch in s.lowercase()) {
                when {
                    translit.containsKey(ch) -> sb.append(translit[ch])
                    ch.isLetterOrDigit() -> sb.append(ch)
                }
            }
            return sb.toString().replace("ph", "f").replace("w", "v").replace("x", "ks").replace("ck", "k")
                .replace("c", "k").replace("q", "k").replace("y", "i").replace("j", "i")
        }

        fun distance(a: String, b: String): Int {
            val dp = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                var prev = dp[0]
                dp[0] = i
                for (j in 1..b.length) {
                    val tmp = dp[j]
                    dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                    prev = tmp
                }
            }
            return dp[b.length]
        }
    }
}
