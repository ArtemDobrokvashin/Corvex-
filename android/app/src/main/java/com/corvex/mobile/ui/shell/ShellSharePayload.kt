package com.corvex.mobile.ui.shell

import android.net.Uri

/**
 * Данные для передачи присланных файлов в страницу.
 *
 * <p>Собирается один раз на набор файлов: если пересобирать на каждую
 * рекомпозицию, WebView получит новый JSON и передаст файлы повторно — то
 * есть загрузит их дважды.</p>
 */
object ShellSharePayload {

    /**
     * JSON для страницы или `null`, если файлов нет.
     *
     * <p>Имена берём через {@link ShellShare.displayName} там, где есть
     * `ContentResolver`; здесь — только адреса и запасные имена из последнего
     * сегмента пути. Имя нужно для сообщения «загружаю X», а не для загрузки:
     * загрузку делает веб, и он спросит имя у самого файла.</p>
     */
    fun of(uris: List<String>?): String? {
        if (uris.isNullOrEmpty()) {
            return null
        }
        val safe = uris.mapNotNull { ShellShare.sanitizeUri(it) }.take(ShellShare.MAX_FILES)
        if (safe.isEmpty()) {
            return null
        }
        val names = safe.map { uri ->
            Uri.parse(uri).lastPathSegment?.substringAfterLast('/') ?: "файл"
        }
        return ShellShare.payload(safe, names)
    }
}
