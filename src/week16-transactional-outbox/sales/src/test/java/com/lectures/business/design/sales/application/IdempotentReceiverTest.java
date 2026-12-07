package com.lectures.business.design.sales.application;

import com.lectures.business.design.sales.domain.CustomerId;
import com.lectures.business.design.sales.domain.OrderConfirmed;
import com.lectures.business.design.sales.domain.OrderId;
import com.lectures.business.design.sales.persistence.InMemoryProcessedMessageRepository;
import com.lectures.business.design.shared.kernel.Money;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IdempotentReceiverTest {

    private static final OrderConfirmed CONFIRMED =
            new OrderConfirmed(OrderId.of(10248), CustomerId.of("VINET"), Money.tl("14.00"));

    private final IdempotentReceiver receiver = new IdempotentReceiver(new InMemoryProcessedMessageRepository(),
            Clock.fixed(Instant.parse("2026-12-07T09:00:00Z"), ZoneOffset.UTC));
    private final AtomicInteger runs = new AtomicInteger();

    @Test
    @DisplayName("the same event runs the action only once for a receiver")
    void runsOnce() {
        receiver.once(CONFIRMED, "order-activity-log", runs::incrementAndGet);
        receiver.once(CONFIRMED, "order-activity-log", runs::incrementAndGet);

        assertThat(runs).hasValue(1);
    }

    @Test
    @DisplayName("another receiver still gets its turn")
    void receiversAreIndependent() {
        receiver.once(CONFIRMED, "order-activity-log", runs::incrementAndGet);
        receiver.once(CONFIRMED, "shipment-notification", runs::incrementAndGet);

        assertThat(runs).hasValue(2);
    }

    @Test
    @DisplayName("an action that fails is not recorded and runs again next time")
    void failureIsNotRecorded() {
        assertThatThrownBy(() -> receiver.once(CONFIRMED, "shipment-notification", () -> {
            throw new IllegalStateException("notification service is unavailable");
        })).isInstanceOf(IllegalStateException.class);

        receiver.once(CONFIRMED, "shipment-notification", runs::incrementAndGet);

        assertThat(runs).hasValue(1);
    }
}
