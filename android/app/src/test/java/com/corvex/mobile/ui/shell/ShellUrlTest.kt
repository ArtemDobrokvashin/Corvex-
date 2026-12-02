package com.corvex.mobile.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Адрес раздела оболочки.
 *
 * <p>Проверяется то, что иначе ловится только на телефоне: правильный раздел и
 * отсутствие двойного слэша. `//chat` в пути — это не косметика: сервер
 * ответит 404, и раздел «Чаты» откроется пустым.</p>
 */
class ShellUrlTest {

    @Test
    fun `путь добавляется к адресу сервера`() {
        assertEquals(
            "https://mail.company.local/chat",
            shellUrlFor("https://mail.company.local", "/chat")
        )
    }

    @Test
    fun `хвостовой слэш сервера не даёт двойного`() {
        assertEquals(
            "https://mail.company.local/calendar",
            shellUrlFor("https://mail.company.local/", "/calendar")
        )
        assertEquals(
            "https://mail.company.local/files",
            shellUrlFor("https://mail.company.local///", "/files")
        )
    }

    @Test
    fun `путь без ведущего слэша тоже корректен`() {
        assertEquals("https://mail.company.local/admin", shellUrlFor("https://mail.company.local", "admin"))
    }

    @Test
    fun `в адресе сервера сохраняются порт и пробелы по краям не мешают`() {
        assertEquals("https://10.0.0.5:8443/mail", shellUrlFor(" https://10.0.0.5:8443 ", SHELL_DEFAULT_PATH))
    }

    @Test
    fun `пустой путь открывает корень`() {
        // Не должен превращаться в «/»: сервер сам редиректит на /mail.
        assertEquals("https://mail.company.local", shellUrlFor("https://mail.company.local", ""))
    }
}
