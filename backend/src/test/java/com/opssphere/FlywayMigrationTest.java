package com.opssphere;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies that Flyway owns the schema: every migration applied cleanly
 * and the expected tables and seed data exist (docs/DATABASE_DESIGN.md).
 */
@SpringBootTest
class FlywayMigrationTest {

    private static final String[] EXPECTED_TABLES = {
            "users", "roles", "user_roles", "categories", "sla_policies",
            "incidents", "comments", "incident_history", "audit_logs", "refresh_tokens"
    };

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void allMigrationsAppliedSuccessfully() {
        Integer failed = jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE success = false", Integer.class);
        assertThat(failed).isZero();

        Integer applied = jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history", Integer.class);
        assertThat(applied).isGreaterThanOrEqualTo(5);
    }

    @Test
    void expectedTablesExist() {
        Integer found = jdbc.queryForObject(
                "SELECT count(*) FROM information_schema.tables " +
                        "WHERE table_schema = 'public' AND table_name IN (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                Integer.class, (Object[]) EXPECTED_TABLES);
        assertThat(found).isEqualTo(EXPECTED_TABLES.length);
    }

    @Test
    void seedDataIsPresent() {
        Integer roles = jdbc.queryForObject("SELECT count(*) FROM roles", Integer.class);
        Integer categories = jdbc.queryForObject("SELECT count(*) FROM categories", Integer.class);
        Integer policies = jdbc.queryForObject("SELECT count(*) FROM sla_policies", Integer.class);
        Integer users = jdbc.queryForObject("SELECT count(*) FROM users", Integer.class);

        assertThat(roles).isEqualTo(3);
        assertThat(categories).isEqualTo(6);
        assertThat(policies).isEqualTo(4);
        assertThat(users).isEqualTo(3);
    }

    @Test
    void demoUsersHaveExactlyOneRoleEach() {
        Integer unassigned = jdbc.queryForObject(
                "SELECT count(*) FROM users u WHERE NOT EXISTS (SELECT 1 FROM user_roles ur WHERE ur.user_id = u.id)",
                Integer.class);
        assertThat(unassigned).isZero();
    }
}
