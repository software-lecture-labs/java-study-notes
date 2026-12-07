package com.lectures.business.design.sales.persistence;

class InMemoryOutboxRepositoryTest extends OutboxRepositoryContract {

    @Override
    protected OutboxRepository createOutbox() {
        return new InMemoryOutboxRepository();
    }
}
