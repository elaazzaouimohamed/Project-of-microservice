package eco.tp1.shipping.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;

import java.time.Duration;
import java.time.Instant;

@Configuration
@ConditionalOnProperty(name = "shipping.security.mode", havingValue = "jwt", matchIfMissing = true)
public class JwtConfig {
    @Bean
    JwtDecoder shippingDecoder(@Value("${shipping.security.issuer}") String issuer,
                               @Value("${shipping.security.jwks}") String jwks,
                               @Value("${shipping.security.audience:shipping}") String audience) {
        if (issuer.isBlank() || audience.isBlank() || jwks.isBlank()) {
            throw new IllegalArgumentException("Set the trusted issuer, audience and JWKS endpoint");
        }
        var decoder = NimbusJwtDecoder.withJwkSetUri(jwks).jwsAlgorithm(SignatureAlgorithm.RS256).build();
        decoder.setJwtValidator(validators(issuer, audience));
        return decoder;
    }

    static OAuth2TokenValidator<Jwt> validators(String issuer, String audience) {
        OAuth2TokenValidator<Jwt> claims = token -> {
            Instant issued = token.getIssuedAt(), expires = token.getExpiresAt();
            if (token.getSubject() == null || token.getSubject().isBlank()
                    || token.getAudience() == null || !token.getAudience().contains(audience)
                    || issued == null || expires == null || !expires.isAfter(issued)
                    || issued.isAfter(Instant.now().plusSeconds(30))
                    || Duration.between(issued, expires).compareTo(Duration.ofMinutes(15)) > 0) {
                return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
            }
            return OAuth2TokenValidatorResult.success();
        };
        return new DelegatingOAuth2TokenValidator<>(new JwtIssuerValidator(issuer),
                new JwtTimestampValidator(Duration.ZERO), claims);
    }
}
