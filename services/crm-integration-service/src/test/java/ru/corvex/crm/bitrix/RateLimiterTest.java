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
        // 2 запроса/сек = 500 мс на запрос. Тест не спит по-настоящему, поэтому
        // время не идёт и «долг» копится: 500 мс, затем 1000 мс.
        RateLimiter limiter = new RateLimiter(2, waits::add);

        limiter.awaitSlot();
        limiter.awaitSlot();
        limiter.awaitSlot();

        assertEquals(2, waits.size());
        assertTrue(waits.get(0) >= 450, "первая пауза около 500 мс, получено " + waits.get(0));
        assertTrue(waits.get(1) > waits.get(0), "вторая пауза длиннее: долг копится");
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
