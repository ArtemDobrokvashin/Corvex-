package ru.corvex.crm.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Права берутся из claim permissions, как в остальных сервисах. */
class CrmSecurityConfigTest {

    private final JwtAuthenticationConverter converter = new CrmSecurityConfig().jwtAuthenticationConverter();

    @Test
    void permissionsClaimBecomesAuthorities() {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "RS256").subject("user")
                .claim("permissions", List.of("CRM_INTEGRATIONS_MANAGE", "CALENDAR_READ"))
                .build();

        var authentication = converter.convert(jwt);

        assertEquals(List.of("CRM_INTEGRATIONS_MANAGE", "CALENDAR_READ"),
                authentication.getAuthorities().stream().map(Object::toString).toList());
    }

    @Test
    void tokenWithoutPermissionsHasNoAuthorities() {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "RS256").subject("user").build();

        // Нет claim — нет прав: пустой список, а не «разрешить всё»
        assertTrue(converter.convert(jwt).getAuthorities().isEmpty());
    }
}
