package com.unispace.administration.persistence;

import com.unispace.audit.persistence.AuditRetention;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@EnabledIfSystemProperty(named = "unispace.mysql.tests", matches = "true")
class B11MigrationTests {
    @Container final MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @Test
    void populatedV6UpgradePreservesV1ToV6HistoryAndBackfillsRetryReceiptsBeforeAuditPurge() {
        var db = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
        var jdbc = new JdbcTemplate(db);
        assertThat(Flyway.configure().dataSource(db).target("6").load().migrate().migrationsExecuted).isEqualTo(6);
        var history = jdbc.queryForList("SELECT * FROM flyway_schema_history ORDER BY installed_rank");
        String seed = UUID.randomUUID().toString();
        String grant = UUID.randomUUID().toString();
        jdbc.update("""
                UPDATE administration_guard SET policy_seed_operation_id=UUID_TO_BIN(?),policy_seeded_at=UTC_TIMESTAMP(6),
                    first_admin_operation_id=UUID_TO_BIN(?),first_admin_user_id=9,first_admin_provisioned_at=UTC_TIMESTAMP(6)
                WHERE id=1
                """, seed, grant);
        audit(jdbc, "INITIAL_POLICY_SEEDED", "INSTITUTIONAL_POLICY", "1", seed, "policyDigest");
        audit(jdbc, "FIRST_ADMIN_PROVISIONED", "USER", "9", grant, "nominationDigest");
        var v7 = Flyway.configure().dataSource(db).load();
        assertThat(v7.migrate().migrationsExecuted).isOne();
        v7.validate();
        assertThat(jdbc.queryForList("SELECT * FROM flyway_schema_history WHERE version<>'7' ORDER BY installed_rank"))
                .isEqualTo(history);
        assertThat(jdbc.queryForList("SELECT operation_id FROM operator_receipts ORDER BY kind", String.class))
                .containsExactly(grant, seed);
        assertThat(new AuditRetention(jdbc).purgeBatch(10)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM operator_receipts", Integer.class)).isEqualTo(2);
    }

    private static void audit(JdbcTemplate jdbc, String action, String targetType, String target, String operation, String key) {
        jdbc.update("""
                INSERT INTO audit_events (action,target_type,target_id,details,correlation_id,occurred_at,retention_until)
                VALUES (?,?,?,JSON_OBJECT('operatorIssuer','fixture','operatorSubject','fixture-operator',
                    'changeReference','ticket/42',?,REPEAT('a',64)),?,UTC_TIMESTAMP(6)-INTERVAL 366 DAY,
                    UTC_TIMESTAMP(6)-INTERVAL 1 DAY)
                """, action, targetType, target, key, operation);
    }
}
