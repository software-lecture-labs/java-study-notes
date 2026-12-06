package com.lectures.business.design.sales.persistence;

import com.lectures.business.design.shared.kernel.DomainEvent;
import java.util.List;

public interface OutboxRepository {

    void append(List<? extends DomainEvent> events);

    List<OutboxMessage> pending(int limit);
}
