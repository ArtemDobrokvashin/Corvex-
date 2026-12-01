package ru.corvex.crm.crm;

/**
 * Подключение к конкретной CRM.
 *
 * <p>Три метода — минимум, который нужен, чтобы синхронизация не разъезжалась:
 * создали событие — создали запись в CRM, поправили — поправили, удалили —
 * удалили. Без {@code update} и {@code delete} в CRM накапливаются встречи,
 * которых в календаре уже нет, и человек перестаёт ей доверять.</p>
 *
 * <p>Реализация обязана быть идемпотентной по {@code event.eventId()}: очередь
 * может доставить сообщение дважды, и повторное создание в Битрикс24 даст
 * вторую встречу.</p>
 */
public interface CrmAdapter {

    /** Идентификатор вида интеграции: {@code bitrix24}, {@code amocrm}. */
    String kind();

    /**
     * Создать запись в CRM.
     *
     * @return идентификатор записи на стороне CRM — он сохраняется в связке,
     *         чтобы последующие правки и удаления попадали в ту же запись
     */
    String create(IntegrationCredentials credentials, CrmEvent event);

    /** Обновить существующую запись. */
    void update(IntegrationCredentials credentials, CrmEvent event, String remoteId);

    /** Удалить запись. */
    void delete(IntegrationCredentials credentials, String remoteId);
}
