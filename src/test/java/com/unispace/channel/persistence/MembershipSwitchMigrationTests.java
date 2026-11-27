package com.unispace.channel.persistence;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfSystemProperty(named = "unispace.mysql.tests", matches = "true")
@Testcontainers
class MembershipSwitchMigrationTests {
    @Container static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");

    @Test
    void populatedV3UpgradePreservesRequestHistoryAndConstrainsNominations() {
        var database = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        var v3 = Flyway.configure().dataSource(database).target("3").cleanDisabled(true).load();
        assertThat(v3.migrate().migrationsExecuted).isEqualTo(3);
        var jdbc = new JdbcTemplate(database);
        jdbc.update("""
                INSERT INTO users (id,role,status,created_at,updated_at)
                VALUES (1,'STUDENT','PENDING_PROFILE',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)),
                       (2,'STUDENT','PENDING_PROFILE',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """);
        jdbc.update("""
                INSERT INTO channels (id,name,name_normalized,creator_user_id,version,created_at,updated_at)
                VALUES (11,'Source','source',1,0,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)),
                       (12,'Target','target',2,0,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)),
                       (13,'Other','other',2,0,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """);
        jdbc.update("""
                INSERT INTO membership_requests (id,requester_user_id,target_channel_id,target_channel_id_snapshot,
                    source_channel_id,source_channel_id_snapshot,request_type,status,requested_at)
                VALUES (21,1,12,12,11,11,'SWITCH','PENDING',UTC_TIMESTAMP(6)),
                       (22,1,13,13,NULL,NULL,'JOIN','PENDING',UTC_TIMESTAMP(6))
                """);
        String projection = """
                SELECT id,requester_user_id,target_channel_id,target_channel_id_snapshot,
                       source_channel_id,source_channel_id_snapshot,request_type,status,requested_at
                FROM membership_requests ORDER BY id
                """;
        var history = jdbc.queryForList(projection);

        var v4 = Flyway.configure().dataSource(database).target("4").cleanDisabled(true).load();
        assertThat(v4.migrate().migrationsExecuted).isEqualTo(1);
        v4.validate();
        assertThat(v4.migrate().migrationsExecuted).isZero();
        assertThat(jdbc.queryForList(projection)).isEqualTo(history);
        assertThat(jdbc.queryForObject("SELECT COUNT(successor_user_id) FROM membership_requests", Integer.class))
                .isZero();
        assertThatThrownBy(() -> jdbc.update("UPDATE membership_requests SET successor_user_id=2 WHERE id=22"))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("ck_membership_requests_successor");
        assertThatThrownBy(() -> jdbc.update("UPDATE membership_requests SET successor_user_id=1 WHERE id=21"))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("ck_membership_requests_successor");
        assertThatThrownBy(() -> jdbc.update("UPDATE membership_requests SET successor_user_id=9 WHERE id=21"))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("fk_membership_requests_successor");
        assertThat(jdbc.update("UPDATE membership_requests SET successor_user_id=2 WHERE id=21")).isEqualTo(1);
        jdbc.update("UPDATE membership_requests SET status='CANCELLED',source_channel_id=NULL WHERE id=21");
        assertThat(jdbc.queryForObject("SELECT successor_user_id FROM membership_requests WHERE id=21", Integer.class))
                .isEqualTo(2);
    }
}
