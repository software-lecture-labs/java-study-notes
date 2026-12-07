package com.lectures.business.design.sales.persistence;

class JpaProcessedMessageRepositoryTest extends ProcessedMessageRepositoryContract {

    @Override
    protected ProcessedMessageRepository createRepository() {
        JpaUnit unit = JpaUnit.on(TestDatabases.h2());
        return unit.transactional(ProcessedMessageRepository.class,
                new JpaProcessedMessageRepository(unit.entityManager()));
    }
}
