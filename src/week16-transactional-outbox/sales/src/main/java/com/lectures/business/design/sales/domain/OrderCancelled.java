package com.lectures.business.design.sales.domain;

import java.util.Objects;
import java.util.UUID;

public record OrderCancelled(UUID eventId, OrderId orderId, CustomerId customerId, OrderStatus previousStatus)
        implements OrderEvent {

    public OrderCancelled {
        Objects.requireNonNull(eventId, "eventId must not be null");
    }

    public OrderCancelled(OrderId orderId, CustomerId customerId, OrderStatus previousStatus) {
        this(UUID.randomUUID(), orderId, customerId, previousStatus);
    }
}
