package com.msoa.auth;

import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

public interface RevokedTokenRepository extends JpaRepository<RevokedToken, String> {
    boolean existsByTokenHash(String tokenHash);

    @Transactional
    long deleteByExpiresAtBefore(Instant now);
}
