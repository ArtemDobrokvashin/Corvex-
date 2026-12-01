package ru.corvex.crm.queue;

import org.aopalliance.aop.Advice;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Очередь событий календаря для CRM.
 *
 * <p>Обменник {@code corvex.calendar} объявляется и здесь, и в mail-storage:
 * объявление топика идемпотентно, а сервис, стартовавший первым, не должен
 * зависеть от того, успел ли это сделать второй.</p>
 *
 * <p>Своя dead-letter очередь обязательна: событие, которое портал отвергает
 * постоянно (например, отозван вебхук), не должно ни крутиться в повторах
 * вечно, ни исчезать молча.</p>
 */
@Configuration
public class CrmAmqpConfig {

    public static final String EXCHANGE = "corvex.calendar";
    public static final String DLX = "corvex.calendar.dlx";

    public static final String QUEUE = "crm.calendar.events";
    public static final String DLQ = QUEUE + ".dlq";

    @Bean
    Declarables crmCalendarDeclarables() {
        TopicExchange exchange = new TopicExchange(EXCHANGE, true, false);
        TopicExchange dlx = new TopicExchange(DLX, true, false);
        Queue queue = QueueBuilder.durable(QUEUE)
                .withArgument("x-dead-letter-exchange", DLX)
                .withArgument("x-dead-letter-routing-key", DLQ)
                .build();
        Queue deadQueue = QueueBuilder.durable(DLQ).build();
        return new Declarables(
                exchange, dlx, queue, deadQueue,
                // создание, правка и удаление — в одну очередь: порядок важнее
                // параллелизма (см. CrmEventConsumer)
                BindingBuilder.bind(queue).to(exchange).with("calendar.event.*"),
                BindingBuilder.bind(deadQueue).to(dlx).with(DLQ));
    }

    /**
     * Конвертер не задаём: продюсер шлёт готовую JSON-строку, а
     * {@link CrmEventConsumer} разбирает её сам.
     *
     * <p>Автоматическое превращение в record потребовало бы заголовка
     * {@code __TypeId__} с именем класса, то есть связи между Java-классами
     * двух сервисов. Строка с JSON такой связи не создаёт: формат описан в
     * {@code docs/CRM-INTEGRATION.md} и проверяется тестами.</p>
     */
    @Bean(name = "crmListenerFactory")
    SimpleRabbitListenerContainerFactory crmListenerFactory(ConnectionFactory connectionFactory) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        // Не возвращать в очередь сразу: постоянная ошибка (400 от портала)
        // закрутит событие в бесконечный цикл. Повторы — с паузой, затем DLQ.
        factory.setDefaultRequeueRejected(false);
        // Один поток: лимит Битрикса — 2 запроса в секунду на портал, и десяток
        // параллельных обработчиков всё равно выстроится в RateLimiter, только
        // займёт потоки и перемешает порядок событий.
        factory.setConcurrentConsumers(1);
        factory.setMaxConcurrentConsumers(1);
        factory.setAdviceChain(retryAdvice());
        return factory;
    }

    /**
     * Повторы для временных сбоев: портал недоступен, 429, сбой сети.
     *
     * <p>Паузы нарастают до 30 секунд: Битрикс считает лимит по секундам, и
     * частый повтор только продлевает запрет. После исчерпания попыток
     * сообщение уходит в DLQ — там его видно, в отличие от бесконечного
     * возврата в очередь. Постоянные ошибки ({@code 4xx}) до этого не доходят:
     * {@link CrmEventConsumer} их не пробрасывает.</p>
     */
    private Advice retryAdvice() {
        return RetryInterceptorBuilder.stateless()
                .maxAttempts(4)
                .backOffOptions(2_000, 3.0, 30_000)
                .build();
    }
}
