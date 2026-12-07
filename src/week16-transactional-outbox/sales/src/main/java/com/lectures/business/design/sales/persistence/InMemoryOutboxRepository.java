package com.lectures.business.design.sales.persistence;

import com.lectures.business.design.sales.domain.OrderEvent;
import com.lectures.business.design.shared.kernel.DomainEvent;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class InMemoryOutboxRepository implements OutboxRepository {

    private final List<Entry> entries = new ArrayList<>();

    private static final class Entry {

        private final UUID messageId;
        private final String aggregateId;
        private final String eventType;
        private final String payload;
        private int attempts;
        private Instant nextAttemptAt = Instant.MIN;
        private Instant publishedAt;

        private Entry(OrderEvent event) {
            messageId = event.eventId();
            aggregateId = String.valueOf(event.orderId().value());
            eventType = OrderEventJson.typeOf(event);
            payload = OrderEventJson.toJson(event);
        }

        private OutboxMessage toMessage() {
            return new OutboxMessage(messageId, eventType,
                    OrderEventJson.fromJson(messageId, eventType, payload), attempts);
        }
    }

    @Override
    public void append(List<? extends DomainEvent> events) {
        Objects.requireNonNull(events, "events must not be null");
        events.stream().map(OrderEventJson::orderEvent).map(Entry::new).forEach(entries::add);
    }

    @Override
    public List<OutboxMessage> pending(int limit) {
        return entries.stream().filter(entry -> entry.publishedAt == null).limit(limit).map(Entry::toMessage).toList();
    }

    @Override
    public Optional<OutboxMessage> claimNext(Instant now) {
        List<String> blocked = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry.publishedAt != null) {
                continue;
            }
            if (!blocked.contains(entry.aggregateId) && !entry.nextAttemptAt.isAfter(now)) {
                return Optional.of(entry.toMessage());
            }
            blocked.add(entry.aggregateId);
        }
        return Optional.empty();
    }

    @Override
    public void markPublished(UUID messageId, Instant now) {
        find(messageId).publishedAt = now;
    }

    @Override
    public void markFailed(UUID messageId, String error, Instant nextAttemptAt) {
        Entry entry = find(messageId);
        entry.attempts++;
        entry.nextAttemptAt = nextAttemptAt;
    }

    private Entry find(UUID messageId) {
        return entries.stream().filter(entry -> entry.messageId.equals(messageId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no outbox message " + messageId));
    }
}
