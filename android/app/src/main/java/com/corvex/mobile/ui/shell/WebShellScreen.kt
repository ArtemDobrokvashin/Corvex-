package com.corvex.mobile.ui.shell

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.view.ViewGroup
import android.webkit.ValueCallback
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.corvex.mobile.ui.theme.CorvexDarkColors
import android.widget.Toast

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
    /** Путь раздела веб-клиента: `/mail`, `/chat`, `/calendar`, `/files`, `/admin`. */
    path: String = SHELL_DEFAULT_PATH,
    modifier: Modifier = Modifier,
    /** Выбор файла из «скрепки»; null — экран без Activity (preview). */
    fileChooser: ShellFileChooser? = null,
    /**
     * Refresh-cookie нативного входа. Переносится в WebView до первой
     * загрузки: иначе веб-клиент не знает о сессии и показывает вход.
     */
    sessionCookie: ShellSession.ShellCookie? = null,
    /** Файлы, присланные из другого приложения: `content://`-адреса. */
    sharedFileUris: List<String>? = null,
    /** Файлы приняты страницей — снаружи их можно забыть. */
    onSharedFilesConsumed: () -> Unit = {}
) {
    val context = LocalContext.current
    val currentLogout by rememberUpdatedState(onLogout)
    // Сообщение о скачивании: текст готовим на месте (там, где известен
    // результат), показываем в одном месте — иначе два Toasts подряд
    // перекрывают друг друга.
    var downloadMessage by remember { mutableStateOf<String?>(null) }

    // Присланные извне файлы: пока страница не готова, держим их здесь.
    // Меняется только при новом наборе файлов — ключ remember привязан к нему.
    // Имена спрашиваем у провайдера: `content://media/1234` имени не содержит,
    // и без этого в интерфейсе было бы «файл».
    val pendingShare = remember(sharedFileUris) {
        val uris = sharedFileUris.orEmpty()
        // `displayName` возвращает `String?`: имя спрашивают у провайдера, и
        // он вправе его не отдать. `ShellSharePayload.of` ждёт
        // `List<String>?` — либо все имена, либо ни одного, — поэтому `null`
        // от одного файла не должен превращать весь список в `List<String?>`.
        val names = uris.map { uri ->
            ShellShare.displayName(context.contentResolver, android.net.Uri.parse(uri))
        }
        ShellSharePayload.of(sharedFileUris, names.map { it ?: "" })
    }

    // Что уже отдано странице. Без этого один и тот же файл уехал бы дважды:
    // доставка идёт и при появлении файлов, и после загрузки документа.
    var deliveredShare by remember { mutableStateOf<String?>(null) }
    val shareToDeliver by rememberUpdatedState(pendingShare)
    // Документ загружен. До этого `evaluateJavascript` попадает в about:blank:
    // событие ушло бы в пустоту, а настоящая страница его уже не получит.
    var pageLoaded by remember { mutableStateOf(false) }

    // Кнопка «назад» на телефоне должна ходить по истории веба, а не сразу
    // закрывать приложение: после «Чаты → Комната» ожидание — вернуться в чаты.
    var canGoBack by rememberSaveable { mutableStateOf(false) }

    // Полоса загрузки — единственный нативный элемент на экране. Без неё при
    // холодном старте человек видит белый экран и не знает, идёт загрузка или
    // сервер недоступен.
    var loading by rememberSaveable { mutableStateOf(true) }
    var failed by rememberSaveable { mutableStateOf(false) }

    // Поколение WebView. Система может убить рендерер при нехватке памяти:
    // после этого WebView нерабочий навсегда (`onRenderProcessGone`), и без
    // пересоздания экран остаётся белым до перезапуска приложения. Смена
    // поколения пересоздаёт WebView — это единственный корректный выход.
    var webViewGeneration by rememberSaveable { mutableIntStateOf(0) }
    // Почему WebView пересоздаётся: после падения рендерера reload() на мёртвом
    // экземпляре ничего не делает, поэтому «Повторить» обязано создать новый.
    var rendererCrashed by rememberSaveable { mutableStateOf(false) }

    val startUrl = remember(serverUrl, path) { shellUrlFor(serverUrl, path) }
    val host = remember(serverUrl) { Uri.parse(serverUrl).host ?: serverUrl }

    // Мост скачивания создаётся до WebView: WebView принимает готовый объект.
    val downloadBridge = remember {
        ShellDownloadBridge(
            save = { file ->
                // Метод моста вызывается в потоке WebView, а не на UI: запись
                // файла на диск не блокирует интерфейс. Запись в Compose-состояние
                // из другого потока безопасна, рекомпозицию устроит Snapshot.
                val uri = ShellDownloads.save(context, file.name, file.mime, file.bytes)
                downloadMessage = when {
                    uri != null -> context.getString(R.string.shell_saved_to_downloads, file.name)
                    !ShellDownloads.canWritePublicDownloads(context) ->
                        context.getString(R.string.shell_storage_denied)
                    else -> context.getString(R.string.shell_save_failed, file.name)
                }
            },
            onFailed = { reason ->
                downloadMessage = context.getString(R.string.shell_save_failed, reason)
            },
            onDownloadUrl = { url, name ->
                // Менеджер загрузок качает сам: файл появится в «Загрузках» и
                // в шторке уведомлений, приложение закрывать не нужно.
                downloadMessage = if (ShellDownloads.downloadViaManager(context, url, name) != null) {
                    context.getString(R.string.shell_download_started, name)
                } else {
                    context.getString(R.string.shell_save_failed, name)
                }
            },
            onPrint = { html, jobName ->
                // Приёмник — Activity: печать открывается системным диалогом.
                // Если печать недоступна или документ не принят, ShellPrint
                // сразу вернёт false, а причину сообщит через onFailed —
                // второй тост здесь был бы дублем.
                val printed = context.findActivity()?.let { activity ->
                    ShellPrint.printHtml(activity, html, jobName) { reason -> downloadMessage = reason }
                } ?: false
                if (!printed) {
                    downloadMessage = context.getString(R.string.shell_action_unavailable)
                }
            },
            onUnsupported = { kind ->
                downloadMessage = when (kind) {
                    "print" -> context.getString(R.string.shell_print_unavailable)
                    else -> context.getString(R.string.shell_action_unavailable)
                }
            }
        )
    }

    // Тему читаем здесь, в @Composable-контексте: `isSystemInDarkTheme()` —
    // тоже @Composable, и внутри `remember { WebView(context).apply { ... } }`
    // вызвать её нельзя («@Composable invocations can only happen from the
    // context of a @Composable function»).
    //
    // В ключ `remember` её не кладём сознательно: смена темы пересоздала бы
    // WebView, то есть сбросила бы набранное письмо и прокрутку. Фон под
    // страницей нужен только до её первой отрисовки, а после этого веб
    // рисует свою тему сам.
    val dark = isSystemInDarkTheme()
    val webView = remember(webViewGeneration) {
        WebView(context).apply {
            val self = this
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
                // Крупный шрифт в настройках Android должен работать и здесь:
                // в приложении нет браузерного масштаба, и без этой строки
                // текст мельче, чем человек выбрал на этом же телефоне.
                textZoom = ShellAppearance.textZoomFor(
                    context.resources.configuration.fontScale
                )
            }
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            // Фон WebView до отрисовки страницы: белый в тёмной теме — это
            // вспышка на весь экран при каждом переходе между разделами.
            setBackgroundColor(
                if (dark) 0xFF0A0B0D.toInt() else android.graphics.Color.WHITE
            )
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)

            val shellBridge = WebShellBridge(
                onLogout = { currentLogout() },
                onReady = { loading = false }
            )
            addJavascriptInterface(shellBridge, WebShellScript.JS_INTERFACE_NAME)
            // Скачивание: веб отдаёт файл кусками, пишем в «Загрузки».
            addJavascriptInterface(
                downloadBridge,
                ShellDownloadScript.JS_INTERFACE_NAME
            )
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    webView: WebView?,
                    callback: ValueCallback<Array<Uri>>?,
                    params: FileChooserParams?
                ): Boolean {
                    // Без этого «скрепка» в веб-клиенте не делает ничего.
                    return fileChooser?.onShowFileChooser(webView, callback, params) ?: false
                }
            }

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
                    pageLoaded = true
                    // Мост внедряем и здесь, и в doUpdateVisitedHistory: часть
                    // переходов внутри SPA не создаёт новую навигацию, а
                    // `load` уже отработал до внедрения.
                    view.evaluateJavascript(WebShellScript.HOOK, null)
                    view.evaluateJavascript(ShellDownloadScript.HOOK, null)
                    // Новый документ — новый приёмник: файл, присланный до
                    // его загрузки, иначе остался бы в прошлом.
                    view.evaluateJavascript(ShellShare.SUBMIT_SCRIPT, null)
                    val payload = shareToDeliver
                    if (payload != null && payload != deliveredShare) {
                        deliveredShare = payload
                        view.evaluateJavascript(
                            "window.__corvexShellShare && window.__corvexShellShare(" +
                                org.json.JSONObject.quote(payload) + ")",
                            null
                        )
                        onSharedFilesConsumed()
                    }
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
                        // Сервер недоступен, но рендерер жив: пересоздавать
                        // WebView незачем, достаточно перезагрузить адрес.
                        rendererCrashed = false
                    }
                }

                /**
                 * Рендерер убит системой (обычно нехватка памяти).
                 *
                 * <p>Вернуть `false` значит разрешить WebView «перезагрузить»
                 * страницу самостоятельно — на практике он показывает белый
                 * экран, потому что процесс уже мёртв. Честнее пересоздать
                 * WebView: смена поколения делает это ниже. Возвращаем
                 * `true` и снимаем полосу загрузки.</p>
                 */
                override fun onRenderProcessGone(
                    view: WebView,
                    detail: RenderProcessGoneDetail
                ): Boolean {
                    loading = false
                    failed = true
                    rendererCrashed = true
                    return true
                }

                /** Возврат по истории SPA: `pushState` не вызывает onPageStarted. */
                override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                    canGoBack = view.canGoBack()
                    view.evaluateJavascript(WebShellScript.HOOK, null)
                    view.evaluateJavascript(ShellDownloadScript.HOOK, null)
                    view.evaluateJavascript(ShellShare.SUBMIT_SCRIPT, null)
                }
            }
        }
    }

    /**
     * Повторить загрузку после ошибки.
     *
     * <p>Если WebView ещё живой — просто перезагружаем адрес раздела: это
     * дешевле, чем создавать WebView заново, и сохраняет cookie. Если же
     * ошибка пришла от мёртвого рендерера, `reload()` не поможет — тогда
     * меняем поколение и получаем новый WebView.</p>
     */
    fun retry() {
        failed = false
        loading = true
        if (rendererCrashed) {
            // Рендерер мёртв: reload() на таком экземпляре не работает, нужен
            // новый WebView. Поколение входит в ключ remember.
            rendererCrashed = false
            webViewGeneration++
            return
        }
        try {
            webView.loadUrl(startUrl)
        } catch (e: Exception) {
            webViewGeneration++
        }
    }

    // Второе «Поделиться» при уже открытом разделе: документ не
    // перезагружается, значит `onPageFinished` не наступит и файл ждал бы
    // следующей навигации. Приёмник к этому моменту уже объявлен — он
    // внедряется при загрузке документа.
    LaunchedEffect(pendingShare, webView, pageLoaded) {
        if (!pageLoaded) return@LaunchedEffect
        val payload = pendingShare ?: return@LaunchedEffect
        if (payload == deliveredShare) return@LaunchedEffect
        deliveredShare = payload
        webView.evaluateJavascript(ShellShare.SUBMIT_SCRIPT, null)
        webView.evaluateJavascript(
            "window.__corvexShellShare && window.__corvexShellShare(" +
                org.json.JSONObject.quote(payload) + ")",
            null
        )
        onSharedFilesConsumed()
    }

    // Загружаем один раз: при повороте экрана WebView переиспользуется, и
    // повторный loadUrl сбросил бы введённое письмо.
    LaunchedEffect(webView) {
        if (webView.url != null) {
            return@LaunchedEffect
        }
        // Cookie ставим до первой загрузки: после loadUrl первый же запрос
        // ушёл бы без сессии и вернул 401 — ровно то, от чего это лечит.
        sessionCookie?.let { ShellCookies.install(serverUrl, it) }
        webView.loadUrl(startUrl)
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

        // Подтверждение скачивания: без него «Скачать» выглядит как «ничего
        // не произошло» — файл уходит в «Загрузки», а экран не меняется.
        LaunchedEffect(downloadMessage) {
            val message = downloadMessage ?: return@LaunchedEffect
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            // Сбрасываем после показа: иначе повторное нажатие «Скачать» с тем
            // же именем не покажет сообщение (ключ LaunchedEffect не изменится).
            downloadMessage = null
        }

        if (failed) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    // Строки в ресурсах, а не в коде: приложение локализуется
                    // через values-*, а проверяет их test_android_resources.
                    text = stringResource(R.string.shell_server_unavailable, serverUrl) +
                        "\n" + stringResource(R.string.shell_server_unavailable_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isSystemInDarkTheme()) CorvexDarkColors.Ink else CorvexColors.Ink
                )
                Spacer(modifier = Modifier.height(16.dp))
                // Без кнопки единственный выход — уйти из раздела и вернуться,
                // то есть знать про такую возможность. Кнопка «Повторить» —
                // дешёвая альтернатива этому знанию.
                Button(onClick = { retry() }) {
                    Text(stringResource(R.string.shell_retry))
                }
            }
        }
    }
}

/**
 * Activity из контекста.
 *
 * <p>`LocalContext` во View-иерархии Compose — обычно `ContextWrapper`
 * вокруг Activity, а не сама Activity: печати и выбору файла нужна именно
 * она. Достаём аккуратно, чтобы не получить `ClassCastException`.</p>
 */
private fun android.content.Context.findActivity(): Activity? {
    var current: android.content.Context? = this
    while (current is android.content.ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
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
