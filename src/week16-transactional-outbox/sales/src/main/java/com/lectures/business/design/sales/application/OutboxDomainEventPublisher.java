package com.lectures.business.design.sales.application;

import com.lectures.business.design.sales.persistence.OutboxRepository;
import com.lectures.business.design.shared.kernel.DomainEvent;
import jakarta.enterprise.context.Dependent;
import jakarta.inject.Inject;
import java.util.List;
import java.util.Objects;

@Dependent
public final class OutboxDomainEventPublisher implements DomainEventPublisher {

    private final OutboxRepository outbox;

    @Inject
    public OutboxDomainEventPublisher(OutboxRepository outbox) {
        this.outbox = Objects.requireNonNull(outbox, "outbox must not be null");
    }

    @Override
    public void publish(DomainEvent event) {
        outbox.append(List.of(Objects.requireNonNull(event, "event must not be null")));
    }

    @Override
    public void publishAll(List<? extends DomainEvent> events) {
        outbox.append(Objects.requireNonNull(events, "events must not be null"));
    }
}
