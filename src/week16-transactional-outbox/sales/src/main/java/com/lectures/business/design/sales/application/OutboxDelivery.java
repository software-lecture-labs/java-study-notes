package com.lectures.business.design.sales.application;

import com.lectures.business.design.sales.persistence.OutboxMessage;
import com.lectures.business.design.sales.persistence.OutboxRepository;
import com.lectures.business.design.shared.kernel.DomainEvent;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

@Dependent
public class OutboxDelivery {

    private static final System.Logger LOG = System.getLogger(OutboxDelivery.class.getName());

    static final Duration FIRST_RETRY = Duration.ofSeconds(2);
    static final Duration LONGEST_WAIT = Duration.ofMinutes(5);

    private final OutboxRepository outbox;
    private final Consumer<DomainEvent> observers;
    private final Clock clock;

    @Inject
    public OutboxDelivery(OutboxRepository outbox, Event<DomainEvent> events, Clock clock) {
        this(outbox, Objects.requireNonNull(events, "events must not be null")::fire, clock);
    }

    OutboxDelivery(OutboxRepository outbox, Consumer<DomainEvent> observers, Clock clock) {
        this.outbox = Objects.requireNonNull(outbox, "outbox must not be null");
        this.observers = Objects.requireNonNull(observers, "observers must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public boolean deliverNext() {
        Instant now = clock.instant();
        Optional<OutboxMessage> claimed = outbox.claimNext(now);
        if (claimed.isEmpty()) {
            return false;
        }
        OutboxMessage message = claimed.get();
        try {
            observers.accept(message.event());
            outbox.markPublished(message.messageId(), now);
        } catch (RuntimeException e) {
            int attempt = message.attempts() + 1;
            Instant retryAt = now.plus(waitAfter(attempt));
            outbox.markFailed(message.messageId(), e.getClass().getSimpleName() + ": " + e.getMessage(), retryAt);
            LOG.log(System.Logger.Level.WARNING, "{0} {1} failed on attempt {2}, next try at {3}: {4}",
                    message.eventType(), message.messageId(), attempt, retryAt, e.getMessage());
        }
        return true;
    }

    static Duration waitAfter(int attempt) {
        if (attempt < 1) {
            throw new IllegalArgumentException("attempt must be at least 1");
        }
        Duration wait = FIRST_RETRY.multipliedBy(1L << Math.min(attempt - 1, 20));
        return wait.compareTo(LONGEST_WAIT) > 0 ? LONGEST_WAIT : wait;
    }
}
