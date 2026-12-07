package com.lectures.business.design.sales.domain;

import com.lectures.business.design.shared.kernel.Money;
import java.util.Objects;
import java.util.UUID;

public record OrderConfirmed(UUID eventId, OrderId orderId, CustomerId customerId, Money total) implements OrderEvent {

    public OrderConfirmed {
        Objects.requireNonNull(eventId, "eventId must not be null");
    }

    public OrderConfirmed(OrderId orderId, CustomerId customerId, Money total) {
        this(UUID.randomUUID(), orderId, customerId, total);
    }
}
