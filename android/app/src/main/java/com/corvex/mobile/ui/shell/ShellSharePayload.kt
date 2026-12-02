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
     * <p>`names` приходят из `ContentResolver` (провайдер отдаёт настоящее имя
     * файла; `content://.../1234` сам по себе ничего не говорит). Имена
     * сопоставляются с адресами **до** фильтрации — иначе после отбрасывания
     * одного адреса имена съехали бы на единицу и веб загрузил бы «Договор» с
     * содержимым «Сметы». Если провайдер имени не дал, берём последний сегмент
     * адреса только когда он похож на имя файла.</p>
     */
    fun of(uris: List<String>?, names: List<String>? = null): String? {
        if (uris.isNullOrEmpty()) {
            return null
        }
        val safe = uris
            .mapIndexedNotNull { index, raw ->
                ShellShare.sanitizeUri(raw)?.let { uri -> uri to names?.getOrNull(index) }
            }
            .take(ShellShare.MAX_FILES)
        if (safe.isEmpty()) {
            return null
        }
        val resolved = safe.map { (uri, name) ->
            name?.takeIf { it.isNotBlank() } ?: fallbackName(uri)
        }
        return ShellShare.payload(safe.map { it.first }, resolved)
    }

    /** Имя по адресу: сегмент пути, если он похож на имя файла, иначе «файл». */
    private fun fallbackName(uri: String): String {
        val segment = Uri.parse(uri).lastPathSegment?.substringAfterLast('/').orEmpty()
        return if (segment.contains('.') && segment.length > 1) segment else FALLBACK_NAME
    }

    /** Так файл называется в интерфейсе, если провайдер имени не отдал. */
    const val FALLBACK_NAME: String = "файл"
}
