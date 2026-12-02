package com.corvex.mobile.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Подготовка присланных файлов к передаче в страницу.
 *
 * <p>Payload собирается один раз на набор: если пересобирать его на каждой
 * рекомпозиции, веб получит новый JSON и загрузит те же файлы повторно.</p>
 */
class ShellSharePayloadTest {

    @Test
    fun `без файлов payload не создаётся`() {
        assertNull(ShellSharePayload.of(null))
        assertNull(ShellSharePayload.of(emptyList()))
        assertNull(ShellSharePayload.of(listOf("file:///etc/passwd")))
    }

    @Test
    fun `адреса без схемы отбрасываются, остальные остаются`() {
        val payload = ShellSharePayload.of(
            listOf("file:///sdcard/x.pdf", "content://media/1", "javascript:alert(1)")
        )!!
        assertTrue(payload.contains("content://media/1"))
        assertTrue(!payload.contains("file://"))
        assertTrue(!payload.contains("javascript"))
    }

    @Test
    fun `имя по умолчанию, если адрес ничего не даёт`() {
        val payload = ShellSharePayload.of(listOf("content://a/1"))!!
        assertTrue(payload.contains("\"1\"") || payload.contains("файл"))
    }

    @Test
    fun `количество файлов ограничено`() {
        // Проводник может прислать сотни файлов сразу: сотни одновременных
        // fetch — это гарантированный отказ сервера.
        val many = (1..50).map { "content://media/$it" }
        val payload = ShellSharePayload.of(many)!!

        assertEquals(ShellShare.MAX_FILES, Regex("content://media/").findAll(payload).count())
        assertTrue(payload.length < 4000)
    }
}
