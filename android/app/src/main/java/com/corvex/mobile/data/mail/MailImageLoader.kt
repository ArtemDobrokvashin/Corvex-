package com.corvex.mobile.data.mail

import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Загрузка картинок из письма.
 *
 * Почему отдельным слоем, а не в рендере. Картинка в письме — это внешний
 * запрос, и по умолчанию его делать нельзя: в URL сидит идентификатор
 * получателя, и один запрос сообщает отправителю, что письмо открыли, когда и
 * с какого IP. Поэтому загрузка запускается **только по нажатию** человека и
 * только для писем, которые он сам решил показать.
 *
 * Клиент отдельный, а не общий: у общего есть авторизационный interceptor и
 * подстановка `serverUrl`, а картинки лежат на чужих доменах. Токен туда
 * уходить не должен — иначе получается утечка учётных данных на сторонний
 * сервер.
 */
@Singleton
class MailImageLoader @Inject constructor() {

    private val client = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        // Таймауты короче обычных: картинка письма не стоит того, чтобы
        // человек ждал её полминуты. Не загрузилась — показываем заглушку.
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    /**
     * Кэш в памяти. Размер в байтах, а не в штуках: картинки писем бывают по
     * несколько сотен килобайт, и «сто штук» — это десятки мегабайт.
     */
    private val cache = object : LruCache<String, ByteArray>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size
    }

    /** Уже загруженная картинка; `null`, если её ещё не качали. */
    fun cached(url: String): ByteArray? = cache.get(url)

    /**
     * Мелкая картинка — логотип, иконка, разделитель.
     *
     * Решение принимается по размерам в байтах изображения, а не по
     * эвристике «логотип сверху»: PNG-логотип с прозрачными полями весит
     * мало, а баннер — много, и совпадение почти всегда. Если размеры ещё не
     * прочитаны, картинка считается крупной: письмо с баннером важнее.
     */
    fun isSmall(url: String): Boolean {
        val bytes = cached(url) ?: return false
        return isSmallBytes(bytes)
    }

    /**
     * Размеры картинки в пикселях.
     *
     * Нужны, чтобы отличить логотип от баннера. Читаются из заголовка файла,
     * без полного декодирования: картинка 3000×4000 не должна занимать
     * десятки мегабайт памяти только ради двух чисел.
     */
    suspend fun dimensions(url: String): Pair<Int, Int>? {
        val bytes = cached(url) ?: load(url).getOrNull() ?: return null
        return runCatching {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth > 0 && bounds.outHeight > 0) bounds.outWidth to bounds.outHeight else null
        }.getOrNull()
    }

    /**
     * Узнать размеры заранее.
     *
     * Нужно вызывающему коду, чтобы решить, показывать картинку строкой или
     * во всю ширину. Возвращает `false`, если картинку взять не удалось, —
     * тогда она пойдёт как крупная.
     */
    suspend fun prefetch(url: String): Boolean {
        val bytes = cached(url) ?: load(url).getOrNull() ?: return false
        return isSmallBytes(bytes)
    }

    /** Разбор заголовка PNG/JPEG без полного декодирования. */
    private fun isSmallBytes(bytes: ByteArray): Boolean {
        return try {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            bounds.outWidth in 1..SMALL_MAX_SIDE && bounds.outHeight in 1..SMALL_MAX_SIDE
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Скачать картинку.
     *
     * Ограничение размера — не паранойя: письмо может содержать картинку на
     * 50 МБ, и декодирование её в память уронит приложение на телефоне с
     * 3 ГБ ОЗУ. Два мегабайта хватает любому логотипу или баннеру.
     */
    suspend fun load(url: String): Result<ByteArray> = withContext(Dispatchers.IO) {
        cached(url)?.let { return@withContext Result.success(it) }
        runCatching {
            require(url.startsWith("http://") || url.startsWith("https://")) {
                "Неподдерживаемая ссылка на картинку"
            }
            val request = Request.Builder()
                .url(url)
                .header("Accept", "image/*")
                // Серверы рассылок отдают разные форматы в зависимости от
                // клиента; без этого некоторые присылают WAP-страницу вместо
                // картинки.
                .header("User-Agent", "Mozilla/5.0 (Linux; Android) Corvex")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) error("Картинка не загрузилась: ${response.code}")
                val body = response.body ?: error("Пустой ответ")
                if (body.contentLength() > MAX_BYTES) error("Картинка слишком большая")
                val bytes = body.bytes()
                if (bytes.size > MAX_BYTES) error("Картинка слишком большая")
                cache.put(url, bytes)
                bytes
            }
        }
    }

    private companion object {
        const val MAX_BYTES = 2L * 1024 * 1024

        /** До 200 px по стороне — логотип или иконка, а не баннер. */
        const val SMALL_MAX_SIDE = 200
    }
}
