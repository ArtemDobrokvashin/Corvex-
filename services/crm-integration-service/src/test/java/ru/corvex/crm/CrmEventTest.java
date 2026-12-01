package ru.corvex.crm.crm;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CrmEventTest {

    @Test
    void nullAttendeesBecomeEmptyList() {
        CrmEvent event = new CrmEvent(UUID.randomUUID(), UUID.randomUUID(), "Тема", null, null,
                Instant.now(), Instant.now().plusSeconds(3600), false, "UTC", null);

        assertEquals(List.of(), event.attendees());
    }

    @Test
    void attendeesAreCopiedNotShared() {
        List<String> source = new ArrayList<>(List.of("a@b.c"));
        CrmEvent event = new CrmEvent(UUID.randomUUID(), UUID.randomUUID(), "Тема", "", "",
                Instant.now(), Instant.now().plusSeconds(60), false, "UTC", source);

        // Изменение исходного списка не должно менять событие в очереди
        source.add("late@b.c");
        assertEquals(1, event.attendees().size());
    }

    @Test
    void nullTextBecomesEmptyString() {
        assertEquals("", CrmEvent.orBlank(null));
        assertEquals("", CrmEvent.orBlank(""));
        assertEquals("x", CrmEvent.orBlank("x"));
    }

    @Test
    void allDayFlagIsKept() {
        CrmEvent event = new CrmEvent(UUID.randomUUID(), UUID.randomUUID(), "Отпуск", "", "",
                Instant.parse("2026-10-20T00:00:00Z"), Instant.parse("2026-10-21T00:00:00Z"),
                true, "UTC", List.of());
        assertTrue(event.allDay());
    }
}
