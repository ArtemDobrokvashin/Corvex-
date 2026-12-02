package com.corvex.mobile.data.notifications

import com.corvex.mobile.data.network.api.MailApi
import com.corvex.mobile.data.network.api.MailSummaryDto

/**
 * Проверка новых писем на сервере Corvex для фоновой синхронизации.
 *
 * <p>Зачем. `MailSyncWorker` умел только IMAP: для сервера Corvex писем «в
 * фоне» не существовало вовсе, и уведомления о новой почте приходили, только
 * если ящик подключён по IMAP, а не через сам Corvex. В оболочке это самая
 * заметная дыра: приложение показывает веб-клиент, но не сообщает о письмах.</p>
 *
 * <p>Почему не WebSocket. У веба есть живой канал, но он живёт, пока открыт
 * WebView. Уведомление нужно как раз тогда, когда приложение закрыто —
 * значит источник должен быть опросным, из фоновой задачи. Пушей без Google
 * (FCM) у нас нет; это отдельная задача с собственным relay.</p>
 *
 * <p>Что считается новым. Не «сколько непрочитанных», а какие именно письма
 * появились: после прочтения одного письма и прихода другого счётчик не
 * меняется, и уведомление молчало бы. Сравниваем идентификаторы.</p>
 */
class ServerMailSync(private val mailApi: MailApi) {

    /**
     * Список входящих за один опрос.
     *
     * <p>30 — столько же, сколько отдаёт веб-клиент на экран, и этого хватает,
     * чтобы увидеть пачку новых писем между опросами. Фоновой задаче не нужен
     * весь ящик: она отвечает на вопрос «что появилось», а не «что там есть».</p>
     */
    private val pageSize = 30

    /** Результат опроса: письма и папка, в которой их искали. */
    data class Snapshot(val folderId: String, val mails: List<MailSummaryDto>)

    /**
     * Найти папку «Входящие» и прочитать её.
     *
     * <p>Папку не угадываем: у сервера идентификаторы папок — это не имена
     * (`INBOX` — соглашение IMAP, а не Corvex). Ищем сначала по имени, потом
     * берём первую папку, если имя не совпало ни с одним известным
     * вариантом: пустой опрос хуже приблизительного.</p>
     */
    suspend fun fetchInbox(): Result<Snapshot> {
        val foldersResponse = mailApi.getFolders()
        if (!foldersResponse.isSuccessful) {
            return Result.failure(IllegalStateException("folders HTTP ${foldersResponse.code()}"))
        }
        val folders = foldersResponse.body().orEmpty()
        if (folders.isEmpty()) {
            return Result.failure(IllegalStateException("нет папок"))
        }
        val inbox = folders.firstOrNull { isInboxName(it.name) } ?: folders.first()

        val messagesResponse = mailApi.getMessages(folderId = inbox.id, limit = pageSize)
        if (!messagesResponse.isSuccessful) {
            return Result.failure(IllegalStateException("messages HTTP ${messagesResponse.code()}"))
        }
        return Result.success(Snapshot(inbox.id, messagesResponse.body().orEmpty()))
    }

    companion object {
        /**
         * Названия «Входящих» на обоих языках интерфейса плюс соглашение IMAP.
         *
         * <p>Функция в companion, а не в классе: правило проверяется тестом без
         * Retrofit и без сети — а ошибиться здесь легко, потому что промах
         * выглядит как «уведомлений нет», а не как ошибка.</p>
         */
        fun isInboxName(name: String): Boolean {
            val normalized = name.trim().lowercase()
            return normalized in INBOX_NAMES
        }

        private val INBOX_NAMES = setOf(
            "inbox",
            "входящие",
            "входящее",
            "входящая почта"
        )
    }
}

/**
 * Сравнение опросов: что считать новым письмом.
 *
 * <p>Вынесено из воркера в чистую функцию, потому что здесь легче всего
 * ошибиться незаметно: ошибка не падает, а просто «не приходит уведомление».</p>
 */
object NewMailDiff {

    /**
     * Письма, которых не было в прошлом опросе.
     *
     * <p>Первый запуск (`previous == null`) новым не считается: иначе после
     * установки человек получил бы «30 новых писем», и это выглядело бы как
     * поломка, а не как новость.</p>
     */
    fun fresh(
        current: List<MailSummaryDto>,
        previous: Set<String>?
    ): List<MailSummaryDto> {
        if (previous == null) {
            return emptyList()
        }
        return current.filter { it.id !in previous }
    }
}
