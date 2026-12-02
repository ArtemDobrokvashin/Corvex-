package com.corvex.mobile.ui.shell

/**
 * Адрес раздела веб-клиента для WebView.
 *
 * <p>Почему отдельная функция. Каждый раздел нижней панели — свой WebView, и
 * навигация раздела обязана открывать именно его (`/chat`, `/calendar`, …), а
 * не всегда `/mail`: иначе «Чаты» показывали бы почту. Ошибка здесь стоит
 * ровно одного раздела, а проверяется она в JVM-тесте, без эмулятора.</p>
 *
 * <p>Адрес сервера приходит от пользователя при входе и может быть записан как
 * `https://mail.company.local/` — хвостовой слэш убираем, иначе получится
 * двойной (`//chat`).</p>
 */
fun shellUrlFor(serverUrl: String, path: String): String {
    val base = serverUrl.trim().trimEnd('/')
    // Ведущие слэши убираем, а не добавляем: `//chat` сервер не отдаст.
    val tail = path.trim().trimStart('/')
    return if (tail.isEmpty()) base else "$base/$tail"
}

/**
 * Путь раздела по умолчанию.
 *
 * <p>Почта — первый экран веб-клиента и точка входа после входа в систему
 * (`LoginPage` в вебе делает `navigate('/mail')`).</p>
 */
const val SHELL_DEFAULT_PATH: String = "/mail"
