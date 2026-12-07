package com.lectures.business.design.sales.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

@Entity
@Table(name = "processed_messages")
public class ProcessedMessageEntity {

    @EmbeddedId
    private ProcessedMessageKey key;

    @Column(name = "processed_at", nullable = false)
    private OffsetDateTime processedAt;

    protected ProcessedMessageEntity() {
    }

    ProcessedMessageEntity(ProcessedMessageKey key, Instant now) {
        this.key = key;
        this.processedAt = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
    }
}
