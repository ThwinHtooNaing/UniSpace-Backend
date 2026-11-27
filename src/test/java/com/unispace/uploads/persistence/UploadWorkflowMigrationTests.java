package com.unispace.uploads.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.mysql.MySQLContainer;

@EnabledIfSystemProperty(named = "unispace.mysql.tests", matches = "true")
class UploadWorkflowMigrationTests {
    @Test
    void cleanInstallAppliesAllFiveVersionsAndValidatesOnRepeat() {
        try (var mysql = new MySQLContainer("mysql:8.4")) {
            mysql.start();
            var source = source(mysql);
            var flyway = flyway(source, "5");
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(5);
            assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("5");
            flyway.validate();
            assertThat(flyway.migrate().migrationsExecuted).isZero();
            assertThat(new JdbcTemplate(source).queryForObject("""
                    SELECT COUNT(*) FROM information_schema.statistics
                    WHERE table_schema=DATABASE() AND table_name='upload_sessions'
                      AND index_name IN ('uq_upload_sessions_managed_file','ix_upload_sessions_due',
                                         'ix_upload_sessions_owner_history')
                    """, Integer.class)).isEqualTo(5);
        }
    }

    @Test
    void cleanInstallAppliesSixVersionsWithNullableBinaryMultipartIds() {
        try (var mysql = new MySQLContainer("mysql:8.4")) {
            mysql.start();
            var source = source(mysql);
            var v6 = flyway(source, "6");
            assertThat(v6.migrate().migrationsExecuted).isEqualTo(6);
            v6.validate();
            assertThat(v6.migrate().migrationsExecuted).isZero();
            assertV6Column(new JdbcTemplate(source));
        }
    }

    @Test
    void populatedV5UpgradePreservesDataAndRoundTripsFullMultipartIds() {
        try (var mysql = new MySQLContainer("mysql:8.4")) {
            mysql.start();
            var source = source(mysql);
            var jdbc = new JdbcTemplate(source);
            assertThat(flyway(source, "5").migrate().migrationsExecuted).isEqualTo(5);
            populateV4(jdbc);
            jdbc.update("UPDATE upload_sessions SET storage_upload_id=? WHERE id=51", "MiX/+_".repeat(42) + "%2F");
            var before = snapshot(jdbc);
            var v6 = flyway(source, "6");
            assertThat(v6.migrate().migrationsExecuted).isOne();
            assertThat(snapshot(jdbc)).isEqualTo(before);
            v6.validate();
            assertV6Column(jdbc);

            String observedLength = "A+z/0_=-".repeat(42) + "MiX%2F?";
            String boundary = "A/+=".repeat(256);
            for (String id : List.of(observedLength, boundary)) {
                assertThat(jdbc.update("UPDATE upload_sessions SET storage_upload_id=? WHERE id=51", id)).isOne();
                assertThat(new JdbcTemplate(source).queryForObject(
                        "SELECT storage_upload_id FROM upload_sessions WHERE id=51", String.class)).isEqualTo(id);
            }
            assertThatThrownBy(() -> jdbc.update("UPDATE upload_sessions SET storage_upload_id=? WHERE id=51",
                    boundary + "x")).isInstanceOf(DataAccessException.class);
            assertThat(jdbc.queryForObject("SELECT storage_upload_id FROM upload_sessions WHERE id=51", String.class))
                    .isEqualTo(boundary);
        }
    }

    private static void assertV6Column(JdbcTemplate jdbc) {
        assertThat(jdbc.queryForObject("""
                SELECT CONCAT(COLUMN_TYPE,':',IS_NULLABLE,':',COLLATION_NAME)
                FROM information_schema.columns
                WHERE table_schema=DATABASE() AND table_name='upload_sessions' AND column_name='storage_upload_id'
                """, String.class)).isEqualTo("varchar(1024):YES:utf8mb4_0900_bin");
    }

    @Test
    void populatedUpgradePreservesRowsAndExistingConstraintsWhileFencingManagedIntents() {
        try (var mysql = new MySQLContainer("mysql:8.4")) {
            mysql.start();
            var source = source(mysql);
            var jdbc = new JdbcTemplate(source);
            assertThat(flyway(source, "4").migrate().migrationsExecuted).isEqualTo(4);
            populateV4(jdbc);
            var before = snapshot(jdbc);
            var v5 = flyway(source, "5");
            assertThat(v5.migrate().migrationsExecuted).isOne();
            v5.validate();
            assertThat(v5.migrate().migrationsExecuted).isZero();
            assertThat(snapshot(jdbc)).isEqualTo(before);
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM upload_sessions
                    WHERE managed_file_id IS NULL AND request_fingerprint IS NULL AND next_attempt_at IS NULL
                    """, Integer.class)).isEqualTo(2);

            assertThatThrownBy(() -> jdbc.update("DELETE FROM files WHERE id=41"))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("fk_upload_sessions_file");
            assertThatThrownBy(() -> jdbc.update("DELETE FROM channels WHERE id=11"))
                    .isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> jdbc.update("UPDATE upload_sessions SET device_id=4 WHERE id=51"))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("fk_upload_sessions_device");
            assertThatThrownBy(() -> jdbc.update("UPDATE upload_sessions SET idempotency_key='legacy-a' WHERE id=52"))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("uq_upload_sessions_idempotency");
            assertThatThrownBy(() -> jdbc.update("UPDATE upload_parts SET part_number=1 WHERE id=62"))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("uq_upload_parts_session_number");
            assertThatThrownBy(() -> jdbc.update("UPDATE files SET storage_key='legacy/active' WHERE id=41"))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("uq_files_storage_key");
            assertThatThrownBy(() -> jdbc.update("UPDATE files SET status='ACTIVE' WHERE id=41"))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("uq_files_active_filename");

            String managed = """
                    INSERT INTO upload_sessions (file_id,user_id,device_id,idempotency_key,state,created_at,
                      updated_at,expires_at,channel_id_snapshot,request_fingerprint,part_size_bytes)
                    VALUES (42,1,3,?,?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6),
                            UTC_TIMESTAMP(6)+INTERVAL 1 DAY,?,UNHEX(SHA2(?,256)),?)
                    """;
            assertThatThrownBy(() -> jdbc.update(managed, "invalid", "INITIATED", null, "bad", 8388608))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("ck_upload_sessions_managed_intent");
            assertThatThrownBy(() -> jdbc.update(managed, "invalid", "VERIFYING", 11, "bad", 8388608))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("ck_upload_sessions_managed_intent");
            assertThat(jdbc.update(managed, "managed-a", "INITIATED", 11, "a", 8388608)).isOne();
            assertThatThrownBy(() -> jdbc.update(managed, "managed-b", "INITIATED", 11, "b", 8388608))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("uq_upload_sessions_managed_file");
        }
    }

    private static void populateV4(JdbcTemplate jdbc) {
        jdbc.update("""
                INSERT INTO users (id,role,status,created_at,updated_at)
                VALUES (1,'STUDENT','PENDING_PROFILE',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)),
                       (2,'STUDENT','PENDING_PROFILE',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """);
        jdbc.update("""
                INSERT INTO trusted_devices (id,user_id,device_key_hash,verified_at)
                VALUES (3,1,SHA2('legacy-device-a',256),UTC_TIMESTAMP(6)),
                       (4,2,SHA2('legacy-device-b',256),UTC_TIMESTAMP(6))
                """);
        jdbc.update("""
                INSERT INTO channels (id,name,name_normalized,creator_user_id,version,created_at,updated_at)
                VALUES (11,'Source','source',1,2,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)),
                       (12,'Target','target',2,3,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """);
        jdbc.update("""
                INSERT INTO channel_memberships (user_id,channel_id,joined_at)
                VALUES (1,11,UTC_TIMESTAMP(6)),(2,11,UTC_TIMESTAMP(6))
                """);
        jdbc.update("UPDATE channels SET owner_user_id=1 WHERE id=11");
        jdbc.update("""
                INSERT INTO membership_requests (id,requester_user_id,target_channel_id,target_channel_id_snapshot,
                    source_channel_id,source_channel_id_snapshot,request_type,status,requested_at,successor_user_id)
                VALUES (21,1,12,12,11,11,'SWITCH','PENDING',UTC_TIMESTAMP(6),2)
                """);
        jdbc.update("""
                INSERT INTO files (id,channel_id,uploader_user_id,filename,filename_normalized,file_category,mime_type,
                                   size_bytes,storage_key,status,created_at,updated_at,published_at)
                VALUES (41,11,1,'lecture.pdf','lecture.pdf','PDF','application/pdf',100,'legacy/pending',
                        'PENDING',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6),NULL),
                       (42,11,1,'lecture.pdf','lecture.pdf','PDF','application/pdf',100,'legacy/active',
                        'ACTIVE',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """);
        jdbc.update("""
                INSERT INTO upload_sessions (id,file_id,user_id,device_id,storage_upload_id,idempotency_key,
                                             state,created_at,updated_at,expires_at)
                VALUES (51,41,1,3,'legacy-provider','legacy-a','UPLOADING',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6),NULL),
                       (52,41,1,3,NULL,'legacy-b','CANCELLED',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6),NULL)
                """);
        jdbc.update("""
                INSERT INTO upload_parts (id,upload_session_id,part_number,etag,size_bytes,uploaded_at)
                VALUES (61,51,1,'legacy-etag-a',50,UTC_TIMESTAMP(6)),
                       (62,51,2,'legacy-etag-b',50,UTC_TIMESTAMP(6))
                """);
    }

    private static Map<String, List<Map<String, Object>>> snapshot(JdbcTemplate jdbc) {
        var data = new LinkedHashMap<String, List<Map<String, Object>>>();
        for (String table : List.of("channels", "membership_requests", "channel_memberships", "files", "upload_parts")) {
            data.put(table, jdbc.queryForList("SELECT * FROM " + table + " ORDER BY 1"));
        }
        data.put("upload_sessions", jdbc.queryForList("""
                SELECT id,file_id,user_id,device_id,storage_upload_id,idempotency_key,state,created_at,updated_at,
                       expires_at,completed_at FROM upload_sessions ORDER BY id
                """));
        return data;
    }

    private static DriverManagerDataSource source(MySQLContainer mysql) {
        return new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
    }

    private static Flyway flyway(DriverManagerDataSource source, String version) {
        return Flyway.configure().dataSource(source).target(version).cleanDisabled(true).load();
    }
}
