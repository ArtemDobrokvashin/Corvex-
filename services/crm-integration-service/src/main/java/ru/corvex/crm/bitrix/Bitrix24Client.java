package ru.corvex.crm.bitrix;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.util.Map;
import ru.corvex.crm.crm.CrmException;

/**
 * Низкоуровневый HTTP-клиент Битрикс24.
 *
 * <p>Входящий вебхук — это просто POST на
 * {@code https://portal/rest/<user_id>/<secret>/<method>.json}, тело JSON.
 * Отдельного {@code Authorization} нет: секрет уже в пути.</p>
 *
 * <p>Битрикс умеет отвечать HTTP 200 и при этом класть в тело
 * {@code {"error":"QUERY_LIMIT_EXCEEDED"}} — проверять только код ответа
 * недостаточно, поэтому тело разбирается всегда.</p>
 */
@Component
public class Bitrix24Client {

    /** Сколько ждать портал, прежде чем считать запрос потерянным. */
    private static final int TIMEOUT_MS = 10_000;

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    @Autowired
    public Bitrix24Client(ObjectMapper objectMapper) {
        this(objectMapper, RestClient.builder().requestFactory(timeoutFactory()).build());
    }

    /** Таймауты явные: без них зависший портал держит поток неограниченно. */
    private static ClientHttpRequestFactory timeoutFactory() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(TIMEOUT_MS);
        factory.setReadTimeout(TIMEOUT_MS);
        return factory;
    }

    Bitrix24Client(ObjectMapper objectMapper, RestClient restClient) {
        this.objectMapper = objectMapper;
        this.restClient = restClient;
    }

    /**
     * Вызвать метод портала.
     *
     * @param baseUrl   {@code https://portal.bitrix24.ru}
     * @param webhook   полный путь вебхука {@code https://portal/rest/1/abc}
     * @param method    имя метода: {@code calendar.event.add} и т.п.
     * @param params    параметры вызова
     * @return поле {@code result} ответа
     * @throws CrmException при ошибке транспорта или когда Битрикс вернул
     *                      {@code error} в теле
     */
    public JsonNode call(String baseUrl, String webhook, String method, Map<String, Object> params) {
        String url = methodUrl(baseUrl, webhook, method);
        String body;
        try {
            body = restClient.post()
                    .uri(url)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(params)
                    .retrieve()
                    // тело нужно разобрать даже при 4xx/5xx — там бывает причина
                    .onStatus(HttpStatusCode::isError, (request, response) -> { })
                    .body(String.class);
        } catch (ResourceAccessException e) {
            throw CrmException.transport("Битрикс24 недоступен: " + method, e);
        }
        return parseResponse(body, method);
    }

    JsonNode parseResponse(String body, String method) {
        if (body == null || body.isBlank()) {
            throw new CrmException("Битрикс24 вернул пустой ответ на " + method, 502);
        }
        JsonNode node;
        try {
            node = objectMapper.readTree(body);
        } catch (Exception e) {
            throw new CrmException("Битрикс24 вернул не JSON на " + method, 502, e);
        }
        JsonNode error = node.get("error");
        if (error != null && !error.isNull()) {
            String code = error.asText();
            JsonNode description = node.get("error_description");
            String message = "Битрикс24: " + code
                    + (description == null || description.isNull() ? "" : " — " + description.asText());
            // QUERY_LIMIT_EXCEEDED приходит с кодом 200, но это именно 429 по смыслу
            throw new CrmException(message, "QUERY_LIMIT_EXCEEDED".equals(code) ? 429 : 400);
        }
        return node.path("result");
    }

    /**
     * Склеить адрес вызова.
     *
     * <p>Вебхук хранится как есть — с завершающим слешем или без; метод
     * дописывается ровно один раз, иначе получится {@code ...//calendar.event.add}.</p>
     */
    static String methodUrl(String baseUrl, String webhook, String method) {
        String base = webhook == null || webhook.isBlank()
                ? (baseUrl == null ? "" : baseUrl.trim())
                : webhook.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base + "/" + method + ".json";
    }
}
