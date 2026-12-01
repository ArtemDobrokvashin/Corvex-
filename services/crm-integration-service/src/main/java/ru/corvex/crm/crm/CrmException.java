package ru.corvex.crm.crm;

/**
 * Ошибка при обращении к CRM.
 *
 * <p>Код ответа хранится отдельно, потому что от него зависит, повторять ли
 * запрос: {@code 429} — повторять с задержкой, {@code 400} — нет, данные
 * плохие, и повтор ничего не изменит.</p>
 *
 * <p>Сообщение никогда не содержит секрет подключения — только метод и код.</p>
 */
public class CrmException extends RuntimeException {

    private final int statusCode;

    public CrmException(String message, int statusCode) {
        super(message);
        this.statusCode = statusCode;
    }

    public CrmException(String message, int statusCode, Throwable cause) {
        super(message, cause);
        this.statusCode = statusCode;
    }

    public int statusCode() {
        return statusCode;
    }

    /**
     * Имеет ли смысл повторять запрос.
     *
     * <p>{@code 429} и {@code 5xx} — временные: лимит или сбой на стороне CRM.
     * {@code 4xx} (кроме 429) — постоянные: повтор создаст те же дубли или
     * снова упрётся в ту же ошибку данных.</p>
     *
     * <p>Нулевой код — ответа не было вовсе (сеть, таймаут, см.
     * {@link #transport}). Такая ошибка тоже временная, но проверять надо
     * отдельно: {@code 0 >= 500} ложно.</p>
     */
    public boolean isRetryable() {
        return statusCode == 0 || statusCode == 429 || statusCode >= 500;
    }

    /** Ошибка без ответа сервера (сеть, таймаут) — повторяемая. */
    public static CrmException transport(String message, Throwable cause) {
        return new CrmException(message, 0, cause);
    }
}
