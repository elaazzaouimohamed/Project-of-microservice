package com.msoa.auth;

import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
public class DataSeeder implements CommandLineRunner {

    static final String DEMO_USER_ID = "user-1";
    static final String DEMO_EMAIL = "demo@msoa.shop";

    private final UserRepository users;
    private final UserProfileRepository profiles;
    private final PasswordEncoder encoder;
    private final JwtService jwt;

    public DataSeeder(
            UserRepository users,
            UserProfileRepository profiles,
            PasswordEncoder encoder,
            JwtService jwt) {
        this.users = users;
        this.profiles = profiles;
        this.encoder = encoder;
        this.jwt = jwt;
    }

    @Override
    public void run(String... args) {
        User demo = users.findByEmail(DEMO_EMAIL).orElseGet(() ->
                users.save(new User(
                        DEMO_USER_ID,
                        "Demo Customer",
                        DEMO_EMAIL,
                        encoder.encode("demo123"),
                        "CUSTOMER")));

        profiles.findByIssuerAndSubject(jwt.getIssuer(), demo.getId()).orElseGet(() ->
                profiles.save(new UserProfile(
                        demo.getId(),
                        jwt.getIssuer(),
                        demo.getId(),
                        demo.getName(),
                        demo.getEmail())));
    }
}
