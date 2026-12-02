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

    /** Страница отрисовалась: полосу загрузки можно убрать. */
    @JavascriptInterface
    fun ready() {
        onReady()
    }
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
 */
object WebShellScript {

    const val JS_INTERFACE_NAME = "CorvexShell"

    /** Срабатывает один раз на документ; безопасен при повторном внедрении. */
    val HOOK: String = """
        (function () {
          if (window.__corvexShellHooked) { return; }
          window.__corvexShellHooked = true;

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

          if (document.readyState === 'complete') { tell('ready'); }
          else { window.addEventListener('load', function () { tell('ready'); }); }
        })();
    """.trimIndent()
}
