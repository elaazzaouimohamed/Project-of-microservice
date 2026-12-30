package com.msoa.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:sqlite:target/test-keycloak.db",
    "auth.mode=keycloak",
    "auth.kafka.enabled=false",
    "jwt.audience=msoa-shop"
})
@AutoConfigureMockMvc
class KeycloakSecurityTests {

    private static final String ISSUER = "http://mock-keycloak/realms/msoa-shop";
    private static final RSAKey RSA_KEY = generateRsaKey();
    private static final HttpServer JWKS_SERVER = startJwksServer(RSA_KEY);
    private static final String JWKS_URI = "http://127.0.0.1:" + JWKS_SERVER.getAddress().getPort() + "/certs";

    @Autowired
    private MockMvc mockMvc;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @DynamicPropertySource
    static void keycloakProps(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", () -> ISSUER);
        registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri", () -> JWKS_URI);
    }

    @AfterAll
    static void stopServer() {
        JWKS_SERVER.stop(0);
    }

    @Test
    void validRs256JwtAllowsMeAndProfileBoundToIssuerAndSubject() throws Exception {
        String subject = "kc-" + UUID.randomUUID();
        String token = signJwt(
                ISSUER,
                List.of("msoa-shop"),
                subject,
                Instant.now().minusSeconds(5),
                Instant.now().plusSeconds(900),
                "alice@msoa.shop",
                "Alice Doe",
                List.of("ADMIN"));

        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(subject))
                .andExpect(jsonPath("$.name").value("Alice Doe"))
                .andExpect(jsonPath("$.email").value("alice@msoa.shop"))
                .andExpect(jsonPath("$.role").value("ADMIN"));

        MvcResult updateResult = mockMvc.perform(put("/api/auth/profile")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"address\":\"42 Boulevard Zerktouni\",\"city\":\"Casablanca\",\"phone\":\"0611111111\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.issuer").value(ISSUER))
                .andExpect(jsonPath("$.subject").value(subject))
                .andExpect(jsonPath("$.city").value("Casablanca"))
                .andReturn();

        JsonNode profile = objectMapper.readTree(updateResult.getResponse().getContentAsString());
        assertThat(profile.get("email").asText()).isEqualTo("alice@msoa.shop");
    }

    @Test
    void missingExpiredWrongIssuerOrWrongAudienceTokensReturn401() throws Exception {
        // Missing token
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        // Expired token
        String expired = signJwt(
                ISSUER,
                List.of("msoa-shop"),
                "sub-exp",
                Instant.now().minusSeconds(600),
                Instant.now().minusSeconds(300),
                "exp@msoa.shop",
                "Expired User",
                List.of("CUSTOMER"));
        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + expired))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        // Wrong issuer
        String wrongIssuer = signJwt(
                "http://evil-issuer/realms/fake",
                List.of("msoa-shop"),
                "sub-iss",
                Instant.now().minusSeconds(5),
                Instant.now().plusSeconds(900),
                "iss@msoa.shop",
                "Wrong Issuer",
                List.of("CUSTOMER"));
        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + wrongIssuer))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        // Wrong audience
        String wrongAudience = signJwt(
                ISSUER,
                List.of("other-app"),
                "sub-aud",
                Instant.now().minusSeconds(5),
                Instant.now().plusSeconds(900),
                "aud@msoa.shop",
                "Wrong Audience",
                List.of("CUSTOMER"));
        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + wrongAudience))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void localLoginRegisterLogoutAreRejectedInKeycloakMode() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"demo@msoa.shop\",\"password\":\"demo123\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Bob\",\"email\":\"bob@example.com\",\"password\":\"secret123\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        mockMvc.perform(post("/api/auth/logout"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    private static RSAKey generateRsaKey() {
        try {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(2048);
            KeyPair pair = gen.generateKeyPair();
            return new RSAKey.Builder((RSAPublicKey) pair.getPublic())
                    .privateKey((RSAPrivateKey) pair.getPrivate())
                    .keyID("test-kid-1")
                    .build();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to generate RSA test key", e);
        }
    }

    private static HttpServer startJwksServer(RSAKey rsaKey) {
        try {
            String jwksJson = new JWKSet(rsaKey.toPublicJWK()).toString();
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/certs", exchange -> {
                byte[] bytes = jwksJson.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException("Failed to start mock JWKS server", e);
        }
    }

    private static String signJwt(
            String issuer,
            List<String> audience,
            String subject,
            Instant notBefore,
            Instant expiresAt,
            String email,
            String name,
            List<String> roles) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .audience(audience)
                .subject(subject)
                .issueTime(Date.from(notBefore))
                .notBeforeTime(Date.from(notBefore))
                .expirationTime(Date.from(expiresAt))
                .claim("email", email)
                .claim("name", name)
                .claim("realm_access", Map.of("roles", roles))
                .build();
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(RSA_KEY.getKeyID()).build(),
                claims);
        jwt.sign(new RSASSASigner(RSA_KEY));
        return jwt.serialize();
    }
}
