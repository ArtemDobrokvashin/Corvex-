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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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

    /**
     * Формат дат Битрикса: ISO 8601 со смещением ({@code 2026-10-20T13:00:00+03:00}).
     *
     * <p>Смещение обязательно: без него портал берёт часовой пояс текущего
     * пользователя, и встреча уезжает на несколько часов. По документации
     * при полном формате {@code timezone_from} игнорируется — так и надо.</p>
     */
    private static final DateTimeFormatter BITRIX_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");

    /** Событие «на весь день»: Битрикс ждёт только дату, время задаёт {@code skip_time}. */
    private static final DateTimeFormatter BITRIX_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    /** Номер пользователя портала внутри входящего вебхука: {@code …/rest/1/secret/}. */
    private static final Pattern WEBHOOK_USER = Pattern.compile("/rest/(\\d+)/");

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
        Map<String, Object> params = activity
                // crm.activity.* принимает поля только внутри объекта fields
                ? Map.of("fields", activityFields(credentials, event))
                : calendarFields(credentials, event);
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
        boolean activity = credentials.isActivity();
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("id", idParam(remoteId));
        if (activity) {
            params.put("fields", activityFields(credentials, event));
        } else {
            // calendar.event.update тоже требует type и ownerId — без них портал
            // не знает, чей это календарь
            params.putAll(calendarFields(credentials, event));
        }
        call(credentials, activity ? "crm.activity.update" : "calendar.event.update", params);
    }

    @Override
    public void delete(IntegrationCredentials credentials, String remoteId) {
        boolean activity = credentials.isActivity();
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("id", idParam(remoteId));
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
    Map<String, Object> calendarFields(IntegrationCredentials credentials, CrmEvent event) {
        ZoneId zone = zoneOf(event.timeZone());
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("type", "user");
        // ownerId обязателен. Номер пользователя берём из самого вебхука:
        // события пишутся в календарь того, чей вебхук выдан
        fields.put("ownerId", calendarOwnerId(credentials));
        // Явная автодетекция: без неё портал требует section, которого у нас нет
        fields.put("auto_detect_section", "Y");
        fields.put("name", CrmEvent.orBlank(event.title()));
        fields.put("description", description(event));
        fields.put("from", formatStart(event, zone));
        fields.put("to", formatEnd(event, zone));
        fields.put("skip_time", event.allDay() ? "Y" : "N");
        if (event.location() != null && !event.location().isBlank()) {
            fields.put("location", event.location());
        }
        // attendees Битрикс ждёт как идентификаторы пользователей портала, а у
        // нас адреса. Числа из адресов не сделать — участники уходят в описание.
        return fields;
    }

    /** Начало события в формате портала: дата для «весь день», иначе дата и время со смещением. */
    static String formatStart(CrmEvent event, ZoneId zone) {
        return event.allDay()
                ? BITRIX_DATE.format(event.startsAt().atZone(zone))
                : BITRIX_TIME.format(event.startsAt().atZone(zone));
    }

    /** Конец события — в том же формате, что и начало. */
    static String formatEnd(CrmEvent event, ZoneId zone) {
        return event.allDay()
                ? BITRIX_DATE.format(event.endsAt().atZone(zone))
                : BITRIX_TIME.format(event.endsAt().atZone(zone));
    }

    /**
     * Номер пользователя портала из вебхука.
     *
     * <p>Входящий вебхук выглядит как {@code https://portal/rest/1/abcd/}, и
     * метод выполняется от имени этого пользователя. Другого способа узнать
     * {@code ownerId} без отдельного запроса к порталу нет.</p>
     */
    static int calendarOwnerId(IntegrationCredentials credentials) {
        Integer fromWebhook = webhookUserId(credentials.secret());
        if (fromWebhook == null) {
            fromWebhook = webhookUserId(credentials.baseUrl());
        }
        if (fromWebhook == null) {
            // Повтор не поможет: вебхук выдан без номера пользователя
            throw new CrmException("В вебхуке Битрикс24 нет номера пользователя портала "
                    + "(ожидается вид https://портал/rest/<номер>/<секрет>/). "
                    + "Без него календарь не знает, чьё это событие", 400);
        }
        return fromWebhook;
    }

    static Integer webhookUserId(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        Matcher matcher = WEBHOOK_USER.matcher(url);
        if (!matcher.find()) {
            return null;
        }
        try {
            return Integer.valueOf(matcher.group(1));
        } catch (NumberFormatException e) {
            return null;
        }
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
        fields.put("TYPE_ID", 1); // 1 = встреча (4 — это письмо)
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

    /**
     * Идентификатор для параметра {@code id}.
     *
     * <p>Битрикс объявляет его целым; строку из ответа тоже принимает, но
     * приведение к числу убирает лишний повод для отказа.</p>
     */
    static Object idParam(String remoteId) {
        if (remoteId != null && remoteId.matches("\\d{1,18}")) {
            try {
                return Long.valueOf(remoteId);
            } catch (NumberFormatException e) {
                return remoteId;
            }
        }
        return remoteId;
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
