package com.corvex.mobile.ui.shell

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.print.PrintManager
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Печать документа из веб-клиента.
 *
 * <p>Зачем это нужно. Веб печатает письмо и вложения через
 * `printHtmlDocument` (`frontend/src/features/print/printing.ts`): собирает
 * отдельный HTML-документ, кладёт его в невидимый iframe и зовёт `print()`
 * у окна фрейма. В браузере это открывает системный диалог печати. В WebView
 * `window.print()` не реализован вовсе — вызов молча ничего не делает,
 * поэтому кнопка «Печать» не работала, а ошибки не было.</p>
 *
 * <p>Почему нельзя просто напечатать текущую страницу
 * (`WebView.createPrintDocumentAdapter()` на основном WebView). Тогда на
 * бумагу уедет весь интерфейс: сайдбар, кнопки, панель навигации и то, что
 * случайно попало в видимую область. Веб уже умеет собирать правильный
 * документ — надо лишь доставить его до печати.</p>
 *
 * <p>Поэтому: страница отдаёт HTML, приложение печатает его из отдельного,
 * невидимого WebView. В этом WebView выключен JavaScript и запрещены сетевые
 * загрузки: печатать чужой код или тянуть картинки из трекеров при печати
 * письма мы не собираемся.</p>
 */
object ShellPrint {

    /**
     * Предел на документ.
     *
     * <p>5 МиБ — это несколько тысяч страниц текста. Письмо с таким HTML —
     * уже аномалия, а передача его строкой через мост означает две копии в
     * памяти (JS и Java). Ограничение защищает от зависания на мусорных
     * данных, а не от обычной печати.</p>
     */
    const val MAX_HTML_CHARS: Int = 5 * 1024 * 1024

    /**
     * WebView, который сейчас печатается.
     *
     * <p>Держим ссылку намеренно: `PrintManager` читает документ
     * асинхронно, уже после того как `print()` вернул управление. Уничтожить
     * WebView сразу — значит начать печать пустого документа. Освобождается
     * при следующей печати или в {@link #dispose()} из `onDestroy`.</p>
     */
    @Volatile
    private var activeWebView: WebView? = null

    /**
     * Напечатать HTML-документ.
     *
     * @param jobName имя задания в системном диалоге печати (тема письма)
     * @return `true`, если печать запущена; `false` — запустить не удалось
     */
    fun printHtml(
        activity: Activity,
        html: String,
        jobName: String?,
        onFailed: (String) -> Unit = {}
    ): Boolean {
        if (html.isBlank()) {
            onFailed("пустой документ")
            return false
        }
        if (html.length > MAX_HTML_CHARS) {
            onFailed("документ слишком большой для печати")
            return false
        }
        val manager = activity.getSystemService(Context.PRINT_SERVICE) as? PrintManager
        if (manager == null) {
            // Бывает на урезанных сборках без сервиса печати.
            onFailed("печать недоступна на этом устройстве")
            return false
        }

        // Вызов приходит из потока WebView (@JavascriptInterface), а создавать
        // WebView и показывать системный диалог можно только на UI-потоке.
        activity.runOnUiThread {
            try {
                startPrint(activity, manager, html, sanitizeJobName(jobName), onFailed)
            } catch (e: Exception) {
                onFailed("не удалось открыть печать")
            }
        }
        return true
    }

    private fun startPrint(
        activity: Activity,
        manager: PrintManager,
        html: String,
        jobName: String,
        onFailed: (String) -> Unit
    ) {
        // Предыдущий документ больше не нужен: освобождаем до создания нового,
        // иначе каждый вызов печати оставлял бы в памяти ещё один WebView.
        dispose()

        lateinit var view: WebView
        view = WebView(activity).apply {
            settings.apply {
                javaScriptEnabled = false
                // Печать не повод ходить в сеть: картинки в письме уже
                // встроены в HTML, а внешние запросы при печати — это трекеры.
                blockNetworkLoads = true
                allowFileAccess = false
                allowContentAccess = false
                loadsImagesAutomatically = true
            }
            setBackgroundColor(Color.WHITE)
        }

        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(webView: WebView, url: String?) {
                activeWebView = webView
                try {
                    manager.print(
                        jobName,
                        webView.createPrintDocumentAdapter(jobName),
                        null
                    )
                } catch (e: Exception) {
                    dispose()
                    onFailed("не удалось открыть печать")
                }
            }
        }

        // baseUrl = null: документ не должен считаться частью нашего сайта и
        // получать доступ к его cookie.
        view.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
    }

    /**
     * Имя задания печати.
     *
     * <p>Пустое имя система не примет, а очень длинное обрежет сама — и
     * сделает это посередине темы письма, поэтому обрезаем заранее.
     * Управляющие символы убираем: они приходят из темы письма, то есть
     * снаружи.</p>
     */
    fun sanitizeJobName(raw: String?): String {
        val clean = (raw ?: "")
            .filter { it.isLetterOrDigit() || it in " ._-()@+,!?:;" }
            .trim()
        return when {
            clean.isEmpty() -> "Corvex"
            clean.length > 80 -> clean.take(80)
            else -> clean
        }
    }

    /**
     * Освободить WebView печати.
     *
     * <p>Вызывается из `MainActivity.onDestroy`: если экран закрыли во время
     * печати, WebView иначе держал бы Activity.</p>
     */
    fun dispose() {
        val view = activeWebView ?: return
        activeWebView = null
        // destroy() только на UI-потоке, как требует WebView.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            android.os.Handler(android.os.Looper.getMainLooper()).post { runCatching { view.destroy() } }
        } else {
            runCatching { view.destroy() }
        }
    }
}
