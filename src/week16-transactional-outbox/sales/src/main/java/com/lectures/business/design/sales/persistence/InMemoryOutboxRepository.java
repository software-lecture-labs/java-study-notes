package com.lectures.business.design.sales.persistence;

import com.lectures.business.design.sales.domain.OrderEvent;
import com.lectures.business.design.shared.kernel.DomainEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public final class InMemoryOutboxRepository implements OutboxRepository {

    private final List<OutboxMessage> messages = new ArrayList<>();

    @Override
    public void append(List<? extends DomainEvent> events) {
        Objects.requireNonNull(events, "events must not be null");
        for (DomainEvent event : events) {
            OrderEvent orderEvent = OrderEventJson.orderEvent(event);
            String type = OrderEventJson.typeOf(orderEvent);
            messages.add(new OutboxMessage(UUID.randomUUID(), type,
                    OrderEventJson.fromJson(type, OrderEventJson.toJson(orderEvent)), 0));
        }
    }

    @Override
    public List<OutboxMessage> pending(int limit) {
        return messages.stream().limit(limit).toList();
    }
}
