package com.corvex.mobile.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Тёмная палитра нативного клиента.
 *
 * <p>Значения — те же, что `[data-theme="dark"]` в
 * `frontend/src/index.css`: один продукт не должен перекрашиваться при
 * переходе с ноутбука на телефон. Контраст к фону `Surface` проверяется
 * сторожем `test_dark_theme_palette.py` для веба, а здесь повторены байт в
 * байт — расхождение было бы видно как «другое приложение».</p>
 *
 * <p>Почему это важно именно для оболочки. Нативные элементы вокруг WebView —
 * панель навигации, кнопки, экран ошибки. Если они остаются белыми, а веб
 * тёмный, переход между разделом и экраном ошибки выглядит как вспышка.</p>
 */
object CorvexDarkColors {
    val Canvas = Color(0xFF0A0B0D)
    val Surface = Color(0xFF1A1B1E)
    val Chrome = Color(0xFF121316)

    val Ink = Color(0xFFF2F2F0)
    val InkSoft = Color(0xFFE4E4E0)
    val Muted = Color(0xFFB8BCC6)
    val Faint = Color(0xFF9498A4)

    val Line = Color(0xFF2A2B30)

    val Accent = Color(0xFF5B6FF5)
    val AccentDark = Color(0xFF3E53C9)
    val AccentSoft = Color(0xFF2A2838)

    // Боковая панель в вебе задана фиксированными токенами Tailwind (она
    // тёмная в обеих темах), а не переменными темы: берём оттуда.
    val Sidebar = Color(0xFF0B1221)
    val SidebarText = Color(0xFFCBD5E1)
    val SidebarMuted = Color(0xFF94A3B8)
}
