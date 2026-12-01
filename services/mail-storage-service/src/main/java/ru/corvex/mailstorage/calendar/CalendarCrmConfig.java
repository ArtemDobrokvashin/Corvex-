package ru.corvex.mailstorage.calendar;

import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Обменник событий календаря.
 *
 * <p>Объявляется здесь, у продюсера: очередь подписчика живёт в
 * crm-integration-service и может быть ещё не создана, а публиковать в
 * несуществующий обменник бессмысленно. TopicExchange durable — события
 * календаря должны переживать перезапуск брокера.</p>
 */
@Configuration
public class CalendarCrmConfig {

    @Bean
    Declarables calendarCrmDeclarables() {
        return new Declarables(new TopicExchange(CalendarCrmPublisher.EXCHANGE, true, false));
    }
}
