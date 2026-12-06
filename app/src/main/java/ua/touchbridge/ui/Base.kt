package ua.touchbridge.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import ua.touchbridge.BuildConfig
import ua.touchbridge.core.L
import ua.touchbridge.core.Prefs
import ua.touchbridge.core.tr
import ua.touchbridge.ui.Ui.add
import ua.touchbridge.update.Updater

/** Общее для экранов приложения: тёмная тема, язык, плашка обновления. */
abstract class Base : Activity() {
    lateinit var prefs: Prefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        L.apply(prefs.uiLang)
        createdLang = L.lang
        Ui.darkBars(this)
        Ui.insets(this)
        val last = prefs.lastRunVersion
        if (last != BuildConfig.VERSION_CODE) {
            if (last != 0 && last < BuildConfig.VERSION_CODE) {
                Ui.toast(this, tr("Too-Touch обновлён до версии ", "Too-Touch оновлено до версії ", "Too-Touch updated to ") + BuildConfig.VERSION_NAME)
            }
            prefs.lastRunVersion = BuildConfig.VERSION_CODE
        }
    }

    private var createdLang = ""

    /** Журнал (1.6): какие разрешения спросили и что ответил человек — без этого «не работает» не разобрать. */
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val res = permissions.mapIndexed { i, p ->
            p.substringAfterLast('.') + "=" + (if (grantResults.getOrNull(i) == android.content.pm.PackageManager.PERMISSION_GRANTED) "yes"
                else if (shouldShowRequestPermissionRationale(p)) "no" else "no_forever")
        }.joinToString(" ")
        ua.touchbridge.core.Events.log("perm", "result", "screen" to javaClass.simpleName, "code" to requestCode, "answers" to res)
    }

    override fun onResume() {
        super.onResume()
        if (createdLang.isNotEmpty() && createdLang != L.lang) { createdLang = L.lang; recreate() }
    }

    /** Плашка «Доступна новая версия» — проверка раз в 6 часов при открытии экрана. */
    fun updateBanner(): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = Ui.rounded(C.CARD2, 24f, this@Base)
            setPadding(dpi(16f), dpi(12f), dpi(16f), dpi(12f))
        }
        fun show(info: Updater.Info) {
            box.removeAllViews()
            box.visibility = View.VISIBLE
            box.addView(Ui.row(this, "download",
                tr("Доступна версия ", "Доступна версія ", "Version available: ") + info.name,
                tr("Нажмите, чтобы обновить. Настройки сохранятся", "Натисніть, щоб оновити. Налаштування збережуться", "Tap to update. Settings are kept")) {
                startUpdate(info, box)
            })
            // что нового — прямо в плашке (раньше было видно только в настройках)
            if (info.notes.isNotBlank()) box.addView(Ui.caption(this, info.notes.trim()).apply {
                maxLines = 6
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dpi(4f), 0, dpi(4f), dpi(4f))
            })
        }
        // автообновление включено — новая версия тихо скачивается заранее, а ставится, когда приложением
        // не пользуются (пульт свернули, к экрану никто не подключён) или по нажатию на плашку
        fun found(info: Updater.Info) {
            if (isFinishing) return
            show(info)
            if (prefs.autoUpdate && !Updater.busy) Updater.prefetch(this)
        }
        Updater.known(this)?.let { found(it) }
        if (Updater.due(this)) Updater.check(this) { if (it != null) found(it) }
        return box
    }

    fun startUpdate(info: Updater.Info, box: LinearLayout?) {
        if (box != null) {
            box.removeAllViews()
            val label = Ui.text(this, tr("Скачиваю обновление…", "Завантажую оновлення…", "Downloading update…"), 14f)
            val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; isIndeterminate = true }
            box.add(label)
            box.add(bar, 8f)
            Updater.downloadAndInstall(this, info, { p ->
                if (p >= 0) { bar.isIndeterminate = false; bar.progress = p }
            }) { err ->
                label.text = err ?: tr("Подтвердите установку в окне системы", "Підтвердіть встановлення у вікні системи", "Confirm the installation in the system dialog")
                bar.visibility = View.GONE
            }
        } else {
            Updater.downloadAndInstall(this, info, {}) { err -> if (err != null) Ui.toast(this, err) }
        }
    }

    fun openUrl(u: String) { try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) } catch (_: Exception) {} }

    fun repoUrl(): String = "https://github.com/" + BuildConfig.UPDATE_REPO.ifEmpty { "postsich-beep/touchbridge" }

    fun info(title: String, body: String) {
        AlertDialog.Builder(this, ua.touchbridge.R.style.Theme_TB_Dialog)
            // эмодзи в подсказках (☀ 👁 ⟳ …) — линейными значками приложения
            .setTitle(title).setMessage(Ui.iconize(this, body, C.TEXT, dp(16f))).setPositiveButton("OK", null).show()
    }

    /**
     * «Отправить журнал» (1.6): файл JSON со всем, что происходило, — его присылают разработчику,
     * чтобы не объяснять словами, что не работает.
     */
    fun logRow(sub: String? = tr("Если что-то не работает — пришлите этот файл разработчику",
        "Якщо щось не працює — надішліть цей файл розробнику", "If something doesn't work, send this file to the developer")): LinearLayout =
        Ui.row(this, "send", tr("Отправить журнал", "Надіслати журнал", "Send log"), sub, Ui.icon(this, "chevron", 20f, C.DIM)) {
            ua.touchbridge.core.Events.share(this)
        }

    /** Подпись внизу экранов: версия и ссылка на исходники. */
    fun footer(): TextView {
        // в сборке для Play — только версия, без ссылки на GitHub (там отдельная версия с самообновлением)
        val play = BuildConfig.STORE == "play"
        return Ui.text(this, "Too-Touch " + BuildConfig.VERSION_NAME + (if (play) "" else " · GitHub"), 12f, C.FAINT).apply {
            gravity = Gravity.CENTER
            setPadding(0, dpi(20f), 0, dpi(8f))
            // это ссылка: цель нажатия не меньше 48 dp
            minHeight = dpi(48f)
            if (!play) setOnClickListener { openUrl(repoUrl()) }
        }
    }

    /** Заголовок раздела: обычным регистром, без разрядки (система стиля 1.5 — без КАПСА, один голос). */
    fun sectionTitle(s: String): TextView = Ui.text(this, s, 13f, C.DIM, Ui.bold).apply {
        setPadding(dpi(4f), dpi(24f), 0, dpi(8f))
    }
}
