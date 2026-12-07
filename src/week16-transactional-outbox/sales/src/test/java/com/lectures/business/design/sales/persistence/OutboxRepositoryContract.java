package com.lectures.business.design.sales.persistence;

import com.lectures.business.design.sales.domain.CustomerId;
import com.lectures.business.design.sales.domain.OrderCancelled;
import com.lectures.business.design.sales.domain.OrderConfirmed;
import com.lectures.business.design.sales.domain.OrderEvent;
import com.lectures.business.design.sales.domain.OrderId;
import com.lectures.business.design.sales.domain.OrderStatus;
import com.lectures.business.design.shared.kernel.Money;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

abstract class OutboxRepositoryContract {

    protected static final Instant T0 = Instant.parse("2026-12-07T09:00:00Z");

    protected OutboxRepository outbox;

    protected abstract OutboxRepository createOutbox();

    @BeforeEach
    void setUp() {
        outbox = createOutbox();
    }

    @Test
    @DisplayName("an empty outbox has nothing pending")
    void emptyOutbox() {
        assertThat(outbox.pending(10)).isEmpty();
    }

    @Test
    @DisplayName("appended events wait in the outbox in the order they happened")
    void appendedEventsArePending() {
        OrderConfirmed confirmed = new OrderConfirmed(OrderId.of(10248), CustomerId.of("VINET"), Money.tl("14.00"));
        OrderCancelled cancelled = new OrderCancelled(OrderId.of(10248), CustomerId.of("VINET"), OrderStatus.CONFIRMED);

        outbox.append(List.of(confirmed, cancelled));

        assertThat(outbox.pending(10))
                .extracting(OutboxMessage::event)
                .containsExactly(confirmed, cancelled);
        assertThat(outbox.pending(10))
                .extracting(OutboxMessage::eventType, OutboxMessage::attempts)
                .containsExactly(
                        tuple("OrderConfirmed", 0),
                        tuple("OrderCancelled", 0));
    }

    @Test
    @DisplayName("every message gets its own id")
    void messagesHaveDistinctIds() {
        OrderConfirmed confirmed = new OrderConfirmed(OrderId.of(10248), CustomerId.of("VINET"), Money.tl("14.00"));

        outbox.append(List.of(confirmed));
        outbox.append(List.of(confirmed));

        assertThat(outbox.pending(10)).extracting(OutboxMessage::messageId).doesNotHaveDuplicates().hasSize(2);
    }

    @Test
    @DisplayName("pending honours the limit, oldest first")
    void limit() {
        for (int id = 10248; id < 10253; id++) {
            outbox.append(List.of(new OrderConfirmed(OrderId.of(id), CustomerId.of("VINET"), Money.tl("14.00"))));
        }

        assertThat(outbox.pending(2))
                .extracting(message -> ((OrderConfirmed) message.event()).orderId().value())
                .containsExactly(10248, 10249);
    }

    @Test
    @DisplayName("claimNext hands out the oldest due message and nothing when the outbox is drained")
    void claimOldest() {
        outbox.append(List.of(confirmed(10248), confirmed(10249)));

        assertThat(outbox.claimNext(T0)).map(OutboxRepositoryContract::orderOf).contains(10248);

        outbox.markPublished(outbox.claimNext(T0).orElseThrow().messageId(), T0);
        assertThat(outbox.claimNext(T0)).map(OutboxRepositoryContract::orderOf).contains(10249);
        outbox.markPublished(outbox.claimNext(T0).orElseThrow().messageId(), T0);

        assertThat(outbox.claimNext(T0)).isEmpty();
        assertThat(outbox.pending(10)).isEmpty();
    }

    @Test
    @DisplayName("a failed message waits until its next attempt and counts the attempt")
    void failedMessageWaits() {
        outbox.append(List.of(confirmed(10248)));
        UUID id = outbox.claimNext(T0).orElseThrow().messageId();

        outbox.markFailed(id, "IllegalStateException: notification service is unavailable", T0.plusSeconds(2));

        assertThat(outbox.claimNext(T0.plusSeconds(1))).isEmpty();
        assertThat(outbox.claimNext(T0.plusSeconds(2)))
                .hasValueSatisfying(message -> assertThat(message.attempts()).isEqualTo(1));
    }

    @Test
    @DisplayName("a later event of the same order waits behind an earlier one, other orders do not")
    void orderIsKeptPerAggregate() {
        outbox.append(List.of(confirmed(10248)));
        outbox.append(List.of(cancelled(10248)));
        outbox.append(List.of(confirmed(10249)));
        UUID first = outbox.claimNext(T0).orElseThrow().messageId();
        outbox.markFailed(first, "down", T0.plusSeconds(60));

        assertThat(outbox.claimNext(T0)).map(OutboxRepositoryContract::orderOf).contains(10249);
    }

    protected static OrderConfirmed confirmed(int orderId) {
        return new OrderConfirmed(OrderId.of(orderId), CustomerId.of("VINET"), Money.tl("14.00"));
    }

    protected static OrderCancelled cancelled(int orderId) {
        return new OrderCancelled(OrderId.of(orderId), CustomerId.of("VINET"), OrderStatus.CONFIRMED);
    }

    protected static int orderOf(OutboxMessage message) {
        return ((OrderEvent) message.event()).orderId().value();
    }
}
