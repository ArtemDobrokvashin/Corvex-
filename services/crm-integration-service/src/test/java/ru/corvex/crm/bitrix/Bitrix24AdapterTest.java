package ru.corvex.crm.bitrix;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ru.corvex.crm.crm.CrmEvent;
import ru.corvex.crm.crm.CrmException;
import ru.corvex.crm.crm.IntegrationCredentials;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Bitrix24AdapterTest {

    private static final UUID EVENT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OWNER = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private final ObjectMapper mapper = new ObjectMapper();
    private RecordingClient client;
    private Bitrix24Adapter adapter;

    @BeforeEach
    void setUp() {
        client = new RecordingClient(mapper);
        adapter = new Bitrix24Adapter(client, new RateLimiter(1_000, millis -> { }));
    }

    @Test
    void createsCalendarEventAndReturnsId() throws Exception {
        client.nextResult = mapper.readTree("{\"result\":{\"id\":\"777\"}}");

        String id = adapter.create(webhook(), event("Europe/Moscow"));

        assertEquals("777", id);
        assertEquals("calendar.event.add", client.lastMethod);
    }

    @Test
    void calendarFieldsFollowDocumentedParameterNames() {
        Map<String, Object> fields = adapter.calendarFields(webhook(), event("Europe/Moscow"));

        // Имена и форматы — из документации calendar.event.add: from/to со
        // смещением, обязательные type и ownerId, автоопределение календаря
        assertEquals("2026-10-20", fields.get("from"), "событие на весь день — только дата");
        assertEquals("2026-10-20", fields.get("to"));
        assertEquals("Y", fields.get("skip_time"));
        assertEquals("user", fields.get("type"));
        assertEquals(7, fields.get("ownerId"), "номер пользователя берётся из вебхука");
        assertEquals("Y", fields.get("auto_detect_section"));
        assertEquals("Встреча", fields.get("name"));
        assertTrue(fields.get("description").toString().contains("Планёрка"));
        assertTrue(fields.get("description").toString().contains("Место: Москва"));
        assertEquals("Москва", fields.get("location"));
        // Адреса участников Битрикс не принимает: attendees — числа. Их не шлём.
        assertFalse(fields.containsKey("attendees"));
        assertFalse(fields.containsKey("date_from"), "такого параметра в API нет");
        assertFalse(fields.containsKey("date_to"));
    }

    @Test
    void timedEventCarriesTimezoneOffset() {
        CrmEvent timed = new CrmEvent(EVENT, OWNER, "Встреча", null, null,
                Instant.parse("2026-10-20T10:00:00Z"), Instant.parse("2026-10-20T11:00:00Z"),
                false, "Europe/Moscow", null);

        Map<String, Object> fields = adapter.calendarFields(webhook(), timed);

        // Смещение обязательно: без него портал подставит пояс текущего
        // пользователя и встреча уедет
        assertEquals("2026-10-20T13:00:00+03:00", fields.get("from"));
        assertEquals("2026-10-20T14:00:00+03:00", fields.get("to"));
        assertEquals("N", fields.get("skip_time"));
    }

    @Test
    void webhookWithoutPortalUserIsRejectedBeforeHttpCall() {
        IntegrationCredentials noUser = new IntegrationCredentials(
                "https://p.bitrix24.ru", "https://p.bitrix24.ru/rest/secret", "calendar", null, null);

        // Без ownerId портал вернёт 400 после траты запроса; лучше сразу
        CrmException error = assertThrows(CrmException.class, () -> adapter.create(noUser, event("UTC")));
        assertEquals(400, error.statusCode());
        assertEquals(0, client.calls, "до сети дело не доходит");
    }

    @Test
    void unknownTimeZoneFallsBackToUtcInsteadOfFailing() {
        assertEquals("2026-10-20", adapter.calendarFields(webhook(), event("Mars/Olympus")).get("from"));
        assertEquals("2026-10-20", adapter.calendarFields(webhook(), event(null)).get("from"));
    }

    @Test
    void emptyLocationAndAttendeesAreOmitted() {
        CrmEvent bare = new CrmEvent(EVENT, OWNER, "Созвон", null, "  ",
                Instant.parse("2026-10-20T10:00:00Z"), Instant.parse("2026-10-20T10:30:00Z"),
                false, "UTC", null);

        Map<String, Object> fields = adapter.calendarFields(webhook(), bare);

        assertFalse(fields.containsKey("location"));
        assertFalse(fields.containsKey("attendees"));
        assertEquals("N", fields.get("skip_time"));
        assertEquals("", fields.get("description"));
    }

    @Test
    void activityModeUsesCrmActivityMethodAndOwner() throws Exception {
        client.nextResult = mapper.readTree("{\"result\":99}");
        IntegrationCredentials credentials =
                new IntegrationCredentials("https://p.bitrix24.ru", "webhook", "activity", 2, "42");

        assertEquals("99", adapter.create(credentials, event("UTC")));
        assertEquals("crm.activity.add", client.lastMethod);
        // crm.activity.add принимает поля только внутри fields
        @SuppressWarnings("unchecked")
        Map<String, Object> fields = (Map<String, Object>) client.lastParams.get("fields");
        assertEquals(1, fields.get("TYPE_ID"), "1 = встреча, 4 = письмо");
        assertEquals(2, fields.get("OWNER_TYPE_ID"));
        assertEquals("42", fields.get("OWNER_ID"));
        assertFalse(client.lastParams.containsKey("TYPE_ID"), "поля не на верхнем уровне");
    }

    @Test
    void updateSendsIdAndDeleteSendsOnlyId() throws Exception {
        client.nextResult = mapper.readTree("{\"result\":true}");

        adapter.update(webhook(), event("UTC"), "777");
        assertEquals("calendar.event.update", client.lastMethod);
        // id Битрикс объявляет целым
        assertEquals(777L, client.lastParams.get("id"));
        // update тоже требует type и ownerId, иначе портал не знает календарь
        assertEquals("user", client.lastParams.get("type"));
        assertEquals(7, client.lastParams.get("ownerId"));

        adapter.delete(webhook(), "777");
        assertEquals("calendar.event.delete", client.lastMethod);
        assertEquals(Map.of("id", 777L), client.lastParams);
    }

    @Test
    void nonNumericRemoteIdIsPassedThrough() {
        assertEquals("abc-1", Bitrix24Adapter.idParam("abc-1"));
        assertEquals(777L, Bitrix24Adapter.idParam("777"));
        assertEquals(null, Bitrix24Adapter.idParam(null));
    }

    @Test
    void portalUserIsReadFromWebhook() {
        assertEquals(7, Bitrix24Adapter.webhookUserId("https://p.bitrix24.ru/rest/7/abc/"));
        assertEquals(Integer.valueOf(12), Bitrix24Adapter.webhookUserId("https://p/rest/12/secret"));
        assertEquals(null, Bitrix24Adapter.webhookUserId("https://p/rest/secret"));
        assertEquals(null, Bitrix24Adapter.webhookUserId(null));
    }

    @Test
    void missingIdInResponseIsServerError() throws Exception {
        client.nextResult = mapper.readTree("{\"result\":{}}");
        CrmException error = assertThrows(CrmException.class,
                () -> adapter.create(webhook(), event("UTC")));
        assertEquals(502, error.statusCode());
    }

    @Test
    void extractsIdFromDifferentShapes() {
        assertEquals("5", Bitrix24Adapter.extractId(mapper.getNodeFactory().numberNode(5)));
        assertEquals("5", Bitrix24Adapter.extractId(mapper.getNodeFactory().textNode("5")));
        assertEquals("9", Bitrix24Adapter.extractId(mapper.valueToTree(Map.of("id", 9))));
        assertEquals(null, Bitrix24Adapter.extractId(mapper.valueToTree(Map.of())));
        assertEquals(null, Bitrix24Adapter.extractId(null));
    }

    @Test
    void rateLimiterIsAskedBeforeEveryCall() throws Exception {
        client.nextResult = mapper.readTree("{\"result\":1}");
        List<Long> waits = new ArrayList<>();
        Bitrix24Adapter limited = new Bitrix24Adapter(client, new RateLimiter(2, waits::add));

        limited.create(webhook(), event("UTC"));
        // Первый запрос проходит сразу, второй ждёт своей секунды
        limited.create(webhook(), event("UTC"));

        assertEquals(2, client.calls);
        assertEquals(1, waits.size(), "каждый HTTP-вызов проходит через лимит");
        assertTrue(waits.get(0) >= 400 && waits.get(0) <= 600,
                "при 2/сек пауза около 500 мс, получено " + waits.get(0));
    }

    /** Входящий вебхук пользователя 7 — так он выглядит на портале. */
    private static IntegrationCredentials webhook() {
        return new IntegrationCredentials("https://p.bitrix24.ru",
                "https://p.bitrix24.ru/rest/7/abcdef/", "calendar", null, null);
    }

    private CrmEvent event(String zone) {
        return new CrmEvent(EVENT, OWNER, "Встреча", "Планёрка", "Москва",
                Instant.parse("2026-10-20T10:00:00Z"), Instant.parse("2026-10-20T11:00:00Z"),
                true, zone, List.of("ivan@company.local"));
    }

    /** Клиент, который запоминает вызов вместо похода в сеть. */
    private static final class RecordingClient extends Bitrix24Client {
        private JsonNode nextResult;
        private String lastMethod;
        private Map<String, Object> lastParams;
        private int calls;

        RecordingClient(ObjectMapper mapper) {
            super(mapper);
        }

        @Override
        public JsonNode call(String baseUrl, String webhook, String method, Map<String, Object> params) {
            calls++;
            lastMethod = method;
            lastParams = params;
            // Как настоящий клиент: наружу отдаётся поле result, а не конверт
            return nextResult == null ? null : nextResult.path("result");
        }
    }
}
