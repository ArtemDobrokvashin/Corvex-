package ru.corvex.crm.queue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import ru.corvex.crm.crm.CrmEvent;
import ru.corvex.crm.crm.CrmException;
import ru.corvex.crm.crm.CrmSyncService;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CrmEventConsumerTest {

    private static final String EVENT_JSON = """
            {"eventId":"11111111-1111-1111-1111-111111111111",
             "ownerId":"22222222-2222-2222-2222-222222222222",
             "title":"Встреча","description":"","location":"",
             "startsAt":"2026-10-20T10:00:00Z","endsAt":"2026-10-20T11:00:00Z",
             "allDay":false,"timeZone":"UTC","attendees":[]}
            """;

    private RecordingSync sync;
    private CrmEventConsumer consumer;

    @BeforeEach
    void setUp() {
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        sync = new RecordingSync();
        consumer = new CrmEventConsumer(sync, mapper);
    }

    @Test
    void createdRoutingKeyCallsCreate() {
        consumer.onEvent(message("calendar.event.created", EVENT_JSON));
        assertEquals(List.of("created"), sync.calls);
    }

    @Test
    void updatedRoutingKeyCallsUpdate() {
        consumer.onEvent(message("calendar.event.updated", EVENT_JSON));
        assertEquals(List.of("updated"), sync.calls);
    }

    @Test
    void deletedRoutingKeyCallsDelete() {
        consumer.onEvent(message("calendar.event.deleted", EVENT_JSON));
        assertEquals(List.of("deleted"), sync.calls);
    }

    @Test
    void unknownRoutingKeyTreatedAsCreated() {
        consumer.onEvent(message("calendar.event.something", EVENT_JSON));
        assertEquals(List.of("created"), sync.calls);
    }

    @Test
    void brokenJsonIsLoggedAndSkipped() {
        // Не бросаем: битое сообщение не станет валидным от повтора
        consumer.onEvent(message("calendar.event.created", "{не json"));
        assertTrue(sync.calls.isEmpty());
    }

    @Test
    void incompleteEventIsSkipped() {
        String noDates = """
                {"eventId":"11111111-1111-1111-1111-111111111111",
                 "ownerId":"22222222-2222-2222-2222-222222222222","title":"Без дат"}
                """;
        consumer.onEvent(message("calendar.event.created", noDates));
        assertTrue(sync.calls.isEmpty());
    }

    @Test
    void messageWithEndBeforeStartIsIncomplete() {
        String reversed = """
                {"eventId":"11111111-1111-1111-1111-111111111111",
                 "ownerId":"22222222-2222-2222-2222-222222222222",
                 "startsAt":"2026-10-20T11:00:00Z","endsAt":"2026-10-20T10:00:00Z"}
                """;
        consumer.onEvent(message("calendar.event.created", reversed));
        assertTrue(sync.calls.isEmpty());
    }

    @Test
    void retryableErrorIsRethrownForRetryAdvice() {
        sync.failWith = new CrmException("QUERY_LIMIT_EXCEEDED", 429);

        assertThrows(CrmException.class,
                () -> consumer.onEvent(message("calendar.event.created", EVENT_JSON)));
    }

    @Test
    void permanentErrorIsSwallowedToAvoidEndlessLoop() {
        sync.failWith = new CrmException("ERROR_WRONG_DATE", 400);

        // 400 от портала не станет успехом от повтора — сообщение не крутим
        consumer.onEvent(message("calendar.event.created", EVENT_JSON));
        assertEquals(List.of("created"), sync.calls);
    }

    @Test
    void routingKeyWithoutSuffixIsCreated() {
        assertEquals(CrmSyncService.Change.CREATED, CrmEventConsumer.changeOf(null));
        assertEquals(CrmSyncService.Change.CREATED, CrmEventConsumer.changeOf("calendar.event.created"));
        assertEquals(CrmSyncService.Change.DELETED, CrmEventConsumer.changeOf("calendar.event.deleted"));
        assertEquals(CrmSyncService.Change.UPDATED, CrmEventConsumer.changeOf("calendar.event.updated"));
    }

    @Test
    void payloadIsConvertedToCrmEvent() {
        CalendarEventMessage message = new CalendarEventMessage(
                UUID.randomUUID(), UUID.randomUUID(), "Тема", null, null,
                Instant.parse("2026-10-20T10:00:00Z"), Instant.parse("2026-10-20T11:00:00Z"),
                true, "Europe/Moscow", null);

        CrmEvent event = message.toCrmEvent();
        assertEquals("Тема", event.title());
        assertEquals(List.of(), event.attendees());
        assertEquals(true, event.allDay());
        assertTrue(message.isComplete());
        assertFalse(new CalendarEventMessage(null, UUID.randomUUID(), "t", null, null,
                Instant.now(), Instant.now(), false, "UTC", null).isComplete());
    }

    private static Message message(String routingKey, String body) {
        MessageProperties properties = new MessageProperties();
        properties.setReceivedRoutingKey(routingKey);
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        return new Message(body.getBytes(StandardCharsets.UTF_8), properties);
    }

    /** Подставная синхронизация: фиксирует вид операции. */
    private static final class RecordingSync extends CrmSyncService {
        private final List<String> calls = new ArrayList<>();
        private CrmException failWith;

        RecordingSync() {
            super(null, null);
        }

        @Override
        public int created(CrmEvent event) {
            calls.add("created");
            if (failWith != null) {
                throw failWith;
            }
            return 1;
        }

        @Override
        public int updated(CrmEvent event) {
            calls.add("updated");
            return 1;
        }

        @Override
        public int deleted(CrmEvent event) {
            calls.add("deleted");
            if (failWith != null) {
                throw failWith;
            }
            return 1;
        }
    }
}
