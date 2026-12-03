package com.corvex.mobile.ui.shell

import android.webkit.JavascriptInterface

/**
 * Мост «веб-приложение → нативная оболочка».
 *
 * <p>Веб-версия не знает, что её показывают в приложении, и не должна знать:
 * иначе каждая правка фронтенда проверялась бы ещё и на Android. Поэтому мост
 * односторонний и узкий — веб может только <b>сообщить о факте</b>:</p>
 *
 * <ul>
 *   <li>{@code logout()} — человек нажал «Выйти» в вебе, надо стереть токен из
 *       Keystore, иначе следующий запуск откроет сессию, которой уже нет;</li>
 *   <li>{@code ready()} — страница загрузилась, можно убрать полосу загрузки.</li>
 * </ul>
 *
 * <p>Никаких «дай токен», «выполни запрос», «прочитай файл» здесь нет
 * намеренно: страница приходит с сервера, и широкий мост означал бы, что
 * компрометация веба даёт доступ к Keystore приложения.</p>
 *
 * <p>Методы, вызываемые из JavaScript, обязаны быть помечены
 * {@link JavascriptInterface} — без аннотации WebView их не видит.</p>
 */
class WebShellBridge(
    private val onLogout: () -> Unit,
    private val onReady: () -> Unit
) {

    /** Веб разлогинился (или refresh-cookie истекла) — чистим локальную сессию. */
    @JavascriptInterface
    fun logout() {
        onLogout()
    }

    /**
     * Первый кадр приложения отрисован.
     *
     * <p>Вызывается дважды: по событию `load` и из MutationObserver на
     * `#root` (см. {@link WebShellScript}). `onReady` поэтому идемпотентен —
     * просто снимает полосу загрузки.</p>
     */
    @JavascriptInterface
    fun ready() {
        onReady()
    }
}

/**
 * Мост скачивания: веб отдаёт файл кусками, приложение пишет его в «Загрузки».
 *
 * <p>Почему кусками, а не одной строкой base64. Файл до 26 МиБ в base64 — это
 * ~35 МиБ текста в одном вызове через JNI: WebView держит его в памяти дважды
 * (строка JS + строка Java) и на телефоне с 3 ГБ это уже заметный риск. Кусок
 * по 512 КиБ даёт пик памяти около 1 МиБ на копию.</p>
 *
 * <p>Почему base64 вообще. `@JavascriptInterface` принимает только примитивы и
 * строки; передачи массива байт нет. Base64 — единственный штатный способ.</p>
 *
 * <p>Один экземпляр на одну загрузку: при старте нового {@code begin} буфер
 * сбрасывается, а недописанная загрузка не превращается в битый файл.</p>
 */
class ShellDownloadBridge(
    private val save: (PendingFile) -> Unit,
    private val onFailed: (reason: String) -> Unit,
    /**
     * Декодер base64. Параметром, а не напрямую: `android.util.Base64` в JVM
     * тестах — заглушка, которая бросает `Stub!`, и без подмены склейку
     * кусков нельзя проверить ничем, кроме эмулятора.
     */
    private val decode: (String) -> ByteArray = {
        android.util.Base64.decode(it, android.util.Base64.DEFAULT)
    },
    /** Предел в байтах; параметр нужен тестам, чтобы не гонять 27 МиБ. */
    private val maxBytes: Int = ShellDownloads.MAX_BYTES,
    /**
     * Серверный адрес: качаем системным менеджером, а не через мост.
     * Аргументы — адрес и имя файла.
     */
    private val onDownloadUrl: (String, String) -> Unit = { _, _ -> },
    /** Действие, которое в WebView не поддержать. */
    private val onUnsupported: (String) -> Unit = {},
    /**
     * Печать документа: HTML и имя задания.
     *
     * <p>Печать живёт в этом же мосте, а не в отдельном интерфейсе: у
     * `@JavascriptInterface` на каждый WebView приходятся накладные расходы,
     * а имя `CorvexDownload` не описывает печать. Со стороны веба это
     * отдельный вызов, а не отдельный объект — так проще не разойтись в
     * именах.</p>
     */
    private val onPrint: (String, String?) -> Unit = { _, _ -> }
) {

    private var name: String = "file"
    private var mime: String = "application/octet-stream"
    private val buffer = java.io.ByteArrayOutputStream()

    /**
     * Загрузка уже отвергнута (превышен предел или битые данные).
     *
     * <p>Без этого флага отказ ничего не останавливал: буфер сбрасывался, а
     * следующие куски принимались заново, и `finish()` записывал файл,
     * начатый с середины. То есть человек получал не ошибку, а битый файл —
     * хуже, чем отказ.</p>
     */
    private var rejected: Boolean = false

    /** Начать новую загрузку; недописанная предыдущая молча сбрасывается. */
    @Synchronized
    @JavascriptInterface
    fun begin(fileName: String?, mimeType: String?) {
        name = ShellDownloads.sanitizeFileName(fileName)
        mime = mimeType ?: "application/octet-stream"
        buffer.reset()
        rejected = false
    }

    /**
     * Очередной кусок base64.
     *
     * <p>Исключение наружу не бросаем: оно не доходит до JS и выглядит как
     * «загрузка зависла». Вместо этого сбрасываем буфер и сообщаем причину.</p>
     */
    @Synchronized
    @JavascriptInterface
    fun chunk(base64: String?) {
        if (base64.isNullOrEmpty()) {
            return
        }
        // После отказа загрузка мертва до следующего begin: иначе куски
        // склеятся заново с середины файла.
        if (rejected) {
            return
        }
        if (buffer.size() + ShellDownloads.byteLengthOfBase64(base64) > maxBytes) {
            reject(limitMessage())
            return
        }
        try {
            buffer.write(decode(base64))
        } catch (e: IllegalArgumentException) {
            reject("повреждённые данные файла")
        }
    }

    /** Отказ: буфер выброшен, дальнейшие куски игнорируются. */
    private fun reject(reason: String) {
        buffer.reset()
        rejected = true
        onFailed(reason)
    }

    /** Предел в человеческом виде: для тестового предела «0 МиБ» бессмысленно. */
    private fun limitMessage(): String =
        if (maxBytes >= 1024 * 1024) "файл больше ${maxBytes / (1024 * 1024)} МиБ"
        else "файл больше ${maxBytes / 1024} КБ (${maxBytes} байт)"

    /** Записать накопленное. Вызывается один раз на загрузку. */
    @Synchronized
    @JavascriptInterface
    fun finish() {
        // Причина отказа уже сообщена — второй раз не повторяем.
        if (rejected) {
            buffer.reset()
            return
        }
        // toByteArray() копирует буфер, поэтому сброс безопасен. Первая
        // копия неизбежна: байты надо отдать наружу.
        val bytes = buffer.toByteArray()
        buffer.reset()
        if (bytes.isEmpty()) {
            onFailed("пустой файл")
            return
        }
        save(PendingFile(name, mime, bytes))
    }

    /**
     * Скачивание по `http(s)`-ссылке.
     *
     * <p>Через мост такие файлы гонять незачем: менеджер загрузок качает в
     * фоне, не занимая память приложения, и показывает уведомление. Сессия
     * веб-клиента живёт в cookie WebView, их и передаём.</p>
     */
    @JavascriptInterface
    fun downloadUrl(url: String?, fileName: String?) {
        if (url.isNullOrBlank()) {
            return
        }
        onDownloadUrl.invoke(url, ShellDownloads.sanitizeFileName(fileName))
    }

    /**
     * Действие, которого в WebView нет.
     *
     * <p>Сейчас одно: печать. `window.print()` в WebView не реализован, а
     * веб печатает письмо именно через него. Без этого сообщения кнопка
     * «Печать» молча не работает.</p>
     */
    @JavascriptInterface
    fun unsupported(kind: String?) {
        if (!kind.isNullOrBlank()) {
            onUnsupported(kind)
        }
    }

    /**
     * Печать готового HTML-документа.
     *
     * <p>Веб уже собрал документ без интерфейса (см. `printing.ts`), поэтому
     * здесь только передача: печатать текущую страницу нельзя — на бумагу
     * уедет весь интерфейс приложения.</p>
     */
    @JavascriptInterface
    fun printDocument(html: String?, jobName: String?) {
        if (html.isNullOrBlank()) {
            return
        }
        onPrint.invoke(html, jobName)
    }

    /** Отмена со стороны страницы (например, сеть отвалилась). */
    @Synchronized
    @JavascriptInterface
    fun failed(reason: String?) {
        buffer.reset()
        onFailed(reason ?: "загрузка не удалась")
    }

    /** Всё, что нужно, чтобы записать файл в «Загрузки». */
    data class PendingFile(val name: String, val mime: String, val bytes: ByteArray)
}

/**
 * Скрипт, который внедряется в каждую страницу веб-клиента.
 *
 * <p>Зачем он вообще нужен. `logout` в вебе — это вызов API и очистка
 * состояния React; о том, что рядом есть Android-оболочка, он не знает.
 * Перехватываем ответ на `/api/v1/auth/logout`: когда он успешен, сообщаем
 * нативной части. Так мост не требует правок во фронтенде.</p>
 *
 * <p>Скрипт идемпотентен (флаг `__corvexShellHooked`): WebView вызывает
 * `onPageStarted` и `onPageFinished` для одного и того же документа, и без
 * флага обработчик навесился бы дважды.</p>
 *
 * <p>Ещё он ставит на `<html>` класс `shell-native-nav`: по нему веб
 * (`AppShell.tsx`, вариант `shell-native-nav:` в `tailwind.config.js`)
 * убирает свою нижнюю панель, чтобы не дублировать нативную. Правка
 * фронтенда здесь вторична и безвредна: в браузере класс не появляется.</p>
 */
object WebShellScript {

    const val JS_INTERFACE_NAME = "CorvexShell"

    /** Срабатывает один раз на документ; безопасен при повторном внедрении. */
    val HOOK: String = """
        (function () {
          if (window.__corvexShellHooked) { return; }
          window.__corvexShellHooked = true;

          // Помечаем документ как «открыт в приложении». Веб по этому классу
          // скрывает свою нижнюю панель: иначе под нативной появляется вторая,
          // и на экране две навигации. В браузере класса нет — сайт не меняется.
          try {
            document.documentElement.classList.add('shell-native-nav');
          } catch (e) { /* очень старый WebView — не повод ломать документ */ }

          function tell(method) {
            try {
              if (window.$JS_INTERFACE_NAME && window.$JS_INTERFACE_NAME[method]) {
                window.$JS_INTERFACE_NAME[method]();
              }
            } catch (e) { /* мост недоступен — приложение продолжит работать */ }
          }

          // Выход: веб зовёт POST /api/v1/auth/logout. Ловим именно успешный
          // ответ, иначе локальная сессия исчезнет при сетевой ошибке, а
          // серверная останется живой.
          var originalFetch = window.fetch;
          if (originalFetch) {
            window.fetch = function (input, init) {
              var url = typeof input === 'string' ? input : (input && input.url) || '';
              var method = ((init && init.method) || (input && input.method) || 'GET').toUpperCase();
              return originalFetch.apply(this, arguments).then(function (response) {
                if (response && response.ok && method === 'POST' && url.indexOf('/api/v1/auth/logout') >= 0) {
                  tell('logout');
                }
                return response;
              });
            };
          }

          // «Страница загрузилась» и «человек видит интерфейс» — разные
          // события. Веб — SPA: load наступает, когда пришёл index.html, а
          // React рисует приложение позже. Полоса загрузки, снятая по load,
          // оставляла пустой экран без единого признака работы.
          var root = document.getElementById('root');
          if (root && window.MutationObserver) {
            var observer = new MutationObserver(function () {
              if (root.childElementCount > 0) { observer.disconnect(); tell('ready'); }
            });
            observer.observe(root, { childList: true });
          }
          if (document.readyState === 'complete') { tell('ready'); }
          else { window.addEventListener('load', function () { tell('ready'); }); }
        })();
    """.trimIndent()
}
