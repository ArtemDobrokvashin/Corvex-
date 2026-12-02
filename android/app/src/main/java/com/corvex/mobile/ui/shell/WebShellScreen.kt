package com.corvex.mobile.ui.shell

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.corvex.mobile.R
import com.corvex.mobile.ui.theme.CorvexColors

/**
 * Экран веб-клиента внутри приложения.
 *
 * <p>Зачем. Веб-версия уже содержит всё, что нужно человеку на телефоне:
 * адаптивную вёрстку, нижнюю навигацию, чтение и отправку писем, чат,
 * календарь. Нативный Compose повторяет это второй раз и отстаёт. Поэтому
 * оболочка показывает тот же интерфейс, а нативным остаётся только то, чего
 * браузер не умеет (см. docs/MOBILE-HYBRID.md).</p>
 *
 * <p>Где живёт сессия. В WebView, обычным cookie-механизмом:
 * {@code /api/v1/auth/login} ставит HttpOnly refresh-cookie
 * {@code corvex_refresh}, дальше access-токен восстанавливается после
 * перезапуска через {@code /api/v1/auth/refresh} — ровно так же, как в
 * браузере. Никакой передачи токена из Keystore в JavaScript нет и не
 * должно быть.</p>
 *
 * <p>Почему это не «просто WebView». Для встроенного клиента нет разницы с
 * браузером только при трёх условиях, и все три выполнены ниже:</p>
 * <ul>
 *   <li>включён JS — иначе не работает сам веб-клиент; включаем осознанно,
 *       при этом файлы и {@code content://} запрещены;</li>
 *   <li>работают cookie с {@code SameSite=Strict} — нужен
 *       {@link CookieManager}, иначе refresh молча не сработает и человек
 *       будет входить заново каждый запуск;</li>
 *   <li>внешние ссылки не открываются внутри — {@code http(s)} не нашего
 *       хоста уходят в системный браузер, {@code mailto:}/{@code tel:} — в
 *       свои приложения.</li>
 * </ul>
 *
 * @param serverUrl адрес сервера Corvex, например
 *                  {@code https://mail.company.local}
 * @param onLogout  веб разлогинился — оболочка должна стереть локальную сессию
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebShellScreen(
    serverUrl: String,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val currentLogout by rememberUpdatedState(onLogout)

    // Кнопка «назад» на телефоне должна ходить по истории веба, а не сразу
    // закрывать приложение: после «Чаты → Комната» ожидание — вернуться в чаты.
    var canGoBack by rememberSaveable { mutableStateOf(false) }

    // Полоса загрузки — единственный нативный элемент на экране. Без неё при
    // холодном старте человек видит белый экран и не знает, идёт загрузка или
    // сервер недоступен.
    var loading by rememberSaveable { mutableStateOf(true) }
    var failed by rememberSaveable { mutableStateOf(false) }

    val startUrl = remember(serverUrl) { serverUrl.trimEnd('/') + "/mail" }
    val host = remember(serverUrl) { Uri.parse(serverUrl).host ?: serverUrl }

    val webView = remember {
        WebView(context).apply {
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                // Файлы и content:// приложению не нужны: веб-клиент не
                // открывает локальные файлы, а вложения грузит по HTTP.
                allowFileAccess = false
                allowContentAccess = false
                // Вид один к одному с браузером: иначе веб решит, что перед
                // ним десктоп, и покажет боковое меню вместо нижней навигации.
                useWideViewPort = true
                loadWithOverviewMode = true
                mediaPlaybackRequiresUserGesture = true
            }
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(android.graphics.Color.WHITE)
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)

            addJavascriptInterface(
                WebShellBridge(onLogout = { currentLogout() }, onReady = { loading = false }),
                WebShellScript.JS_INTERFACE_NAME
            )

            webViewClient = object : WebViewClient() {

                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest
                ): Boolean {
                    // Свой хост — грузим внутри: это и есть приложение.
                    if (request.url.host == host) {
                        return false
                    }
                    // Всё остальное — наружу. Открыть внешнюю страницу в этой
                    // WebView значило бы пустить её к тем же cookie.
                    openOutside(context, request.url.toString())
                    return true
                }

                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                    loading = true
                    failed = false
                    canGoBack = view.canGoBack()
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    canGoBack = view.canGoBack()
                    // Мост внедряем и здесь, и в doUpdateVisitedHistory: часть
                    // переходов внутри SPA не создаёт новую навигацию, а
                    // `load` уже отработал до внедрения.
                    view.evaluateJavascript(WebShellScript.HOOK, null)
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: WebResourceError
                ) {
                    // Ошибка по главному документу — показываем текст, а не
                    // пустую страницу. Ошибки ресурсов (картинка, шрифт) не
                    // должны выглядеть как «сервер недоступен».
                    if (request.isForMainFrame) {
                        loading = false
                        failed = true
                    }
                }

                /** Возврат по истории SPA: `pushState` не вызывает onPageStarted. */
                override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                    canGoBack = view.canGoBack()
                    view.evaluateJavascript(WebShellScript.HOOK, null)
                }
            }
        }
    }

    // Загружаем один раз: при повороте экрана WebView переиспользуется, и
    // повторный loadUrl сбросил бы введённое письмо.
    LaunchedEffect(webView) {
        if (webView.url == null) {
            webView.loadUrl(startUrl)
        }
    }

    DisposableEffect(webView) {
        onDispose {
            // Без destroy() WebView течёт: он держит Activity и продолжает
            // грузить страницы после закрытия.
            webView.loadUrl("about:blank")
            webView.removeAllViews()
            webView.destroy()
        }
    }

    BackHandler(enabled = canGoBack) {
        webView.goBack()
    }

    Box(modifier = modifier.fillMaxSize()) {
        AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize())

        if (loading) {
            LinearProgressIndicator(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth(),
                color = CorvexColors.Accent,
                trackColor = CorvexColors.AccentSoft
            )
        }

        if (failed) {
            Text(
                // Строки в ресурсах, а не в коде: приложение локализуется
                // через values-*, а проверяет их test_android_resources.
                text = stringResource(R.string.shell_server_unavailable, serverUrl) +
                    "\n" + stringResource(R.string.shell_server_unavailable_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = CorvexColors.Ink,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp)
            )
        }
    }
}

/** Открыть адрес в системном обработчике. */
private fun openOutside(context: android.content.Context, url: String) {
    try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (e: ActivityNotFoundException) {
        // Нет приложения для mailto:/tel: — оставляем нажатие без действия,
        // но не роняем WebView и не уводим человека на пустой экран.
    }
}
