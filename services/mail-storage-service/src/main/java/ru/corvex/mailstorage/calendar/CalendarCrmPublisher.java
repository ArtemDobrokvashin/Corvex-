package ru.corvex.mailstorage.calendar;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import ru.corvex.mailstorage.domain.CalendarEvent;

import java.nio.charset.StandardCharsets;

/**
 * Публикация изменений календаря для crm-integration-service.
 *
 * <p>Строго после commit. Если отправить событие внутри транзакции, а она
 * откатится, в CRM останется встреча, которой в Corvex нет, — и убрать её
 * будет некому, потому что связка «событие ↔ запись CRM» откажется вместе с
 * транзакцией. Обратный порядок безопаснее: событие в очереди появится только
 * вместе с зафиксированными данными.</p>
 *
 * <p>Отправка не должна ломать создание события в календаре: если RabbitMQ
 * недоступен, пользователь всё равно должен сохранить встречу. Поэтому ошибка
 * публикации только логируется — потеря события в CRM неприятна, но отказ
 * календаря хуже.</p>
 *
 * <p>Отправляется JSON-строка с явным {@code application/json}: конвертер по
 * умолчанию в этом сервисе — SimpleMessageConverter, который объекты не умеет,
 * а готовая строка заодно фиксирует формат сообщения между сервисами.</p>
 */
@Component
public class CalendarCrmPublisher {

    private static final Logger log = LoggerFactory.getLogger(CalendarCrmPublisher.class);

    public static final String EXCHANGE = "corvex.calendar";
    public static final String CREATED = "calendar.event.created";
    public static final String UPDATED = "calendar.event.updated";
    public static final String DELETED = "calendar.event.deleted";

    private final RabbitTemplate rabbit;
    private final ObjectMapper mapper;

    public CalendarCrmPublisher(RabbitTemplate rabbit, ObjectMapper mapper) {
        this.rabbit = rabbit;
        this.mapper = mapper;
    }

    public void publishCreated(CalendarEvent event) {
        publish(CREATED, event);
    }

    public void publishUpdated(CalendarEvent event) {
        publish(UPDATED, event);
    }

    public void publishDeleted(CalendarEvent event) {
        publish(DELETED, event);
    }

    void publish(String routingKey, CalendarEvent event) {
        if (event == null || event.getId() == null || event.getOwnerId() == null) {
            return;
        }
        CalendarEventPayload payload = CalendarEventPayload.of(event);
        afterCommit(() -> send(routingKey, payload));
    }

    private void send(String routingKey, CalendarEventPayload payload) {
        byte[] json;
        try {
            json = mapper.writeValueAsString(payload).getBytes(StandardCharsets.UTF_8);
        } catch (JsonProcessingException e) {
            log.warn("Не удалось сериализовать событие календаря {}: {}", payload.eventId(), e.getMessage());
            return;
        }
        try {
            rabbit.convertAndSend(EXCHANGE, routingKey, json, message -> {
                message.getMessageProperties().setContentType(MessageProperties.CONTENT_TYPE_JSON);
                message.getMessageProperties().setContentEncoding(StandardCharsets.UTF_8.name());
                return message;
            });
        } catch (RuntimeException e) {
            // Не пробрасываем: транзакция уже зафиксирована, откатывать нечего
            log.warn("Не удалось отправить событие календаря {} в очередь CRM ({}): {}",
                    payload.eventId(), routingKey, e.getMessage());
        }
    }

    /**
     * Выполнить после commit; вне транзакции — сразу.
     *
     * <p>Вне транзакции отправка сразу корректна: откатывать уже нечего.</p>
     */
    static void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }
}
