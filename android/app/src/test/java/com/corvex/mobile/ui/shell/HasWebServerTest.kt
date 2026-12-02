package com.corvex.mobile.ui.shell

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * От выбора зависит, что человек увидит после входа: веб-клиент или нативный
 * список писем. Это единственное решение оболочки, которое можно проверить
 * без телефона, поэтому проверяем все ветки.
 */
class HasWebServerTest {

    @Test
    fun `corvex account with a server shows the web shell`() {
        assertTrue(HasWebServer.of("https://mail.company.local", "CORVEX"))
    }

    @Test
    fun `legacy installs without an account type are treated as corvex`() {
        // До появления выбора типа учётной записи поле не заполнялось.
        assertTrue(HasWebServer.of("https://mail.company.local", null))
        assertTrue(HasWebServer.of("https://mail.company.local", " "))
    }

    @Test
    fun `external imap mailbox keeps the native mail screen`() {
        // mail.ru и Gmail — чужой сервер: веб-клиента Corvex там нет.
        assertFalse(HasWebServer.of("imaps://imap.mail.ru", "IMAP"))
    }

    @Test
    fun `IMAP server address keeps the native screen even with a stale account type`() {
        // Так выглядела реальная поломка: после входа в IMAP-ящик и затем в
        // сервер Corvex тип учётной записи оставался IMAP/пустым, и оболочка
        // не открывалась. Адрес с чужой схемой решает это без зависимости от
        // порядка входов.
        assertFalse(HasWebServer.of("imaps://imap.mail.ru", null))
        assertFalse(HasWebServer.of("imap://imap.yandex.ru", "CORVEX"))
    }

    @Test
    fun `no server means no shell`() {
        assertFalse(HasWebServer.of(null, "CORVEX"))
        assertFalse(HasWebServer.of("", "CORVEX"))
        assertFalse(HasWebServer.of("   ", null))
    }

    @Test
    fun `account type is matched case-insensitively`() {
        assertTrue(HasWebServer.of("https://mail.company.local", "corvex"))
    }
}
