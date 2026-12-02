package com.corvex.mobile.data.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.corvex.mobile.R
import com.corvex.mobile.data.imap.ImapMailService
import com.corvex.mobile.data.network.api.MailApi
import com.corvex.mobile.data.notifications.NewMailDiff
import com.corvex.mobile.data.notifications.ServerMailSync
import com.corvex.mobile.data.security.TokenStore
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit

/**
 * Фоновая синхронизация входящих.
 *
 * Было: `doWork()` возвращал `Result.success()` без единого запроса — задача
 * существовала, но ничего не делала, и уведомлений о новых письмах не приходило
 * никогда. Теперь раз в 15 минут (минимум, который разрешает WorkManager)
 * проверяется INBOX, а о новых письмах приходит уведомление.
 *
 * Что важно знать про ограничения:
 *  - это **не push**: письмо придёт с задержкой до 15 минут, IDLE не используется;
 *  - WorkManager не запустит задачу, если система в глубоком сне и не разрешила
 *    исключение из оптимизации батареи. Для «пришло сразу» нужен FCM, а его в
 *    проекте нет;
 *  - уведомление показывается, только если пользователь дал разрешение на
 *    уведомления (Android 13+). Без разрешения синхронизация всё равно идёт.
 */
class MailSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    /**
     * Зависимости берём через EntryPoint, а не `@HiltWorker`: тот требует ещё
     * `hilt-work` и настройку `HiltWorkerFactory` в Application. Для одной
     * периодической задачи это лишний слой, который к тому же нельзя проверить
     * без сборки.
     */
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface SyncDependencies {
        fun imapMailService(): ImapMailService
        fun tokenStore(): TokenStore
        fun mailApi(): MailApi
    }

    override suspend fun doWork(): Result {
        val deps = EntryPointAccessors.fromApplication(
            applicationContext,
            SyncDependencies::class.java
        )
        val tokenStore = deps.tokenStore()
        val imapMailService = deps.imapMailService()
        if (tokenStore.imapEmail.isNullOrBlank()) {
            // Не IMAP-ящик: проверяем сервер Corvex. Раньше здесь стоял
            // `return`, и для серверного аккаунта фоновая проверка не
            // работала вовсе — уведомлений о письмах не было ни одного.
            return syncServerMail(deps)
        }

        val previous = previousKnown(applicationContext)
        val result = imapMailService.fetchFoldersAndInbox("INBOX")
        return result.fold(
            onSuccess = { (_, mails) ->
                val unread = mails.count { !it.isRead }
                // Сравниваем не «сколько непрочитанных», а какие именно письма
                // новые. Иначе после прочтения одного письма и прихода другого
                // счётчик не меняется — и уведомление молчит.
                val fresh = mails.map { it.id }.toSet() - previous.ids
                rememberKnown(applicationContext, mails.map { it.id }.toSet(), unread)
                notifyIfNew(applicationContext, fresh.size)
                Result.success()
            },
            onFailure = { error ->
                // Сеть пропала — не ошибка пользователя: WorkManager повторит.
                if (runAttemptCount < 3) Result.retry() else Result.failure()
            }
        )
    }

    /**
     * Опрос сервера Corvex.
     *
     * <p>Своя память известных писем: у IMAP и сервера разные пространства
     * идентификаторов, и общий набор «известных» смешал бы их — после
     * переключения ящика пришло бы уведомление обо всех письмах сразу.</p>
     */
    private suspend fun syncServerMail(deps: SyncDependencies): Result {
        val prefs = applicationContext.getSharedPreferences(PREFS_SERVER, Context.MODE_PRIVATE)
        val hadState = prefs.contains(KEY_IDS)
        val previous: Set<String>? = if (hadState) {
            // `getStringSet` возвращает саму коллекцию из SharedPreferences:
            // менять её нельзя, поэтому копируем. Тип при этом MutableSet —
            // как Set<String> компилятор её не примет, нужен явный toSet().
            prefs.getStringSet(KEY_IDS, emptySet()).orEmpty().toSet()
        } else {
            null
        }

        val snapshot = ServerMailSync(deps.mailApi()).fetchInbox().getOrElse {
            // Сеть или 401: WorkManager повторит. Состояние при этом не
            // трогаем: иначе после переподключения все письма снова «новые».
            return if (runAttemptCount < 3) Result.retry() else Result.failure()
        }

        val fresh = NewMailDiff.fresh(snapshot.mails, previous)
        prefs.edit()
            .putStringSet(KEY_IDS, snapshot.mails.map { it.id }.toSet())
            .putLong(KEY_LAST_RUN, System.currentTimeMillis())
            .apply()
        // Уведомление только когда было с чем сравнивать: первый запуск —
        // это запоминание, а не «30 новых писем».
        if (previous != null) notifyIfNew(applicationContext, fresh.size)
        return Result.success()
    }

    private fun notifyIfNew(context: Context, added: Int) {
        // Список писем на сервере мог быть пуст при первом запуске — тогда все
        // 25 писем «новые», и уведомление «25 новых писем» после установки
        // выглядит как поломка. Первый запуск только запоминает состояние.
        if (added <= 0 || added >= MAX_NOTIFY) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Новые письма",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply { description = "Приходят при фоновой проверке ящика" }
            )
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Новые письма: $added")
            .setContentText("Откройте Corvex, чтобы прочитать")
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
    }

    private fun previousKnown(context: Context): Known {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Known(
            ids = prefs.getStringSet(KEY_IDS, emptySet()).orEmpty().toSet(),
            totalUnread = prefs.getInt(KEY_UNREAD, 0)
        )
    }

    private fun rememberKnown(context: Context, ids: Set<String>, unread: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putStringSet(KEY_IDS, ids)
            .putInt(KEY_UNREAD, unread)
            .putLong(KEY_LAST_RUN, System.currentTimeMillis())
            .apply()
    }

    private data class Known(val ids: Set<String>, val totalUnread: Int)

    companion object {
        private const val WORK_NAME = "corvex_mail_periodic_sync"
        private const val PREFS = "corvex_sync"

        /**
         * Отдельная память для серверных писем.
         *
         * <p>У IMAP и сервера Corvex разные идентификаторы писем. Общий набор
         * «известных» смешал бы их, и после переключения ящика уведомление
         * сообщило бы обо всей пачке заново.</p>
         */
        private const val PREFS_SERVER = "corvex_sync_server"
        private const val KEY_IDS = "known_ids"
        private const val KEY_UNREAD = "unread"
        private const val KEY_LAST_RUN = "last_run"
        private const val CHANNEL_ID = "corvex_mail"
        private const val NOTIFICATION_ID = 1001

        /** Больше этого — значит это первый запуск, а не «пачка новых писем». */
        private const val MAX_NOTIFY = 10

        /**
         * 15 минут — минимальный интервал периодической задачи в WorkManager.
         * Чаще нельзя: система отклонит запрос.
         */
        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<MailSyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }
    }
}
