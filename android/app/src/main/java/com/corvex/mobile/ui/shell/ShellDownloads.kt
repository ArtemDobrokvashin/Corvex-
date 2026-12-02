package com.corvex.mobile.ui.shell

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/**
 * Сохранение файлов из веб-клиента в «Загрузки».
 *
 * <p>Зачем отдельный класс. В браузере скачивание делает сам браузер, и
 * веб-клиент об этом не думает: `MailPage` создаёт blob, делает ссылку с
 * атрибутом `download` и кликает по ней. В WebView этот клик не значит
 * ничего — файл молча исчезает. Человек нажимает «Скачать» и не получает
 * ничего, без ошибки.</p>
 *
 * <p>Почему MediaStore, а не папка приложения. Файл должен лежать там, где
 * его найдёт файловый менеджер и почта получит через share. Папка приложения
 * видна только ему, и «скачал, а найти не могу» — это не скачивание.</p>
 *
 * <p>Имя файла приходит со стороны сервера, то есть контролируется не нами:
 * `../` в нём означал бы запись вне «Загрузок». Поэтому имя чистится
 * ({@link #sanitizeFileName}) до любого использования в пути.</p>
 */
object ShellDownloads {

    /**
     * Предел на один файл.
     *
     * <p>26 МиБ — не произвольное число: это бюджет запроса веб-клиента
     * (`SEND_LIMITS.requestBudgetBytes` в `frontend/src/features/mail/drafts.ts`,
     * совпадает с лимитом nginx). Файл больше через почту всё равно не
     * отправится, и декодировать его в память ради сохранения незачем.</p>
     */
    const val MAX_BYTES: Int = 26 * 1024 * 1024

    /**
     * Имя без пути и без управляющих символов.
     *
     * <p>Берём только последний сегмент: всё до него — попытка выйти из папки.
     * `..` и `.` как имя недопустимы. Пустое имя заменяется на `file`.</p>
     */
    fun sanitizeFileName(raw: String?, fallbackExtension: String = ""): String {
        val lastSegment = (raw ?: "")
            .replace('\\', '/')
            .substringAfterLast('/')
            .filter { it.isLetterOrDigit() || it in " ._-()[]{}@+=,;!#&" }
            .trim()
        val clean = when {
            lastSegment.isEmpty() -> "file$fallbackExtension"
            lastSegment == "." || lastSegment == ".." -> "file$fallbackExtension"
            else -> lastSegment
        }
        // Длинные имена обрезают ФС и неудобны в списке: 120 символов хватает.
        return if (clean.length > 120) clean.take(120) else clean
    }

    /**
     * MIME по расширению, когда сервер его не прислал.
     *
     * <p>`application/octet-stream` — честный ответ «не знаю», но с ним
     * Android не откроет файл по нажатию. Несколько частых типов знаем.</p>
     */
    fun mimeForName(name: String, provided: String? = null): String {
        if (!provided.isNullOrBlank() && provided != "application/octet-stream") {
            return provided
        }
        return when (name.substringAfterLast('.', "").lowercase()) {
            "pdf" -> "application/pdf"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "txt", "log" -> "text/plain"
            "csv" -> "text/csv"
            "html", "htm" -> "text/html"
            "json" -> "application/json"
            "zip" -> "application/zip"
            "doc" -> "application/msword"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xls" -> "application/vnd.ms-excel"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "ppt" -> "application/vnd.ms-powerpoint"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "eml" -> "message/rfc822"
            else -> "application/octet-stream"
        }
    }

    /** Хватит ли места по нашему пределу: проверяется до декодирования base64. */
    fun byteLengthOfBase64(encoded: String): Long = (encoded.length.toLong() / 4) * 3

    /**
     * Записать байты в «Загрузки».
     *
     * <p>API 29+ — через MediaStore: файл сразу виден другим приложениям, а
     * разрешение на запись не нужно. На 26–28 такого API нет, и запись идёт
     * напрямую в публичную папку — там разрешение `WRITE_EXTERNAL_STORAGE`
     * выдаётся при установке из манифеста, потому что приложение ставится
     * не из Play, а с сервера организации.</p>
     *
     * @return URI сохранённого файла или `null`, если записать не удалось
     */
    fun save(context: Context, fileName: String, mimeType: String, bytes: ByteArray): Uri? {
        val name = sanitizeFileName(fileName)
        val mime = mimeForName(name, mimeType)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && !canWritePublicDownloads(context)) {
            // Разрешение не выдано: вызывающий покажет «нет доступа к
            // хранилищу» вместо общего «не удалось сохранить».
            return null
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveViaMediaStore(context, name, mime, bytes)
        } else {
            saveToPublicDownloads(context, name, mime, bytes)
        }
    }

    /**
     * Есть ли право писать в публичные «Загрузки» (только API 26–28).
     *
     * <p>Проверка нужна отдельно от записи: на 26–28 `mkdirs()`/`writeBytes`
     * могут «удаться» в приватной песочнице и не дать файл там, где его
     * найдёт файловый менеджер. Явный отказ честнее тихой подмены места.</p>
     */
    fun canWritePublicDownloads(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return true
        }
        return context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    /**
     * Скачать файл по серверному адресу системным менеджером загрузок.
     *
     * <p>Почему не через мост, как `blob:`. Менеджер качает сам, в фоне: не
     * занимает память приложения, докачивает после закрытия и показывает
     * обычное уведомление.</p>
     *
     * <p>Cookie передаём обязательно: сессия веб-клиента живёт в WebView, без
     * неё адрес вернёт 401. Заголовок `Authorization` сюда не передаётся
     * намеренно — веб-клиент ставит Bearer на конкретный `fetch`
     * (`frontend/src/api/httpClient.ts`), а в ссылке его нет; придумывать
     * способ его достать значит расширять мост ради сценария, которого в вебе
     * нет: вложения приходят через `blob:`.</p>
     *
     * @return идентификатор загрузки или `null`, если запрос отклонён
     */
    fun downloadViaManager(
        context: Context,
        url: String,
        fileName: String
    ): Long? {
        val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return null
        val scheme = parsed.scheme?.lowercase()
        // file:// и content:// здесь недопустимы: менеджер ходит только по
        // сети, а локальные схемы пришли бы из подделанной ссылки.
        if (scheme != "http" && scheme != "https") {
            return null
        }
        return try {
            val request = DownloadManager.Request(parsed)
                .setTitle(sanitizeFileName(fileName))
                .setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                )
                // Менеджер — системное приложение, поэтому пишет в публичные
                // «Загрузки» без разрешений на любой версии Android.
                .setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS,
                    sanitizeFileName(fileName)
                )
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false)

            val cookie = android.webkit.CookieManager.getInstance().getCookie(url)
            if (!cookie.isNullOrBlank()) {
                request.addRequestHeader("Cookie", cookie)
            }

            val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
                ?: return null
            manager.enqueue(request)
        } catch (e: Exception) {
            // SecurityException на чужое хранилище, IllegalArgumentException на
            // невалидный адрес: оба означают «не начали», а не «начали и упали».
            null
        }
    }

    private fun saveViaMediaStore(
        context: Context,
        name: String,
        mime: String,
        bytes: ByteArray
    ): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        // RELATIVE_PATH относителен: без него файл ляжет в корень хранилища.
        values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return null
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        } catch (e: Exception) {
            // Недописанный файл не должен остаться в «Загрузках»: он выглядит
            // как настоящий, но не открывается.
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    private fun saveToPublicDownloads(
        context: Context,
        name: String,
        mime: String,
        bytes: ByteArray
    ): Uri? {
        return try {
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!dir.exists() && !dir.mkdirs()) {
                return null
            }
            // Не перезаписываем одноимённые: «отчёт.pdf» и «отчёт (1).pdf»
            // лучше, чем молча потерянный первый файл.
            var file = File(dir, name)
            var counter = 1
            while (file.exists()) {
                val base = name.substringBeforeLast('.', name)
                val ext = name.substringAfterLast('.', "")
                val suffix = if (ext.isEmpty()) "$base ($counter)" else "$base ($counter).$ext"
                file = File(dir, suffix)
                counter++
            }
            file.writeBytes(bytes)
            // Без сканирования файл не появится в «Загрузках» и откроется
            // «неизвестным типом»: на 8–9 системы ещё ждут медиасканер.
            MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf(mime), null)
            Uri.fromFile(file)
        } catch (e: Exception) {
            null
        }
    }
}
