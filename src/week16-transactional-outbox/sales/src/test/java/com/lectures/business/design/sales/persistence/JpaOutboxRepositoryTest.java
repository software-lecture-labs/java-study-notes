package com.lectures.business.design.sales.persistence;

import java.time.Clock;
import java.time.ZoneOffset;

class JpaOutboxRepositoryTest extends OutboxRepositoryContract {

    @Override
    protected OutboxRepository createOutbox() {
        JpaUnit unit = JpaUnit.on(TestDatabases.h2());
        return unit.transactional(OutboxRepository.class,
                new JpaOutboxRepository(unit.entityManager(), Clock.fixed(T0, ZoneOffset.UTC)));
    }
}
