package ru.corvex.crm.crm;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Событие календаря в нейтральном формате.
 *
 * <p>Почему отдельный класс, а не DTO Битрикса: адаптеры должны принимать одно
 * и то же, иначе третья CRM потребует переписать всё выше адаптера. Здесь
 * только то, что есть у любого события встречи: когда, что, кто.</p>
 *
 * @param eventId     идентификатор события в Corvex; по нему считается
 *                    идемпотентность, поэтому он обязателен
 * @param ownerId     владелец события — тот, к чьей учётке привязана CRM
 * @param title       тема
 * @param description описание, может быть пустым
 * @param location    место, может быть пустым
 * @param startsAt    начало (UTC)
 * @param endsAt      конец (UTC)
 * @param allDay      событие на весь день
 * @param timeZone    часовой пояс события, IANA
 * @param attendees   адреса участников
 */
public record CrmEvent(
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

    public CrmEvent {
        attendees = attendees == null ? List.of() : List.copyOf(attendees);
    }

    /** Пустой ли текст после обрезки — нужно адаптерам, чтобы не слать пробелы. */
    public static String orBlank(String value) {
        return value == null ? "" : value;
    }
}
