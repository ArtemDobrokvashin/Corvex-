package com.corvex.mobile.ui.shell

import com.corvex.mobile.data.security.TokenStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Перенос сессии нативного входа в WebView.
 *
 * <p>Без этого оболочка не работает вовсе: приложение считает человека
 * вошедшим, а веб-клиент в WebView просит войти заново, потому что refresh-cookie
 * лежит в Keystore, а не в cookie-хранилище WebView.</p>
 */
class ShellSessionTest {

    /** Минимальный TokenStore: всё, кроме cookie, тесту не нужно. */
    private class FakeStore(
        override var refreshCookieName: String? = "corvex_refresh",
        override var refreshCookieValue: String? = "abc",
        override var refreshCookiePath: String? = "/api/v1/auth",
        override var refreshCookieExpiresAtMs: Long? = null
    ) : TokenStore {
        override var serverUrl: String? = "https://mail.company.local"
        override var accessToken: String? = null
        override var pinnedSpkiSha256: String? = null
        override var accountType: String? = "CORVEX"
        override var imapHost: String? = null
        override var imapPort: Int = 993
        override var smtpHost: String? = null
        override var smtpPort: Int = 465
        override var imapEmail: String? = null
        override var imapPassword: String? = null
        override fun clearAuth() = Unit
    }

    private val now = 1_700_000_000_000L

    @Test
    fun `cookie из Keystore переносится`() {
        val cookie = ShellSession.refreshCookie(FakeStore(), now)

        assertNotNull(cookie)
        assertEquals("corvex_refresh", cookie!!.name)
        assertEquals("abc", cookie.value)
        assertEquals("/api/v1/auth", cookie.path)
    }

    @Test
    fun `без входа переносить нечего`() {
        assertNull(ShellSession.refreshCookie(FakeStore(refreshCookieValue = null), now))
        assertNull(ShellSession.refreshCookie(FakeStore(refreshCookieValue = "  "), now))
    }

    @Test
    fun `просроченная cookie не уходит в WebView`() {
        // Иначе человек увидит экран входа вместо понятного «сессия истекла».
        assertNull(
            ShellSession.refreshCookie(
                FakeStore(refreshCookieExpiresAtMs = now - 1),
                now
            )
        )
        assertNotNull(
            ShellSession.refreshCookie(
                FakeStore(refreshCookieExpiresAtMs = now + 60_000),
                now
            )
        )
    }

    @Test
    fun `имя и путь по умолчанию, если сервер не прислал`() {
        val cookie = ShellSession.refreshCookie(
            FakeStore(refreshCookieName = null, refreshCookiePath = null),
            now
        )
        assertEquals(ShellSession.DEFAULT_COOKIE_NAME, cookie!!.name)
        assertEquals(ShellSession.DEFAULT_PATH, cookie.path)
    }

    @Test
    fun `относительный путь заменяется на путь auth`() {
        // Cookie с путём «api/v1/auth» (без слэша) браузер просто не отправит.
        val cookie = ShellSession.refreshCookie(FakeStore(refreshCookiePath = "api/v1/auth"), now)
        assertEquals("/api/v1/auth", cookie!!.path)
    }

    @Test
    fun `строка Set-Cookie содержит HttpOnly и SameSite`() {
        val cookie = ShellSession.ShellCookie("corvex_refresh", "abc", "/api/v1/auth", null)
        val line = ShellCookies.cookieString(cookie, now)

        assertEquals("corvex_refresh=abc; Path=/api/v1/auth; HttpOnly; SameSite=Strict", line)
        // Значение не должно быть доступно скриптам страницы.
        assertTrue(line.contains("HttpOnly"))
        assertFalse(line.contains("Secure"))
    }

    @Test
    fun `Max-Age считается от срока, а не от бесконечности`() {
        val cookie = ShellSession.ShellCookie(
            "corvex_refresh", "abc", "/api/v1/auth", now + 3_600_000
        )
        val line = ShellCookies.cookieString(cookie, now)

        assertTrue(line.contains("Max-Age=3600"))
    }

    @Test
    fun `истёкшая cookie не получает отрицательный Max-Age`() {
        val cookie = ShellSession.ShellCookie(
            "corvex_refresh", "abc", "/api/v1/auth", now - 5_000
        )
        val line = ShellCookies.cookieString(cookie, now)

        assertTrue(line.contains("Max-Age=0"))
        assertFalse(line.contains("Max-Age=-"))
    }
}
