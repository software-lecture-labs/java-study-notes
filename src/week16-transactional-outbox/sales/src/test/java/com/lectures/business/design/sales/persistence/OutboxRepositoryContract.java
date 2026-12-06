package com.lectures.business.design.sales.persistence;

import com.lectures.business.design.sales.domain.CustomerId;
import com.lectures.business.design.sales.domain.OrderCancelled;
import com.lectures.business.design.sales.domain.OrderConfirmed;
import com.lectures.business.design.sales.domain.OrderId;
import com.lectures.business.design.sales.domain.OrderStatus;
import com.lectures.business.design.shared.kernel.Money;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

abstract class OutboxRepositoryContract {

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
}
