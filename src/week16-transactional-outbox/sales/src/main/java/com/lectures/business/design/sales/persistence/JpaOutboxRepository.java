package com.lectures.business.design.sales.persistence;

import com.lectures.business.design.shared.kernel.DomainEvent;
import jakarta.enterprise.context.Dependent;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

@Dependent
public final class JpaOutboxRepository implements OutboxRepository {

    private static final String PENDING =
            "SELECT m FROM OutboxEntity m WHERE m.publishedAt IS NULL ORDER BY m.seqNo";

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
}
