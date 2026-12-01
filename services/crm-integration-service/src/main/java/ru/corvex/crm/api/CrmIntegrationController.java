package ru.corvex.crm.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import ru.corvex.crm.crm.CrmAdapterRegistry;
import ru.corvex.crm.crm.CrmIntegrationRepository;
import ru.corvex.crm.crm.IntegrationCredentials;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Настройка подключения CRM.
 *
 * <p>Путь {@code /internal/crm} — не «внутренний без проверки»: gateway
 * маршрутизирует сюда {@code /api/v1/crm}, а JWT проверяется здесь по JWKS
 * auth-service (см. {@link ru.corvex.crm.security.CrmSecurityConfig}). Имя пути
 * оставлено как у остальных сервисов, чтобы маршруты не путались с публичными.</p>
 *
 * <p>Секрет подключения никогда не возвращается: даже владельцу незачем
 * видеть вебхук после сохранения, а из ответа он попадёт в логи прокси и
 * историю браузера.</p>
 */
@RestController
@RequestMapping("/internal/crm")
public class CrmIntegrationController {

    private final CrmIntegrationRepository repository;
    private final CrmAdapterRegistry adapters;

    public CrmIntegrationController(CrmIntegrationRepository repository, CrmAdapterRegistry adapters) {
        this.repository = repository;
        this.adapters = adapters;
    }

    /** Список подключений владельца — без секрета. */
    @GetMapping
    public List<Map<String, Object>> list(@AuthenticationPrincipal Jwt jwt) {
        UUID ownerId = ownerId(jwt);
        return repository.findEnabledForOwner(ownerId).stream()
                .map(i -> Map.<String, Object>of(
                        "id", i.id(),
                        "kind", i.kind(),
                        "baseUrl", i.baseUrl(),
                        "target", i.target(),
                        "enabled", true))
                .toList();
    }

    /** Какие CRM поддерживает сервис — интерфейс строит список по этому ответу. */
    @GetMapping("/kinds")
    public Map<String, Object> kinds() {
        return Map.of("kinds", adapters.kinds());
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> save(@AuthenticationPrincipal Jwt jwt,
                                                    @Valid @RequestBody SaveRequest request) {
        UUID ownerId = ownerId(jwt);
        String kind = request.kind() == null || request.kind().isBlank() ? "bitrix24" : request.kind();
        if (adapters.byKind(kind) == null) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "unsupported_kind", "message", "Вид CRM не поддерживается: " + kind));
        }
        IntegrationCredentials credentials = new IntegrationCredentials(
                request.baseUrl(), request.secret(), request.target(),
                request.ownerTypeId(), request.ownerIdCrm());
        try {
            credentials.validate();
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_credentials", "message", e.getMessage()));
        }
        UUID id = repository.save(ownerId, kind, request.baseUrl(), request.secret(),
                credentials.target(), request.ownerTypeId(), request.ownerIdCrm());
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", id, "kind", kind));
    }

    /**
     * Удалить можно только своё подключение.
     *
     * <p>Проверка владельца обязательна даже при валидном токене: право
     * {@code CRM_INTEGRATIONS_MANAGE} есть у многих, а чужое подключение
     * содержит чужой вебхук.</p>
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        if (!owns(jwt, id)) {
            return ResponseEntity.notFound().build();
        }
        repository.delete(id);
        return ResponseEntity.noContent().build();
    }

    /**
     * Временное отключение без потери настроек: вебхук уже сохранён и
     * зашифрован, повторно вводить его при включении не нужно.
     */
    @PostMapping("/{id}/enabled")
    public ResponseEntity<Void> setEnabled(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                          @RequestBody Map<String, Boolean> body) {
        if (!owns(jwt, id)) {
            return ResponseEntity.notFound().build();
        }
        repository.setEnabled(id, Boolean.TRUE.equals(body.get("enabled")));
        return ResponseEntity.noContent().build();
    }

    private boolean owns(Jwt jwt, UUID id) {
        UUID ownerId = ownerId(jwt);
        return repository.findById(id)
                .map(integration -> integration.ownerId().equals(ownerId))
                .orElse(false);
    }

    /** Владелец — только из подписи токена; заголовок подделать проще. */
    private static UUID ownerId(Jwt jwt) {
        if (jwt == null || jwt.getSubject() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Отсутствует JWT пользователя");
        }
        try {
            return UUID.fromString(jwt.getSubject());
        } catch (RuntimeException e) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                    "JWT subject не является UUID пользователя");
        }
    }

    /** Тело запроса на сохранение подключения. */
    public record SaveRequest(
            String kind,
            @NotBlank String baseUrl,
            @NotBlank String secret,
            String target,
            Integer ownerTypeId,
            String ownerIdCrm
    ) {
    }
}
