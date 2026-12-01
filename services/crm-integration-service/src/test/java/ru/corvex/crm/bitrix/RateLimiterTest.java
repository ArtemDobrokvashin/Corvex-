package ru.corvex.crm.bitrix;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RateLimiterTest {

    @Test
    void firstCallDoesNotWait() {
        List<Long> waits = new ArrayList<>();
        RateLimiter limiter = new RateLimiter(2, waits::add);

        limiter.awaitSlot();

        // Первый запрос — сразу: иначе сервис тормозит на первом же событии
        assertEquals(List.of(), waits);
    }

    @Test
    void consecutiveCallsRespectInterval() {
        List<Long> waits = new ArrayList<>();
        // 2 запроса/сек = пауза 500 мс; тест не спит, а считает
        RateLimiter limiter = new RateLimiter(2, waits::add);

        limiter.awaitSlot();
        limiter.awaitSlot();
        limiter.awaitSlot();

        assertEquals(2, waits.size());
        // Подставной sleeper не спит, поэтому «долг» накапливается: паузы кратны
        // интервалу. Главное — каждая не меньше 500 мс, а не пачка в один залп.
        assertTrue(waits.get(0) >= 450, "первая пауза около 500 мс, получено " + waits.get(0));
        // Без накопления долга третья пауза была бы ~1000 мс (два интервала разом)
        assertTrue(waits.get(1) <= 700, "паузы не удваиваются, получено " + waits.get(1));
    }

    @Test
    void enterpriseFivePerSecondWaitsLess() {
        List<Long> waits = new ArrayList<>();
        RateLimiter limiter = new RateLimiter(5, waits::add);

        limiter.awaitSlot();
        limiter.awaitSlot();

        assertEquals(1, waits.size());
        assertTrue(waits.get(0) >= 150 && waits.get(0) <= 250,
                "при 5/сек пауза около 200 мс, получено " + waits.get(0));
    }

    @Test
    void callReturnsActionResultAndCrossesLimitOnce() {
        List<Long> waits = new ArrayList<>();
        RateLimiter limiter = new RateLimiter(1, waits::add);

        assertEquals("ok", limiter.call(() -> "ok"));
        assertEquals("ok", limiter.call(() -> "ok"));

        assertEquals(1, waits.size());
    }

    @Test
    void nonPositiveRateIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new RateLimiter(0, millis -> { }));
        assertThrows(IllegalArgumentException.class, () -> new RateLimiter(-1, millis -> { }));
    }

    @Test
    void interruptedWaitDoesNotSwallowFlag() {
        List<Long> waits = new ArrayList<>();
        RateLimiter limiter = new RateLimiter(1, millis -> {
            waits.add(millis);
            throw new InterruptedException("остановка сервиса");
        });

        limiter.awaitSlot();
        try {
            Thread.currentThread().interrupt();
            limiter.awaitSlot();
            assertTrue(Thread.currentThread().isInterrupted(), "флаг прерывания должен остаться");
        } finally {
            Thread.interrupted();
        }
        assertEquals(1, waits.size());
    }
}
