package ru.corvex.crm.queue;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class CrmAmqpConfigTest {

    private final CrmAmqpConfig config = new CrmAmqpConfig();

    @Test
    void declaresQueueWithDeadLetterRoute() {
        List<Queue> queues = declarables(Queue.class);

        Queue main = queues.stream().filter(q -> q.getName().equals(CrmAmqpConfig.QUEUE)).findFirst().orElseThrow();
        // Без DLQ событие с постоянной ошибкой либо крутится вечно, либо теряется молча
        assertEquals("corvex.calendar.dlx",
                main.getArguments().get("x-dead-letter-exchange"));
        assertEquals(CrmAmqpConfig.DLQ, main.getArguments().get("x-dead-letter-routing-key"));

        Queue dead = queues.stream().filter(q -> q.getName().equals(CrmAmqpConfig.DLQ)).findFirst().orElseThrow();
        assertTrue(dead.isDurable());
    }

    @Test
    void bindsAllThreeCalendarRoutesToOneQueue() {
        List<Binding> bindings = declarables(Binding.class).stream()
                .filter(b -> b.getDestination().equals(CrmAmqpConfig.QUEUE))
                .toList();

        assertEquals(1, bindings.size());
        // Одна очередь и один консьюмер: иначе updated обгонит created и создаст дубль
        assertEquals("calendar.event.*", bindings.get(0).getRoutingKey());
    }

    @Test
    void listenerFactoryAcceptsDeclaredConnectionFactory() {
        // Один консьюмер: порядок событий важнее параллелизма, а лимит портала
        // всё равно выстраивает запросы в RateLimiter
        SimpleRabbitListenerContainerFactory factory = config.crmListenerFactory(mock(ConnectionFactory.class));
        assertNotNull(factory);
    }

    private <T> List<T> declarables(Class<T> type) {
        Declarables declarables = config.crmCalendarDeclarables();
        return declarables.getDeclarables().stream()
                .filter(type::isInstance)
                .map(type::cast)
                .toList();
    }
}
