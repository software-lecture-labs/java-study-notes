package com.lectures.business.design.sales.application;

import com.lectures.business.design.sales.persistence.ProcessedMessageRepository;
import com.lectures.business.design.shared.kernel.DomainEvent;
import jakarta.enterprise.context.Dependent;
import jakarta.inject.Inject;
import java.time.Clock;
import java.util.Objects;

@Dependent
public final class IdempotentReceiver {

    private static final System.Logger LOG = System.getLogger(IdempotentReceiver.class.getName());

    private final ProcessedMessageRepository processed;
    private final Clock clock;

    @Inject
    public IdempotentReceiver(ProcessedMessageRepository processed, Clock clock) {
        this.processed = Objects.requireNonNull(processed, "processed must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public void once(DomainEvent event, String receiver, Runnable action) {
        Objects.requireNonNull(event, "event must not be null");
        Objects.requireNonNull(receiver, "receiver must not be null");
        Objects.requireNonNull(action, "action must not be null");
        if (processed.isProcessed(event.eventId(), receiver)) {
            LOG.log(System.Logger.Level.INFO, "{0} already handled {1}, skipped", receiver, event.eventId());
            return;
        }
        action.run();
        processed.markProcessed(event.eventId(), receiver, clock.instant());
    }
}
