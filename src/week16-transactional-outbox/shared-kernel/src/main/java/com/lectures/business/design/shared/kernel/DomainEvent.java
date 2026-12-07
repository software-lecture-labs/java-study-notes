package com.lectures.business.design.shared.kernel;

import java.util.UUID;

public interface DomainEvent {

    UUID eventId();
}
