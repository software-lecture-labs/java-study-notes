package com.lectures.business.design.sales.persistence;

import java.time.Instant;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public final class InMemoryProcessedMessageRepository implements ProcessedMessageRepository {

    private final Set<ProcessedMessageKey> processed = new HashSet<>();

    @Override
    public boolean isProcessed(UUID messageId, String receiver) {
        return processed.contains(new ProcessedMessageKey(messageId, receiver));
    }

    @Override
    public void markProcessed(UUID messageId, String receiver, Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        if (!processed.add(new ProcessedMessageKey(messageId, receiver))) {
            throw new IllegalStateException(messageId + " was already processed by " + receiver);
        }
    }
}
