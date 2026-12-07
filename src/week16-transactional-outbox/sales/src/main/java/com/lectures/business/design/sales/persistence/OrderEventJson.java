package com.lectures.business.design.sales.persistence;

import com.lectures.business.design.sales.domain.CustomerId;
import com.lectures.business.design.sales.domain.OrderCancelled;
import com.lectures.business.design.sales.domain.OrderConfirmed;
import com.lectures.business.design.sales.domain.OrderEvent;
import com.lectures.business.design.sales.domain.OrderId;
import com.lectures.business.design.sales.domain.OrderShipped;
import com.lectures.business.design.sales.domain.OrderStatus;
import com.lectures.business.design.shared.kernel.Address;
import com.lectures.business.design.shared.kernel.DomainEvent;
import com.lectures.business.design.shared.kernel.Money;
import jakarta.json.bind.Jsonb;
import jakarta.json.bind.JsonbBuilder;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Currency;
import java.util.Objects;
import java.util.UUID;

public final class OrderEventJson {

    static final String ORDER_CONFIRMED = "OrderConfirmed";
    static final String ORDER_SHIPPED = "OrderShipped";
    static final String ORDER_CANCELLED = "OrderCancelled";

    private static final Jsonb JSONB = JsonbBuilder.create();

    private OrderEventJson() {
    }

    public record Confirmed(String eventId, int orderId, String customerId, BigDecimal total, String currency) {
    }

    public record Shipped(String eventId, int orderId, String customerId, LocalDate shippedDate,
            String street, String city, String postalCode, String country) {
    }

    public record Cancelled(String eventId, int orderId, String customerId, String previousStatus) {
    }

    static OrderEvent orderEvent(DomainEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        if (event instanceof OrderEvent orderEvent) {
            return orderEvent;
        }
        throw new IllegalArgumentException("no outbox format for " + event.getClass().getName());
    }

    static String typeOf(OrderEvent event) {
        return switch (event) {
            case OrderConfirmed confirmed -> ORDER_CONFIRMED;
            case OrderShipped shipped -> ORDER_SHIPPED;
            case OrderCancelled cancelled -> ORDER_CANCELLED;
        };
    }

    static String toJson(OrderEvent event) {
        Object payload = switch (event) {
            case OrderConfirmed e -> new Confirmed(e.eventId().toString(), e.orderId().value(),
                    e.customerId().value(), e.total().amount(), e.total().currency().getCurrencyCode());
            case OrderShipped e -> new Shipped(e.eventId().toString(), e.orderId().value(),
                    e.customerId().value(), e.shippedDate(), e.destination().street(), e.destination().city(),
                    e.destination().postalCode(), e.destination().country());
            case OrderCancelled e -> new Cancelled(e.eventId().toString(), e.orderId().value(),
                    e.customerId().value(), e.previousStatus().name());
        };
        return JSONB.toJson(payload);
    }

    static OrderEvent fromJson(UUID eventId, String eventType, String json) {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(json, "json must not be null");
        return switch (eventType) {
            case ORDER_CONFIRMED -> {
                Confirmed p = JSONB.fromJson(json, Confirmed.class);
                yield new OrderConfirmed(eventId, OrderId.of(p.orderId()), CustomerId.of(p.customerId()),
                        new Money(p.total(), Currency.getInstance(p.currency())));
            }
            case ORDER_SHIPPED -> {
                Shipped p = JSONB.fromJson(json, Shipped.class);
                yield new OrderShipped(eventId, OrderId.of(p.orderId()), CustomerId.of(p.customerId()),
                        p.shippedDate(), new Address(p.street(), p.city(), p.postalCode(), p.country()));
            }
            case ORDER_CANCELLED -> {
                Cancelled p = JSONB.fromJson(json, Cancelled.class);
                yield new OrderCancelled(eventId, OrderId.of(p.orderId()), CustomerId.of(p.customerId()),
                        OrderStatus.valueOf(p.previousStatus()));
            }
            case null, default -> throw new IllegalArgumentException("unknown event type " + eventType);
        };
    }
}
