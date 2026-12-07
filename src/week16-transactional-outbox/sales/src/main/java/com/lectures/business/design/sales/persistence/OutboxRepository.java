package com.lectures.business.design.sales.persistence;

import com.lectures.business.design.shared.kernel.DomainEvent;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OutboxRepository {

    void append(List<? extends DomainEvent> events);

    List<OutboxMessage> pending(int limit);

    Optional<OutboxMessage> claimNext(Instant now);

    void markPublished(UUID messageId, Instant now);

    void markFailed(UUID messageId, String error, Instant nextAttemptAt);
}
