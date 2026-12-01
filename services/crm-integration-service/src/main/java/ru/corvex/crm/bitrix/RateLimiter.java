package ru.corvex.crm.bitrix;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Не больше N запросов в секунду к порталу.
 *
 * <p>Битрикс24 на обычном тарифе даёт 2 запроса в секунду, на Enterprise — 5.
 * Лимит считается по HTTP-запросам, а не по записям, и за превышение портал
 * отвечает {@code QUERY_LIMIT_EXCEEDED} — иногда с HTTP 200, так что узнать
 * об этом заранее дешевле, чем ловить ошибку.</p>
 *
 * <p>Реализация простая: перед вызовом выдерживаем паузу до расчётного окна.
 * Она намеренно не пропускает «слот» вперёд (без burst): при 2/с пачка из
 * десяти событий должна растянуться на пять секунд, а не уйти залпом.</p>
 *
 * <p>Ограничитель один на сервис, а не на подключение: лимит у Битрикса
 * считается по порталу/приложению, а не по календарю.</p>
 */
@Component
public class RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

    private final long intervalNanos;
    private final AtomicLong nextFreeSlot = new AtomicLong(0);
    private final Sleeper sleeper;

    public RateLimiter(@Value("${corvex.crm.requests-per-second:2}") double requestsPerSecond) {
        this(requestsPerSecond, Thread::sleep);
    }

    RateLimiter(double requestsPerSecond, Sleeper sleeper) {
        if (requestsPerSecond <= 0) {
            throw new IllegalArgumentException("corvex.crm.requests-per-second должен быть > 0");
        }
        this.intervalNanos = (long) (1_000_000_000d / requestsPerSecond);
        this.sleeper = sleeper;
    }

    /**
     * Выполнить вызов, дождавшись свободного слота.
     *
     * <p>Слот резервируется атомарно, поэтому параллельные потоки не ждут
     * одновременно и не уходят пачкой.</p>
     */
    public <T> T call(Call<T> action) {
        awaitSlot();
        return action.run();
    }

    /**
     * Действие под лимитом.
     *
     * <p>Свой интерфейс, а не {@code java.util.function.Supplier}: имя
     * {@code Supplier} есть и в других библиотеках, и при неоднозначном
     * импорте компилятор теряет метод. Здесь метод назван явно.</p>
     */
    @FunctionalInterface
    public interface Call<T> {
        T run();
    }

    void awaitSlot() {
        long mySlot = nextFreeSlot.updateAndGet(prev -> Math.max(prev, System.nanoTime()) + intervalNanos);
        long waitNanos = mySlot - intervalNanos - System.nanoTime();
        if (waitNanos <= 0) {
            return;
        }
        long waitMillis = waitNanos / 1_000_000L;
        if (waitMillis > 0) {
            try {
                sleeper.sleep(waitMillis);
            } catch (InterruptedException e) {
                // Прерывание = сервис останавливают; флаг возвращаем, чтобы не проглотить его
                Thread.currentThread().interrupt();
                log.debug("Ожидание слота лимита прервано");
            }
        }
    }

    /**
     * Обёртка над {@code Thread.sleep} — нужна, чтобы тесты не спали по-настоящему.
     *
     * <p>Имя параметра {@code waitMillis}, а не {@code millis}: контракт
     * остаётся прежним, но это заодно снимает предупреждение о тени поля
     * {@code sleeper} внутри собственного интерфейса.</p>
     */
    @FunctionalInterface
    interface Sleeper {
        void sleep(long waitMillis) throws InterruptedException;
    }
}
