package com.payment;

import org.junit.jupiter.api.Tag;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Base class for tests that need a full Spring context backed by a real Postgres instance.
 *
 * <p>R2DBC has no in-memory equivalent to the H2 database the JPA-based test suite used - the
 * driver, the array column {@code users.roles} relies on, and the native {@code payment_status}
 * enum are all Postgres-specific - so integration tests run against a disposable Testcontainers
 * instance instead. The container's dynamically assigned host/port are wired into both {@code
 * spring.r2dbc.*} (runtime traffic) and {@code spring.flyway.*} (schema migrations), matching the
 * two-connection-string setup in {@code application.yml}.
 *
 * <p>The container is started once in a static initializer rather than annotated with
 * Testcontainers' {@code @Container}/{@code @Testcontainers} - those annotations stop the
 * container after each test class's {@code afterAll}, but this field is a single static instance
 * shared by every subclass across the whole Maven Surefire JVM fork. The first test class to run
 * would tear it down for every class that runs after it in the same fork ("Connection refused"
 * once the container's mapped port is gone). Starting it manually and never stopping it - the
 * standard "singleton container" pattern - avoids that; Testcontainers' own Ryuk reaper container
 * cleans it up when the JVM exits, same as it would for an explicitly-stopped container.
 *
 * <p>Requires a working Docker (or compatible) daemon; there is no way around that for
 * Postgres-specific integration coverage.
 *
 * @author orvigas@gmail.com
 */
@ActiveProfiles("test")
@Tag("integration")
public abstract class AbstractIntegrationTest {

  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  static {
    POSTGRES.start();
  }

  @DynamicPropertySource
  static void registerDatabaseProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.r2dbc.url", () -> "r2dbc:postgresql://" + POSTGRES.getHost() + ":"
        + POSTGRES.getFirstMappedPort() + "/" + POSTGRES.getDatabaseName());
    registry.add("spring.r2dbc.username", POSTGRES::getUsername);
    registry.add("spring.r2dbc.password", POSTGRES::getPassword);

    registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
    registry.add("spring.flyway.user", POSTGRES::getUsername);
    registry.add("spring.flyway.password", POSTGRES::getPassword);
  }
}
