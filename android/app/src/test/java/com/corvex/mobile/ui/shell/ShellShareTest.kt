package com.corvex.mobile.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Приём файлов из другого приложения.
 *
 * <p>`ACTION_SEND` приходит в Activity, а не в страницу, поэтому нативная
 * часть отдаёт вебу только адреса. Здесь проверяется то, что иначе видно
 * только на телефоне: чужие схемы не проходят, а JSON не ломается на кавычках
 * в имени файла.</p>
 */
class ShellShareTest {

    @Test
    fun `content-адрес пропускается`() {
        assertEquals(
            "content://com.android.providers.media/doc/1",
            ShellShare.sanitizeUri("content://com.android.providers.media/doc/1")
        )
    }

    @Test
    fun `чужие схемы отбрасываются`() {
        // file:// из чужого интента — прямой доступ к диску; javascript: в
        // адресе — попытка исполнить код в нашей странице.
        assertNull(ShellShare.sanitizeUri("file:///sdcard/secret.pdf"))
        assertNull(ShellShare.sanitizeUri("javascript:alert(1)"))
        assertNull(ShellShare.sanitizeUri("data:text/html,<script>"))
        assertNull(ShellShare.sanitizeUri("https://example.com/x.pdf"))
        assertNull(ShellShare.sanitizeUri(""))
        assertNull(ShellShare.sanitizeUri(null))
    }

    @Test
    fun `адреса собираются в json`() {
        val payload = ShellShare.payload(
            listOf("content://a/1", "content://b/2"),
            listOf("Договор.pdf", "Смета.xlsx")
        )
        assertEquals(
            "{\"uris\":[\"content://a/1\",\"content://b/2\"],\"names\":[\"Договор.pdf\",\"Смета.xlsx\"]}",
            payload
        )
    }

    @Test
    fun `кавычки и слэши в имени не ломают json`() {
        // Имя приходит от чужого провайдера: кавычка в нём — обычное дело.
        val payload = ShellShare.payload(listOf("content://a/1"), listOf("Отчёт \"май\" \\ 2026.pdf"))
        assertEquals(
            "{\"uris\":[\"content://a/1\"],\"names\":[\"Отчёт \\\"май\\\" \\\\ 2026.pdf\"]}",
            payload
        )
    }

    @Test
    fun `перевод строки в имени экранируется`() {
        val payload = ShellShare.payload(listOf("content://a/1"), listOf("a\nb"))
        assertEquals("{\"uris\":[\"content://a/1\"],\"names\":[\"a\\nb\"]}", payload)
    }

    @Test
    fun `присланные файлы попадают в раздел файлов`() {
        assertEquals("/files", ShellShare.targetPath())
    }
}
