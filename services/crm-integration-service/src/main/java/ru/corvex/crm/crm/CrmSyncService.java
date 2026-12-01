package ru.corvex.crm.crm;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Одна операция «событие календаря → запись в CRM» для всех подключений.
 *
 * <p>Порядок важен. Связка с записью CRM сохраняется сразу после создания: если
 * сохранить её в конце, а процесс упадёт между вызовами, повторная доставка
 * создаст вторую встречу.</p>
 */
@Service
public class CrmSyncService {

    private static final Logger log = LoggerFactory.getLogger(CrmSyncService.class);

    private final CrmIntegrationRepository repository;
    private final CrmAdapterRegistry adapters;

    public CrmSyncService(CrmIntegrationRepository repository, CrmAdapterRegistry adapters) {
        this.repository = repository;
        this.adapters = adapters;
    }

    /**
     * Создать событие во всех активных CRM владельца.
     *
     * <p>Уже существующая связка = событие доставлено повторно; тогда
     * выполняется update, а не create — RabbitMQ гарантирует «хотя бы один
     * раз», и без этой проверки в календаре портала появлялись бы дубли.</p>
     *
     * @return сколько подключений обработано успешно
     */
    public int created(CrmEvent event) {
        return forEach(event, Change.CREATED);
    }

    /** Обновить запись. События в CRM нет — создаём, иначе правка потеряется. */
    public int updated(CrmEvent event) {
        return forEach(event, Change.UPDATED);
    }

    /** Удалить запись. Если её и не было — не ошибка: цель достигнута. */
    public int deleted(CrmEvent event) {
        return forEach(event, Change.DELETED);
    }

    private int forEach(CrmEvent event, Change change) {
        List<CrmIntegrationRepository.Integration> targets = repository.findEnabledForOwner(event.ownerId());
        if (targets.isEmpty()) {
            log.debug("Нет подключений CRM для владельца {} — событие {} пропущено",
                    event.ownerId(), event.eventId());
            return 0;
        }
        int done = 0;
        for (CrmIntegrationRepository.Integration integration : targets) {
            if (apply(integration, event, change)) {
                done++;
            }
        }
        return done;
    }

    /** Применить одну операцию к одному подключению. */
    boolean apply(CrmIntegrationRepository.Integration integration, CrmEvent event, Change change) {
        CrmAdapter adapter = adapters.byKind(integration.kind());
        if (adapter == null) {
            log.warn("Неизвестный вид интеграции {} — событие {} пропущено",
                    integration.kind(), event.eventId());
            return false;
        }
        IntegrationCredentials credentials = integration.credentials();
        Optional<String> linked = repository.findRemoteId(integration.id(), event.eventId());

        if (change == Change.DELETED) {
            if (linked.isEmpty()) {
                // Удалять нечего: событие либо не доходило, либо уже удалено
                return true;
            }
            adapter.delete(credentials, linked.get());
            repository.linkDeleted(integration.id(), event.eventId());
            return true;
        }

        if (linked.isEmpty()) {
            // Связка пишется сразу: падение между вызовами не должно дать дубль
            String remoteId = adapter.create(credentials, event);
            repository.linkCreated(integration.id(), event.eventId(), remoteId);
            return true;
        }

        adapter.update(credentials, event, linked.get());
        return true;
    }

    /** Что произошло с событием в Corvex. */
    public enum Change {
        CREATED, UPDATED, DELETED
    }

    /** Существует ли подключение — нужно API настройки. */
    public Optional<UUID> integrationFor(UUID ownerId, String kind) {
        return repository.findEnabledForOwner(ownerId, kind).stream()
                .map(CrmIntegrationRepository.Integration::id)
                .findFirst();
    }
}
