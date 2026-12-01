package ru.corvex.crm.crm;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CrmAdapterRegistryTest {

    @Test
    void adaptersAreFoundByKind() {
        CrmAdapterRegistry registry = new CrmAdapterRegistry(List.of(new StubAdapter("bitrix24")));

        assertEquals("bitrix24", registry.byKind("bitrix24").kind());
        assertEquals(List.of("bitrix24"), registry.kinds());
    }

    @Test
    void unknownAndNullKindsReturnNullInsteadOfFailing() {
        CrmAdapterRegistry registry = new CrmAdapterRegistry(List.of(new StubAdapter("bitrix24")));

        // Вид приходит из настроек подключения, то есть от пользователя
        assertNull(registry.byKind("amocrm"));
        assertNull(registry.byKind(null));
    }

    @Test
    void duplicateKindsAreRejectedAtStartup() {
        // Два адаптера одного вида означали бы две записи на каждое событие
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> new CrmAdapterRegistry(List.of(new StubAdapter("bitrix24"),
                        new StubAdapter("bitrix24"))));

        assertEquals("Два адаптера CRM с одним видом: bitrix24", error.getMessage());
    }

    @Test
    void kindsAreSortedForStableApiResponse() {
        CrmAdapterRegistry registry = new CrmAdapterRegistry(
                List.of(new StubAdapter("zoho"), new StubAdapter("amocrm"), new StubAdapter("bitrix24")));

        assertEquals(List.of("amocrm", "bitrix24", "zoho"), registry.kinds());
    }

    /** Минимальный адаптер: реестру нужен только {@code kind()}. */
    private record StubAdapter(String kind) implements CrmAdapter {

        @Override
        public String create(IntegrationCredentials credentials, CrmEvent event) {
            throw new UnsupportedOperationException("в реестре не вызывается");
        }

        @Override
        public void update(IntegrationCredentials credentials, CrmEvent event, String remoteId) {
            throw new UnsupportedOperationException("в реестре не вызывается");
        }

        @Override
        public void delete(IntegrationCredentials credentials, String remoteId) {
            throw new UnsupportedOperationException("в реестре не вызывается");
        }
    }
}
