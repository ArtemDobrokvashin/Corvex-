package com.corvex.mobile.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Состав нижней панели.
 *
 * <p>Порядок и адреса разделов — не косметика: панель повторяет
 * `frontend/src/app/AppShell.tsx`, и если адрес разойдётся с вебом, раздел
 * откроется пустым (404 внутри SPA). Тест держит оба свойства вместе.</p>
 */
class ShellSectionTest {

    @Test
    fun `порядок разделов как в вебе`() {
        assertEquals(
            listOf("MAIL", "CHAT", "CALENDAR", "FILES", "ADMIN"),
            ShellSection.entries.map { it.name }
        )
    }

    @Test
    fun `адреса разделов совпадают с вебом`() {
        assertEquals(
            listOf("/mail", "/chat", "/calendar", "/files", "/admin"),
            ShellSection.entries.map { it.path }
        )
    }

    @Test
    fun `адреса разделов уникальны`() {
        val paths = ShellSection.entries.map { it.path }
        assertEquals(paths.size, paths.toSet().size)
    }

    @Test
    fun `у каждого раздела есть подпись`() {
        ShellSection.entries.forEach { section ->
            assertNotEquals("", section.label.trim())
        }
    }
}
