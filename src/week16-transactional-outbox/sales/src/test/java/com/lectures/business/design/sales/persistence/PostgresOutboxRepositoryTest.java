package com.lectures.business.design.sales.persistence;

import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class PostgresOutboxRepositoryTest extends OutboxRepositoryContract {

    private static final Clock CLOCK = Clock.fixed(T0, ZoneOffset.UTC);

    private static PostgreSQLContainer postgres;

    @BeforeAll
    static void startPostgres() {
        assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Docker is not available");
        postgres = new PostgreSQLContainer("postgres:17-alpine");
        postgres.start();
    }

    @AfterAll
    static void stopPostgres() {
        if (postgres != null) {
            postgres.stop();
        }
    }

    @Override
    protected OutboxRepository createOutbox() {
        JpaUnit unit = JpaUnit.on(emptyDatabase());
        return unit.transactional(OutboxRepository.class, new JpaOutboxRepository(unit.entityManager(), CLOCK));
    }

    @Test
    @DisplayName("two dispatchers never hold the same message, nor two messages of the same order")
    void claimsSkipLockedRows() {
        DataSource database = emptyDatabase();
        JpaUnit first = JpaUnit.on(database);
        JpaUnit second = JpaUnit.on(database);
        first.transactional(OutboxRepository.class, new JpaOutboxRepository(first.entityManager(), CLOCK))
                .append(List.of(confirmed(10248), cancelled(10248), confirmed(10249)));

        EntityManager one = first.entityManager();
        EntityManager two = second.entityManager();
        one.getTransaction().begin();
        two.getTransaction().begin();
        try {
            Optional<OutboxMessage> claimedByOne = new JpaOutboxRepository(one, CLOCK).claimNext(T0);
            Optional<OutboxMessage> claimedByTwo = new JpaOutboxRepository(two, CLOCK).claimNext(T0);

            assertThat(claimedByOne).map(OutboxRepositoryContract::orderOf).contains(10248);
            assertThat(claimedByTwo).map(OutboxRepositoryContract::orderOf).contains(10249);
        } finally {
            one.getTransaction().rollback();
            two.getTransaction().rollback();
        }
    }

    private static DataSource emptyDatabase() {
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setUrl(postgres.getJdbcUrl());
        dataSource.setUser(postgres.getUsername());
        dataSource.setPassword(postgres.getPassword());
        Flyway flyway = Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration/sales")
                .cleanDisabled(false)
                .load();
        flyway.clean();
        flyway.migrate();
        return dataSource;
    }
}
