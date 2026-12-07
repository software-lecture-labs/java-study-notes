package com.lectures.business.design.sales.persistence;

import com.lectures.business.design.sales.domain.OrderEvent;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

@Entity
@Table(name = "outbox")
public class OutboxEntity {

    @Id
    @Column(name = "message_id")
    private UUID messageId;

    @Column(name = "seq_no", insertable = false, updatable = false)
    private Long seqNo;

    @Column(name = "aggregate_id", nullable = false, length = 30)
    private String aggregateId;

    @Column(name = "event_type", nullable = false, length = 60)
    private String eventType;

    @Column(name = "payload", nullable = false)
    private String payload;

    @Column(name = "occurred_at", nullable = false)
    private OffsetDateTime occurredAt;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private OffsetDateTime nextAttemptAt;

    @Column(name = "last_error", length = 500)
    private String lastError;

    @Column(name = "published_at")
    private OffsetDateTime publishedAt;

    protected OutboxEntity() {
    }

    static OutboxEntity pending(OrderEvent event, Instant now) {
        OutboxEntity entity = new OutboxEntity();
        entity.messageId = event.eventId();
        entity.aggregateId = String.valueOf(event.orderId().value());
        entity.eventType = OrderEventJson.typeOf(event);
        entity.payload = OrderEventJson.toJson(event);
        entity.occurredAt = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        entity.nextAttemptAt = entity.occurredAt;
        return entity;
    }

    void published(Instant now) {
        publishedAt = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        lastError = null;
    }

    void failed(String error, Instant retryAt) {
        attempts++;
        lastError = error == null || error.length() <= 500 ? error : error.substring(0, 500);
        nextAttemptAt = OffsetDateTime.ofInstant(retryAt, ZoneOffset.UTC);
    }

    OutboxMessage toMessage() {
        return new OutboxMessage(messageId, eventType,
                OrderEventJson.fromJson(messageId, eventType, payload), attempts);
    }
}
