package com.msoa.auth;

import io.jsonwebtoken.JwtException;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final UserRepository users;
    private final UserProfileRepository profiles;
    private final RevokedTokenRepository revokedTokens;
    private final UserEventOutboxRepository outbox;
    private final JwtService jwt;
    private final PasswordEncoder encoder;
    private final String authMode;

    public AuthController(
            UserRepository users,
            UserProfileRepository profiles,
            RevokedTokenRepository revokedTokens,
            UserEventOutboxRepository outbox,
            JwtService jwt,
            PasswordEncoder encoder,
            @Value("${auth.mode:local}") String authMode) {
        this.users = users;
        this.profiles = profiles;
        this.revokedTokens = revokedTokens;
        this.outbox = outbox;
        this.jwt = jwt;
        this.encoder = encoder;
        this.authMode = authMode;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public UserResponse register(@Valid @RequestBody RegisterRequest req) {
        ensureLocalMode("Registration is managed by Keycloak in keycloak mode.");
        String email = normalizeEmail(req.email());
        if (users.existsByEmail(email)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email already registered.");
        }
        User user = users.save(new User(req.name().trim(), email, encoder.encode(req.password())));
        profiles.save(new UserProfile(user.getId(), jwt.getIssuer(), user.getId(), user.getName(), user.getEmail()));

        String eventId = UUID.randomUUID().toString();
        String occurredAt = Instant.now().toString();
        String payload = String.format(
                "{\"eventId\":\"%s\",\"eventType\":\"USER_CREATED\",\"userId\":\"%s\",\"role\":\"%s\",\"version\":1,\"occurredAt\":\"%s\"}",
                eventId, user.getId(), user.getRole(), occurredAt);
        outbox.save(new UserEventOutbox(eventId, "USER_CREATED", user.getId(), payload, occurredAt));

        return UserResponse.from(user);
    }

    @PostMapping("/login")
    public LoginResponse login(@Valid @RequestBody LoginRequest req) {
        ensureLocalMode("Login is managed by Keycloak (OAuth 2.0 + PKCE) in keycloak mode.");
        String email = normalizeEmail(req.email());
        User user = users.findByEmail(email)
                .filter(u -> encoder.matches(req.password(), u.getPasswordHash()))
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "Invalid email or password."));
        return new LoginResponse(UserResponse.from(user), jwt.generate(user));
    }

    @GetMapping("/me")
    public UserResponse me(
            @RequestHeader(value = "Authorization", required = false) String header,
            Authentication authentication) {
        if (authentication instanceof JwtAuthenticationToken jwtAuth) {
            return userFromKeycloakJwt(jwtAuth.getToken());
        }
        return UserResponse.from(currentLocalUser(header));
    }

    @PostMapping("/logout")
    @Transactional
    public Map<String, Boolean> logout(
            @RequestHeader(value = "Authorization", required = false) String header) {
        if (isKeycloakMode()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Logout is managed by Keycloak in keycloak mode.");
        }
        String token = extractBearerToken(header);
        currentLocalUser(header);
        revokedTokens.deleteByExpiresAtBefore(Instant.now());
        String hash = JwtService.sha256(token);
        if (!revokedTokens.existsByTokenHash(hash)) {
            revokedTokens.save(new RevokedToken(hash, jwt.expiresAt(token)));
        }
        return Map.of("success", true);
    }

    @GetMapping("/profile")
    @Transactional
    public ProfileResponse getProfile(
            @RequestHeader(value = "Authorization", required = false) String header,
            Authentication authentication) {
        UserProfile profile = resolveOrCreateProfile(header, authentication);
        return ProfileResponse.from(profile);
    }

    @PutMapping("/profile")
    @Transactional
    public ProfileResponse updateProfile(
            @Valid @RequestBody ProfileRequest req,
            @RequestHeader(value = "Authorization", required = false) String header,
            Authentication authentication) {
        UserProfile profile = resolveOrCreateProfile(header, authentication);
        profile.update(req.fullName(), req.address(), req.city(), req.phone(), req.preferredLanguage());
        return ProfileResponse.from(profiles.save(profile));
    }

    private UserProfile resolveOrCreateProfile(String header, Authentication authentication) {
        if (authentication instanceof JwtAuthenticationToken jwtAuth) {
            Jwt token = jwtAuth.getToken();
            String issuer = token.getIssuer() != null ? token.getIssuer().toString() : "keycloak";
            String subject = token.getSubject();
            String email = token.getClaimAsString("email");
            String name = resolveName(token);
            return profiles.findByIssuerAndSubject(issuer, subject).orElseGet(() ->
                    profiles.save(new UserProfile(UUID.randomUUID().toString(), issuer, subject, name, email)));
        }
        User user = currentLocalUser(header);
        return profiles.findByIssuerAndSubject(jwt.getIssuer(), user.getId()).orElseGet(() ->
                profiles.save(new UserProfile(user.getId(), jwt.getIssuer(), user.getId(), user.getName(), user.getEmail())));
    }

    private User currentLocalUser(String header) {
        String token = extractBearerToken(header);
        String hash = JwtService.sha256(token);
        if (revokedTokens.existsByTokenHash(hash)) {
            throw unauthorized();
        }
        try {
            return users.findById(jwt.userId(token)).orElseThrow(this::unauthorized);
        } catch (JwtException | IllegalArgumentException e) {
            throw unauthorized();
        }
    }

    private UserResponse userFromKeycloakJwt(Jwt token) {
        String email = token.getClaimAsString("email");
        String name = resolveName(token);
        String role = resolveRole(token);
        return new UserResponse(token.getSubject(), name, email != null ? email : "", role);
    }

    private String resolveName(Jwt token) {
        String name = token.getClaimAsString("name");
        if (name != null && !name.isBlank()) return name;
        String preferred = token.getClaimAsString("preferred_username");
        if (preferred != null && !preferred.isBlank()) return preferred;
        return token.getSubject();
    }

    @SuppressWarnings("unchecked")
    private String resolveRole(Jwt token) {
        Object realmAccess = token.getClaim("realm_access");
        if (realmAccess instanceof Map<?, ?> map && map.get("roles") instanceof Collection<?> roles) {
            if (roles.contains("ADMIN")) return "ADMIN";
            if (roles.contains("CUSTOMER")) return "CUSTOMER";
            return roles.stream().filter(String.class::isInstance).map(String.class::cast).findFirst().orElse("CUSTOMER");
        }
        return "CUSTOMER";
    }

    private String extractBearerToken(String header) {
        if (header == null || !header.startsWith("Bearer ") || header.length() <= 7) {
            throw unauthorized();
        }
        return header.substring(7).trim();
    }

    private String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private boolean isKeycloakMode() {
        return "keycloak".equalsIgnoreCase(authMode);
    }

    private void ensureLocalMode(String message) {
        if (isKeycloakMode()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
        }
    }

    private ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or missing token.");
    }
}
