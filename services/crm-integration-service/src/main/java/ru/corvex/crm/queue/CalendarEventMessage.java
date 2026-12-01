package ru.corvex.crm.queue;

import ru.corvex.crm.crm.CrmEvent;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Сообщение из mail-storage о событии календаря.
 *
 * <p>Копия контракта, а не общий класс с mail-storage: сервисы собираются
 * независимо и не должны тянуть зависимости друг друга ради одного record.
 * Формат зафиксирован в {@code docs/CRM-INTEGRATION.md}.</p>
 *
 * <p>Поля дат — {@link Instant}: JSON-конвертер разбирает ISO-8601, а
 * смещение часового пояса применяется уже в адаптере CRM.</p>
 */
public record CalendarEventMessage(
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

    /** Привести к формату, с которым работают адаптеры. */
    public CrmEvent toCrmEvent() {
        return new CrmEvent(eventId, ownerId, title, description, location,
                startsAt, endsAt, allDay, timeZone, attendees);
    }

    /**
     * Достаточно ли данных, чтобы событие не сломало календарь CRM.
     *
     * <p>Без дат Битрикс отклонит запрос, поэтому такое сообщение — не повод
     * для повторов, а признак ошибки на стороне продюсера.</p>
     */
    public boolean isComplete() {
        return eventId != null && ownerId != null && startsAt != null && endsAt != null
                && !endsAt.isBefore(startsAt);
    }
}
