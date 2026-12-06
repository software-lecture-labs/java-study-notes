package com.lectures.business.design.sales.persistence;

import java.time.Clock;

class JpaOutboxRepositoryTest extends OutboxRepositoryContract {

    @Override
    protected OutboxRepository createOutbox() {
        JpaUnit unit = JpaUnit.on(TestDatabases.h2());
        return unit.transactional(OutboxRepository.class,
                new JpaOutboxRepository(unit.entityManager(), Clock.systemUTC()));
    }
}
