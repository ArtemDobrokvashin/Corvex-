package com.corvex.mobile.data.notifications

import com.corvex.mobile.data.network.api.MailSummaryDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Что считать новым письмом.
 *
 * <p>Ошибка здесь не падает и не показывает ошибку: она просто не присылает
 * уведомление, и заметить это можно только по отсутствию уведомлений. Поэтому
 * правила проверяются отдельно от воркера и сети.</p>
 */
class NewMailDiffTest {

    private fun mail(id: String) = MailSummaryDto(
        id = id,
        uid = 1,
        subject = "Тема",
        sender = "sender@example.com"
    )

    @Test
    fun `первый запуск не даёт новых писем`() {
        // После установки «30 новых писем» — это не новость, а поломка.
        val current = listOf(mail("1"), mail("2"))
        assertTrue(NewMailDiff.fresh(current, null).isEmpty())
    }

    @Test
    fun `появившееся письмо считается новым`() {
        val current = listOf(mail("3"), mail("2"), mail("1"))
        val fresh = NewMailDiff.fresh(current, setOf("1", "2"))

        assertEquals(listOf("3"), fresh.map { it.id })
    }

    @Test
    fun `прочитанное письмо не делает остальные новыми`() {
        // Счётчик непрочитанных меняется и при чтении, поэтому сравниваем
        // идентификаторы, а не количество.
        val current = listOf(mail("1"), mail("2"))
        assertTrue(NewMailDiff.fresh(current, setOf("1", "2")).isEmpty())
    }

    @Test
    fun `новое письмо при неизменном числе непрочитанных видно`() {
        // Человек прочитал одно письмо, пришло другое: непрочитанных столько
        // же, и разница по счётчику была бы нулевой.
        val current = listOf(mail("1"), mail("2"), mail("3"))
        val fresh = NewMailDiff.fresh(current, setOf("1", "2"))

        assertEquals(listOf("3"), fresh.map { it.id })
    }

    @Test
    fun `порядок писем сохраняется`() {
        val current = listOf(mail("9"), mail("8"), mail("7"))
        val fresh = NewMailDiff.fresh(current, setOf("7"))

        assertEquals(listOf("9", "8"), fresh.map { it.id })
    }
}
