package com.lectures.business.design.sales.persistence;

class InMemoryProcessedMessageRepositoryTest extends ProcessedMessageRepositoryContract {

    @Override
    protected ProcessedMessageRepository createRepository() {
        return new InMemoryProcessedMessageRepository();
    }
}
