package com.lectures.business.design.sales.domain;

import com.lectures.business.design.shared.kernel.Address;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

public record OrderShipped(UUID eventId, OrderId orderId, CustomerId customerId, LocalDate shippedDate,
        Address destination) implements OrderEvent {

    public OrderShipped {
        Objects.requireNonNull(eventId, "eventId must not be null");
    }

    public OrderShipped(OrderId orderId, CustomerId customerId, LocalDate shippedDate, Address destination) {
        this(UUID.randomUUID(), orderId, customerId, shippedDate, destination);
    }
}
