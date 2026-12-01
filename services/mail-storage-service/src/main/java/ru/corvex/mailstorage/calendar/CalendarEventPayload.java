package ru.corvex.mailstorage.calendar;

import ru.corvex.mailstorage.domain.CalendarEvent;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * Событие календаря в том виде, в каком оно уходит в очередь для CRM.
 *
 * <p>Отдельный record, а не сущность: JPA-объект вне транзакции и с ленивыми
 * полями — плохой payload, а формат сообщения должен быть зафиксирован, даже
 * если поля сущности поменяются.</p>
 */
public record CalendarEventPayload(
        UUID eventId,
        UUID ownerId,
        String title,
        String description,
        String location,
        Instant startsAt,
        Instant endsAt,
        boolean allDay,
        String timeZone,
        List<String> attendees
) {

    public static CalendarEventPayload of(CalendarEvent event) {
        return new CalendarEventPayload(
                event.getId(),
                event.getOwnerId(),
                event.getTitle(),
                event.getDescription(),
                event.getLocation(),
                event.getStartsAt(),
                event.getEndsAt(),
                event.isAllDay(),
                event.getTimeZone(),
                splitAttendees(event.getAttendees()));
    }

    /** В сущности участники лежат строкой через перевод строки. */
    static List<String> splitAttendees(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split("\n"))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .toList();
    }
}
