package ru.corvex.crm.crm;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Хранилище подключений и связок с записями CRM.
 *
 * <p>JdbcTemplate, а не JPA: таблиц две, запросы прямые, а отображение
 * {@code owner_id_crm} в {@code ownerId} всё равно пришлось бы настраивать
 * руками. Заодно нет ленивых связей, которые рвутся вне транзакции.</p>
 */
@Repository
public class CrmIntegrationRepository {

    private final JdbcTemplate jdbc;
    private final CredentialCipher cipher;
    /**
     * Создаётся в конструкторе, а не в объявлении поля.
     *
     * <p>Лямбда захватывает {@code cipher}; при инициализации в объявлении
     * поля поле {@code cipher} ещё не присвоено, и компилятор справедливо
     * ругается «variable cipher might not have been initialized».</p>
     */
    private final RowMapper<Integration> mapper;

    public CrmIntegrationRepository(JdbcTemplate jdbc, CredentialCipher cipher) {
        this.jdbc = jdbc;
        this.cipher = cipher;
        this.mapper = (rs, rowNum) -> new Integration(
                rs.getObject("id", UUID.class),
                rs.getObject("owner_id", UUID.class),
                rs.getString("kind"),
                rs.getString("base_url"),
                cipher.decrypt(rs.getString("secret_encrypted")),
                rs.getString("target"),
                (Integer) rs.getObject("owner_type_id"),
                rs.getString("owner_id_crm"));
    }

    /** Подключение вместе с расшифрованным секретом. */
    public record Integration(
            UUID id,
            UUID ownerId,
            String kind,
            String baseUrl,
            String secret,
            String target,
            Integer ownerTypeId,
            String ownerIdCrm
    ) {
        public IntegrationCredentials credentials() {
            return new IntegrationCredentials(baseUrl, secret, target, ownerTypeId, ownerIdCrm);
        }
    }

    /** Активные подключения нужного вида — по ним идёт рассылка события. */
    public List<Integration> findEnabled(String kind) {
        return jdbc.query("""
                SELECT id, owner_id, kind, base_url, secret_encrypted, target, owner_type_id, owner_id_crm
                  FROM crm_integration
                 WHERE enabled = TRUE AND kind = ?
                 ORDER BY created_at
                """, mapper, kind);
    }

    /** Все активные подключения владельца, любого вида. */
    public List<Integration> findEnabledForOwner(UUID ownerId) {
        return jdbc.query("""
                SELECT id, owner_id, kind, base_url, secret_encrypted, target, owner_type_id, owner_id_crm
                  FROM crm_integration
                 WHERE enabled = TRUE AND owner_id = ?
                 ORDER BY created_at
                """, mapper, ownerId);
    }

    public List<Integration> findEnabledForOwner(UUID ownerId, String kind) {
        return jdbc.query("""
                SELECT id, owner_id, kind, base_url, secret_encrypted, target, owner_type_id, owner_id_crm
                  FROM crm_integration
                 WHERE enabled = TRUE AND owner_id = ? AND kind = ?
                """, mapper, ownerId, kind);
    }

    public Optional<Integration> findById(UUID id) {
        return jdbc.query("""
                SELECT id, owner_id, kind, base_url, secret_encrypted, target, owner_type_id, owner_id_crm
                  FROM crm_integration
                 WHERE id = ?
                """, mapper, id).stream().findFirst();
    }

    /**
     * Сохранить подключение; секрет шифруется здесь, чтобы открытым он не
     * оказался ни в одном другом слое.
     *
     * <p>Повторное сохранение обновляет существующее подключение того же вида:
     * в Битрикс24 вебхук перевыпускают (например, если он утёк), и человек
     * вставляет новый, а не удаляет подключение и создаёт заново. Без upsert
     * это упиралось бы в уникальный индекс и падало с 500.</p>
     */
    public UUID save(UUID ownerId, String kind, String baseUrl, String secret,
                     String target, Integer ownerTypeId, String ownerIdCrm) {
        // query + RowMapper, а не queryForObject: у queryForObject нет
        // перегрузки с ResultSetExtractor, а RowMapper даёт готовый список.
        // Из INSERT ... RETURNING id приходит одна строка — берём её.
        List<UUID> ids = jdbc.query("""
                INSERT INTO crm_integration
                    (id, owner_id, kind, base_url, secret_encrypted, target, owner_type_id, owner_id_crm)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (owner_id, kind) DO UPDATE
                   SET base_url = EXCLUDED.base_url,
                       secret_encrypted = EXCLUDED.secret_encrypted,
                       target = EXCLUDED.target,
                       owner_type_id = EXCLUDED.owner_type_id,
                       owner_id_crm = EXCLUDED.owner_id_crm,
                       enabled = TRUE,
                       updated_at = now()
                RETURNING id
                """, (rs, rowNum) -> rs.getObject("id", UUID.class),
                UUID.randomUUID(), ownerId, kind, baseUrl, cipher.encrypt(secret),
                target, ownerTypeId, ownerIdCrm);
        if (ids.isEmpty()) {
            // Такого не бывает при живом соединении, но null наружу отдавать нельзя:
            // на нём построен ответ API
            throw new IllegalStateException("Не удалось сохранить подключение CRM: нет строки в ответе");
        }
        return ids.get(0);
    }

    public void setEnabled(UUID id, boolean enabled) {
        jdbc.update("UPDATE crm_integration SET enabled = ?, updated_at = now() WHERE id = ?", enabled, id);
    }

    public void delete(UUID id) {
        jdbc.update("DELETE FROM crm_integration WHERE id = ?", id);
    }

    /** Идентификатор записи в CRM, если событие уже туда отправляли. */
    public Optional<String> findRemoteId(UUID integrationId, UUID eventId) {
        return jdbc.query("""
                SELECT remote_id FROM crm_event_link WHERE integration_id = ? AND event_id = ?
                """, (rs, i) -> rs.getString(1), integrationId, eventId).stream().findFirst();
    }

    /**
     * Запомнить связку.
     *
     * <p>Конфликт игнорируется намеренно: если два потока одновременно
     * доставили одно событие, проигравший просто ничего не меняет — запись в
     * CRM уже создана первым.</p>
     */
    public void linkCreated(UUID integrationId, UUID eventId, String remoteId) {
        jdbc.update("""
                INSERT INTO crm_event_link (id, integration_id, event_id, remote_id)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (integration_id, event_id) DO NOTHING
                """, UUID.randomUUID(), integrationId, eventId, remoteId);
    }

    public void linkDeleted(UUID integrationId, UUID eventId) {
        jdbc.update("DELETE FROM crm_event_link WHERE integration_id = ? AND event_id = ?",
                integrationId, eventId);
    }
}
