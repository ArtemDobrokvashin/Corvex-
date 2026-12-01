package ru.corvex.crm.crm;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CrmSyncServiceTest {

    private static final UUID OWNER = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID INTEGRATION = UUID.fromString("33333333-3333-3333-3333-333333333333");

    private FakeRepository repository;
    private RecordingAdapter adapter;
    private CrmSyncService sync;

    @BeforeEach
    void setUp() {
        repository = new FakeRepository();
        adapter = new RecordingAdapter();
        sync = new CrmSyncService(repository, new CrmAdapterRegistry(List.of(adapter)));
    }

    @Test
    void createdMakesOneCallAndStoresLink() {
        repository.add(integration("bitrix24"));

        assertEquals(1, sync.created(event()));

        assertEquals(List.of("create"), adapter.calls);
        assertEquals("remote-1", repository.links.get(key(INTEGRATION, event().eventId())));
    }

    @Test
    void duplicateDeliveryUpdatesInsteadOfCreatingSecondEvent() {
        repository.add(integration("bitrix24"));
        sync.created(event());
        adapter.calls.clear();

        // RabbitMQ доставляет «хотя бы один раз»: второе сообщение не должно
        // создать вторую встречу в портале
        sync.created(event());

        assertEquals(List.of("update:remote-1"), adapter.calls);
    }

    @Test
    void updatedWithoutLinkCreatesEvent() {
        repository.add(integration("bitrix24"));

        sync.updated(event());

        // События в CRM нет (например, первая доставка потерялась) — правку
        // нельзя терять, создаём
        assertEquals(List.of("create"), adapter.calls);
    }

    @Test
    void updatedWithLinkPassesRemoteId() {
        repository.add(integration("bitrix24"));
        sync.created(event());
        adapter.calls.clear();

        sync.updated(event());

        assertEquals(List.of("update:remote-1"), adapter.calls);
    }

    @Test
    void deletedRemovesLinkAndSkipsCallWhenNothingToDelete() {
        repository.add(integration("bitrix24"));

        // События в CRM не было — удалять нечего, но это успех, а не ошибка
        assertEquals(1, sync.deleted(event()));
        assertEquals(List.of(), adapter.calls);
    }

    @Test
    void deletedCallsAdapterAndForgetsLink() {
        repository.add(integration("bitrix24"));
        sync.created(event());
        adapter.calls.clear();

        sync.deleted(event());

        assertEquals(List.of("delete:remote-1"), adapter.calls);
        assertTrue(repository.links.isEmpty());
    }

    @Test
    void unknownKindIsSkippedWithoutFailingOthers() {
        repository.add(integration("bitrix24"));
        repository.add(new CrmIntegrationRepository.Integration(
                UUID.randomUUID(), OWNER, "amocrm", "https://x", "secret", "calendar", null, null));

        assertEquals(1, sync.created(event()));
        assertEquals(1, adapter.calls.size());
    }

    @Test
    void ownerWithoutIntegrationsDoesNothing() {
        assertEquals(0, sync.created(event()));
        assertEquals(List.of(), adapter.calls);
    }

    @Test
    void linkIsStoredBeforeAnyFurtherWork() {
        repository.add(integration("bitrix24"));
        repository.failOnLink = true;

        // Если связку сохранить не удалось, сервис обязан упасть: молча
        // проглоченная ошибка означала бы дубли при следующей доставке
        assertThrows(IllegalStateException.class, () -> sync.created(event()));
    }

    @Test
    void integrationForReturnsFirstEnabled() {
        repository.add(integration("bitrix24"));
        assertEquals(Optional.of(INTEGRATION), sync.integrationFor(OWNER, "bitrix24"));
        assertEquals(Optional.empty(), sync.integrationFor(OWNER, "amocrm"));
    }

    @Test
    void registryRejectsDuplicateKinds() {
        assertThrows(IllegalStateException.class,
                () -> new CrmAdapterRegistry(List.of(new RecordingAdapter(), new RecordingAdapter())));
    }

    @Test
    void registryExposesSupportedKinds() {
        CrmAdapterRegistry registry = new CrmAdapterRegistry(List.of(new RecordingAdapter()));
        assertEquals(List.of("bitrix24"), registry.kinds());
        assertEquals(null, registry.byKind("amocrm"));
        assertEquals(null, registry.byKind(null));
    }

    private CrmEvent event() {
        return new CrmEvent(UUID.fromString("11111111-1111-1111-1111-111111111111"), OWNER,
                "Встреча", "", "", Instant.parse("2026-10-20T10:00:00Z"),
                Instant.parse("2026-10-20T11:00:00Z"), false, "UTC", List.of());
    }

    private CrmIntegrationRepository.Integration integration(String kind) {
        return new CrmIntegrationRepository.Integration(INTEGRATION, OWNER, kind,
                "https://p.bitrix24.ru", "webhook", "calendar", null, null);
    }

    private static String key(UUID integrationId, UUID eventId) {
        return integrationId + ":" + eventId;
    }

    /** Подставной адаптер: записывает вызовы вместо HTTP. */
    private static final class RecordingAdapter implements CrmAdapter {
        private final List<String> calls = new ArrayList<>();
        private int created;

        @Override
        public String kind() {
            return "bitrix24";
        }

        @Override
        public String create(IntegrationCredentials credentials, CrmEvent event) {
            created++;
            calls.add("create");
            return "remote-" + created;
        }

        @Override
        public void update(IntegrationCredentials credentials, CrmEvent event, String remoteId) {
            calls.add("update:" + remoteId);
        }

        @Override
        public void delete(IntegrationCredentials credentials, String remoteId) {
            calls.add("delete:" + remoteId);
        }
    }

    /** Подставное хранилище: связки в памяти, без базы. */
    private static final class FakeRepository extends CrmIntegrationRepository {
        private final Map<String, String> links = new HashMap<>();
        private final List<CrmIntegrationRepository.Integration> integrations = new ArrayList<>();
        private boolean failOnLink;

        FakeRepository() {
            super(null, null);
        }

        void add(CrmIntegrationRepository.Integration integration) {
            integrations.add(integration);
        }

        @Override
        public List<CrmIntegrationRepository.Integration> findEnabledForOwner(UUID ownerId) {
            return integrations.stream().filter(i -> i.ownerId().equals(ownerId)).toList();
        }

        @Override
        public List<CrmIntegrationRepository.Integration> findEnabledForOwner(UUID ownerId, String kind) {
            return integrations.stream()
                    .filter(i -> i.ownerId().equals(ownerId) && i.kind().equals(kind))
                    .toList();
        }

        @Override
        public Optional<String> findRemoteId(UUID integrationId, UUID eventId) {
            return Optional.ofNullable(links.get(key(integrationId, eventId)));
        }

        @Override
        public void linkCreated(UUID integrationId, UUID eventId, String remoteId) {
            if (failOnLink) {
                throw new IllegalStateException("база недоступна");
            }
            links.put(key(integrationId, eventId), remoteId);
        }

        @Override
        public void linkDeleted(UUID integrationId, UUID eventId) {
            links.remove(key(integrationId, eventId));
        }
    }
}
