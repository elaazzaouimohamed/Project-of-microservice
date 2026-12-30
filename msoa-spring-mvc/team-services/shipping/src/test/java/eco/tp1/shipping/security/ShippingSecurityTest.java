package eco.tp1.shipping.security;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.*;
import com.sun.net.httpserver.HttpServer;
import eco.tp1.shipping.client.OrdersClient;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"shipping.security.mode=jwt", "shipping.security.issuer=https://issuer.test"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class ShippingSecurityTest {
    @Autowired MockMvc mvc;
    @MockitoBean OrdersClient orders;
    static HttpServer keys;
    static RSAKey key;

    @DynamicPropertySource
    static void jwks(DynamicPropertyRegistry properties) throws Exception {
        key = new RSAKeyGenerator(2048).keyID("test").generate();
        keys = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        byte[] json = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
        keys.createContext("/keys", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, json.length);
            exchange.getResponseBody().write(json);
            exchange.close();
        });
        keys.start();
        properties.add("shipping.security.jwks", () -> "http://127.0.0.1:" + keys.getAddress().getPort() + "/keys");
    }

    @AfterAll static void stop() { if (keys != null) keys.stop(0); }

    private String token(String role, String audience, int lifetime, RSAKey signer) throws Exception {
        Instant now = Instant.now();
        var claims = new JWTClaimsSet.Builder().issuer("https://issuer.test").audience(audience)
                .subject("user-1").issueTime(Date.from(now.minusSeconds(10)))
                .expirationTime(Date.from(now.plusSeconds(lifetime)))
                .claim("realm_access", Map.of("roles", List.of(role))).build();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(), claims);
        jwt.sign(new RSASSASigner(signer));
        return "Bearer " + jwt.serialize();
    }

    @Test void missingExpiredInvalidAndWrongAudienceAreUnauthorized() throws Exception {
        mvc.perform(get("/api/shipments")).andExpect(status().isUnauthorized());
        for (String bearer : List.of("Bearer broken", token("ADMIN", "shipping", -1, key),
                token("ADMIN", "other", 120, key), token("ADMIN", "shipping", 1800, key),
                token("ADMIN", "shipping", 120, new RSAKeyGenerator(2048).generate()))) {
            mvc.perform(get("/api/shipments").header("Authorization", bearer))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.status").value(401));
        }
    }

    @Test void enforceRolesEvenWithoutGateway() throws Exception {
        String customer = token("CUSTOMER", "shipping", 120, key);
        mvc.perform(get("/api/shipments").header("Authorization", customer)).andExpect(status().isForbidden());
        mvc.perform(get("/api/shipments").header("Authorization", token("ADMIN", "shipping", 120, key)))
                .andExpect(status().isOk());
        mvc.perform(patch("/api/shipments/shipment-demo-001/status").header("Authorization", customer)
                .contentType("application/json").content("{\"status\":\"SHIPPED\"}")).andExpect(status().isForbidden());
        mvc.perform(post("/api/shipments/order/early-security/cancel").header("Authorization", customer))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/shipments/order/early-security/cancel")
                .header("Authorization", token("ORDERS", "shipping", 120, key)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test void customerCanReadOnlyTheirOwnShipment() throws Exception {
        String customer = token("CUSTOMER", "shipping", 120, key);
        when(orders.belongsTo("order-demo-001", "user-1")).thenReturn(false, true);
        String url = "/api/shipments/order/order-demo-001";
        mvc.perform(get(url).header("Authorization", customer)).andExpect(status().isForbidden());
        mvc.perform(get(url).header("Authorization", customer)).andExpect(status().isOk());
    }
}
