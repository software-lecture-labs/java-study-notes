package com.lectures.business.design.sales.persistence;

import java.time.Instant;
import java.util.UUID;

public interface ProcessedMessageRepository {

    boolean isProcessed(UUID messageId, String receiver);

    void markProcessed(UUID messageId, String receiver, Instant now);
}
