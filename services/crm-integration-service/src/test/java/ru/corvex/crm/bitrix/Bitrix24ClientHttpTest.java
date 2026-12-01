package ru.corvex.crm.bitrix;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import ru.corvex.crm.crm.CrmException;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** Проверка HTTP-части клиента: адрес, метод, тело и разбор ответов. */
class Bitrix24ClientHttpTest {

    private static final String WEBHOOK = "https://portal.bitrix24.ru/rest/1/abc/";

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void postsJsonToMethodUrlAndReadsResult() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        Bitrix24Client client = new Bitrix24Client(mapper, builder.build());

        server.expect(requestTo(WEBHOOK + "calendar.event.add.json"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"result\":{\"id\":42}}", MediaType.APPLICATION_JSON));

        int id = client.call("https://portal.bitrix24.ru", WEBHOOK, "calendar.event.add",
                Map.of("name", "Встреча")).get("id").asInt();

        assertEquals(42, id);
        server.verify();
    }

    @Test
    void errorInBodyWithHttp200IsStillAnError() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        Bitrix24Client client = new Bitrix24Client(mapper, builder.build());

        // Битрикс отдаёт лимит с кодом 200 и ошибкой в теле
        server.expect(requestTo(WEBHOOK + "calendar.event.add.json"))
                .andRespond(withSuccess("{\"error\":\"QUERY_LIMIT_EXCEEDED\"}", MediaType.APPLICATION_JSON));

        CrmException error = assertThrows(CrmException.class,
                () -> client.call("https://portal.bitrix24.ru", WEBHOOK, "calendar.event.add", Map.of()));

        assertTrue(error.isRetryable());
        assertEquals(429, error.statusCode());
    }

    @Test
    void httpErrorBodyIsParsedNotSwallowed() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        Bitrix24Client client = new Bitrix24Client(mapper, builder.build());

        server.expect(requestTo(WEBHOOK + "calendar.event.update.json"))
                .andRespond(withStatus(HttpStatus.FORBIDDEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":\"INVALID_CREDENTIALS\"}"));

        CrmException error = assertThrows(CrmException.class,
                () -> client.call("https://portal.bitrix24.ru", WEBHOOK, "calendar.event.update", Map.of()));

        assertTrue(error.getMessage().contains("INVALID_CREDENTIALS"));
    }

    @Test
    void emptySuccessBodyIsServerError() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        Bitrix24Client client = new Bitrix24Client(mapper, builder.build());

        server.expect(requestTo(WEBHOOK + "crm.activity.add.json"))
                .andRespond(withStatus(HttpStatus.OK));

        CrmException error = assertThrows(CrmException.class,
                () -> client.call("https://portal.bitrix24.ru", WEBHOOK, "crm.activity.add", Map.of()));
        assertEquals(502, error.statusCode());
    }
}
