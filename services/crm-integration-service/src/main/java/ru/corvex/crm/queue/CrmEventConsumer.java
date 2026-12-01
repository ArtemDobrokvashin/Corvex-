package ru.corvex.crm.queue;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import ru.corvex.crm.crm.CrmException;
import ru.corvex.crm.crm.CrmSyncService;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Приём событий календаря и передача их в CRM.
 *
 * <p>Одна очередь и один консьюмер, а вид изменения берётся из routing key.
 * Три отдельных очереди выглядели бы логичнее, но потеряли бы порядок:
 * {@code updated} мог бы обогнать {@code created} и создать дубль, потому что
 * связки с записью CRM ещё нет.</p>
 *
 * <p>На вход приходит {@link Message}, а не готовый record: см.
 * {@link CrmAmqpConfig#crmListenerFactory}. Разбор ошибок формата делаем сами,
 * чтобы битое сообщение уходило в лог, а не валило контейнер.</p>
 *
 * <p>Разделение ошибок — второе главное здесь. Временную ошибку (портал
 * недоступен, 429) пробрасываем: retry-advice повторит её с паузой, а после
 * исчерпания попыток сообщение уйдёт в DLQ. Постоянную (400, отозванный
 * вебхук) не пробрасываем: повтор вернёт ту же ошибку, и сообщение будет
 * крутиться вечно. Вместо этого пишем ошибку в лог — событие потеряно, но
 * сервис жив.</p>
 */
@Component
public class CrmEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(CrmEventConsumer.class);

    private final CrmSyncService sync;
    private final ObjectMapper mapper;

    public CrmEventConsumer(CrmSyncService sync, ObjectMapper mapper) {
        this.sync = sync;
        this.mapper = mapper;
    }

    @RabbitListener(queues = CrmAmqpConfig.QUEUE, containerFactory = "crmListenerFactory")
    public void onEvent(Message message) {
        String routingKey = message.getMessageProperties().getReceivedRoutingKey();
        CalendarEventMessage event;
        try {
            event = mapper.readValue(bodyOf(message), CalendarEventMessage.class);
        } catch (IOException | RuntimeException e) {
            // Не станет валидным от повтора: это ошибка продюсера или порча в очереди
            log.error("Не удалось разобрать событие календаря ({}): {}", routingKey, e.getMessage());
            return;
        }
        if (event == null || !event.isComplete()) {
            log.error("Некорректное событие календаря из очереди: {}", event);
            return;
        }
        try {
            int done = switch (changeOf(routingKey)) {
                case CREATED -> sync.created(event.toCrmEvent());
                case UPDATED -> sync.updated(event.toCrmEvent());
                case DELETED -> sync.deleted(event.toCrmEvent());
            };
            log.debug("Событие {} передано в CRM: подключений обработано {}", event.eventId(), done);
        } catch (CrmException e) {
            if (e.isRetryable()) {
                // Пробрасываем: retry-advice повторит, затем DLQ
                throw e;
            }
            log.error("CRM отклонила событие {}: {}", event.eventId(), e.getMessage());
        }
    }

    /** Продюсер пишет UTF-8; заголовок charset не несёт информации сверх этого. */
    private static String bodyOf(Message message) {
        return new String(message.getBody(), StandardCharsets.UTF_8);
    }

    /**
     * Вид изменения по routing key.
     *
     * <p>Неизвестный ключ считаем созданием: очередь привязана к
     * {@code calendar.event.*}, и лишнее «создать или обновить» безопаснее,
     * чем молча выброшенное событие.</p>
     */
    static CrmSyncService.Change changeOf(String routingKey) {
        if (routingKey == null) {
            return CrmSyncService.Change.CREATED;
        }
        if (routingKey.endsWith(".deleted")) {
            return CrmSyncService.Change.DELETED;
        }
        if (routingKey.endsWith(".updated")) {
            return CrmSyncService.Change.UPDATED;
        }
        return CrmSyncService.Change.CREATED;
    }
}
