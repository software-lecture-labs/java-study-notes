package com.lectures.business.design.sales.persistence;

import jakarta.enterprise.context.Dependent;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Dependent
public final class JpaProcessedMessageRepository implements ProcessedMessageRepository {

    private final EntityManager entityManager;

    @Inject
    public JpaProcessedMessageRepository(EntityManager entityManager) {
        this.entityManager = Objects.requireNonNull(entityManager, "entityManager must not be null");
    }

    @Override
    public boolean isProcessed(UUID messageId, String receiver) {
        return entityManager.find(ProcessedMessageEntity.class, new ProcessedMessageKey(messageId, receiver)) != null;
    }

    @Override
    public void markProcessed(UUID messageId, String receiver, Instant now) {
        entityManager.persist(new ProcessedMessageEntity(new ProcessedMessageKey(messageId, receiver), now));
        entityManager.flush();
    }
}
