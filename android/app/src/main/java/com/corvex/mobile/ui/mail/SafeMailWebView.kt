package com.corvex.mobile.ui.mail

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp

/**
 * Показ HTML-письма в WebView, запертом в песочницу.
 *
 * Почему WebView, а не свой рендер. Письма свёрстаны таблицами, а
 * `HtmlCompat` (и любой самодельный разбор) уплощает их в текст: колонки
 * теряются, картинки сбиваются в столбец, размеры не соблюдаются. Мы трижды
 * переписывали рендер и трижды получали новую ошибку — это борьба с движком
 * вёрстки на его же поле. WebView — тот же движок, что у отправителя, так что
 * письмо выглядит задуманным образом.
 *
 * Почему это не опасно. Именно настройки ниже превращают WebView из браузера
 * в «просмотрщик картинки»:
 *
 *  - JavaScript выключен — единственный вектор, который делал WebView
 *    опасным, недоступен;
 *  - файлы и `content://` недоступны, куки отклоняются;
 *  - сеть заблокирована, пока человек не разрешил картинки: загрузка
 *    картинки сообщает отправителю, что письмо открыли;
 *  - переход по ссылке не происходит внутри — только наружу, в браузер;
 *  - `baseUrl = null`, поэтому письмо не может обратиться к файлам
 *    приложения по относительному пути.
 *
 * Это ровно та схема, что использует Thunderbird for Android (Apache-2.0).
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SafeMailWebView(
    html: String,
    imagesAllowed: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val document = remember(html, imagesAllowed) { MailHtml.prepareForWeb(html, imagesAllowed) }

    // Высота подгоняется под содержимое: WebView внутри Compose не умеет
    // расти сам, и без этого письмо обрезалось бы по первому экрану.
    var contentHeight by remember { mutableIntStateOf(0) }

    AndroidView(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (contentHeight > 0) Modifier.height(with(density) { contentHeight.toDp() })
                else Modifier.heightIn(min = 120.dp)
            ),
        factory = { ctx ->
            WebView(ctx).apply {
                setBackgroundColor(Color.TRANSPARENT)

                settings.apply {
                    // Щипок и двойной тап увеличивают письмо. Часть рассылок
                    // не адаптирована под телефон: там фиксированная ширина
                    // 600-700 px, и без зума человек видел обрезанные строки,
                    // которые не мог ни прочитать, ни приблизить.
                    supportZoom()
                    builtInZoomControls = true
                    // Плюс/минус поверх письма не нужны: масштаб меняется
                    // пальцами, а кнопки закрывали текст.
                    displayZoomControls = false
                    setSupportZoom(true)

                    javaScriptEnabled = false
                    javaScriptCanOpenWindowsAutomatically = false
                    allowFileAccess = false
                    allowContentAccess = false
                    setSupportMultipleWindows(false)
                    domStorageEnabled = false
                    databaseEnabled = false
                    setGeolocationEnabled(false)
                    loadWithOverviewMode = false
                    useWideViewPort = true
                    // Картинки не грузятся, пока человек не нажал кнопку.
                    // Заодно это отключает и остальную сеть: письмо не
                    // оставляет следов у отправителя.
                    blockNetworkLoads = !imagesAllowed
                    blockNetworkImage = !imagesAllowed
                }

                // Куки не нужны вовсе: письмо — не сессия.
                CookieManager.getInstance().setAcceptCookie(false)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)

                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView,
                        request: WebResourceRequest
                    ): Boolean {
                        // Внутри WebView не переходим никогда: письмо — это
                        // документ, а не сайт. Ссылка открывается снаружи,
                        // где человек видит адрес.
                        openExternally(request.url)
                        return true
                    }

                    override fun onPageFinished(view: WebView, url: String?) {
                        // Высота содержимого в CSS-пикселях; умножаем на
                        // плотность внутри Compose при переводе в dp.
                        view.evaluateJavascript(
                            "(function(){var h=document.body?document.body.scrollHeight:0;" +
                                "h=Math.max(h, document.documentElement?document.documentElement.scrollHeight:0);" +
                                "return h;})()"
                        ) { value ->
                            val height = value?.toFloatOrNull()?.toInt() ?: 0
                            if (height > 0) contentHeight = height
                        }
                    }
                }

                loadDataWithBaseURL(
                    // null, а не file:///android_asset/: иначе письмо получает
                    // доступ к ресурсам приложения.
                    null,
                    document,
                    "text/html",
                    "utf-8",
                    null
                )
            }
        },
        update = { view ->
            // Разрешение картинок меняется по нажатию — перезагружаем с
            // новыми правилами. Сравнивать документ незачем: он собирается
            // заново только при изменении html или разрешения.
            if (view.tag != document) {
                view.tag = document
                view.settings.blockNetworkLoads = !imagesAllowed
                view.settings.blockNetworkImage = !imagesAllowed
                view.loadDataWithBaseURL(null, document, "text/html", "utf-8", null)
            }
        }
    )
}

/** Открыть ссылку в браузере. Ошибку глушим: кривой URL не повод падать. */
private fun WebView.openExternally(uri: Uri) {
    val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        // Браузера нет или схема не поддерживается — молча.
    }
}
