package com.lectures.business.design.sales.application;

import jakarta.enterprise.concurrent.Asynchronous;
import jakarta.enterprise.concurrent.Schedule;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.Objects;

@ApplicationScoped
public class OutboxDispatcher {

    private static final System.Logger LOG = System.getLogger(OutboxDispatcher.class.getName());

    static final int BATCH_SIZE = 100;

    private final OutboxDelivery delivery;

    protected OutboxDispatcher() {
        this.delivery = null;
    }

    @Inject
    public OutboxDispatcher(OutboxDelivery delivery) {
        this.delivery = Objects.requireNonNull(delivery, "delivery must not be null");
    }

    @Asynchronous(runAt = @Schedule(cron = "*/5 * * * * *"))
    public void dispatchOnSchedule() {
        try {
            int handled = dispatchPending();
            if (handled > 0) {
                LOG.log(System.Logger.Level.INFO, "outbox: {0} message(s) handled", handled);
            }
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "outbox round stopped, will try again on the next round", e);
        }
    }

    public int dispatchPending() {
        int handled = 0;
        while (handled < BATCH_SIZE && delivery.deliverNext()) {
            handled++;
        }
        return handled;
    }
}
