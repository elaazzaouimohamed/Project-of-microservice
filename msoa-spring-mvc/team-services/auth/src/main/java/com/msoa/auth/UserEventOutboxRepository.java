package com.msoa.auth;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserEventOutboxRepository extends JpaRepository<UserEventOutbox, String> {
    List<UserEventOutbox> findTop50ByPublishedAtIsNullOrderByOccurredAtAsc();
}
