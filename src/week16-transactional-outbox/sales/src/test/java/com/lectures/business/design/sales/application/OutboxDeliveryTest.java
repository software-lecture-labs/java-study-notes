package com.lectures.business.design.sales.application;

import com.lectures.business.design.sales.domain.CustomerId;
import com.lectures.business.design.sales.domain.OrderConfirmed;
import com.lectures.business.design.sales.domain.OrderId;
import com.lectures.business.design.sales.persistence.InMemoryOutboxRepository;
import com.lectures.business.design.sales.persistence.InMemoryProcessedMessageRepository;
import com.lectures.business.design.sales.persistence.OutboxRepository;
import com.lectures.business.design.shared.kernel.DomainEvent;
import com.lectures.business.design.shared.kernel.Money;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class OutboxDeliveryTest {

    private static final Instant T0 = Instant.parse("2026-12-07T09:00:00Z");
    private static final OrderConfirmed CONFIRMED =
            new OrderConfirmed(OrderId.of(10248), CustomerId.of("VINET"), Money.tl("14.00"));

    private final OutboxRepository outbox = new InMemoryOutboxRepository();
    private final List<DomainEvent> delivered = new ArrayList<>();
    private boolean observersFail;

    @BeforeEach
    void putOneEventInTheOutbox() {
        outbox.append(List.of(CONFIRMED));
    }

    private OutboxDelivery deliveryAt(Instant now) {
        Consumer<DomainEvent> observers = event -> {
            if (observersFail) {
                throw new IllegalStateException("notification service is unavailable");
            }
            delivered.add(event);
        };
        return new OutboxDelivery(outbox, observers, Clock.fixed(now, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("a pending event reaches the observers and leaves the outbox")
    void delivers() {
        assertThat(deliveryAt(T0).deliverNext()).isTrue();

        assertThat(delivered).containsExactly(CONFIRMED);
        assertThat(outbox.pending(10)).isEmpty();
        assertThat(deliveryAt(T0).deliverNext()).isFalse();
    }

    @Test
    @DisplayName("a failed delivery keeps the event, counts the attempt and waits before the next one")
    void failureIsRetriedLater() {
        observersFail = true;
        deliveryAt(T0).deliverNext();

        assertThat(outbox.pending(10)).singleElement()
                .satisfies(message -> assertThat(message.attempts()).isEqualTo(1));
        assertThat(deliveryAt(T0.plusSeconds(1)).deliverNext()).isFalse();

        observersFail = false;
        assertThat(deliveryAt(T0.plusSeconds(2)).deliverNext()).isTrue();
        assertThat(delivered).containsExactly(CONFIRMED);
        assertThat(outbox.pending(10)).isEmpty();
    }

    @Test
    @DisplayName("the wait doubles after every failure, up to five minutes")
    void backoff() {
        assertThat(OutboxDelivery.waitAfter(1)).isEqualTo(Duration.ofSeconds(2));
        assertThat(OutboxDelivery.waitAfter(2)).isEqualTo(Duration.ofSeconds(4));
        assertThat(OutboxDelivery.waitAfter(5)).isEqualTo(Duration.ofSeconds(32));
        assertThat(OutboxDelivery.waitAfter(9)).isEqualTo(Duration.ofMinutes(5));
        assertThat(OutboxDelivery.waitAfter(1000)).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    @DisplayName("a retried message does not repeat what already succeeded")
    void retryRepeatsOnlyTheFailedReceiver() {
        IdempotentReceiver receiver = new IdempotentReceiver(new InMemoryProcessedMessageRepository(),
                Clock.fixed(T0, ZoneOffset.UTC));
        List<String> log = new ArrayList<>();
        List<String> notifications = new ArrayList<>();
        Consumer<DomainEvent> observers = event -> {
            receiver.once(event, "order-activity-log", () -> log.add("confirmed"));
            receiver.once(event, "shipment-notification", () -> {
                if (observersFail) {
                    throw new IllegalStateException("notification service is unavailable");
                }
                notifications.add("notified");
            });
        };

        observersFail = true;
        new OutboxDelivery(outbox, observers, Clock.fixed(T0, ZoneOffset.UTC)).deliverNext();
        observersFail = false;
        new OutboxDelivery(outbox, observers, Clock.fixed(T0.plusSeconds(2), ZoneOffset.UTC)).deliverNext();

        assertThat(log).containsExactly("confirmed");
        assertThat(notifications).containsExactly("notified");
        assertThat(outbox.pending(10)).isEmpty();
    }
}
