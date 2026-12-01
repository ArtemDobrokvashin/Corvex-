package ru.corvex.crm.api;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;
import ru.corvex.crm.bitrix.Bitrix24Adapter;
import ru.corvex.crm.crm.CrmAdapterRegistry;
import ru.corvex.crm.crm.CrmIntegrationRepository;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CrmIntegrationControllerTest {

    private static final UUID OWNER = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID OTHER = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID INTEGRATION = UUID.fromString("33333333-3333-3333-3333-333333333333");

    private FakeRepository repository;
    private CrmIntegrationController controller;
    private Jwt jwt;

    @BeforeEach
    void setUp() {
        repository = new FakeRepository();
        // Заглушка адаптера: контроллеру нужен только kind()
        Bitrix24Adapter bitrix = new Bitrix24Adapter(null, null) {
            @Override
            public String kind() {
                return "bitrix24";
            }
        };
        controller = new CrmIntegrationController(repository, new CrmAdapterRegistry(List.of(bitrix)));
        jwt = Jwt.withTokenValue("token").header("alg", "RS256").subject(OWNER.toString()).build();
    }

    @Test
    void saveReturnsCreatedAndNeverEchoesSecret() {
        ResponseEntity<Map<String, Object>> response = controller.save(jwt,
                new CrmIntegrationController.SaveRequest("bitrix24", "https://p.bitrix24.ru",
                        "https://p.bitrix24.ru/rest/1/secret", "calendar", null, null));

        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        assertEquals("bitrix24", response.getBody().get("kind"));
        assertFalse(response.getBody().containsValue("https://p.bitrix24.ru/rest/1/secret"));
        assertTrue(repository.savedSecret);
        assertEquals(OWNER, repository.savedOwner);
    }

    @Test
    void unknownKindIsRejected() {
        ResponseEntity<Map<String, Object>> response = controller.save(jwt,
                new CrmIntegrationController.SaveRequest("hubspot", "https://p", "secret", null, null, null));

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals("unsupported_kind", response.getBody().get("error"));
    }

    @Test
    void activityWithoutCardIsRejectedWithMessage() {
        ResponseEntity<Map<String, Object>> response = controller.save(jwt,
                new CrmIntegrationController.SaveRequest("bitrix24", "https://p", "secret",
                        "activity", null, null));

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals("invalid_credentials", response.getBody().get("error"));
    }

    @Test
    void blankSecretIsRejected() {
        ResponseEntity<Map<String, Object>> response = controller.save(jwt,
                new CrmIntegrationController.SaveRequest("bitrix24", "https://p", "  ", null, null, null));

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
    }

    @Test
    void deleteReturnsNoContent() {
        repository.add(OWNER);

        assertEquals(HttpStatus.NO_CONTENT, controller.delete(jwt, INTEGRATION).getStatusCode());
        assertTrue(repository.deleted);
    }

    @Test
    void cannotDeleteSomeoneElsesIntegration() {
        repository.add(OTHER);

        // 404, а не 403: существование чужого подключения — тоже информация
        assertEquals(HttpStatus.NOT_FOUND, controller.delete(jwt, INTEGRATION).getStatusCode());
        assertFalse(repository.deleted);
    }

    @Test
    void enableAndDisableReturnNoContent() {
        repository.add(OWNER);

        assertEquals(HttpStatus.NO_CONTENT,
                controller.setEnabled(jwt, INTEGRATION, Map.of("enabled", false)).getStatusCode());
        assertEquals(false, repository.enabled);
    }

    @Test
    void cannotToggleSomeoneElsesIntegration() {
        repository.add(OTHER);

        assertEquals(HttpStatus.NOT_FOUND,
                controller.setEnabled(jwt, INTEGRATION, Map.of("enabled", true)).getStatusCode());
        assertEquals(null, repository.enabled);
    }

    @Test
    void ownerComesFromTokenNotFromRequest() {
        ResponseEntity<Map<String, Object>> response = controller.save(jwt,
                new CrmIntegrationController.SaveRequest("bitrix24", "https://p", "secret", null, null, null));

        assertEquals(OWNER, repository.savedOwner);
        // Ответ на сохранение не содержит чужих полей — только id и вид
        assertEquals(2, response.getBody().size());
    }

    @Test
    void tokenWithoutUuidSubjectIsUnauthorized() {
        Jwt noSubject = Jwt.withTokenValue("token").header("alg", "RS256").subject("not-a-uuid").build();
        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> controller.list(noSubject));
        assertEquals(HttpStatus.UNAUTHORIZED, error.getStatusCode());
        assertThrows(ResponseStatusException.class, () -> controller.list(null));
    }

    @Test
    void listReturnsOnlyOwnIntegrationsAndNeverTheSecret() {
        repository.add(OWNER);
        repository.add(OTHER);

        List<Map<String, Object>> listed = controller.list(jwt);

        assertEquals(1, listed.size(), "чужое подключение в список не попадает");
        Map<String, Object> item = listed.get(0);
        assertEquals(INTEGRATION, item.get("id"));
        assertEquals("bitrix24", item.get("kind"));
        assertFalse(item.containsValue("secret"), "вебхук не возвращается даже владельцу");
        assertFalse(item.containsKey("secret"));
    }

    @Test
    void kindsListsSupportedAdapters() {
        assertEquals(List.of("bitrix24"), controller.kinds().get("kinds"));
    }

    /** Подставное хранилище: проверяет, что открытый секрет не уходит дальше. */
    private static final class FakeRepository extends CrmIntegrationRepository {
        private final Map<UUID, CrmIntegrationRepository.Integration> integrations = new HashMap<>();
        private boolean savedSecret;
        private UUID savedOwner;
        private boolean deleted;
        private Boolean enabled;

        FakeRepository() {
            super(null, null);
        }

        void add(UUID ownerId) {
            // Ключ — владелец: у каждого свой UUID, иначе второе подключение
            // затрёт первое в пределах одного теста
            UUID id = ownerId.equals(OWNER) ? INTEGRATION : UUID.randomUUID();
            integrations.put(id, new CrmIntegrationRepository.Integration(
                    id, ownerId, "bitrix24", "https://p", "secret", "calendar", null, null));
        }

        @Override
        public List<CrmIntegrationRepository.Integration> findEnabledForOwner(UUID ownerId) {
            return integrations.values().stream().filter(i -> i.ownerId().equals(ownerId)).toList();
        }

        @Override
        public Optional<CrmIntegrationRepository.Integration> findById(UUID id) {
            return Optional.ofNullable(integrations.get(id));
        }

        @Override
        public UUID save(UUID ownerId, String kind, String baseUrl, String secret,
                         String target, Integer ownerTypeId, String ownerIdCrm) {
            // Шифрование — забота репозитория; здесь проверяем, что секрет дошёл
            // до него и что владелец взят из токена
            savedSecret = secret != null && !secret.isBlank();
            savedOwner = ownerId;
            return UUID.randomUUID();
        }

        @Override
        public void setEnabled(UUID id, boolean value) {
            enabled = value;
        }

        @Override
        public void delete(UUID id) {
            deleted = true;
            integrations.remove(id);
        }
    }
}
