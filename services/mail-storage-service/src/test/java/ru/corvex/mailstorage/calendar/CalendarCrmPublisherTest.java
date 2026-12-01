package ru.corvex.mailstorage.calendar;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import ru.corvex.mailstorage.domain.CalendarEvent;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class CalendarCrmPublisherTest {

    private RabbitTemplate rabbit;
    private CalendarCrmPublisher publisher;
    /**
     * Даты — ISO-строками, как их пишет Spring Boot.
     *
     * <p>Голый ObjectMapper с JavaTimeModule по умолчанию отдаёт Instant
     * числом секунд: проверка «в сообщении ISO-время» падала бы на формате,
     * а не на логике.</p>
     */
    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @BeforeEach
    void setUp() {
        rabbit = mock(RabbitTemplate.class);
        publisher = new CalendarCrmPublisher(rabbit, mapper);
    }

    @AfterEach
    void cleanUp() {
        // Иначе активная синхронизация протечёт в следующий тест
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    @Test
    void sendsImmediatelyWithoutTransaction() {
        publisher.publishCreated(event());

        verify(rabbit).convertAndSend(eq(CalendarCrmPublisher.EXCHANGE),
                eq(CalendarCrmPublisher.CREATED), any(byte[].class), any(MessagePostProcessor.class));
    }

    @Test
    void doesNotSendBeforeCommit() {
        startTransaction();

        publisher.publishUpdated(event());

        // Внутри транзакции отправка отложена: иначе при откате в CRM осталась
        // бы встреча, которой в Corvex нет
        verify(rabbit, never()).convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class));
        assertEquals(1, TransactionSynchronizationManager.getSynchronizations().size());

        TransactionSynchronizationManager.getSynchronizations()
                .forEach(TransactionSynchronization::afterCommit);
        verify(rabbit).convertAndSend(eq(CalendarCrmPublisher.EXCHANGE),
                eq(CalendarCrmPublisher.UPDATED), any(byte[].class), any(MessagePostProcessor.class));
    }

    @Test
    void rollbackSendsNothing() {
        startTransaction();

        publisher.publishDeleted(event());
        // Без afterCommit — так Spring и поступает при откате
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

        verify(rabbit, never()).convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class));
    }

    @Test
    void rabbitFailureDoesNotBreakCalendarSave() {
        doThrow(new RuntimeException("брокер недоступен"))
                .when(rabbit).convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class));

        // Исключение не должно выйти наружу: событие в календаре уже сохранено
        publisher.publishCreated(event());
    }

    @Test
    void eventWithoutIdIsNotPublished() {
        CalendarEvent event = event();
        event.setId(null);

        publisher.publishCreated(event);

        verify(rabbit, never()).convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class));
    }

    @Test
    void payloadSplitsAttendeesAndKeepsTimes() throws Exception {
        CalendarEvent event = event();
        event.setAttendees("ivan@company.local\npetr@company.local");

        JsonNode node = mapper.readTree(mapper.writeValueAsString(CalendarEventPayload.of(event)));

        assertEquals(2, node.get("attendees").size());
        assertEquals("2026-10-20T10:00:00Z", node.get("startsAt").asText());
        assertEquals("Europe/Moscow", node.get("timeZone").asText());
        assertFalse(node.get("allDay").asBoolean());
        assertEquals(event.getId().toString(), node.get("eventId").asText());
    }

    @Test
    void attendeesSplitSkipsBlanksAndNull() {
        assertTrue(CalendarEventPayload.splitAttendees(null).isEmpty());
        assertTrue(CalendarEventPayload.splitAttendees("  \n ").isEmpty());
        assertEquals(List.of("a@b.c"), CalendarEventPayload.splitAttendees("a@b.c\n\n "));
    }

    private static CalendarEvent event() {
        CalendarEvent event = new CalendarEvent();
        event.setId(UUID.fromString("11111111-1111-1111-1111-111111111111"));
        event.setOwnerId(UUID.fromString("22222222-2222-2222-2222-222222222222"));
        event.setTitle("Встреча");
        event.setDescription("Планёрка");
        event.setLocation("Москва");
        event.setStartsAt(Instant.parse("2026-10-20T10:00:00Z"));
        event.setEndsAt(Instant.parse("2026-10-20T11:00:00Z"));
        event.setTimeZone("Europe/Moscow");
        return event;
    }

    /** Включить Spring-синхронизацию как внутри @Transactional. */
    private static void startTransaction() {
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
    }
}
