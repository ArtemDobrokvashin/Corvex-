package com.corvex.mobile.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Мост — единственное место, через которое веб управляет приложением, поэтому
 * проверяем контракт целиком: что вызывает, что не вызывает и что вообще
 * доступно странице.
 *
 * Тесты на JVM: `@JavascriptInterface` — это просто аннотация, для её вызова
 * из Kotlin Android не нужен.
 */
class WebShellBridgeTest {

    private var logouts = 0
    private var readies = 0
    private val bridge = WebShellBridge(onLogout = { logouts++ }, onReady = { readies++ })

    @Test
    fun `logout from web clears the native session`() {
        bridge.logout()

        assertEquals("веб разлогинился — локальную сессию надо стереть", 1, logouts)
    }

    @Test
    fun `ready hides the loading bar`() {
        bridge.ready()

        assertEquals(1, readies)
    }

    @Test
    fun `logout does not imply ready and vice versa`() {
        bridge.logout()
        bridge.ready()

        assertEquals(1, logouts)
        assertEquals(1, readies)
    }

    @Test
    fun `only the two expected methods are exposed to javascript`() {
        // Широкий мост означал бы, что компрометация веба получает доступ к
        // приложению. Новый публичный метод здесь — повод пересмотреть решение.
        val exposed = WebShellBridge::class.java.methods
            .filter { it.getAnnotation(android.webkit.JavascriptInterface::class.java) != null }
            .map { it.name }
            .sorted()

        assertEquals(listOf("logout", "ready"), exposed)
    }

    @Test
    fun `hook is injected only once per document`() {
        // WebView зовёт onPageFinished и doUpdateVisitedHistory на один и тот
        // же документ: без флага обработчик навесился бы дважды.
        assertTrue(
            "скрипт обязан быть идемпотентным",
            WebShellScript.HOOK.contains("__corvexShellHooked")
        )
    }

    @Test
    fun `hook reports logout only on a successful response`() {
        // Иначе сетевой сбой при выходе стирал бы локальную сессию, оставляя
        // серверную живой.
        assertTrue(WebShellScript.HOOK.contains("response.ok"))
        assertTrue(WebShellScript.HOOK.contains("/api/v1/auth/logout"))
    }

    @Test
    fun `hook calls the bridge under the name registered in the web view`() {
        assertEquals("CorvexShell", WebShellScript.JS_INTERFACE_NAME)
        assertTrue(
            "скрипт должен обращаться именно к зарегистрированному имени",
            WebShellScript.HOOK.contains("window.${WebShellScript.JS_INTERFACE_NAME}")
        )
    }
}
