package com.corvex.mobile.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * Мост скачивания: склейка кусков base64 в файл.
 *
 * <p>Проверяется без Android: декодер base64 передаётся в конструктор
 * (`java.util.Base64` в тесте, `android.util.Base64` в приложении). Логика от
 * него не зависит, а проверяется главное — что куски не теряются, не
 * дублируются и не превышают предел. Именно здесь ошибка даёт битый файл
 * молча, а не сообщение об ошибке.</p>
 */
class ShellDownloadBridgeTest {

    /**
     * Предел по умолчанию — маленький вместо 26 МиБ: проверяется поведение,
     * не объём.
     *
     * <p>Отдельной константой, а не `const`: тест склейки кусков создаёт свой
     * мост с большим пределом — иначе он проверял бы не склейку, а отказ.</p>
     */
    private val LIMIT = 64

    private val saved = mutableListOf<ShellDownloadBridge.PendingFile>()
    private val failures = mutableListOf<String>()

    private val urls = mutableListOf<Pair<String, String>>()
    private val unsupported = mutableListOf<String>()

    private fun bridge(maxBytes: Int = LIMIT) = ShellDownloadBridge(
        save = { saved.add(it) },
        onFailed = { failures.add(it) },
        // android.util.Base64 в JVM — заглушка; логика от декодера не зависит.
        decode = { java.util.Base64.getDecoder().decode(it) },
        maxBytes = maxBytes,
        onDownloadUrl = { url, name -> urls.add(url to name) },
        onUnsupported = { kind -> unsupported.add(kind) }
    )

    @Test
    fun `файл собирается из нескольких кусков`() {
        // Предел здесь не про отказ, а про склейку: файл в 4000 байт при
        // пределе 64 отвергался бы на первом же куске, и тест проверял бы
        // не то, что заявлено. Предел считается по длине base64, поэтому
        // берём заведомо больше с запасом.
        val bridge = bridge(maxBytes = 64 * 1024)
        val bytes = ByteArray(4000) { (it % 256).toByte() }
        val encoded = Base64.getEncoder().encodeToString(bytes)

        bridge.begin("report.pdf", "application/pdf")
        // Режем на куски, не кратные 4 — так WebView и отдаёт: по 512 КиБ,
        // а последний кусок какой получится.
        encoded.chunked(1000).forEach { bridge.chunk(it) }
        bridge.finish()

        assertEquals(1, saved.size)
        assertEquals("report.pdf", saved[0].name)
        assertEquals("application/pdf", saved[0].mime)
        assertTrue(bytes.contentEquals(saved[0].bytes))
        assertTrue(failures.isEmpty())
    }

    @Test
    fun `пустой файл — это отказ, а не пустое вложение`() {
        val bridge = bridge()
        bridge.begin("empty.txt", "text/plain")
        bridge.finish()

        assertTrue(saved.isEmpty())
        assertEquals(1, failures.size)
        assertEquals("пустой файл", failures[0])
    }

    @Test
    fun `новая загрузка сбрасывает предыдущую`() {
        val bridge = bridge()
        bridge.begin("first.txt", "text/plain")
        bridge.chunk(Base64.getEncoder().encodeToString("first".toByteArray()))
        // Человек нажал второе «Скачать», не дождавшись первого: куски двух
        // файлов не должны склеиться в один.
        bridge.begin("second.txt", "text/plain")
        bridge.chunk(Base64.getEncoder().encodeToString("second".toByteArray()))
        bridge.finish()

        assertEquals(1, saved.size)
        assertEquals("second.txt", saved[0].name)
        assertEquals("second", String(saved[0].bytes))
    }

    @Test
    fun `имя из веба чистится до записи`() {
        val bridge = bridge()
        bridge.begin("../../evil.sh", "text/plain")
        bridge.chunk(Base64.getEncoder().encodeToString("x".toByteArray()))
        bridge.finish()

        assertEquals("evil.sh", saved[0].name)
    }

    @Test
    fun `без имени файл всё равно получает имя`() {
        val bridge = bridge()
        bridge.begin(null, null)
        bridge.chunk(Base64.getEncoder().encodeToString("x".toByteArray()))
        bridge.finish()

        assertEquals("file", saved[0].name)
        // MIME по умолчанию — честный octet-stream, а не пустая строка.
        assertEquals("application/octet-stream", saved[0].mime)
    }

    @Test
    fun `превышение предела не сохраняет обрезанный файл`() {
        val bridge = bridge()
        bridge.begin("huge.bin", "application/octet-stream")
        // 2 куска по 48 байт при пределе 64: второй уже не влезает.
        val chunk = Base64.getEncoder().encodeToString(ByteArray(48))
        bridge.chunk(chunk)
        bridge.chunk(chunk)
        bridge.finish()

        assertTrue(saved.isEmpty())
        assertTrue(failures.any { it.contains("больше") })
        // Раньше после отказа принимался следующий кусок, и finish() сохранял
        // файл, начатый с середины. Проверяем, что куски после отказа мертвы.
        bridge.chunk(chunk)
        bridge.finish()
        assertTrue(saved.isEmpty())
        // Причина сообщается один раз, а не на каждый кусок и не на finish().
        assertEquals(1, failures.size)
    }

    @Test
    fun `новая загрузка после отказа снова работает`() {
        val bridge = bridge()
        val chunk = Base64.getEncoder().encodeToString(ByteArray(48))
        bridge.begin("huge.bin", "application/octet-stream")
        bridge.chunk(chunk)
        bridge.chunk(chunk)
        assertTrue(failures.isNotEmpty())

        // Человек нажал «Скачать» второй раз на нормальном файле.
        bridge.begin("ok.txt", "text/plain")
        bridge.chunk(Base64.getEncoder().encodeToString("ok".toByteArray()))
        bridge.finish()

        assertEquals(1, saved.size)
        assertEquals("ok.txt", saved[0].name)
    }

    @Test
    fun `серверная ссылка уходит менеджеру загрузок с заголовком`() {
        val bridge = bridge()
        bridge.downloadUrl(
            "https://mail.company.local/files/report.pdf",
            "../report.pdf"
        )

        assertEquals(1, urls.size)
        assertEquals("https://mail.company.local/files/report.pdf", urls[0].first)
        // Имя чистится и здесь: менеджер пишет файл в публичную папку.
        assertEquals("report.pdf", urls[0].second)
    }

    @Test
    fun `пустой адрес не запускает загрузку`() {
        val bridge = bridge()
        bridge.downloadUrl("", "a.pdf")
        bridge.downloadUrl(null, "a.pdf")

        assertTrue(urls.isEmpty())
    }

    @Test
    fun `неподдерживаемое действие доходит до экрана`() {
        // Печать: window.print() в WebView не работает, и человек должен
        // узнать это, а не гадать, почему кнопка молчит.
        bridge().unsupported("print")

        assertEquals(listOf("print"), unsupported)
        bridge().unsupported(null)
        bridge().unsupported("  ")
        assertEquals(listOf("print"), unsupported)
    }

    @Test
    fun `отмена страницей сообщает причину`() {
        val bridge = bridge()
        bridge.begin("a.txt", "text/plain")
        bridge.failed("сеть недоступна")

        assertEquals("сеть недоступна", failures.single())
        assertNull(saved.firstOrNull())
    }
}
