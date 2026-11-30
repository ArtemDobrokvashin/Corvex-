package com.corvex.mobile.ui.mail

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Очистка HTML перед показом письма.
 *
 * Тест на реальном письме Ozon: в нём `<style>` лежит в `<body>` (так делают
 * рассылки, экономя на `<head>`). HtmlCompat такой `<style>` в текст не
 * выбрасывает — CSS у Ozon огромный и ушёл прямо в письмо. Человек видел
 * `@viewport {width: device-width...}` вместо письма.
 *
 * Второй случай — незакрытые теги: в письмах от банков и рассылок их полно,
 * а неаккуратный `<` в тексте («доход < 100000») вообще не тег.
 */
class HtmlSanitizerTest {

    private val ozonLike = """
        <html><body>
        <style>@viewport {width: device-width; zoom: auto;}
        :root { color-scheme: light dark; }
        body { background-color: #ffffff; }
        @media (prefers-color-scheme: dark) { .light-text { color: white !important; } }
        </style>
        <div>Ваша Premium подписка закончилась</div>
        </body></html>
    """.trimIndent()

    @Test
    fun styleInBodyDoesNotReachTheText() {
        val cleaned = HtmlSanitizer.clean(ozonLike)

        assertFalse(
            "CSS не должен попадать в письмо: $cleaned",
            cleaned.contains("@viewport")
        )
        assertFalse(
            "CSS не должен попадать в письмо: $cleaned",
            cleaned.contains("prefers-color-scheme")
        )
        assertFalse(cleaned.contains("background-color"))
    }

    @Test
    fun styleRemovalKeepsTheLetterText() {
        val cleaned = HtmlSanitizer.clean(ozonLike)

        assertTrue(
            "текст самого письма должен остаться: $cleaned",
            cleaned.contains("Premium подписка закончилась")
        )
    }

    @Test
    fun scriptAndCommentsAreRemoved() {
        val cleaned = HtmlSanitizer.clean(
            "<p>Текст</p><script>alert('x')</script><!-- служебный комментарий -->"
        )

        assertFalse(cleaned.contains("alert"))
        assertFalse(cleaned.contains("служебный комментарий"))
        assertTrue(cleaned.contains("Текст"))
    }

    @Test
    fun conditionalOutlookCommentsAreRemoved() {
        // Outlook-рассылки прячут целые блоки в <!--[if mso]>...<![endif]-->.
        // Без них текст письма остаётся чистым.
        val cleaned = HtmlSanitizer.clean(
            "<p>Видно</p><!--[if mso]><style>.mso{mso-line-height-rule:exactly}</style><![endif]--><p>Тоже видно</p>"
        )

        assertFalse(cleaned.contains("mso-line-height-rule"))
        assertTrue(cleaned.contains("Видно"))
        assertTrue(cleaned.contains("Тоже видно"))
    }

    @Test
    fun lessThanSignInTextIsNotBroken() {
        // «доход < 100000» — не тег. Раньше строка могла «съесть» хвост
        // письма при грубой замене по регулярке.
        val cleaned = HtmlSanitizer.clean("<p>Ваш доход &lt; 100000 руб.</p>")

        assertTrue(cleaned.contains("100000"))
    }

    @Test
    fun emptyStyleTagIsHarmless() {
        val cleaned = HtmlSanitizer.clean("<style></style><p>Текст</p>")

        assertTrue(cleaned.contains("Текст"))
    }

    @Test
    fun emailWithoutStyleIsUnchanged() {
        val html = "<p>Просто письмо</p><p>Второй абзац</p>"

        assertTrue(HtmlSanitizer.clean(html).contains("Просто письмо"))
        assertTrue(HtmlSanitizer.clean(html).contains("Второй абзац"))
    }
}
