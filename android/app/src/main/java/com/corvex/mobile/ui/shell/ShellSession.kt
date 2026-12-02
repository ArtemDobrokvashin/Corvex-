package com.corvex.mobile.ui.shell

import com.corvex.mobile.data.security.TokenStore

/**
 * Сессия нативного входа → сессия WebView.
 *
 * <p>Зачем это нужно. Вход выполняется нативным экраном: `AuthCookieJar`
 * перехватывает refresh-cookie из ответа `/api/v1/auth/login` и кладёт её в
 * `EncryptedSharedPreferences`, а не в cookie-хранилище WebView. Оболочка же
 * грузит `/mail` и получает 401, потому что для веба человек не входил. Без
 * переноса cookie оболочка выглядит как «сайт выкидывает на логин», при том
 * что приложение считает себя авторизованным.</p>
 *
 * <p>Обратного переноса (WebView → Keystore) нет намеренно: он означал бы,
 * что любая страница, отрисованная в WebView, может подменить сохранённую
 * сессию. Сюда идёт только то, что уже лежит в Keystore.</p>
 *
 * <p>Класс намеренно чистый (никакого `android.webkit`): правила отбора cookie
 * проверяются JVM-тестом, а не только на телефоне.</p>
 */
object ShellSession {

    /**
     * Имя refresh-cookie.
     *
     * <p>По умолчанию `corvex_refresh` — так сервер называет её в
     * `Set-Cookie`. Если сервер назвал иначе, имя уже сохранено в Keystore
     * при входе.</p>
     */
    const val DEFAULT_COOKIE_NAME: String = "corvex_refresh"

    /** Путь по умолчанию: refresh принимает только auth-сервис. */
    const val DEFAULT_PATH: String = "/api/v1/auth"

    /**
     * Cookie для WebView или `null`, если переносить нечего.
     *
     * <p>`null` — это не ошибка: учётная запись внешнего IMAP-ящика в
     * оболочку не попадает, а истёкшую cookie тащить в WebView вредно — она
     * даст 401 и человек увидит экран входа вместо понятной причины.</p>
     */
    fun refreshCookie(tokenStore: TokenStore, nowMs: Long = System.currentTimeMillis()): ShellCookie? {
        val name = tokenStore.refreshCookieName?.takeIf { it.isNotBlank() } ?: DEFAULT_COOKIE_NAME
        val value = tokenStore.refreshCookieValue?.takeIf { it.isNotBlank() } ?: return null
        // Путь из ответа сервера может быть относительным или пустым — тогда
        // берём известный: cookie с чужим путём просто не уйдёт на /auth.
        val path = tokenStore.refreshCookiePath
            ?.takeIf { it.startsWith("/") }
            ?: DEFAULT_PATH
        val expiresAt = tokenStore.refreshCookieExpiresAtMs
        if (expiresAt != null && expiresAt <= nowMs) {
            return null
        }
        return ShellCookie(name = name, value = value, path = path, expiresAtMs = expiresAt)
    }

    /** Cookie, которую надо отдать WebView. */
    data class ShellCookie(
        val name: String,
        val value: String,
        val path: String,
        val expiresAtMs: Long?
    )
}

/**
 * Строка `Set-Cookie` для `CookieManager` и установка её в WebView.
 *
 * <p>Атрибуты:</p>
 * <ul>
 *   <li>`HttpOnly` — как у серверной cookie: значение не должно быть доступно
 *       скриптам страницы;</li>
 *   <li>`SameSite=Strict` — как у сервера, иначе Chrome-совместимый WebView
 *       (>= API 31) не отправит cookie в межсайтовых запросах и сессия
 *       «сломается» только на новых телефонах;</li>
 *   <li>`Max-Age` — если сервер прислал срок. Без срока cookie сессионная:
 *       переживает перезапуск приложения ровно так же, как cookie WebView.</li>
 * </ul>
 *
 * <p>`Secure` не ставим сознательно: приложение запрещает cleartext
 * (`usesCleartextTraffic=false`), но проверка конфигурации на стороне сервера
 * может отдать временный http-адрес при пилоте, и `Secure` сделал бы cookie
 * неотправляемой без видимой причины.</p>
 */
object ShellCookies {

    fun cookieString(
        cookie: ShellSession.ShellCookie,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val base = buildString {
            append(cookie.name).append('=').append(cookie.value)
            append("; Path=").append(cookie.path)
            append("; HttpOnly; SameSite=Strict")
        }
        val expiresAt = cookie.expiresAtMs ?: return base
        val secondsLeft = ((expiresAt - nowMs) / 1000).coerceAtLeast(0)
        return "$base; Max-Age=$secondsLeft"
    }

    /**
     * Положить cookie в хранилище WebView.
     *
     * <p>Вызывать до первой загрузки страницы: cookie применяется к следующим
     * запросам, и `setCookie` после `loadUrl` оставит первый запрос без
     * сессии — то есть ровно тот 401, от которого этот код и лечит.</p>
     */
    fun install(
        serverUrl: String,
        cookie: ShellSession.ShellCookie,
        manager: android.webkit.CookieManager = android.webkit.CookieManager.getInstance(),
        nowMs: Long = System.currentTimeMillis()
    ) {
        val url = serverUrl.trim().trimEnd('/')
        if (url.isEmpty()) {
            return
        }
        manager.setAcceptCookie(true)
        manager.setCookie(url, cookieString(cookie, nowMs))
        manager.flush()
    }

    /** Выход: стираем всё, что WebView запомнил о сессии. */
    fun clear(
        manager: android.webkit.CookieManager = android.webkit.CookieManager.getInstance()
    ) {
        manager.removeAllCookies(null)
        manager.flush()
    }
}
