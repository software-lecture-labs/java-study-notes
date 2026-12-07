package com.lectures.business.design.sales.persistence;

import com.lectures.business.design.shared.kernel.DomainEvent;
import jakarta.enterprise.context.Dependent;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Dependent
public final class JpaOutboxRepository implements OutboxRepository {

    private static final String PENDING =
            "SELECT m FROM OutboxEntity m WHERE m.publishedAt IS NULL ORDER BY m.seqNo";

    private static final String CLAIM_NEXT = """
            SELECT * FROM outbox o
            WHERE o.published_at IS NULL
              AND o.next_attempt_at <= ?1
              AND NOT EXISTS (SELECT 1 FROM outbox earlier
                              WHERE earlier.aggregate_id = o.aggregate_id
                                AND earlier.published_at IS NULL
                                AND earlier.seq_no < o.seq_no)
            ORDER BY o.seq_no
            LIMIT 1
            FOR UPDATE SKIP LOCKED
            """;

    private final EntityManager entityManager;
    private final Clock clock;

    @Inject
    public JpaOutboxRepository(EntityManager entityManager, Clock clock) {
        this.entityManager = Objects.requireNonNull(entityManager, "entityManager must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public void append(List<? extends DomainEvent> events) {
        Objects.requireNonNull(events, "events must not be null");
        Instant now = clock.instant();
        for (DomainEvent event : events) {
            entityManager.persist(OutboxEntity.pending(OrderEventJson.orderEvent(event), now));
            entityManager.flush();
        }
    }

    @Override
    public List<OutboxMessage> pending(int limit) {
        return entityManager.createQuery(PENDING, OutboxEntity.class)
                .setMaxResults(limit)
                .getResultStream()
                .map(OutboxEntity::toMessage)
                .toList();
    }

    @Override
    public Optional<OutboxMessage> claimNext(Instant now) {
        List<?> rows = entityManager.createNativeQuery(CLAIM_NEXT, OutboxEntity.class)
                .setParameter(1, OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
                .getResultList();
        return rows.stream().findFirst().map(OutboxEntity.class::cast).map(OutboxEntity::toMessage);
    }

    @Override
    public void markPublished(UUID messageId, Instant now) {
        find(messageId).published(now);
    }

    @Override
    public void markFailed(UUID messageId, String error, Instant nextAttemptAt) {
        find(messageId).failed(error, nextAttemptAt);
    }

    private OutboxEntity find(UUID messageId) {
        Objects.requireNonNull(messageId, "messageId must not be null");
        OutboxEntity entity = entityManager.find(OutboxEntity.class, messageId);
        if (entity == null) {
            throw new IllegalArgumentException("no outbox message " + messageId);
        }
        return entity;
    }
}
