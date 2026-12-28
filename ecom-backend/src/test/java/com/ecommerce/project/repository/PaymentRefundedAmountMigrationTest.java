package com.ecommerce.project.repository;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V39 on a database that already holds orders. The shared test schema comes from
 * Hibernate, not Flyway, so a migration that fails on existing rows would only
 * be found in production.
 */
@DisplayName("V39 payments.refunded_amount")
class PaymentRefundedAmountMigrationTest {

    @Test
    @DisplayName("existing payments start at what the shop already refunded, others at zero")
    void backfillsFromSucceededRefunds() throws Exception {
        try (PostgreSQLContainer<?> postgres =
                     new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:pg16"))) {
            postgres.start();
            migrate(postgres, "38");
            try (Connection connection = postgres.createConnection("");
                 Statement statement = connection.createStatement()) {
                payment(statement, "'pi_twice'");
                payment(statement, "'pi_pending'");
                payment(statement, "NULL");
                statement.execute("INSERT INTO orders (email, order_status, total_amount) VALUES ('a@example.com', 'Placed', 100)");
                refund(statement, "pi_twice", "30.00", "SUCCEEDED");
                refund(statement, "pi_twice", "12.50", "SUCCEEDED");
                refund(statement, "pi_twice", "99.00", "FAILED");
                refund(statement, "pi_pending", "50.00", "PENDING");

                migrate(postgres, "39");

                assertThat(refunded(statement, "= 'pi_twice'")).isEqualTo("42.50");
                assertThat(refunded(statement, "= 'pi_pending'")).isEqualTo("0.00");
                assertThat(refunded(statement, "IS NULL")).isEqualTo("0.00");
            }
        }
    }

    private static void migrate(PostgreSQLContainer<?> postgres, String target) {
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .target(target)
                .load()
                .migrate();
    }

    private static void payment(Statement statement, String intent) throws SQLException {
        statement.execute("INSERT INTO payments (payment_method, pg_payment_id) VALUES ('online', " + intent + ")");
    }

    private static void refund(Statement statement, String intent, String amount, String status) throws SQLException {
        statement.execute("INSERT INTO refunds (order_id, payment_intent_id, amount, status) SELECT max(id), '"
                + intent + "', " + amount + ", '" + status + "' FROM orders");
    }

    private static String refunded(Statement statement, String condition) throws SQLException {
        try (ResultSet row = statement.executeQuery(
                "SELECT refunded_amount FROM payments WHERE pg_payment_id " + condition)) {
            row.next();
            return row.getString(1);
        }
    }
}
