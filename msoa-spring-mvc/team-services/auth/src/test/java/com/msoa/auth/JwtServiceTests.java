package com.msoa.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class JwtServiceTests {

    private static final String SECRET = "test-secret-key-must-be-at-least-32-bytes-long";

    @Test
    void generates15MinuteTokenWithRequiredClaims() {
        JwtService service = new JwtService(SECRET, "msoa-auth", "msoa-shop", 15);
        User user = new User("user-1", "Demo Customer", "demo@msoa.shop", "hash", "CUSTOMER");

        String token = service.generate(user);
        Claims claims = service.parse(token);

        assertThat(claims.getSubject()).isEqualTo("user-1");
        assertThat(claims.getIssuer()).isEqualTo("msoa-auth");
        assertThat(claims.getAudience()).contains("msoa-shop");
        assertThat(claims.getNotBefore()).isNotNull();
        Duration ttl = Duration.between(claims.getIssuedAt().toInstant(), claims.getExpiration().toInstant());
        assertThat(ttl).isEqualTo(Duration.ofMinutes(15));
    }

    @Test
    void rejectsWrongIssuerAudienceAndExpiredTokens() {
        User user = new User("user-1", "Demo", "demo@msoa.shop", "hash", "CUSTOMER");
        JwtService issuerMismatch = new JwtService(SECRET, "other-issuer", "msoa-shop", 15);
        JwtService audienceMismatch = new JwtService(SECRET, "msoa-auth", "other-aud", 15);
        JwtService expiredService = new JwtService(SECRET, "msoa-auth", "msoa-shop", -1);
        JwtService verifier = new JwtService(SECRET, "msoa-auth", "msoa-shop", 15);

        assertThatThrownBy(() -> verifier.parse(issuerMismatch.generate(user))).isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> verifier.parse(audienceMismatch.generate(user))).isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> verifier.parse(expiredService.generate(user))).isInstanceOf(JwtException.class);
    }
}
