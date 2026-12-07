package com.lectures.business.design.sales.application;

import com.lectures.business.design.sales.domain.OrderShipped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.util.Objects;
import java.util.function.Consumer;

@Dependent
public final class ShipmentNotificationHandler implements Consumer<OrderShipped> {

    static final String RECEIVER = "shipment-notification";

    private final CustomerNotifier notifier;
    private final IdempotentReceiver receiver;

    @Inject
    public ShipmentNotificationHandler(CustomerNotifier notifier, IdempotentReceiver receiver) {
        this.notifier = Objects.requireNonNull(notifier, "notifier must not be null");
        this.receiver = Objects.requireNonNull(receiver, "receiver must not be null");
    }

    @Override
    public void accept(@Observes OrderShipped event) {
        receiver.once(event, RECEIVER, () -> notifier.notify(event.customerId().value(),
                "Order " + event.orderId() + " shipped on " + event.shippedDate()
                + " to " + event.destination().city()));
    }
}
