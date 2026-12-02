package com.corvex.mobile.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Масштаб текста из системных настроек.
 *
 * <p>В приложении нет браузерных настроек масштаба, поэтому единственный
 * источник — `fontScale` Android. Ошибка здесь не ломает сборку: она делает
 * текст нечитаемым или, наоборот, разъезжается вёрстка — то есть её видно
 * только на телефоне.</p>
 */
class ShellAppearanceTest {

    @Test
    fun `обычный масштаб остаётся обычным`() {
        assertEquals(100, ShellAppearance.textZoomFor(1.0f))
    }

    @Test
    fun `системные шаги Android доходят до WebView`() {
        // «Мелкий», «Крупный», «Очень крупный» в настройках Android.
        assertEquals(85, ShellAppearance.textZoomFor(0.85f))
        assertEquals(115, ShellAppearance.textZoomFor(1.15f))
        // 1.3 — предел: при большем вёрстка почты разъезжается.
        assertEquals(130, ShellAppearance.textZoomFor(1.3f))
    }

    @Test
    fun `слишком крупный масштаб ограничен`() {
        // Android позволяет 2.0 и больше: с таким веб-почта уходит в
        // горизонтальную прокрутку.
        assertEquals(160, ShellAppearance.textZoomFor(2.0f))
        assertEquals(160, ShellAppearance.textZoomFor(10.0f))
    }

    @Test
    fun `слишком мелкий масштаб не делает текст нечитаемым`() {
        assertEquals(85, ShellAppearance.textZoomFor(0.5f))
        assertEquals(85, ShellAppearance.textZoomFor(0.01f))
    }

    @Test
    fun `испорченная конфигурация даёт дефолт, а не ноль`() {
        assertEquals(100, ShellAppearance.textZoomFor(0f))
        assertEquals(100, ShellAppearance.textZoomFor(-1f))
        assertEquals(100, ShellAppearance.textZoomFor(Float.NaN))
    }
}
