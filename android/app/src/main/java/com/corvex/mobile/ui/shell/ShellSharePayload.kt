package com.corvex.mobile.ui.shell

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

    /**
     * Имя по адресу: последний сегмент, если он похож на имя файла.
     *
     * <p>Разбор строкой, а не через `android.net.Uri`: этот объект — часть
     * Android SDK, и в JVM-тестах его методы — заглушки, которые бросают
     * `RuntimeException: Method not mocked`. Именно так этот файл и уронил
     * пять тестов на машине. Логика чистая, значит и зависимость ей не нужна:
     * `content://media/downloads/Договор.pdf` → `Договор.pdf`.</p>
     */
    private fun fallbackName(uri: String): String {
        val segment = uri.substringAfterLast('/').substringBefore('?').substringBefore('#')
        return if (segment.contains('.') && segment.length > 1) segment else FALLBACK_NAME
    }

    /** Так файл называется в интерфейсе, если провайдер имени не отдал. */
    const val FALLBACK_NAME: String = "файл"
}
