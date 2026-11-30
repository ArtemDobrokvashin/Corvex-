package com.corvex.mobile.ui.mail

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.corvex.mobile.ui.theme.CorvexColors

/**
 * Подготовка HTML письма к показу в WebView.
 *
 * Здесь три разные задачи, и их важно не смешивать:
 *
 *  1. **Убрать опасное** — скрипты, фреймы, формы, `<base>`. WebView не должен
 *     уметь ничего, кроме отрисовки разметки.
 *  2. **Запретить сеть, пока человек не разрешил картинки** — через CSP и
 *     настройки WebView (см. `SafeMailWebView`).
 *  3. **Вписать письмо в экран** — базовая CSS. Без неё картинка 3000 px
 *     растягивает страницу, и человек видит угол баннера.
 *
 * Стили письма (`<style>`) НЕ вырезаются: именно они несут вёрстку, ради
 * которой всё и делается. В отличие от текстового режима (`HtmlSanitizer`),
 * где CSS нечем показать и он попадал в текст.
 */
internal object MailHtml {

    /** Есть ли в письме внешние картинки — от этого зависит плашка «Показать». */
    fun hasRemoteImages(html: String): Boolean =
        HtmlImages.urls(cleanForWeb(html)).isNotEmpty()

    /**
     * Полный документ для WebView.
     *
     * @param allowImages `false` — в CSP запрещены все внешние ресурсы.
     */
    fun prepareForWeb(html: String, allowImages: Boolean): String {
        val body = cleanForWeb(html)
        val head = buildString {
            append("<meta charset=\"utf-8\">")
            // Ширина = ширина экрана. Без этого WebView считает себя
            // десктопным браузером и рисует письмо шириной 980 px.
            // Без `maximum-scale` и `user-scalable=no`: эти два параметра
            // запрещают щипок, а письма с фиксированной шириной без зума не
            // прочитать.
            append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">")
            append("<meta http-equiv=\"Content-Security-Policy\" content=\"")
            append(
                if (allowImages) {
                    // Разрешены только картинки. Скриптов, внешних стилей и
                    // шрифтов нет: каждый такой запрос — ещё один след,
                    // оставленный в чужом логе.
                    "default-src 'none'; img-src https: http: data:; style-src 'unsafe-inline'; font-src data:"
                } else {
                    "default-src 'none'; style-src 'unsafe-inline'"
                }
            )
            append("\">")
            append("<style>").append(BASE_CSS).append("</style>")
        }

        // Если в письме уже есть <head>, вставляем туда. Иначе оборачиваем:
        // так документ всегда валиден, и наши правила не теряются.
        val headOpen = Regex("""(?i)<head\b[^>]*>""")
        return if (headOpen.containsMatchIn(body)) {
            headOpen.replaceFirst(body, "$0$head")
        } else {
            "<!DOCTYPE html><html><head>$head</head><body>$body</body></html>"
        }
    }

    /**
     * Очистка с сохранением стилей.
     *
     * Комментарии вырезаются первыми: Outlook-рассылки прячут в
     * `<!--[if mso]>` целые блоки со своими `<style>`, и без этого в тексте
     * остаются обломки `[if mso]`.
     */
    fun cleanForWeb(html: String): String = html
        .replace(Regex("""(?s)<!--.*?-->"""), " ")
        .replace(Regex("""(?is)<script\b[^>]*>.*?</script\s*>"""), " ")
        .replace(Regex("""(?is)<script\b[^>]*>.*$"""), " ")
        .replace(Regex("""(?is)<iframe\b[^>]*>.*?</iframe\s*>"""), " ")
        .replace(Regex("""(?is)<object\b[^>]*>.*?</object\s*>"""), " ")
        .replace(Regex("""(?is)<embed\b[^>]*>"""), " ")
        .replace(Regex("""(?is)<form\b[^>]*>"""), " ")
        .replace(Regex("""(?is)</form\s*>"""), " ")
        // <base> умеет перенаправлять все относительные ссылки письма на
        // чужой сервер — это не оформление, а подмена адресов.
        .replace(Regex("""(?is)<base\b[^>]*>"""), " ")
        // meta refresh перекидывает со страницы на страницу.
        .replace(Regex("""(?is)<meta\b[^>]*http-equiv\s*=\s*["']?refresh[^>]*>"""), " ")
        // Атрибуты-обработчики: JS выключен, но чистить всё равно нужно —
        // это дешёвая страховка от ошибки в настройках WebView.
        .replace(Regex("""(?i)\son[a-z]+\s*=\s*("[^"]*"|'[^']*'|[^\s>]+)"""), "")

    /**
     * Базовые правила.
     *
     * `!important` у картинок — не перестраховка: почти все рассылки задают
     * `<img width="600">` атрибутом или стилем, и без принудительного
     * `max-width` письмо не влезает в экран.
     */
    private val BASE_CSS = """
        html, body {
            margin: 0;
            padding: 0;
            background: #ffffff;
            color: ${CorvexColors.InkSoft.hex()};
            font-family: -apple-system, Roboto, "Segoe UI", sans-serif;
            font-size: 14px;
            line-height: 1.55;
            overflow-x: hidden;
            -webkit-text-size-adjust: 100%;
            word-wrap: break-word;
        }
        body { padding: 0 2px; }
        img { max-width: 100% !important; height: auto !important; }
        /* Таблицы не ломаем до нечитаемости: письмо, свёрстанное под 600 px,
           на экране 360 px иначе режется справа. Разрешаем перенос внутри
           ячеек и сжимаем таблицу по ширине экрана. Остальное доводит зум. */
        table { max-width: 100% !important; }
        td, th { max-width: 100% !important; word-break: break-word; }
        pre { white-space: pre-wrap; }
        a { color: #2f6fed; }
    """.trimIndent()
}

/**
 * Плашка «Показать картинки».
 *
 * Формулировка объясняет последствие, а не просто командует: загрузка
 * картинки — это запрос на сервер отправителя, и он узнает, что письмо
 * открыли, когда и с какого IP. Человек должен понимать, что нажимает.
 */
@Composable
fun ShowImagesBanner(
    onShow: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = CorvexColors.BadgeInfoBg,
        shape = RoundedCornerShape(10.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(
                text = "Картинки скрыты",
                style = MaterialTheme.typography.labelMedium,
                color = CorvexColors.Ink
            )
            Text(
                text = "Отправитель узнает, что вы открыли письмо, если картинки загрузятся.",
                style = MaterialTheme.typography.bodySmall,
                color = CorvexColors.InkSoft
            )
            TextButton(onClick = onShow) { Text("Показать картинки") }
        }
    }
}

/** Цвет Compose в `#rrggbb` для CSS. */
private fun androidx.compose.ui.graphics.Color.hex(): String =
    "#%02x%02x%02x".format(
        (red * 255).toInt().coerceIn(0, 255),
        (green * 255).toInt().coerceIn(0, 255),
        (blue * 255).toInt().coerceIn(0, 255)
    )

/**
 * Ссылки на картинки.
 *
 * Два источника: `<img src>` и `background-image` в письмах, свёрстанных
 * таблицами, — там картинка часто задана стилем ячейки.
 */
internal object HtmlImages {

    private val imgTag = Regex("""(?i)<img\s[^>]*src\s*=\s*["']([^"']+)["']""")
    private val background = Regex("""(?i)background-image\s*:\s*url\(\s*['"]?([^'")]+)""")

    fun urls(html: String): List<String> = buildList {
        imgTag.findAll(html).forEach { add(it.groupValues[1]) }
        background.findAll(html).forEach { add(it.groupValues[1]) }
    }
        .map { it.trim() }
        .filter { it.startsWith("http://") || it.startsWith("https://") }
        // cid: и data: — встроенные картинки: в сеть за ними не ходят.
        .distinct()
}

/**
 * Очистка HTML для текстового режима.
 *
 * Здесь CSS, наоборот, вырезается целиком: в `AnnotatedString` его нечем
 * показать, и без этого письмо Ozon состояло из `@viewport {width: ...}`.
 */
internal object HtmlSanitizer {

    private val comment = Regex("""(?s)<!--.*?-->""")
    private val style = Regex("""(?is)<style\b[^>]*>.*?</style\s*>""")
    private val script = Regex("""(?is)<script\b[^>]*>.*?</script\s*>""")
    private val head = Regex("""(?is)<head\b[^>]*>.*?</head\s*>""")
    private val danglingStyle = Regex("""(?is)<style\b[^>]*>.*$""")
    private val danglingScript = Regex("""(?is)<script\b[^>]*>.*$""")

    fun clean(html: String): String = html
        .replace(comment, " ")
        .replace(head, " ")
        .replace(style, " ")
        .replace(script, " ")
        .replace(danglingStyle, " ")
        .replace(danglingScript, " ")
}
