package com.lectures.business.design.sales.persistence;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

abstract class ProcessedMessageRepositoryContract {

    private static final Instant T0 = Instant.parse("2026-12-07T09:00:00Z");
    private static final UUID MESSAGE = UUID.fromString("0f8fad5b-d9cb-469f-a165-70867728950e");

    protected ProcessedMessageRepository processed;

    protected abstract ProcessedMessageRepository createRepository();

    @BeforeEach
    void setUp() {
        processed = createRepository();
    }

    @Test
    @DisplayName("a message is unknown until a receiver marks it")
    void marksAMessage() {
        assertThat(processed.isProcessed(MESSAGE, "shipment-notification")).isFalse();

        processed.markProcessed(MESSAGE, "shipment-notification", T0);

        assertThat(processed.isProcessed(MESSAGE, "shipment-notification")).isTrue();
    }

    @Test
    @DisplayName("every receiver keeps its own record of the same message")
    void receiversAreIndependent() {
        processed.markProcessed(MESSAGE, "order-activity-log", T0);

        assertThat(processed.isProcessed(MESSAGE, "order-activity-log")).isTrue();
        assertThat(processed.isProcessed(MESSAGE, "shipment-notification")).isFalse();
    }

    @Test
    @DisplayName("the same message cannot be marked twice by the same receiver")
    void markingTwiceIsRefused() {
        processed.markProcessed(MESSAGE, "shipment-notification", T0);

        assertThatThrownBy(() -> processed.markProcessed(MESSAGE, "shipment-notification", T0))
                .isInstanceOf(RuntimeException.class);
    }
}
