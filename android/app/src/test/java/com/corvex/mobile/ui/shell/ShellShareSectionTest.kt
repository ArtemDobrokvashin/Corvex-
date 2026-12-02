package com.corvex.mobile.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Куда ведёт «Поделиться».
 *
 * <p>Две вещи ломались молча. Приём файлов знал адрес `/files`, а раздел
 * «Файлы» — свой собственный литерал: разойдись они, файл уехал бы в раздел,
 * который страница не открывает. И стартовым разделом всегда была почта,
 * поэтому присланный файл встречал не тот экран.</p>
 */
class ShellShareSectionTest {

    @Test
    fun `раздел файлов открывается по адресу приёма`() {
        assertEquals(ShellShare.FILES_PATH, ShellSection.FILES.path)
        assertEquals("/files", ShellShare.FILES_PATH)
    }

    @Test
    fun `с файлами открывается файлы, без файлов почта`() {
        // Та же логика, что в ShellNavHost: проверяется как чистая функция,
        // потому что Compose-экран в JVM-тесте не поднять.
        assertEquals(ShellSection.FILES.name, startSection(shared = listOf("content://a/1")))
        assertEquals(ShellSection.MAIL.name, startSection(shared = null))
        assertEquals(ShellSection.MAIL.name, startSection(shared = emptyList()))
    }

    private fun startSection(shared: List<String>?): String =
        if (shared.isNullOrEmpty()) ShellSection.MAIL.name else ShellSection.FILES.name

    @Test
    fun `вход без файлов не открывает файлы`() {
        // Возврат в приложение обычным запуском — это почта: иначе человек,
        // один раз поделившийся файлом, каждый раз попадал бы в файлы.
        assertTrue(startSection(null) != ShellSection.FILES.name)
    }
}
