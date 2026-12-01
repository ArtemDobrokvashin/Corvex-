package ru.corvex.crm.queue;

import org.junit.jupiter.api.Test;
import ru.corvex.crm.crm.CrmEvent;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CalendarEventMessageTest {

    private static final UUID EVENT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OWNER = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final Instant START = Instant.parse("2026-10-20T10:00:00Z");

    @Test
    void convertsToAdapterFormatWithoutLosingFields() {
        CalendarEventMessage message = new CalendarEventMessage(EVENT, OWNER, "Встреча", "Описание",
                "Москва", START, START.plusSeconds(3600), false, "Europe/Moscow",
                List.of("ivan@company.local"));

        CrmEvent event = message.toCrmEvent();

        assertEquals(EVENT, event.eventId());
        assertEquals(OWNER, event.ownerId());
        assertEquals("Встреча", event.title());
        assertEquals("Описание", event.description());
        assertEquals("Москва", event.location());
        assertEquals(START, event.startsAt());
        assertEquals(START.plusSeconds(3600), event.endsAt());
        assertFalse(event.allDay());
        assertEquals("Europe/Moscow", event.timeZone());
        assertEquals(List.of("ivan@company.local"), event.attendees());
    }

    @Test
    void nullAttendeesBecomeEmptyList() {
        // Продюсер может не прислать ключ вовсе — адаптер не должен видеть null
        assertEquals(List.of(), message(null, START, START).toCrmEvent().attendees());
    }

    @Test
    void completeMessageHasIdentifiersAndOrderedDates() {
        assertTrue(message(EVENT, START, START.plusSeconds(60)).isComplete());
        // Событие нулевой длительности допустимо
        assertTrue(message(EVENT, START, START).isComplete());
    }

    @Test
    void incompleteMessagesAreRejected() {
        assertFalse(message(null, START, START.plusSeconds(60)).isComplete(), "нет eventId");
        assertFalse(message(EVENT, null, START.plusSeconds(60)).isComplete(), "нет начала");
        assertFalse(message(EVENT, START, null).isComplete(), "нет конца");
        // Конец раньше начала — данные испорчены, повтор не поможет
        assertFalse(message(EVENT, START, START.minusSeconds(1)).isComplete());
    }

    @Test
    void ownerlessMessageIsIncomplete() {
        CalendarEventMessage message = new CalendarEventMessage(EVENT, null, "Встреча", null, null,
                START, START.plusSeconds(60), false, null, null);

        assertFalse(message.isComplete(), "без владельца неясно, в чью CRM отправлять");
    }

    private static CalendarEventMessage message(UUID eventId, Instant startsAt, Instant endsAt) {
        return new CalendarEventMessage(eventId, OWNER, "Встреча", null, null,
                startsAt, endsAt, false, "UTC", List.of());
    }
}
