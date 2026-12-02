package com.corvex.mobile.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Имя задания печати и предел документа.
 *
 * <p>Сама печать требует устройства (PrintManager), но два свойства от неё
 * зависят и проверяются здесь: имя задания приходит из темы письма — то есть
 * снаружи, — а предел защищает от зависания на мусорном HTML.</p>
 */
class ShellPrintTest {

    @Test
    fun `пустое имя не уходит в систему`() {
        // PrintManager не принимает пустое имя задания.
        assertEquals("Corvex", ShellPrint.sanitizeJobName(null))
        assertEquals("Corvex", ShellPrint.sanitizeJobName(""))
        assertEquals("Corvex", ShellPrint.sanitizeJobName("   "))
        assertEquals("Corvex", ShellPrint.sanitizeJobName("\u0000\u0001"))
    }

    @Test
    fun `тема письма сохраняется`() {
        assertEquals(
            "Re: Отчёт за май.pdf",
            ShellPrint.sanitizeJobName("Re: Отчёт за май.pdf")
        )
    }

    @Test
    fun `управляющие символы из темы убираются`() {
        val clean = ShellPrint.sanitizeJobName("Тема\u0007с\u0000звонком")
        assertEquals("Темасзвонком", clean)
    }

    @Test
    fun `длинное имя обрезается до 80 символов`() {
        val long = "a".repeat(500)
        assertEquals(80, ShellPrint.sanitizeJobName(long).length)
    }

    @Test
    fun `предел документа разумен`() {
        // Несколько тысяч страниц текста: письмо такого размера — аномалия,
        // а передача его строкой через мост означает две копии в памяти.
        assertEquals(5 * 1024 * 1024, ShellPrint.MAX_HTML_CHARS)
        assertTrue(ShellPrint.MAX_HTML_CHARS < Int.MAX_VALUE)
    }
}
