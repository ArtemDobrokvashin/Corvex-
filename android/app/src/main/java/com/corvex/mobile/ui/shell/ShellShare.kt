package com.corvex.mobile.ui.shell

import android.content.ContentResolver
import android.provider.OpenableColumns

/**
 * «Поделиться файлом → Corvex».
 *
 * <p>Зачем. Оболочка показывает веб-клиент, и встроенного способа получить
 * файл из галереи, проводника или другого приложения у неё нет: `ACTION_SEND`
 * приходит в Activity, а не в страницу. Без приёмника человек, у которого
 * скан договора лежит в «Файлах», не может отправить его в Corvex вообще.</p>
 *
 * <p>Что делаем. Принимаем `ACTION_SEND` / `ACTION_SEND_MULTIPLE`, а затем
 * пользуемся тем, что у веба уже есть: `FilesPage` загружает файл в
 * хранилище через `driveApi.upload`. Нам остаётся открыть оболочку на
 * разделе «Файлы» и передать `content://`-адреса в страницу — дальше веб
 * делает то же, что при выборе файла вручную.</p>
 *
 * <p>Почему через веб, а не нативной загрузкой. Нативная загрузка означала бы
 * второй путь для того же действия: своя квота, свои ошибки, свой прогресс,
 * своя проверка прав. Один путь — один набор поведения.</p>
 */
object ShellShare {

    /**
     * Сколько ждём готовности страницы, прежде чем сдаться.
     *
     * <p>Холодный старт приложения с сервера — это загрузка `index.html`,
     * чанков и авторизация. 20 секунд покрывают медленную сеть, но не
     * оставляют файл «висеть» вечно, если страница так и не поднялась.</p>
     */
    const val READY_TIMEOUT_MS: Long = 20_000

    /** Раздел, куда попадают присланные файлы: там живёт загрузка в хранилище. */
    const val FILES_PATH: String = "/files"

    /**
     * Раздел оболочки, который надо открыть для присланных файлов.
     *
     * <p>Отдельная функция, а не константа в вызове: правило проверяется
     * JVM-тестом, а ошибка в нём означает «файл уехал не туда» и видна только
     * на телефоне.</p>
     */
    fun targetPath(): String = FILES_PATH

    /**
     * Пауза после загрузки страницы перед передачей файлов.
     *
     * <p>`onPageFinished` наступает до того, как React смонтирует обработчик
     * события, поэтому сразу отдать файлы — значит отдать их в пустоту.
     * Пауза короткая: она нужна только на монтирование, а не на сеть.
     * Приёмник, который веб ищет в `window`, объявлен в {@link #SUBMIT_SCRIPT}.</p>
     */
    const val POST_LOAD_DELAY_MS: Long = 1_200

    /**
     * Что страница получает от приложения.
     *
     * <p>Только адреса `content://` и имена. Схему проверяем до вызова
     * скрипта ({@link #sanitizeUri}): `file://` из чужого интента не должен
     * попадать в страницу. Байты не передаём — их читает сам WebView при
     * загрузке формы, а `@JavascriptInterface` умеет только строки.</p>
     */
    fun payload(uris: List<String>, names: List<String>): String {
        return buildString {
            append("{\"uris\":[")
            uris.forEachIndexed { index, uri ->
                if (index > 0) append(',')
                append('"').append(escapeJson(uri)).append('"')
            }
            append("],\"names\":[")
            names.forEachIndexed { index, name ->
                if (index > 0) append(',')
                append('"').append(escapeJson(name)).append('"')
            }
            append("]}")
        }
    }

    /**
     * Адрес файла, который можно отдать странице.
     *
     * <p>Разрешён только `content://`: `file://` из чужого интента — это
     * прямой доступ к произвольному пути на диске, а `data:` и `javascript:`
     * в адресе — попытка исполнить код в нашей странице.</p>
     */
    fun sanitizeUri(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        if (!value.startsWith("content://", ignoreCase = true)) return null
        return value
    }

    /** Экранирование строки для JSON без внешних зависимостей. */
    fun escapeJson(value: String): String {
        val out = StringBuilder(value.length + 8)
        value.forEach { ch ->
            when (ch) {
                '\\' -> out.append("\\\\")
                '"' -> out.append("\\\"")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (ch.code < 0x20) out.append("\\u%04x".format(ch.code)) else out.append(ch)
            }
        }
        return out.toString()
    }

    /**
     * Скрипт приёма файлов в странице.
     *
     * <p>Событие `corvex-share-files` — единственный контракт между оболочкой
     * и вебом. Если веб его не слушает (старая версия на сервере), файл
     * просто не появится — и это заметно, потому что приложение скажет
     * «не удалось передать файл», а не промолчит.</p>
     */
    val SUBMIT_SCRIPT: String = """
        (function () {
          if (window.__corvexShareBridge) { return; }
          window.__corvexShareBridge = true;
          window.__corvexShellShare = function (payload) {
            try {
              window.dispatchEvent(new CustomEvent('corvex-share-files', { detail: JSON.parse(payload) }));
              return true;
            } catch (e) { return false; }
          };
        })();
    """.trimIndent()

    /**
     * Отображаемое имя файла из `content://`.
     *
     * <p>Имя нужно для сообщения «загружаю X»: без него человек видит
     * «загружаю файл». Когда провайдер имени не отдаёт — возвращаем `null`,
     * а не выдумываем: придуманное имя потом окажется не тем, что на сервере.</p>
     */
    fun displayName(resolver: ContentResolver, uri: android.net.Uri): String? {
        return try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
                }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Сколько файлов принимаем за один раз.
     *
     * <p>Проводник может прислать сотни файлов сразу; грузить их в веб
     * одним пакетом — это сотни одновременных `fetch` и гарантированный
     * отказ сервера. Десять — ровно столько, сколько веб-клиент разрешает
     * приложить к одному письму (`DRAFT_LIMITS.maxFiles`).</p>
     */
    const val MAX_FILES: Int = 10
}
