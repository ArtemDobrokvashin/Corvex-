package com.corvex.mobile.data.notifications

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Поиск папки «Входящие» по названию.
 *
 * <p>Идентификаторы папок на сервере Corvex — не имена, поэтому папку
 * приходится искать по названию. Ошибка здесь означает опрос не той папки:
 * уведомлений о письмах не будет, и это не выглядит как поломка.</p>
 */
class ServerMailSyncTest {

    @Test
    fun `английское и русское название входящих узнаются`() {
        assertTrue(ServerMailSync.isInboxName("INBOX"))
        assertTrue(ServerMailSync.isInboxName("inbox"))
        assertTrue(ServerMailSync.isInboxName("Входящие"))
        assertTrue(ServerMailSync.isInboxName(" входящие "))
    }

    @Test
    fun `другие папки не считаются входящими`() {
        assertFalse(ServerMailSync.isInboxName("Отправленные"))
        assertFalse(ServerMailSync.isInboxName("Sent"))
        assertFalse(ServerMailSync.isInboxName("Корзина"))
        assertFalse(ServerMailSync.isInboxName(""))
    }
}
