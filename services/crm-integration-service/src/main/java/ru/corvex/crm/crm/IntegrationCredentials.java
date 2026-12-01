package ru.corvex.crm.crm;

/**
 * Данные подключения к CRM.
 *
 * <p>{@code secret} — это вебхук Битрикс24 целиком (он сам содержит и
 * пользователя, и секрет) либо OAuth-токен amoCRM. Он даёт полный доступ к
 * CRM клиента, поэтому в базе лежит в зашифрованном виде, а в логи и в
 * исключения попадать не должен — отсюда {@link #toString()}, который его
 * скрывает.</p>
 *
 * @param baseUrl     адрес портала, например {@code https://company.bitrix24.ru}
 * @param secret      вебхук или токен
 * @param target      {@code calendar} (календарь портала) или {@code activity}
 *                    (активность в карточке сделки/лида)
 * @param ownerTypeId тип сущности CRM для режима {@code activity}:
 *                    {@code 1} — лид, {@code 2} — сделка, {@code 3} — контакт,
 *                    {@code 4} — компания; для календаря не нужен
 * @param ownerId     идентификатор карточки для режима {@code activity}
 */
public record IntegrationCredentials(
        String baseUrl,
        String secret,
        String target,
        Integer ownerTypeId,
        String ownerId
) {

    public static final String TARGET_CALENDAR = "calendar";
    public static final String TARGET_ACTIVITY = "activity";

    public IntegrationCredentials {
        target = target == null || target.isBlank() ? TARGET_CALENDAR : target;
    }

    /** Подключение к календарю портала — самый частый случай. */
    public static IntegrationCredentials calendar(String baseUrl, String secret) {
        return new IntegrationCredentials(baseUrl, secret, TARGET_CALENDAR, null, null);
    }

    public boolean isActivity() {
        return TARGET_ACTIVITY.equals(target);
    }

    /**
     * Проверить, что подключение вообще способно работать.
     *
     * <p>Активность в Битриксе не существует сама по себе: без привязки к
     * карточке {@code crm.activity.add} её отклонит. Лучше сказать об этом при
     * сохранении подключения в интерфейсе, чем получить отказ на первом
     * событии.</p>
     */
    public void validate() {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("Не указан адрес портала CRM");
        }
        if (secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("Не указан вебхук или токен CRM");
        }
        if (isActivity() && (ownerTypeId == null || ownerId == null || ownerId.isBlank())) {
            throw new IllegalArgumentException(
                    "Для режима activity нужна карточка CRM: тип сущности и её идентификатор");
        }
    }

    /**
     * Секрет не печатаем: объект попадает в логи при отладке и в сообщения
     * исключений, а утечка вебхука = доступ к CRM клиента.
     */
    @Override
    public String toString() {
        return "IntegrationCredentials[baseUrl=" + baseUrl
                + ", secret=" + (secret == null || secret.isBlank() ? "<пусто>" : "<скрыт>")
                + ", target=" + target + "]";
    }
}
