package ru.corvex.crm.bitrix;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;
import ru.corvex.crm.crm.CrmAdapter;
import ru.corvex.crm.crm.CrmEvent;
import ru.corvex.crm.crm.CrmException;
import ru.corvex.crm.crm.IntegrationCredentials;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Адаптер Битрикс24.
 *
 * <p>Два режима, выбирается полем {@code target} подключения:</p>
 * <ul>
 *   <li>{@code calendar} — событие в календарь портала
 *       ({@code calendar.event.add/update/delete}); человек видит его рядом с
 *       остальными встречами;</li>
 *   <li>{@code activity} — запись в таймлайн карточки ({@code crm.activity.*}),
 *       когда нужно, чтобы встреча была видна в сделке или лиде.</li>
 * </ul>
 *
 * <p>Все обращения идут через {@link RateLimiter}: портал отвечает
 * {@code QUERY_LIMIT_EXCEEDED} на пачку запросов.</p>
 */
@Component
public class Bitrix24Adapter implements CrmAdapter {

    public static final String KIND = "bitrix24";

    /** Формат дат Битрикса: ISO 8601 в часовом поясе портала, без смещения. */
    private static final DateTimeFormatter BITRIX_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    private final Bitrix24Client client;
    private final RateLimiter rateLimiter;

    public Bitrix24Adapter(Bitrix24Client client, RateLimiter rateLimiter) {
        this.client = client;
        this.rateLimiter = rateLimiter;
    }

    @Override
    public String kind() {
        return KIND;
    }

    @Override
    public String create(IntegrationCredentials credentials, CrmEvent event) {
        boolean activity = credentials.isActivity();
        Map<String, Object> params = activity ? activityFields(credentials, event) : calendarFields(event);
        JsonNode result = call(credentials, activity ? "crm.activity.add" : "calendar.event.add", params);
        String id = extractId(result);
        if (id == null) {
            // Без идентификатора связка не сохранится, и правка создаст вторую запись
            throw new CrmException("Битрикс24 не вернул идентификатор созданной записи", 502);
        }
        return id;
    }

    @Override
    public void update(IntegrationCredentials credentials, CrmEvent event, String remoteId) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("id", remoteId);
        boolean activity = credentials.isActivity();
        params.putAll(activity ? activityFields(credentials, event) : calendarFields(event));
        call(credentials, activity ? "crm.activity.update" : "calendar.event.update", params);
    }

    @Override
    public void delete(IntegrationCredentials credentials, String remoteId) {
        boolean activity = credentials.isActivity();
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("id", remoteId);
        call(credentials, activity ? "crm.activity.delete" : "calendar.event.delete", params);
    }

    private JsonNode call(IntegrationCredentials credentials, String method, Map<String, Object> params) {
        return rateLimiter.call(() -> client.call(credentials.baseUrl(), credentials.secret(), method, params));
    }

    /**
     * Поля события календаря.
     *
     * <p>Битрикс ждёт время в зоне портала и без {@code Z}: {@code 2026-10-19T10:00:00}.
     * {@code skip_time} помечает событие «на весь день», иначе портал покажет
     * его как встречу с временем.</p>
     */
    Map<String, Object> calendarFields(CrmEvent event) {
        ZoneId zone = zoneOf(event.timeZone());
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("type", "user");
        fields.put("name", CrmEvent.orBlank(event.title()));
        fields.put("description", description(event));
        fields.put("date_from", BITRIX_TIME.format(event.startsAt().atZone(zone)));
        fields.put("date_to", BITRIX_TIME.format(event.endsAt().atZone(zone)));
        fields.put("skip_time", event.allDay() ? "Y" : "N");
        fields.put("timezone_from", event.timeZone() == null ? zone.getId() : event.timeZone());
        if (event.location() != null && !event.location().isBlank()) {
            fields.put("location", event.location());
        }
        List<String> emails = event.attendees();
        if (!emails.isEmpty()) {
            // Битрикс принимает и строку через запятую, и массив; массив надёжнее
            fields.put("attendees", emails);
        }
        return fields;
    }

    /**
     * Поля активности в карточке.
     *
     * <p>Активность обязательно привязана к сущности CRM ({@code OWNER_TYPE_ID}
     * + {@code OWNER_ID}); в {@link CrmEvent} этой привязки нет — она приходит
     * из настроек подключения.</p>
     */
    Map<String, Object> activityFields(IntegrationCredentials credentials, CrmEvent event) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("SUBJECT", CrmEvent.orBlank(event.title()));
        fields.put("DESCRIPTION", description(event));
        fields.put("TYPE_ID", 4); // 4 = встреча
        fields.put("DIRECTION", 2); // 2 = исходящее
        fields.put("START_TIME", Instant.ofEpochSecond(event.startsAt().getEpochSecond()).toString());
        fields.put("END_TIME", Instant.ofEpochSecond(event.endsAt().getEpochSecond()).toString());
        fields.put("OWNER_TYPE_ID", credentials.ownerTypeId());
        fields.put("OWNER_ID", credentials.ownerId());
        return fields;
    }

    private static String description(CrmEvent event) {
        StringBuilder text = new StringBuilder(CrmEvent.orBlank(event.description()));
        if (event.location() != null && !event.location().isBlank()) {
            if (text.length() > 0) {
                text.append("\n\n");
            }
            text.append("Место: ").append(event.location());
        }
        return text.toString();
    }

    /** Неизвестная зона не должна ронять отправку — считаем в UTC. */
    static ZoneId zoneOf(String timeZone) {
        if (timeZone == null || timeZone.isBlank()) {
            return ZoneId.of("UTC");
        }
        try {
            return ZoneId.of(timeZone);
        } catch (RuntimeException e) {
            return ZoneId.of("UTC");
        }
    }

    /** {@code result} у add — число или {@code {"id": ...}}; поддерживаем оба вида. */
    static String extractId(JsonNode result) {
        if (result == null || result.isNull() || result.isMissingNode()) {
            return null;
        }
        if (result.isNumber() || result.isTextual()) {
            return result.asText();
        }
        JsonNode id = result.get("id");
        if (id != null && !id.isNull()) {
            return id.asText();
        }
        JsonNode event = result.get("event");
        if (event != null && event.isArray() && !event.isEmpty()) {
            return extractId(event.get(0));
        }
        return null;
    }
}
