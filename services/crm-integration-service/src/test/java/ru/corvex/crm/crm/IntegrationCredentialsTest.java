package ru.corvex.crm.crm;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IntegrationCredentialsTest {

    @Test
    void defaultTargetIsPortalCalendar() {
        IntegrationCredentials credentials = new IntegrationCredentials("https://p", "w", null, null, null);
        assertEquals(IntegrationCredentials.TARGET_CALENDAR, credentials.target());
        assertFalse(credentials.isActivity());
    }

    @Test
    void activityWithoutCardIsRejected() {
        IntegrationCredentials credentials =
                new IntegrationCredentials("https://p", "w", "activity", null, null);
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, credentials::validate);
        assertTrue(error.getMessage().contains("карточка"));
    }

    @Test
    void activityWithCardIsValid() {
        new IntegrationCredentials("https://p", "w", "activity", 2, "42").validate();
    }

    @Test
    void calendarDoesNotRequireCard() {
        IntegrationCredentials.calendar("https://p", "w").validate();
    }

    @Test
    void blankAddressOrSecretIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new IntegrationCredentials(" ", "w", "calendar", null, null).validate());
        assertThrows(IllegalArgumentException.class,
                () -> new IntegrationCredentials("https://p", "", "calendar", null, null).validate());
    }

    @Test
    void secretIsNeverPrinted() {
        IntegrationCredentials credentials =
                new IntegrationCredentials("https://p", "https://p/rest/1/supersecret", "calendar", null, null);
        String printed = credentials.toString();

        assertFalse(printed.contains("supersecret"));
        assertTrue(printed.contains("<скрыт>"));
        assertTrue(printed.contains("https://p"));
    }

    @Test
    void emptySecretIsMarkedAsEmpty() {
        assertTrue(new IntegrationCredentials("https://p", "", "calendar", null, null)
                .toString().contains("<пусто>"));
    }
}
