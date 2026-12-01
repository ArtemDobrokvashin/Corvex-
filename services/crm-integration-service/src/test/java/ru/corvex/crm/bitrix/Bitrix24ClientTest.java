package ru.corvex.crm.bitrix;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import ru.corvex.crm.crm.CrmException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Bitrix24ClientTest {

    private final Bitrix24Client client = new Bitrix24Client(new ObjectMapper());

    @Test
    void returnsResultOnSuccess() {
        JsonNode result = client.parseResponse("{\"result\":42}", "calendar.event.add");
        assertEquals(42, result.asInt());
    }

    @Test
    void queryLimitBecomesRetryable429() {
        // Битрикс отвечает HTTP 200 и кладёт ошибку в тело — по коду ответа это не видно
        CrmException error = assertThrows(CrmException.class, () -> client.parseResponse(
                "{\"error\":\"QUERY_LIMIT_EXCEEDED\",\"error_description\":\"Too many requests\"}",
                "calendar.event.add"));

        assertEquals(429, error.statusCode());
        assertTrue(error.isRetryable());
        assertTrue(error.getMessage().contains("QUERY_LIMIT_EXCEEDED"));
        assertTrue(error.getMessage().contains("Too many requests"));
    }

    @Test
    void dataErrorIsNotRetryable() {
        CrmException error = assertThrows(CrmException.class, () -> client.parseResponse(
                "{\"error\":\"ERROR_WRONG_DATE\",\"error_description\":\"bad date\"}",
                "calendar.event.add"));

        assertEquals(400, error.statusCode());
        assertFalse(error.isRetryable());
    }

    @Test
    void emptyBodyIsServerError() {
        assertThrows(CrmException.class, () -> client.parseResponse("", "calendar.event.add"));
        assertThrows(CrmException.class, () -> client.parseResponse(null, "calendar.event.add"));
    }

    @Test
    void nonJsonBodyIsServerError() {
        CrmException error = assertThrows(CrmException.class,
                () -> client.parseResponse("<html>502 Bad Gateway</html>", "calendar.event.add"));
        assertEquals(502, error.statusCode());
        assertTrue(error.isRetryable());
    }

    @Test
    void buildsMethodUrlWithSingleSlash() {
        assertEquals("https://portal.bitrix24.ru/rest/1/abc/calendar.event.add.json",
                Bitrix24Client.methodUrl("https://portal.bitrix24.ru",
                        "https://portal.bitrix24.ru/rest/1/abc/", "calendar.event.add"));
        assertEquals("https://portal.bitrix24.ru/rest/1/abc/calendar.event.add.json",
                Bitrix24Client.methodUrl("https://ignored", "https://portal.bitrix24.ru/rest/1/abc",
                        "calendar.event.add"));
    }

    @Test
    void fallsBackToBaseUrlWhenWebhookMissing() {
        assertEquals("https://portal.bitrix24.ru/rest/1/abc/calendar.event.add.json",
                Bitrix24Client.methodUrl("https://portal.bitrix24.ru/rest/1/abc/", null,
                        "calendar.event.add"));
    }
}
