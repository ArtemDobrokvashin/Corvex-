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

        String id = adapter.create(IntegrationCredentials.calendar("https://p.bitrix24.ru", "webhook"),
                event("Europe/Moscow"));

        assertEquals("777", id);
        assertEquals("calendar.event.add", client.lastMethod);
    }

    @Test
    void calendarFieldsUseEventTimeZoneAndMarkAllDay() {
        Map<String, Object> fields = adapter.calendarFields(event("Europe/Moscow"));

        // 10:00 UTC в Москве — 13:00, и время уходит без смещения: портал ждёт локальное
        assertEquals("2026-10-20T13:00:00", fields.get("date_from"));
        assertEquals("2026-10-20T14:00:00", fields.get("date_to"));
        assertEquals("Y", fields.get("skip_time"));
        assertEquals("Europe/Moscow", fields.get("timezone_from"));
        assertEquals("Встреча", fields.get("name"));
        assertTrue(fields.get("description").toString().contains("Планёрка"));
        assertTrue(fields.get("description").toString().contains("Место: Москва"));
        assertEquals("Москва", fields.get("location"));
        assertEquals(List.of("ivan@company.local"), fields.get("attendees"));
    }

    @Test
    void unknownTimeZoneFallsBackToUtcInsteadOfFailing() {
        assertEquals("2026-10-20T10:00:00",
                adapter.calendarFields(event("Mars/Olympus")).get("date_from"));
        assertEquals("2026-10-20T10:00:00",
                adapter.calendarFields(event(null)).get("date_from"));
    }

    @Test
    void emptyLocationAndAttendeesAreOmitted() {
        CrmEvent bare = new CrmEvent(EVENT, OWNER, "Созвон", null, "  ",
                Instant.parse("2026-10-20T10:00:00Z"), Instant.parse("2026-10-20T10:30:00Z"),
                false, "UTC", null);

        Map<String, Object> fields = adapter.calendarFields(bare);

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
        assertEquals(4, client.lastParams.get("TYPE_ID"));
        assertEquals(2, client.lastParams.get("OWNER_TYPE_ID"));
        assertEquals("42", client.lastParams.get("OWNER_ID"));
    }

    @Test
    void updateSendsIdAndDeleteSendsOnlyId() throws Exception {
        IntegrationCredentials credentials = IntegrationCredentials.calendar("https://p.bitrix24.ru", "webhook");
        client.nextResult = mapper.readTree("{\"result\":true}");

        adapter.update(credentials, event("UTC"), "777");
        assertEquals("calendar.event.update", client.lastMethod);
        assertEquals("777", client.lastParams.get("id"));

        adapter.delete(credentials, "777");
        assertEquals("calendar.event.delete", client.lastMethod);
        assertEquals(Map.of("id", "777"), client.lastParams);
    }

    @Test
    void missingIdInResponseIsServerError() throws Exception {
        client.nextResult = mapper.readTree("{\"result\":{}}");
        CrmException error = assertThrows(CrmException.class,
                () -> adapter.create(IntegrationCredentials.calendar("https://p.bitrix24.ru", "w"),
                        event("UTC")));
        assertEquals(502, error.statusCode());
    }

    @Test
    void extractsIdFromDifferentShapes() {
        assertEquals("5", Bitrix24Adapter.extractId(mapper.numberNode(5)));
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

        IntegrationCredentials credentials = IntegrationCredentials.calendar("https://p.bitrix24.ru", "w");
        limited.create(credentials, event("UTC"));
        // Первый запрос проходит сразу, второй ждёт своей секунды
        limited.create(credentials, event("UTC"));

        assertEquals(2, client.calls);
        assertEquals(1, waits.size(), "каждый HTTP-вызов проходит через лимит");
        assertTrue(waits.get(0) >= 400 && waits.get(0) <= 600,
                "при 2/сек пауза около 500 мс, получено " + waits.get(0));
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
            return nextResult;
        }
    }
}
