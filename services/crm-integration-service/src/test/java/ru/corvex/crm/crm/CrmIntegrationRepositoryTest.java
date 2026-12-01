package ru.corvex.crm.crm;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Проверки SQL-слоя без базы: что секрет шифруется до записи и что повторное
 * сохранение обновляет подключение, а не падает на уникальном индексе.
 */
class CrmIntegrationRepositoryTest {

    private static final UUID OWNER = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private final CredentialCipher cipher =
            new CredentialCipher("0123456789abcdef0123456789abcdef".getBytes());

    @Test
    void secretIsEncryptedBeforeItReachesTheDatabase() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        UUID expected = UUID.randomUUID();
        when(jdbc.queryForObject(anyString(), any(ResultSetExtractor.class), any(Object[].class)))
                .thenReturn(expected);

        CrmIntegrationRepository repository = new CrmIntegrationRepository(jdbc, cipher);
        UUID id = repository.save(OWNER, "bitrix24", "https://p", "https://p/rest/1/secret",
                "calendar", null, null);

        assertEquals(expected, id);
        Object[] args = captureSaveArguments(jdbc);
        String stored = (String) args[4];
        assertFalse(stored.contains("secret"), "вебхук не должен лежать открытым");
        assertEquals("https://p/rest/1/secret", cipher.decrypt(stored));
    }

    @Test
    void saveIsUpsertByOwnerAndKind() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), any(ResultSetExtractor.class), any(Object[].class)))
                .thenReturn(UUID.randomUUID());

        new CrmIntegrationRepository(jdbc, cipher).save(OWNER, "bitrix24", "https://p", "w",
                "calendar", null, null);

        String sql = captureSaveSql(jdbc);
        // Без upsert перевыпуск вебхука в Битриксе упирался бы в уникальный
        // индекс (owner_id, kind) и падал с 500
        assertTrue(sql.contains("ON CONFLICT (owner_id, kind) DO UPDATE"), sql);
        assertTrue(sql.contains("RETURNING id"), sql);
    }

    @Test
    void linkIsInsertedWithConflictTolerance() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        CrmIntegrationRepository repository = new CrmIntegrationRepository(jdbc, cipher);
        UUID integration = UUID.randomUUID();
        UUID event = UUID.randomUUID();

        repository.linkCreated(integration, event, "42");

        String sql = captureUpdateSql(jdbc);
        assertTrue(sql.contains("ON CONFLICT (integration_id, event_id) DO NOTHING"), sql);
    }

    @Test
    void disabledIntegrationsAreNotSelected() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        new CrmIntegrationRepository(jdbc, cipher).findEnabledForOwner(OWNER);

        String sql = captureQuerySql(jdbc);
        assertTrue(sql.contains("enabled = TRUE"), sql);
        assertTrue(sql.contains("owner_id = ?"), sql);
    }

    @Test
    void repositoryReadsSecretThroughCipher() throws Exception {
        // Декодированный секрет должен попасть в Integration.credentials() как есть
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        String encrypted = cipher.encrypt("https://p/rest/1/secret");
        RowMapper<?>[] captured = new RowMapper<?>[1];
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenAnswer(invocation -> {
            captured[0] = invocation.getArgument(1);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getObject("id", UUID.class)).thenReturn(UUID.randomUUID());
            when(rs.getObject("owner_id", UUID.class)).thenReturn(OWNER);
            when(rs.getString("kind")).thenReturn("bitrix24");
            when(rs.getString("base_url")).thenReturn("https://p");
            when(rs.getString("secret_encrypted")).thenReturn(encrypted);
            when(rs.getString("target")).thenReturn("calendar");
            when(rs.getString("owner_id_crm")).thenReturn(null);
            Object row = captured[0].mapRow(rs, 0);
            assertEquals("https://p/rest/1/secret",
                    ((CrmIntegrationRepository.Integration) row).credentials().secret());
            return java.util.List.of(row);
        });

        new CrmIntegrationRepository(jdbc, cipher).findEnabled("bitrix24");
        assertEquals(1, captured.length);
    }

    @Test
    void secretInCredentialsIsMaskedInToString() {
        CrmIntegrationRepository.Integration integration = new CrmIntegrationRepository.Integration(
                UUID.randomUUID(), OWNER, "bitrix24", "https://p", "supersecret", "calendar", null, null);
        assertFalse(integration.credentials().toString().contains("supersecret"));
    }

    private static Object[] captureSaveArguments(JdbcTemplate jdbc) {
        org.mockito.ArgumentCaptor<Object[]> captor = org.mockito.ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).queryForObject(anyString(), any(ResultSetExtractor.class), captor.capture());
        return captor.getValue();
    }

    private static String captureSaveSql(JdbcTemplate jdbc) {
        org.mockito.ArgumentCaptor<String> captor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForObject(captor.capture(), any(ResultSetExtractor.class), any(Object[].class));
        return captor.getValue();
    }

    private static String captureUpdateSql(JdbcTemplate jdbc) {
        org.mockito.ArgumentCaptor<String> captor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(captor.capture(), any(Object[].class));
        return captor.getValue();
    }

    private static String captureQuerySql(JdbcTemplate jdbc) {
        org.mockito.ArgumentCaptor<String> captor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(captor.capture(), any(RowMapper.class), any(Object[].class));
        return captor.getValue();
    }
}
