package ru.corvex.crm;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Передача событий календаря Corvex во внешние CRM.
 *
 * <p>Сервис намеренно не знает, что такое «Битрикс» на уровне домена: он
 * принимает событие в своём формате ([ru.corvex.crm.crm.CrmEvent]) и отдаёт
 * его адаптеру. Добавление второй CRM — новый адаптер и строка в реестре,
 * а не ветка {@code if} в общем коде.</p>
 */
@SpringBootApplication
public class CrmIntegrationApplication {
    public static void main(String[] args) {
        SpringApplication.run(CrmIntegrationApplication.class, args);
    }
}
