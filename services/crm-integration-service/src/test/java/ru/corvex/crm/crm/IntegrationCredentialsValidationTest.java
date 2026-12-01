package ru.corvex.crm.crm;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Валидация подключения отдельно от адаптера: ошибку видно до первого события. */
class IntegrationCredentialsValidationTest {

    @Test
    void nullBaseUrlIsRejected() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> new IntegrationCredentials(null, "webhook", "calendar", null, null).validate());
        assertTrue(error.getMessage().contains("адрес портала"));
    }

    @Test
    void nullSecretIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new IntegrationCredentials("https://p", null, "calendar", null, null).validate());
    }

    @Test
    void activityWithOwnerTypeButNoOwnerIdIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new IntegrationCredentials("https://p", "w", "activity", 2, " ").validate());
    }

    @Test
    void activityWithOwnerTypeButNullOwnerIdIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new IntegrationCredentials("https://p", "w", "activity", 2, null).validate());
    }

    @Test
    void activityWithOwnerIdButNoTypeIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new IntegrationCredentials("https://p", "w", "activity", null, "42").validate());
    }

    @Test
    void calendarWithOnlyAddressAndSecretIsEnough() {
        assertDoesNotThrow(() -> IntegrationCredentials.calendar("https://p", "w").validate());
        assertDoesNotThrow(() -> new IntegrationCredentials("https://p", "w", null, null, null).validate());
    }
}
