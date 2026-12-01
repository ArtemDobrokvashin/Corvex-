package ru.corvex.crm.crm;

import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CrmExceptionTest {

    @Test
    void rateLimitAndServerErrorsAreRetryable() {
        assertTrue(new CrmException("лимит", 429).isRetryable());
        assertTrue(new CrmException("портал упал", 500).isRetryable());
        assertTrue(new CrmException("шлюз", 503).isRetryable());
    }

    @Test
    void dataErrorsAreNotRetryable() {
        assertFalse(new CrmException("неверная дата", 400).isRetryable());
        assertFalse(new CrmException("нет доступа", 403).isRetryable());
        assertFalse(new CrmException("не найдено", 404).isRetryable());
    }

    @Test
    void transportErrorIsRetryableAndKeepsCause() {
        IOException cause = new IOException("таймаут");
        CrmException error = CrmException.transport("портал недоступен", cause);

        assertEquals(0, error.statusCode());
        assertTrue(error.isRetryable());
        assertSame(cause, error.getCause());
    }
}
