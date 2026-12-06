package com.lectures.business.design.sales.persistence;

import com.lectures.business.design.shared.kernel.DomainEvent;
import java.util.Objects;
import java.util.UUID;

public record OutboxMessage(UUID messageId, String eventType, DomainEvent event, int attempts) {

    public OutboxMessage {
        Objects.requireNonNull(messageId, "messageId must not be null");
        Objects.requireNonNull(eventType, "eventType must not be null");
        Objects.requireNonNull(event, "event must not be null");
    }
}
