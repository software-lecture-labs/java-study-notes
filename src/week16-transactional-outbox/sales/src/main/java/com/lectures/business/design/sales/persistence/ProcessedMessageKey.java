package com.lectures.business.design.sales.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

@Embeddable
public class ProcessedMessageKey implements Serializable {

    @Column(name = "message_id", nullable = false)
    private UUID messageId;

    @Column(name = "receiver", nullable = false, length = 60)
    private String receiver;

    protected ProcessedMessageKey() {
    }

    ProcessedMessageKey(UUID messageId, String receiver) {
        this.messageId = Objects.requireNonNull(messageId, "messageId must not be null");
        this.receiver = Objects.requireNonNull(receiver, "receiver must not be null");
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ProcessedMessageKey key
                && messageId.equals(key.messageId) && receiver.equals(key.receiver);
    }

    @Override
    public int hashCode() {
        return Objects.hash(messageId, receiver);
    }
}
