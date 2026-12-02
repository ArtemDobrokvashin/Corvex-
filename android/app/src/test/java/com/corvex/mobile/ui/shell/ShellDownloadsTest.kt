package com.corvex.mobile.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Проверки частей сохранения файла, которым не нужен Android.
 *
 * <p>Запись в MediaStore здесь не проверяется: для неё нужен ContentResolver,
 * то есть эмулятор. А вот чистка имени — единственное, что стоит между именем
 * файла из письма и путём на диске, и ошибиться в ней дорого: `../../` в
 * имени вложения означал бы запись вне «Загрузок».</p>
 */
class ShellDownloadsTest {

    @Test
    fun `путь в имени файла отбрасывается`() {
        assertEquals("report.pdf", ShellDownloads.sanitizeFileName("../../etc/report.pdf"))
        assertEquals("report.pdf", ShellDownloads.sanitizeFileName("C:\\Users\\ivan\\report.pdf"))
        assertEquals("report.pdf", ShellDownloads.sanitizeFileName("/sdcard/Download/report.pdf"))
    }

    @Test
    fun `имя без последнего сегмента заменяется на file`() {
        assertEquals("file", ShellDownloads.sanitizeFileName(null))
        assertEquals("file", ShellDownloads.sanitizeFileName(""))
        assertEquals("file", ShellDownloads.sanitizeFileName("   "))
        assertEquals("file", ShellDownloads.sanitizeFileName(".."))
        assertEquals("file", ShellDownloads.sanitizeFileName("."))
        assertEquals("file", ShellDownloads.sanitizeFileName("../../"))
    }

    @Test
    fun `служебные символы пути не проходят`() {
        // Двоеточие и обратная косая черта недопустимы в имени файла на
        // Android: первое ломает MediaStore, второе — разделитель в Windows.
        assertFalse(ShellDownloads.sanitizeFileName("a:b.txt").contains(':'))
        assertFalse(ShellDownloads.sanitizeFileName("a\\b.txt").contains('\\'))
        assertFalse(ShellDownloads.sanitizeFileName("a\u0000b.txt").contains('\u0000'))
    }

    @Test
    fun `кириллица и обычная пунктуация сохраняются`() {
        // Русские имена — норма для этого продукта: вычищать их нельзя.
        assertEquals("Отчёт за май.pdf", ShellDownloads.sanitizeFileName("Отчёт за май.pdf"))
        assertEquals("смета (1).xlsx", ShellDownloads.sanitizeFileName("смета (1).xlsx"))
    }

    @Test
    fun `длинное имя обрезается`() {
        val long = "a".repeat(400) + ".pdf"
        assertTrue(ShellDownloads.sanitizeFileName(long).length <= 120)
    }

    @Test
    fun `mime берётся из расширения, если сервер его не прислал`() {
        assertEquals("application/pdf", ShellDownloads.mimeForName("report.pdf"))
        assertEquals("image/jpeg", ShellDownloads.mimeForName("photo.JPG"))
        assertEquals(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            ShellDownloads.mimeForName("dogovor.docx")
        )
        // Серверный тип важнее догадки по расширению.
        assertEquals("image/png", ShellDownloads.mimeForName("photo.png", "image/png"))
        // octet-stream — это «не знаю», а не тип: подменяем на известный.
        assertEquals("application/pdf", ShellDownloads.mimeForName("report.pdf", "application/octet-stream"))
    }

    @Test
    fun `неизвестное расширение остаётся octet-stream`() {
        assertEquals("application/octet-stream", ShellDownloads.mimeForName("data.unknownext"))
        assertEquals("application/octet-stream", ShellDownloads.mimeForName("noextension"))
    }

    @Test
    fun `оценка размера base64 не занижает`() {
        // 4 символа base64 — 3 байта; формула округляет вниз, поэтому для
        // проверки предела нельзя получить «меньше, чем есть на самом деле»:
        // (4/4)*3 == 3, и это точное значение.
        assertEquals(3L, ShellDownloads.byteLengthOfBase64("AAAA"))
        assertEquals(0L, ShellDownloads.byteLengthOfBase64(""))
        val oneMegabyte = "A".repeat(1024 * 1024)
        assertEquals(786_432L, ShellDownloads.byteLengthOfBase64(oneMegabyte))
    }

    @Test
    fun `предел файла совпадает с бюджетом веб-клиента`() {
        // SEND_LIMITS.requestBudgetBytes в frontend/src/features/mail/drafts.ts.
        assertEquals(26 * 1024 * 1024, ShellDownloads.MAX_BYTES)
        // Должно помещаться в Int: размер файла считается в байтах на JVM.
        assertTrue(ShellDownloads.MAX_BYTES < Int.MAX_VALUE)
    }
}
