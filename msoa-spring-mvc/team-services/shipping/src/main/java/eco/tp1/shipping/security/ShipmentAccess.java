package eco.tp1.shipping.security;

import eco.tp1.shipping.client.AuthClient;
import eco.tp1.shipping.client.OrdersClient;
import eco.tp1.shipping.exception.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

@Component
public class ShipmentAccess {
    private final HttpServletRequest request;
    private final AuthClient auth;
    private final OrdersClient orders;
    private final JwtDecoder decoder;
    private final boolean legacy;

    public ShipmentAccess(HttpServletRequest request, AuthClient auth, OrdersClient orders,
                          Optional<JwtDecoder> decoder, @Value("${shipping.security.mode:jwt}") String mode) {
        this.request = request;
        this.auth = auth;
        this.orders = orders;
        legacy = "legacy".equals(mode);
        this.decoder = legacy ? null : decoder.orElseThrow();
    }

    public void requireList() {
        if (legacy) auth.requireUser(request.getHeader("Authorization"));
        else require("ADMIN", "SHIPPING");
    }

    public void requireDashboard() {
        if (legacy) throw forbidden();
        require("ADMIN", "DASHBOARD");
    }

    public void requireCancellation() {
        if (legacy) throw forbidden();
        require("ADMIN", "ORDERS");
    }

    public void requireOrder(String orderId) {
        if (legacy) return;
        Jwt jwt = token();
        if (hasRole(jwt, "ADMIN", "SHIPPING", "ORDERS")) return;
        if (orderId == null || orderId.isBlank() || orderId.trim().length() > 64)
            throw ApiException.badRequest("Invalid orderId.");
        if (!hasRole(jwt, "CUSTOMER") || !orders.belongsTo(orderId.trim(), jwt.getSubject())) throw forbidden();
    }

    public void require(String... roles) {
        if (!legacy && !hasRole(token(), roles)) throw forbidden();
    }

    private Jwt token() {
        String value = request.getHeader("Authorization");
        if (value != null && value.regionMatches(true, 0, "Bearer ", 0, 7) && !value.substring(7).isBlank()) {
            try {
                return decoder.decode(value.substring(7));
            } catch (JwtException | IllegalArgumentException ignored) {
                // Do not expose the token, key or validation details.
            }
        }
        throw new ApiException(HttpStatus.UNAUTHORIZED, "Invalid or missing token.");
    }

    private static boolean hasRole(Jwt jwt, String... roles) {
        Object claim = jwt.getClaims().get("roles");
        if (jwt.getClaims().get("realm_access") instanceof Map<?, ?> realm) claim = realm.get("roles");
        if (claim instanceof Collection<?> granted) {
            for (String role : roles) if (granted.contains(role)) return true;
        }
        return false;
    }

    private static ApiException forbidden() {
        return new ApiException(HttpStatus.FORBIDDEN, "Access denied.");
    }
}
