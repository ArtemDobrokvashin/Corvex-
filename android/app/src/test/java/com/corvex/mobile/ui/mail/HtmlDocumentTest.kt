package com.corvex.mobile.ui.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Разбор письма на блоки «текст / картинки».
 *
 * Поводом был скриншот письма Ozon: все картинки собрались в кучу сверху, а
 * текст шёл после них. Причина — картинки рисовались отдельным списком перед
 * текстом. Здесь зафиксировано, что порядок содержимого сохраняется.
 */
class HtmlDocumentTest {

    private fun HtmlDocument.Parsed.imageBlocks(): List<List<String>> =
        blocks.filterIsInstance<HtmlPart.Images>().map { it.urls }

    private fun HtmlDocument.Parsed.texts(): List<String> =
        blocks.filterIsInstance<HtmlPart.Text>().map { it.html }

    @Test
    fun imagesAndTextKeepTheirOrder() {
        val html = """
            <div><img src="https://cdn.example/logo.png"></div>
            <p>Подписка закончилась</p>
            <img src="https://cdn.example/product.png">
            <p>Восстановите доступ</p>
        """.trimIndent()

        val parsed = HtmlDocument.parse(html)

        assertEquals(
            "должно быть: картинка, текст, картинка, текст",
            listOf("Images", "Text", "Images", "Text"),
            parsed.blocks.map { if (it is HtmlPart.Images) "Images" else "Text" }
        )
        assertEquals("https://cdn.example/logo.png", parsed.imageBlocks()[0].single())
        assertEquals("https://cdn.example/product.png", parsed.imageBlocks()[1].single())
        assertTrue(parsed.texts()[0].contains("Подписка закончилась"))
        assertTrue(parsed.texts()[1].contains("Восстановите доступ"))
    }

    @Test
    fun adjacentImagesFormOneBlock() {
        // Логотип и иконки в письме стоят рядом: они должны идти строкой,
        // а не столбиком на весь экран.
        val html = """
            <img src="https://cdn.example/a.png"><br>
            <img src="https://cdn.example/b.png">
        """.trimIndent()

        val parsed = HtmlDocument.parse(html)

        assertEquals(1, parsed.imageBlocks().size)
        assertEquals(
            listOf("https://cdn.example/a.png", "https://cdn.example/b.png"),
            parsed.imageBlocks().single()
        )
    }

    @Test
    fun embeddedImagesAreSkippedButTextIsKept() {
        // cid: и data: — встроенные картинки, показать их нечем. Но текст
        // перед такой картинкой терять нельзя.
        val html = """
            <p>Текст до</p><img src="cid:inline1"><p>Текст после</p>
        """.trimIndent()

        val parsed = HtmlDocument.parse(html)

        assertTrue(parsed.imageBlocks().isEmpty())
        assertFalse(parsed.hasImages)
        val all = parsed.texts().joinToString(" ")
        assertTrue("текст до картинки потерян: $all", all.contains("Текст до"))
        assertTrue("текст после картинки потерян: $all", all.contains("Текст после"))
    }

    @Test
    fun blankSpacingDoesNotBecomeATextBlock() {
        // <br><br> между картинками — не текст. Иначе в письме появлялись
        // пустые абзацы, и оно «разъезжалось».
        val html = """
            <img src="https://cdn.example/a.png"><br><br>&nbsp;
            <img src="https://cdn.example/b.png">
        """.trimIndent()

        val parsed = HtmlDocument.parse(html)

        assertTrue("пустых текстовых блоков быть не должно: ${parsed.texts()}", parsed.texts().isEmpty())
    }

    @Test
    fun letterWithoutImagesHasOneTextBlock() {
        val parsed = HtmlDocument.parse("<p>Просто письмо</p><p>Второй абзац</p>")

        assertFalse(parsed.hasImages)
        assertEquals(1, parsed.texts().size)
    }

    @Test
    fun emptyLetterHasNoBlocks() {
        val parsed = HtmlDocument.parse("")

        assertTrue(parsed.blocks.isEmpty())
        assertFalse(parsed.hasImages)
    }
}
