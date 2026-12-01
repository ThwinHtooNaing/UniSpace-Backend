package com.unispace.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.unispace.administration.application.RoleManagementService;
import com.unispace.audit.application.AuditWriter;
import com.unispace.channel.application.ChannelService;
import com.unispace.channel.persistence.ChannelStore;
import com.unispace.filemanagement.application.FileDeletion;
import com.unispace.filemanagement.application.FileService;
import com.unispace.filemanagement.persistence.FileStore;
import com.unispace.identity.application.AuthenticationStateService;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.identity.application.AuthenticationStateService.Role;
import com.unispace.infrastructure.outbox.OutboxWorker;
import com.unispace.notification.application.NotificationOutbox;
import com.unispace.uploads.application.UploadRules;
import com.unispace.uploads.application.UploadScanner;
import com.unispace.uploads.application.UploadService;
import com.unispace.uploads.application.UploadStorage;
import com.unispace.uploads.application.UploadView.Reason;
import com.unispace.uploads.application.UploadView.State;
import com.unispace.uploads.persistence.UploadOperationLock;
import com.unispace.uploads.persistence.UploadStore;
import java.math.BigInteger;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = {"unispace.uploads.enabled=true", "unispace.uploads.r2.account-id=false",
        "unispace.uploads.clamd.host=false"})
@ActiveProfiles("test")
@Testcontainers
@EnabledIfSystemProperty(named = "unispace.mysql.tests", matches = "true")
@Import(UploadLifecycleTests.ProviderFixtures.class)
class UploadLifecycleTests {
    private static final byte[] PDF = "%PDF-1.7\nfixture contents".getBytes(StandardCharsets.US_ASCII);
    private static final String ROOT = "/api/v1/uploads/";
    private static final BigInteger SOURCE = BigInteger.valueOf(11);
    private static final BigInteger OTHER_CHANNEL = BigInteger.valueOf(12);
    private static final BigInteger EMPTY = BigInteger.valueOf(13);
    private static final AccessSession ADMIN = session(1);
    private static final AccessSession OWNER = session(2);
    private static final AccessSession MEMBER = session(3);
    private static final AccessSession OUTSIDER = session(4);
    @Container static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");
    @TempDir static Path keys;

    @Autowired JdbcTemplate db;
    @Autowired DataSource dataSource;
    @Autowired PlatformTransactionManager transactions;
    @Autowired WebApplicationContext context;
    @Autowired UniSpaceJwtService tokens;
    @Autowired UploadService uploads;
    @Autowired UploadStore store;
    @Autowired FileService files;
    @Autowired FileDeletion deletion;
    @Autowired ChannelService channels;
    @Autowired ChannelStore channelStore;
    @Autowired RoleManagementService roles;
    @Autowired AuthenticationStateService authentication;
    @Autowired OutboxWorker outboxWorker;
    @Autowired UploadTestFixtures.Storage storage;
    @Autowired UploadTestFixtures.Scanner scanner;
    @Autowired ObjectProvider<UploadStorage> storageProvider;
    @Autowired ObjectProvider<UploadScanner> scannerProvider;
    @MockitoSpyBean AuditWriter audit;
    @MockitoSpyBean NotificationOutbox notices;
    private MockMvc http;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) throws Exception {
        properties.add("spring.datasource.url", MYSQL::getJdbcUrl);
        properties.add("spring.datasource.username", MYSQL::getUsername);
        properties.add("spring.datasource.password", MYSQL::getPassword);
        properties.add("spring.flyway.url", MYSQL::getJdbcUrl);
        properties.add("spring.flyway.user", MYSQL::getUsername);
        properties.add("spring.flyway.password", MYSQL::getPassword);
        var key = JwtKeyConfigurationTests.key("upload-lifecycle", 3072);
        var jwt = JwtKeyConfigurationTests.writeKeys(keys, key, key.toPublicJWK());
        properties.add("unispace.jwt.issuer", jwt::issuer);
        properties.add("unispace.jwt.keys.kid", jwt.keys()::kid);
        properties.add("unispace.jwt.keys.signing", jwt.keys()::signing);
        properties.add("unispace.jwt.keys.verification", jwt.keys()::verification);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ProviderFixtures {
        @Bean UploadTestFixtures.Storage storage() { return new UploadTestFixtures.Storage(); }
        @Bean UploadTestFixtures.Scanner scanner() { return new UploadTestFixtures.Scanner(); }
    }

    @BeforeEach
    void fixtures() throws Exception {
        storage.reset();
        scanner.mode = UploadTestFixtures.Scanner.Mode.CLEAN;
        scanner.gate = null;
        http = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        for (String table : List.of("notifications", "outbox_events", "audit_events", "video_progress", "upload_parts",
                "upload_sessions", "files", "membership_requests", "auth_flows", "provider_auth_challenges")) {
            db.update("DELETE FROM " + table);
        }
        db.update("UPDATE channels SET owner_user_id=NULL");
        for (String table : List.of("channel_memberships", "channels", "auth_sessions",
                "trusted_devices", "provider_identities", "users")) {
            db.update("DELETE FROM " + table);
        }
        var key = new ECKeyGenerator(Curve.P_256).generate().toPublicJWK();
        var thumbprint = HexFormat.of().formatHex(key.computeThumbprint().decode());
        for (int user = 1; user <= 4; user++) {
            db.update("""
                    INSERT INTO users (id,role,status,first_name,last_name,email_verified_at,created_at,updated_at)
                    VALUES (?,?,'ACTIVE',?,'Fixture',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                    """, user, user == 1 ? "ADMIN" : "STUDENT", "User " + user);
            db.update("""
                    INSERT INTO provider_identities (user_id,provider,provider_subject,linked_at)
                    VALUES (?,'GOOGLE',?,UTC_TIMESTAMP(6))
                    """, user, "upload-fixture-" + user);
            db.update("""
                    INSERT INTO trusted_devices (id,user_id,device_key_hash,public_key_jwk,verified_at)
                    VALUES (?,?,?,?,UTC_TIMESTAMP(6))
                    """, user, user, thumbprint, key.toJSONString());
            db.update("""
                    INSERT INTO auth_sessions (id,user_id,device_id,refresh_token_hash,created_at,expires_at)
                    VALUES (?,?,?,SHA2(?,256),UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)+INTERVAL 1 DAY)
                    """, user, user, user, "upload-fixture-session-" + user);
        }
        db.update("""
                INSERT INTO channels (id,name,name_normalized,creator_user_id,version,created_at,updated_at)
                VALUES (11,'Source','source',2,0,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)),
                       (12,'Other','other',4,0,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)),
                       (13,'Empty','empty',2,0,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """);
        db.update("""
                INSERT INTO channel_memberships (user_id,channel_id,joined_at)
                VALUES (2,11,UTC_TIMESTAMP(6)),(3,11,UTC_TIMESTAMP(6)),(4,12,UTC_TIMESTAMP(6))
                """);
        db.update("UPDATE channels SET owner_user_id=creator_user_id WHERE id IN (11,12)");
    }

    @Test
    void allSevenHttpRoutesUseCurrentSessionAndPersistOnlyOwnerScopedResults() throws Exception {
        http.perform(get("/api/v1/me/uploads")).andExpect(status().isUnauthorized());
        createHttp(OWNER, OTHER_CHANNEL, "wrong-channel", "handout.pdf", PDF.length)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("UPLOAD_PERMISSION_REQUIRED"));
        createHttp(OUTSIDER, SOURCE, "wrong-user", "handout.pdf", PDF.length).andExpect(status().isForbidden());
        assertThat(count("SELECT COUNT(*) FROM upload_sessions")).isZero();
        var id = uploadId(createHttp(OWNER, SOURCE, "http-key", "handout.pdf", PDF.length)
                .andExpect(status().isCreated()).andExpect(jsonPath("$.session.state").value("INITIATED")));
        createHttp(OWNER, SOURCE, "http-key", "handout.pdf", PDF.length)
                .andExpect(status().isOk()).andExpect(jsonPath("$.session.uploadId").value(id.toString()));
        createHttp(OWNER, SOURCE, "http-key", "changed.pdf", PDF.length)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        http.perform(get(ROOT + id).header("Authorization", bearer(ADMIN))).andExpect(status().isNotFound());
        http.perform(post(ROOT + id + "/parts/1/authorization").header("Authorization", bearer(MEMBER)))
                .andExpect(status().isNotFound());
        http.perform(post(ROOT + id + "/complete").header("Authorization", bearer(OUTSIDER)))
                .andExpect(status().isNotFound());
        http.perform(get("/api/v1/me/uploads").header("Authorization", bearer(OUTSIDER)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());

        uploads.reconcile();
        http.perform(post(ROOT + id + "/parts/1/authorization").header("Authorization", bearer(OWNER)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.headers.Content-Length[0]").value(Integer.toString(PDF.length)));
        put(id, 1, PDF);
        oldSnapshot(id);
        http.perform(post(ROOT + id + "/retry").header("Authorization", bearer(OWNER)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.confirmedParts[0].partNumber").value(1));
        http.perform(get(ROOT + id).header("Authorization", bearer(OWNER)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.session.fileId").isEmpty());
        http.perform(post(ROOT + id + "/complete").header("Authorization", bearer(OWNER)))
                .andExpect(status().isAccepted()).andExpect(header().string("Location", ROOT + id));
        assertThat(fileStatus(id)).isEqualTo("PROCESSING");
        uploads.reconcile();
        String file = row(id).fileId().toString();
        http.perform(get(ROOT + id).header("Authorization", bearer(OWNER)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.session.fileId").value(file));
        http.perform(post(ROOT + id + "/complete").header("Authorization", bearer(OWNER)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.session.fileId").value(file));
        http.perform(get("/api/v1/me/uploads").header("Authorization", bearer(OWNER)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].state").value("COMPLETED"));
        assertThat(outboxWorker.processNext()).isTrue();
        assertThat(outboxWorker.processNext()).isFalse();
        assertThat(count("""
                SELECT COUNT(*) FROM notifications WHERE user_id=? AND category='UPLOAD_UPDATES'
                  AND notification_type='UPLOAD_COMPLETED'
                  AND JSON_UNQUOTE(JSON_EXTRACT(payload,'$.targetId'))=?
                """, OWNER.userId(), file)).isOne();

        var cancelled = uploadId(createHttp(OWNER, SOURCE, "cancel-http", "handout.pdf", PDF.length)
                .andExpect(status().isCreated()));
        http.perform(post(ROOT + cancelled + "/cancel").header("Authorization", bearer(OWNER)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.session.cleanupPending").value(true));
        http.perform(post(ROOT + cancelled + "/cancel").header("Authorization", bearer(OWNER)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.session.state").value("CANCELLED"));
        assertThat(auditCount("UPLOAD_CANCELLED")).isOne();
        db.update("""
                UPDATE auth_sessions SET created_at=UTC_TIMESTAMP(6)-INTERVAL 2 MINUTE,
                    expires_at=UTC_TIMESTAMP(6)-INTERVAL 1 MINUTE WHERE id=2
                """);
        http.perform(get(ROOT + id).header("Authorization", bearer(OWNER))).andExpect(status().isUnauthorized());
        createHttp(MEMBER, SOURCE, "ordinary-member", "handout.pdf", PDF.length).andExpect(status().isCreated());
    }

    @Test
    void concurrentCreationPersistsOneIntentAndInitializesOneMultipartUpload() throws Exception {
        var results = race(() -> uploads.create(OWNER, SOURCE, request("parallel-key", "same.pdf", PDF.length)),
                () -> uploads.create(OWNER, SOURCE, request("parallel-key", "same.pdf", PDF.length)));
        assertThat(results).extracting(UploadService.Created::created).containsExactlyInAnyOrder(true, false);
        assertThat(results).extracting(value -> value.view().session().uploadId()).containsOnly(
                results.getFirst().view().session().uploadId());
        assertThat(count("SELECT COUNT(*) FROM upload_sessions")).isOne();
        assertThat(count("SELECT COUNT(*) FROM files")).isOne();
        assertThat(auditCount("UPLOAD_INITIATED")).isOne();
        race(() -> poll(uploads), () -> poll(restarted()));
        assertThat(storage.initiations.get()).isOne();
        assertThat(row(new BigInteger(results.getFirst().view().session().uploadId())).state()).isEqualTo(State.UPLOADING);
    }

    @Test
    void rebuiltServiceResumesOnlyAuthoritativeValidPartsAndPublishesTheRecoveredObject() {
        int partSize = UploadRules.PART_SIZE;
        byte[] first = new byte[partSize];
        byte[] mp4Header = {0, 0, 0, 24, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm', 0, 0, 0, 0,
                'i', 's', 'o', 'm', 'm', 'p', '4', '2'};
        System.arraycopy(mp4Header, 0, first, 0, mp4Header.length);
        byte[] last = {1, 2, 3};
        var request = UploadRules.validate("resume.mp4", "VIDEO", "video/mp4", partSize + last.length, "resume");
        var id = new BigInteger(uploads.create(OWNER, SOURCE, request).view().session().uploadId());
        uploads.reconcile();
        assertThat(uploads.authorize(OWNER, id, 1).headers().get("Content-Length"))
                .containsExactly(Integer.toString(partSize));
        put(id, 1, first);
        put(id, 2, new byte[]{1});
        oldSnapshot(id);
        var rebuilt = restarted();
        assertThat(rebuilt.get(OWNER, id).confirmedParts()).extracting(p -> p.partNumber()).containsExactly(1);
        assertThat(count("SELECT COUNT(*) FROM upload_parts WHERE upload_session_id=?", id)).isOne();
        assertThat(store.confirmed(id)).extracting(p -> p.sizeBytes()).containsExactly((long) partSize);
        assertThat(rebuilt.complete(OWNER, id).session().state()).isEqualTo(State.VERIFYING);
        rebuilt.reconcile();
        assertThat(row(id).state()).isEqualTo(State.UPLOADING);
        assertThat(row(id).reason()).isEqualTo(Reason.PARTS_INCOMPLETE);
        assertThat(fileStatus(id)).isEqualTo("PENDING");
        assertThat(storage.completions.get()).isZero();
        assertThat(rebuilt.authorize(OWNER, id, 2).headers().get("Content-Length")).containsExactly("3");
        put(id, 2, last);
        assertThat(rebuilt.retry(OWNER, id).session().uploadId()).isEqualTo(id.toString());
        rebuilt.complete(OWNER, id);
        restarted().reconcile();
        assertThat(row(id).state()).isEqualTo(State.COMPLETED);
        assertThat(store.confirmed(id)).extracting(p -> p.sizeBytes()).containsExactly((long) partSize, 3L);
        assertThat(fileStatus(id)).isEqualTo("ACTIVE");
        assertThat(storage.completions.get()).isOne();
    }

    @Test
    void expiredAndProviderAbortedUploadsRequireANewSession() {
        var expired = create(OWNER, SOURCE, "expired", "handout.pdf", PDF.length);
        var lost = create(OWNER, SOURCE, "lost", "handout.pdf", PDF.length);
        uploads.reconcile();
        db.update("UPDATE upload_sessions SET expires_at=UTC_TIMESTAMP(6)-INTERVAL 1 SECOND WHERE id=?", expired);
        assertUploadFailure(() -> uploads.authorize(OWNER, expired, 1), UploadService.Failure.UPLOAD_EXPIRED);
        var remote = row(lost);
        storage.abort(remote.objectKey(), remote.multipartId());
        oldSnapshot(lost);
        assertThat(uploads.retry(OWNER, lost).session().newSessionRequired()).isTrue();
        assertThat(row(lost).reason()).isEqualTo(Reason.REMOTE_UPLOAD_LOST);
        uploads.reconcile();
        assertThat(row(expired).reason()).isEqualTo(Reason.EXPIRED);
        assertThat(uploads.get(OWNER, expired).session().newSessionRequired()).isTrue();
        assertThat(fileStatus(lost)).isEqualTo("DELETED");
        assertThat(count("SELECT COUNT(*) FROM files WHERE status='ACTIVE'")).isZero();
    }

    @ParameterizedTest
    @EnumSource(value = UploadTestFixtures.Scanner.Mode.class, names = {"REJECTED", "UNAVAILABLE", "INCOMPLETE"})
    void scannerRejectionUnavailabilityOrIncompleteReadKeepsTheFilePrivate(UploadTestFixtures.Scanner.Mode mode) {
        var id = ready("scanner-" + mode, "scan.pdf");
        scanner.mode = mode;
        uploads.complete(OWNER, id);
        uploads.reconcile();
        assertThat(fileStatus(id)).isEqualTo("PROCESSING");
        assertThat(row(id).summary().fileId()).isNull();
        assertThat(auditCount("FILE_PUBLISHED")).isZero();
        var upload = row(id);
        if (mode == UploadTestFixtures.Scanner.Mode.REJECTED) {
            assertThat(upload.state()).isEqualTo(State.FAILED);
            assertThat(upload.reason()).isEqualTo(Reason.CONTENT_REJECTED);
            String key = upload.objectKey();
            uploads.reconcile();
            assertThat(fileStatus(id)).isEqualTo("DELETED");
            assertThat(storage.inspect(key)).isEmpty();
        } else {
            assertThat(upload.state()).isEqualTo(State.VERIFYING);
            assertThat(upload.reason()).isEqualTo(Reason.VERIFICATION_UNAVAILABLE);
            assertThat(upload.dueAt()).isNotNull();
        }
    }

    @Test
    void authoritativeFinalSizeMismatchPreventsPublication() {
        var id = ready("wrong-final", "size.pdf");
        storage.wrongFinalSize.set(true);
        uploads.complete(OWNER, id);
        uploads.reconcile();
        assertThat(row(id).reason()).isEqualTo(Reason.OBJECT_MISMATCH);
        assertThat(row(id).state()).isEqualTo(State.FAILED);
        assertThat(fileStatus(id)).isEqualTo("PROCESSING");
        assertThat(auditCount("FILE_PUBLISHED")).isZero();
    }

    @Test
    void competingCompletionReturnsOneFilePerUploadAndNumbersDuplicateNames() throws Exception {
        var first = ready("complete-a", "Lecture.pdf");
        var results = race(() -> uploads.complete(OWNER, first).session().state(),
                () -> uploads.complete(OWNER, first).session().state());
        assertThat(results).containsOnly(State.VERIFYING);
        race(() -> poll(uploads), () -> poll(restarted()));
        assertThat(storage.completions.get()).isOne();
        assertThat(auditCount("FILE_PUBLISHED")).isOne();
        assertThat(count("SELECT COUNT(*) FROM files")).isOne();
        var stableFile = row(first).fileId().toString();
        assertThat(uploads.complete(OWNER, first).session().fileId()).isEqualTo(stableFile);
        var second = ready("complete-b", "lecture.pdf");
        uploads.complete(OWNER, second);
        uploads.reconcile();
        assertThat(db.queryForList("SELECT filename FROM files WHERE status='ACTIVE' ORDER BY id", String.class))
                .containsExactly("Lecture.pdf", "lecture (1).pdf");
        assertThat(count("SELECT COUNT(DISTINCT storage_key) FROM files WHERE status='ACTIVE'")).isEqualTo(2);
        assertThat(uploads.create(OWNER, SOURCE, request("complete-b", "lecture.pdf", PDF.length)).created()).isFalse();
        assertThat(noticeCount("UPLOAD_COMPLETED")).isEqualTo(2);
    }

    @Test
    void completionAndCancellationRaceHasOneAuthoritativeWinner() throws Exception {
        var id = ready("terminal-race", "race.pdf");
        var outcomes = race(() -> outcome(() -> uploads.complete(OWNER, id).session().state().name()),
                () -> outcome(() -> uploads.cancel(OWNER, id).session().state().name()));
        assertThat(outcomes).contains("INVALID_UPLOAD_STATE");
        uploads.reconcile();
        if (outcomes.getFirst().equals("VERIFYING")) {
            assertThat(row(id).state()).isEqualTo(State.COMPLETED);
            assertThat(auditCount("UPLOAD_CANCELLED")).isZero();
            assertThat(fileStatus(id)).isEqualTo("ACTIVE");
        } else {
            assertThat(outcomes.getLast()).isEqualTo("CANCELLED");
            assertThat(row(id).state()).isEqualTo(State.CANCELLED);
            assertThat(auditCount("UPLOAD_CANCELLED")).isOne();
            assertThat(fileStatus(id)).isEqualTo("DELETED");
            assertThat(storage.completions.get()).isZero();
        }
        assertThat(auditCount("FILE_PUBLISHED") + auditCount("UPLOAD_CANCELLED")).isOne();
    }

    @Test
    void transientAndAmbiguousStorageFailuresRetainStateAndRetryAgainstTheSameObject() {
        var id = ready("provider-retry", "recover.pdf");
        uploads.complete(OWNER, id);
        storage.failComplete.set(true);
        uploads.reconcile();
        assertThat(row(id).state()).isEqualTo(State.VERIFYING);
        assertThat(row(id).reason()).isEqualTo(Reason.STORAGE_UNAVAILABLE);
        assertThat(row(id).attempts()).isOne();
        assertThat(store.confirmed(id)).hasSize(1);
        storage.loseCompletionResponse.set(true);
        due(id);
        uploads.reconcile();
        assertThat(row(id).reason()).isEqualTo(Reason.STORAGE_UNAVAILABLE);
        assertThat(storage.inspect(row(id).objectKey())).isPresent();
        assertThat(fileStatus(id)).isEqualTo("PROCESSING");
        due(id);
        restarted().reconcile();
        assertThat(row(id).state()).isEqualTo(State.COMPLETED);
        assertThat(storage.completions.get()).isOne();
        assertThat(noticeCount("UPLOAD_COMPLETED")).isOne();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void realPublicationTransactionRollsBackOnAuditOrOutboxFailureAndRecovers(boolean auditFails) {
        var id = ready("rollback-" + auditFails, "transaction.pdf");
        uploads.complete(OWNER, id);
        var unavailable = new DataAccessResourceFailureException("Isolated rollback injection");
        AuditWriter auditTarget = AopTestUtils.getUltimateTargetObject(audit);
        NotificationOutbox outboxTarget = AopTestUtils.getUltimateTargetObject(notices);
        var fileId = row(id).fileId();
        if (auditFails) {
            doAnswer(call -> {
                call.callRealMethod();
                throw unavailable;
            }).when(auditTarget).record(eq(OWNER.userId()), eq(AuditWriter.Action.FILE_PUBLISHED),
                    eq(fileId), any());
        } else {
            doAnswer(call -> {
                call.callRealMethod();
                throw unavailable;
            }).when(outboxTarget).enqueue(any(), eq(new NotificationOutbox.Notice(
                    NotificationOutbox.Kind.UPLOAD_COMPLETED, OWNER.userId(), fileId)));
        }
        uploads.reconcile();
        assertThat(storage.inspect(row(id).objectKey())).isPresent();
        assertThat(storage.completions.get()).isOne();
        assertThat(fileStatus(id)).isEqualTo("PROCESSING");
        assertThat(row(id).state()).isEqualTo(State.VERIFYING);
        assertThat(row(id).reason()).isEqualTo(Reason.VERIFICATION_UNAVAILABLE);
        assertThat(auditCount("UPLOAD_COMPLETED")).isZero();
        assertThat(auditCount("FILE_PUBLISHED")).isZero();
        assertThat(noticeCount("UPLOAD_COMPLETED")).isZero();
        reset(auditTarget, outboxTarget);
        due(id);
        restarted().reconcile();
        assertThat(row(id).state()).isEqualTo(State.COMPLETED);
        assertThat(fileStatus(id)).isEqualTo("ACTIVE");
        assertThat(storage.completions.get()).isOne();
        assertThat(auditCount("UPLOAD_COMPLETED")).isOne();
        assertThat(auditCount("FILE_PUBLISHED")).isOne();
        assertThat(noticeCount("UPLOAD_COMPLETED")).isOne();
    }

    @Test
    void creationAuditFailureRollsBackBothFileAndUploadBeforeRemoteWork() {
        AuditWriter auditTarget = AopTestUtils.getUltimateTargetObject(audit);
        doAnswer(call -> {
            call.callRealMethod();
            throw new DataAccessResourceFailureException("Isolated creation error");
        }).when(auditTarget)
                .record(eq(OWNER.userId()), eq(AuditWriter.Action.UPLOAD_INITIATED), any(), any());
        assertThatThrownBy(() -> create(OWNER, SOURCE, "no-audit", "untouched.pdf", PDF.length))
                .isInstanceOf(DataAccessResourceFailureException.class);
        assertThat(count("SELECT COUNT(*) FROM upload_sessions")).isZero();
        assertThat(count("SELECT COUNT(*) FROM files")).isZero();
        assertThat(auditCount("UPLOAD_INITIATED")).isZero();
        uploads.reconcile();
        assertThat(storage.initiations.get()).isZero();
    }

    @Test
    void membershipDepartureDuringScanPreventsPublicationAndQueuesSystemCleanup() throws Exception {
        var id = ready("departure", "departure.pdf");
        uploads.complete(OWNER, id);
        duringScan(() -> {
            channels.leave(OWNER, SOURCE, BigInteger.ZERO, MEMBER.userId());
            assertThat(fileStatus(id)).isEqualTo("PROCESSING");
            assertUploadFailure(() -> uploads.complete(OWNER, id), UploadService.Failure.UPLOAD_PERMISSION_REQUIRED);
        });
        assertThat(row(id).state()).isEqualTo(State.FAILED);
        assertThat(row(id).reason()).isEqualTo(Reason.UPLOAD_PERMISSION_LOST);
        assertThat(systemEvents(id, "UPLOAD_FAILED")).isOne();
        uploads.reconcile();
        assertThat(fileStatus(id)).isEqualTo("DELETED");
        assertThat(systemEvents(id, "UPLOAD_CLEANUP_CONFIRMED")).isOne();
        assertThat(noticeCount("UPLOAD_FAILED")).isOne();
    }

    @Test
    void staffPromotionDuringScanRequiresMembershipExitBeforeTheCurrentRoleCanPublish() throws Exception {
        var id = ready("promotion", "promotion.pdf");
        uploads.complete(OWNER, id);
        duringScan(() -> {
            assertThatThrownBy(() -> roles.change(ADMIN, OWNER.userId(), Role.MANAGEMENT, BigInteger.ZERO))
                    .isInstanceOfSatisfying(RoleManagementService.Rejected.class, failure ->
                            assertThat(failure.failure()).isEqualTo(RoleManagementService.Failure.MEMBERSHIP_EXIT_REQUIRED));
            channels.leave(OWNER, SOURCE, BigInteger.ZERO, MEMBER.userId());
            assertThat(roles.change(ADMIN, OWNER.userId(), Role.MANAGEMENT, BigInteger.ZERO).changed()).isTrue();
            assertThat(count("SELECT COUNT(*) FROM channel_memberships WHERE user_id=?", OWNER.userId())).isZero();
        });
        assertThat(row(id).state()).isEqualTo(State.COMPLETED);
        assertThat(fileStatus(id)).isEqualTo("ACTIVE");
    }

    @Test
    void channelDeletionWaitsForRemoteAbsenceWhileCompetingWorkersFenceCleanup() throws Exception {
        var id = create(ADMIN, EMPTY, "guard", "guard.pdf", PDF.length);
        uploads.reconcile();
        String key = row(id).objectKey();
        expectChannelFileBlock();
        uploads.cancel(ADMIN, id);
        storage.failAbort.set(true);
        uploads.reconcile();
        assertThat(row(id).cleanupPending()).isTrue();
        assertThat(storage.multipartUploads(key)).hasSize(1);
        expectChannelFileBlock();

        due(id);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.concurrent.Future<?> cleanup;
            try (var gate = new UploadTestFixtures.Gate()) {
                storage.abortGate = gate;
                cleanup = pool.submit(uploads::reconcile);
                gate.awaitEntry();
                assertThat(pool.submit(restarted()::reconcile).get(10, TimeUnit.SECONDS)).isNull();
                expectChannelFileBlock();
                assertThat(row(id).cleanupPending()).isTrue();
                assertThat(storage.aborts.get()).isEqualTo(2);
            }
            cleanup.get(12, TimeUnit.SECONDS);
        }
        assertThat(storage.multipartUploads(key)).isEmpty();
        assertThat(storage.inspect(key)).isEmpty();
        assertThat(row(id).cleanupPending()).isFalse();
        assertThat(row(id).liveChannelId()).isNull();
        assertThat(row(id).channelId()).isEqualTo(EMPTY);
        assertThat(fileStatus(id)).isEqualTo("DELETED");
        assertThat(systemEvents(id, "UPLOAD_CLEANUP_CONFIRMED")).isOne();
        channels.delete(ADMIN, EMPTY, BigInteger.ZERO, 0);
        assertThat(count("SELECT COUNT(*) FROM channels WHERE id=?", EMPTY)).isZero();
        var replay = uploads.create(ADMIN, EMPTY, request("guard", "guard.pdf", PDF.length));
        assertThat(replay.created()).isFalse();
        assertThat(replay.view().session().uploadId()).isEqualTo(id.toString());
    }

    @Test
    void channelDeletionRacingInitializationHasOneAuthoritativeWinner() throws Exception {
        var results = race(() -> outcome(() -> {
            create(ADMIN, EMPTY, "delete-race", "guard.pdf", PDF.length);
            return "CREATED";
        }), () -> {
            try {
                channels.delete(ADMIN, EMPTY, BigInteger.ZERO, 0);
                return "DELETED";
            } catch (ChannelService.Rejected rejected) {
                return rejected.failure().name();
            }
        });
        if (results.getFirst().equals("CREATED")) {
            assertThat(results.getLast()).isEqualTo("CHANNEL_HAS_FILE_REFERENCES");
            assertThat(count("SELECT COUNT(*) FROM files WHERE channel_id=?", EMPTY)).isOne();
        } else {
            assertThat(results).containsExactly("CHANNEL_NOT_FOUND", "DELETED");
            assertThat(count("SELECT COUNT(*) FROM files WHERE channel_id=?", EMPTY)).isZero();
        }
    }

    @Test
    void failedPartListingAndSigningConsumeTheirCooldownsAcrossServiceInstances() throws Exception {
        var id = ready("cooldown", "cooldown.pdf");
        oldSnapshot(id);
        storage.failList.set(true);
        http.perform(get(ROOT + id).header("Authorization", bearer(OWNER))).andExpect(status().isServiceUnavailable());
        assertThat(row(id).updatedAt()).isAfter(store.now().minusSeconds(2));
        assertThat(restarted().get(OWNER, id).confirmedParts()).isEmpty();
        assertThat(storage.listings.get()).isOne();
        oldSnapshot(id);
        assertThat(restarted().get(OWNER, id).confirmedParts()).hasSize(1);

        storage.failSignature.set(true);
        http.perform(post(ROOT + id + "/parts/1/authorization").header("Authorization", bearer(OWNER)))
                .andExpect(status().isServiceUnavailable());
        assertThat(row(id).dueAt()).isAfter(store.now());
        assertUploadFailure(() -> restarted().authorize(OWNER, id, 1), UploadService.Failure.UPLOAD_SERVICE_UNAVAILABLE);
        assertThat(storage.signatures.get()).isOne();
        due(id);
        assertThat(restarted().authorize(OWNER, id, 1).headers()).containsKey("Content-Length");
        assertThat(storage.signatures.get()).isEqualTo(2);
        assertThat(row(id).dueAt()).isNull();
    }

    @Test
    void revokedCompletionSessionPausesUntilTheOwnerReauthenticates() {
        var id = ready("renew-session", "session.pdf");
        uploads.complete(OWNER, id);
        db.update("UPDATE auth_sessions SET revoked_at=UTC_TIMESTAMP(6) WHERE id=2");
        uploads.reconcile();
        assertThat(row(id).state()).isEqualTo(State.VERIFYING);
        assertThat(row(id).reason()).isEqualTo(Reason.AUTHORIZATION_REQUIRED);
        assertThat(row(id).dueAt()).isNull();
        assertThat(storage.completions.get()).isZero();
        db.update("""
                INSERT INTO auth_sessions (id,user_id,device_id,refresh_token_hash,created_at,expires_at)
                VALUES (102,2,2,SHA2('fixture-replacement',256),UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)+INTERVAL 1 DAY)
                """);
        var renewed = new AccessSession(OWNER.userId(), BigInteger.valueOf(102));
        restarted().retry(renewed, id);
        assertThat(row(id).completionSessionId()).isEqualTo(renewed.sessionId());
        uploads.reconcile();
        assertThat(row(id).state()).isEqualTo(State.COMPLETED);
    }

    @Test
    void b7DiscoveryAndGrantsRequireCurrentFullSessionAndB6Publication() throws Exception {
        var first = published(OWNER, SOURCE, "library-a", "Alpha.pdf");
        var second = published(MEMBER, SOURCE, "library-b", "beta.pdf");
        var pending = ready("library-pending", "incomplete.pdf");
        var file = first.fileId();
        var route = "/api/v1/channels/11/files";
        http.perform(get(route)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.items").doesNotHaveJsonPath());
        api(OUTSIDER, get(route)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.items").doesNotHaveJsonPath());
        api(OWNER, get("/api/v1/channels/999/files")).andExpect(status().isNotFound());
        api(MEMBER, get(route).param("sort", "NAME").param("category", "PDF"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].uploaderId").value("2"))
                .andExpect(jsonPath("$.items[0].uploaderDisplayName").value("User 2 Fixture"))
                .andExpect(jsonPath("$.items[1].uploaderId").value("3"))
                .andExpect(jsonPath("$.items[1].uploaderDisplayName").value("User 3 Fixture"));
        api(MEMBER, get(route).param("sort", "NAME").param("category", "PDF").param("limit", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].filename").value("Alpha.pdf"))
                .andExpect(jsonPath("$.items[0].uploaderId").value("2"))
                .andExpect(jsonPath("$.items[0].uploaderDisplayName").value("User 2 Fixture"))
                .andExpect(jsonPath("$.items[0].storageKey").doesNotExist())
                .andExpect(jsonPath("$.nextCursor").value(file.toString()));
        api(MEMBER, get(route).param("sort", "NAME").param("category", "PDF")
                .param("cursor", file.toString()).param("limit", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].fileId").value(second.fileId().toString()))
                .andExpect(jsonPath("$.items[0].uploaderDisplayName").value("User 3 Fixture"))
                .andExpect(jsonPath("$.nextCursor").isEmpty());
        api(OWNER, get(route).param("q", "LPH").param("sort", "SIZE"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1));
        api(OWNER, get(route).param("q", "%")).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        api(OWNER, get(route).param("limit", "101")).andExpect(status().isBadRequest());
        api(OWNER, get(filePath(row(pending).fileId()))).andExpect(status().isNotFound());
        api(OWNER, post(filePath(row(pending).fileId()) + "/view-grants")).andExpect(status().isNotFound());
        api(OUTSIDER, get(filePath(file))).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.uploaderId").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.uploaderDisplayName").doesNotHaveJsonPath());
        api(MEMBER, get(filePath(file))).andExpect(status().isOk())
                .andExpect(jsonPath("$.fileId").value(file.toString()))
                .andExpect(jsonPath("$.uploaderId").value("2"))
                .andExpect(jsonPath("$.uploaderDisplayName").value("User 2 Fixture"))
                .andExpect(jsonPath("$.publishedAt").isString())
                .andExpect(jsonPath("$.storageKey").doesNotExist());
        api(MEMBER, post(filePath(file) + "/view-grants")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.url").value("https://reads.fixture.invalid/inline"))
                .andExpect(jsonPath("$.headers.If-Match[0]").value("fixture-object-etag"));
        api(OWNER, post(filePath(file) + "/download-grants")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.url").value("https://reads.fixture.invalid/attachment"));
        api(MEMBER, get(filePath(file) + "/preview")).andExpect(status().isOk())
                .andExpect(jsonPath("$.availability").value("PDF_ORIGINAL"));

        var flow = tokens.newFlowTokenId();
        db.update("""
                INSERT INTO provider_auth_challenges
                (id,provider,purpose,challenge_id_digest,nonce_digest,created_at,expires_at,consumed_at)
                VALUES (51,'GOOGLE','SIGN_IN',UNHEX(SHA2('challenge',256)),UNHEX(SHA2('nonce',256)),
                        UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)+INTERVAL 5 MINUTE,UTC_TIMESTAMP(6))
                """);
        db.update("""
                INSERT INTO auth_flows (id,user_id,source_challenge_id,flow_jti_digest,created_at,expires_at)
                VALUES (51,3,51,?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)+INTERVAL 15 MINUTE)
                """, flow.digest());
        http.perform(post(filePath(file) + "/view-grants").header("Authorization",
                        "Bearer " + tokens.issueFlow(MEMBER.userId(), BigInteger.valueOf(51), flow)))
                .andExpect(status().isForbidden());
        String revoked = bearer(MEMBER);
        db.update("UPDATE auth_sessions SET revoked_at=UTC_TIMESTAMP(6) WHERE id=3");
        http.perform(get(filePath(file)).header("Authorization", revoked)).andExpect(status().isUnauthorized());
    }

    @Test
    void b12dOmitsUnavailableUploaderDisplayNameWithoutDroppingTheFileOrUploaderId() throws Exception {
        var file = published(OWNER, SOURCE, "unnamed-uploader", "notes.pdf");
        db.update("UPDATE users SET first_name=NULL WHERE id=2");
        api(MEMBER, get(filePath(file.fileId()))).andExpect(status().isOk())
                .andExpect(jsonPath("$.uploaderId").value("2"))
                .andExpect(jsonPath("$.uploaderDisplayName").doesNotHaveJsonPath());

        db.update("UPDATE users SET first_name='User 2',last_name=? WHERE id=2", " \t ");
        api(MEMBER, get("/api/v1/channels/11/files")).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].uploaderId").value("2"))
                .andExpect(jsonPath("$.items[0].uploaderDisplayName").doesNotHaveJsonPath());
    }

    @Test
    void b7RenameMoveTrashAndRestoreKeepFileUploaderAndObjectIdentity() throws Exception {
        var first = published(OWNER, SOURCE, "manage-one", "notes.pdf");
        published(OUTSIDER, OTHER_CHANNEL, "manage-two", "renamed.pdf");
        var target = filePath(first.fileId());
        api(MEMBER, patch(target + "/name"), "{\"filename\":\"other.pdf\"}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.uploaderDisplayName").doesNotHaveJsonPath());
        api(OWNER, patch(target + "/name"), "{\"filename\":\"renamed.ppt\"}").andExpect(status().isBadRequest());
        api(OWNER, patch(target + "/name"), "{\"filename\":\"renamed.pdf\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.uploaderDisplayName").value("User 2 Fixture"));
        api(OWNER, post(target + "/move"), "{\"destinationChannelId\":\"12\"}").andExpect(status().isForbidden());
        api(ADMIN, post(target + "/move"), "{\"destinationChannelId\":\"999\"}").andExpect(status().isNotFound());
        api(ADMIN, post(target + "/move"), "{\"destinationChannelId\":\"12\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.filename").value("renamed (1).pdf"))
                .andExpect(jsonPath("$.uploaderId").value("2")).andExpect(jsonPath("$.channelId").value("12"))
                .andExpect(jsonPath("$.uploaderDisplayName").value("User 2 Fixture"));
        api(OWNER, get(target)).andExpect(status().isNotFound());
        api(OUTSIDER, get(target)).andExpect(status().isOk());
        api(OWNER, get(ROOT + first.id())).andExpect(status().isOk())
                .andExpect(jsonPath("$.session.uploadId").value(first.id().toString()))
                .andExpect(jsonPath("$.session.fileId").value(first.fileId().toString()))
                .andExpect(jsonPath("$.session.filename").isEmpty());
        api(OUTSIDER, post(target + "/trash")).andExpect(status().isForbidden()); // A channel owner is not a file owner.
        api(ADMIN, post(target + "/trash")).andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("TRASHED")).andExpect(jsonPath("$.trashExpiresAt").isString())
                .andExpect(jsonPath("$.uploaderDisplayName").value("User 2 Fixture"));
        api(ADMIN, post(target + "/trash")).andExpect(status().isOk())
                .andExpect(jsonPath("$.uploaderDisplayName").value("User 2 Fixture"));
        api(ADMIN, get(target)).andExpect(status().isNotFound());
        api(ADMIN, post(target + "/download-grants")).andExpect(status().isNotFound());
        api(OWNER, get("/api/v1/channels/12/trash")).andExpect(status().isForbidden());
        api(OUTSIDER, get("/api/v1/channels/12/trash")).andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
        api(ADMIN, get("/api/v1/channels/12/trash")).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].fileId").value(first.fileId().toString()))
                .andExpect(jsonPath("$.items[0].uploaderId").value("2"))
                .andExpect(jsonPath("$.items[0].uploaderDisplayName").value("User 2 Fixture"));
        assertThat(storage.deletions.get()).isZero();
        published(OUTSIDER, OTHER_CHANNEL, "manage-three", "renamed (1).pdf");
        api(OWNER, post(target + "/restore")).andExpect(status().isNotFound());
        api(ADMIN, post(target + "/restore")).andExpect(status().isOk())
                .andExpect(jsonPath("$.filename").value("renamed (1) (1).pdf"))
                .andExpect(jsonPath("$.channelId").value("12")).andExpect(jsonPath("$.uploaderId").value("2"))
                .andExpect(jsonPath("$.uploaderDisplayName").value("User 2 Fixture"));
        assertThat(row(first.id()).objectKey()).isEqualTo(first.objectKey());
        assertThat(row(first.id()).channelId()).isEqualTo(SOURCE);
        for (String event : List.of("FILE_RENAMED", "FILE_MOVED", "FILE_TRASHED", "FILE_RESTORED")) {
            assertThat(auditCount(event)).isOne();
            assertThat(noticeCount(event)).isOne();
        }
    }

    @Test
    void b8FileNoticesReachTheOriginalUploaderWithoutGrantingAccessToMovedFiles() throws Exception {
        var upload = published(OWNER, SOURCE, "file-notification", "private-notes.pdf");
        var route = filePath(upload.fileId());
        api(OWNER, patch(route + "/name"), "{\"filename\":\"private-renamed.pdf\"}").andExpect(status().isOk());
        api(ADMIN, post(route + "/move"), "{\"destinationChannelId\":\"12\"}").andExpect(status().isOk());
        for (int i = 0; i < 3; i++) assertThat(outboxWorker.processNext()).isTrue();
        assertThat(outboxWorker.processNext()).isFalse();
        var inbox = "/api/v1/me/notifications";
        var response = api(OWNER, get(inbox)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[0].eventType").value("FILE_MOVED"))
                .andExpect(jsonPath("$.items[0].destination.type").value("FILE"))
                .andExpect(jsonPath("$.items[0].destination.id").value(upload.fileId().toString()))
                .andReturn().getResponse().getContentAsString();
        assertThat(response).doesNotContain("private-notes.pdf", "private-renamed.pdf", "fixture.invalid", "channelId");
        api(OWNER, get(route)).andExpect(status().isNotFound());
        api(OWNER, post(route + "/view-grants")).andExpect(status().isNotFound());
        api(ADMIN, post(route + "/trash")).andExpect(status().isOk());
        api(ADMIN, post(route + "/restore")).andExpect(status().isOk());
        api(ADMIN, delete(route)).andExpect(status().isAccepted());
        deletion.reconcile();
        for (int i = 0; i < 3; i++) assertThat(outboxWorker.processNext()).isTrue();
        assertThat(outboxWorker.processNext()).isFalse();
        api(ADMIN, get(inbox)).andExpect(jsonPath("$.items").isEmpty());
        api(OWNER, get(inbox)).andExpect(jsonPath("$.items.length()").value(6))
                .andExpect(jsonPath("$.items[0].eventType").value("FILE_DELETION_CONFIRMED"))
                .andExpect(jsonPath("$.items[1].eventType").value("FILE_RESTORED"))
                .andExpect(jsonPath("$.items[2].eventType").value("FILE_TRASHED"));
        var failed = ready("file-notification-scan", "blocked.pdf");
        uploads.complete(OWNER, failed);
        scanner.mode = UploadTestFixtures.Scanner.Mode.REJECTED;
        uploads.reconcile();
        assertThat(row(failed).state()).isEqualTo(State.FAILED);
        assertThat(outboxWorker.processNext()).isTrue();
        api(OWNER, get(inbox)).andExpect(jsonPath("$.items[0].eventType").value("UPLOAD_FAILED"))
                .andExpect(jsonPath("$.items[0].category").value("FILE_ACTIVITIES"))
                .andExpect(jsonPath("$.items[0].destination.id").value(failed.toString()));
    }

    @Test
    void b7VideoProgressIsPerUserValidatedAndSurvivesRename() throws Exception {
        byte[] mp4 = HexFormat.of().parseHex("000000106674797069736F6D00000000");
        var video = published(OWNER, SOURCE, UploadRules.validate("clip.mp4", "VIDEO", "video/mp4", mp4.length,
                "video-progress"), mp4);
        var route = filePath(video.fileId()) + "/video-progress";
        db.update("UPDATE files SET duration_ms=1000 WHERE id=?", video.fileId());
        api(OWNER, get(route)).andExpect(status().isOk()).andExpect(jsonPath("$.positionMs").value(0));
        api(OWNER, MockMvcRequestBuilders.put(route), "{\"positionMs\":350,\"completed\":false}").andExpect(status().isOk());
        api(MEMBER, get(route)).andExpect(status().isOk()).andExpect(jsonPath("$.positionMs").value(0));
        api(MEMBER, MockMvcRequestBuilders.put(route), "{\"positionMs\":236,\"completed\":false,\"userId\":\"2\"}")
                .andExpect(status().isBadRequest());
        api(MEMBER, MockMvcRequestBuilders.put(route), "{\"positionMs\":-1,\"completed\":false}")
                .andExpect(status().isBadRequest());
        api(MEMBER, MockMvcRequestBuilders.put(route), "{\"positionMs\":1001,\"completed\":false}")
                .andExpect(status().isBadRequest());
        api(OUTSIDER, MockMvcRequestBuilders.put(route), "{\"positionMs\":100,\"completed\":false}")
                .andExpect(status().isNotFound());
        files.rename(OWNER, video.fileId(), "lecture.mp4");
        api(OWNER, get(route)).andExpect(status().isOk()).andExpect(jsonPath("$.positionMs").value(350));
        api(OWNER, MockMvcRequestBuilders.put(route), "{\"positionMs\":999,\"completed\":true}").andExpect(status().isOk())
                .andExpect(jsonPath("$.positionMs").value(0)).andExpect(jsonPath("$.completed").value(true));
        api(OWNER, get(route)).andExpect(status().isOk()).andExpect(jsonPath("$.positionMs").value(0))
                .andExpect(jsonPath("$.completed").value(true));
        var pdf = published(OWNER, SOURCE, "progress-pdf", "text.pdf");
        api(OWNER, get(filePath(pdf.fileId()) + "/video-progress")).andExpect(status().isBadRequest());
        files.delete(OWNER, video.fileId());
        deletion.reconcile();
        assertThat(count("SELECT COUNT(*) FROM video_progress WHERE file_id=?", video.fileId())).isZero();
    }

    @Test
    void b7PresentationAdvertisesFallbackAndAuthorizesOriginalDownload() throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (String entry : List.of("[Content_Types].xml", "ppt/presentation.xml")) {
                zip.putNextEntry(new ZipEntry(entry));
                zip.write("<fixture/>".getBytes(StandardCharsets.US_ASCII));
                zip.closeEntry();
            }
        }
        byte[] slides = bytes.toByteArray();
        var presentation = published(OWNER, SOURCE, UploadRules.validate("slides.pptx", "PRESENTATION",
                UploadRules.Format.PPTX.mimeType(), slides.length, "pptx-fallback"), slides);
        api(MEMBER, get(filePath(presentation.fileId()) + "/preview")).andExpect(status().isOk())
                .andExpect(jsonPath("$.availability").value("PRESENTATION_FALLBACK"));
        api(MEMBER, post(filePath(presentation.fileId()) + "/download-grants")).andExpect(status().isOk());
    }

    @Test
    void b7StaffMatrixUsesCurrentRoleAndStudentsLoseAccessAfterRemovalSwitchAndDeparture() throws Exception {
        var first = published(MEMBER, SOURCE, "role-matrix", "mine.pdf");
        var second = published(OUTSIDER, OTHER_CHANNEL, "role-matrix-second", "theirs.pdf");
        var third = published(ADMIN, EMPTY, "role-matrix-third", "staff.pdf");
        channels.removeMember(OWNER, SOURCE, BigInteger.ZERO, MEMBER.userId());
        api(MEMBER, get(filePath(first.fileId()))).andExpect(status().isNotFound());
        db.update("UPDATE users SET role='SUB_MANAGEMENT' WHERE id=3");
        api(MEMBER, get(filePath(third.fileId()))).andExpect(status().isOk());
        api(MEMBER, post(filePath(first.fileId()) + "/trash")).andExpect(status().isOk());
        api(MEMBER, post(filePath(second.fileId()) + "/trash")).andExpect(status().isForbidden());
        api(MEMBER, delete(filePath(second.fileId()))).andExpect(status().isForbidden());
        api(MEMBER, post(filePath(first.fileId()) + "/restore")).andExpect(status().isOk());
        api(MEMBER, post(filePath(first.fileId()) + "/move"), "{\"destinationChannelId\":\"13\"}")
                .andExpect(status().isForbidden());
        db.update("UPDATE users SET role='MANAGEMENT' WHERE id=3");
        api(MEMBER, post(filePath(first.fileId()) + "/move"), "{\"destinationChannelId\":\"13\"}")
                .andExpect(status().isOk());
        api(MEMBER, patch(filePath(third.fileId()) + "/name"), "{\"filename\":\"managed.pdf\"}")
                .andExpect(status().isOk());
        var next = published(OWNER, SOURCE, "departed", "departure.pdf");
        files.trash(OWNER, next.fileId());
        var switchRequest = channels.submit(OWNER, OTHER_CHANNEL, ChannelService.RequestType.SWITCH, false, null);
        channels.decide(OUTSIDER, OTHER_CHANNEL, switchRequest.request().id(), true);
        api(OWNER, get("/api/v1/channels/11/files")).andExpect(status().isForbidden());
        api(OWNER, post(filePath(next.fileId()) + "/restore")).andExpect(status().isNotFound());
        api(OWNER, get(filePath(second.fileId()))).andExpect(status().isOk());
        channels.leave(OWNER, OTHER_CHANNEL, channels.detail(OWNER, OTHER_CHANNEL).version(), null);
        api(OWNER, post(filePath(second.fileId()) + "/view-grants")).andExpect(status().isNotFound());
    }

    @Test
    void b7GrantAndRestoreRecheckMembershipAfterRemoteInspection() throws Exception {
        var first = published(MEMBER, SOURCE, "post-head-auth", "slide.pdf");
        var second = published(MEMBER, SOURCE, "post-head-restore", "restore.pdf");
        files.trash(MEMBER, second.fileId());
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.concurrent.Future<Integer> grant;
            java.util.concurrent.Future<Integer> restore;
            try (var gate = new UploadTestFixtures.Gate()) {
                storage.inspectGate = gate;
                grant = pool.submit(() -> api(MEMBER, post(filePath(first.fileId()) + "/view-grants"))
                        .andReturn().getResponse().getStatus());
                restore = pool.submit(() -> api(MEMBER, post(filePath(second.fileId()) + "/restore"))
                        .andReturn().getResponse().getStatus());
                gate.awaitEntry();
                channels.leave(MEMBER, SOURCE, BigInteger.ZERO, null);
            } finally {
                storage.inspectGate = null;
            }
            assertThat(grant.get(10, TimeUnit.SECONDS)).isEqualTo(404);
            assertThat(restore.get(10, TimeUnit.SECONDS)).isEqualTo(404);
        }
        assertThat(fileStatus(second.id())).isEqualTo("TRASHED");
    }

    @Test
    void b7CompetingRenamesAndMovesKeepOneUniqueNamePerChannel() throws Exception {
        var a = published(OWNER, SOURCE, "file-race-a", "first.pdf");
        var b = published(MEMBER, SOURCE, "file-race-b", "second.pdf");
        var renamed = race(() -> files.rename(OWNER, a.fileId(), "collision.pdf").filename(),
                () -> files.rename(MEMBER, b.fileId(), "Collision.pdf").filename());
        assertThat(renamed.stream().map(String::toLowerCase)).containsExactlyInAnyOrder("collision.pdf", "collision (1).pdf");
        published(ADMIN, EMPTY, "file-race-c", "collision.pdf");
        var moves = race(() -> files.move(ADMIN, a.fileId(), EMPTY).channelId(),
                () -> files.move(ADMIN, b.fileId(), EMPTY).channelId());
        assertThat(moves).containsOnly("13");
        assertThat(count("SELECT COUNT(DISTINCT active_filename) FROM files WHERE channel_id=?", EMPTY)).isEqualTo(3);
        var renameAndMove = race(() -> fileOutcome(() -> files.rename(ADMIN, a.fileId(), "final.pdf")),
                () -> fileOutcome(() -> files.move(ADMIN, a.fileId(), SOURCE)));
        assertThat(renameAndMove.getLast()).isEqualTo("OK");
        assertThat(renameAndMove.getFirst()).isIn("OK", "FILE_CHANGED");
        var competing = race(() -> fileOutcome(() -> files.move(ADMIN, a.fileId(), EMPTY)),
                () -> fileOutcome(() -> files.move(ADMIN, a.fileId(), OTHER_CHANNEL)));
        assertThat(competing).contains("OK").allMatch(result -> result.equals("OK") || result.equals("FILE_CHANGED"));
        assertThat(row(a.id()).objectKey()).isEqualTo(a.objectKey());
        assertThat(row(a.id()).userId()).isEqualTo(OWNER.userId());
        assertThat(count("SELECT COUNT(*) FROM files WHERE id=? AND status='ACTIVE'", a.fileId())).isOne();
    }

    @Test
    void b7MoveAndDestinationChannelDeletionSerialize() throws Exception {
        var file = published(OWNER, SOURCE, "file-channel-race", "destination.pdf");
        channels.leave(MEMBER, SOURCE, BigInteger.ZERO, null);
        db.update("UPDATE users SET role='MANAGEMENT' WHERE id=3");
        var result = race(() -> fileOutcome(() -> files.move(MEMBER, file.fileId(), EMPTY)), () -> {
            try {
                channels.delete(ADMIN, EMPTY, BigInteger.ZERO, 0);
                return "DELETED";
            } catch (ChannelService.Rejected blocked) {
                return blocked.failure().name();
            }
        });
        if (result.getFirst().equals("OK")) {
            assertThat(result.getLast()).isEqualTo("CHANNEL_HAS_FILE_REFERENCES");
            assertThat(row(file.id()).liveChannelId()).isEqualTo(EMPTY);
        } else {
            assertThat(result).containsExactly("CHANNEL_NOT_FOUND", "DELETED");
            assertThat(row(file.id()).liveChannelId()).isEqualTo(SOURCE);
        }
    }

    @Test
    void b7RenameWaitsForAuthoritativeRoleChange() throws Exception {
        var file = published(OWNER, SOURCE, "file-role-race", "before.pdf");
        channels.leave(MEMBER, SOURCE, BigInteger.ZERO, null);
        db.update("UPDATE users SET role='MANAGEMENT' WHERE id=3");
        var transaction = new org.springframework.transaction.support.TransactionTemplate(transactions);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.concurrent.Future<?> demotion;
            java.util.concurrent.Future<String> mutation;
            try (var gate = new UploadTestFixtures.Gate()) {
                demotion = pool.submit(() -> transaction.executeWithoutResult(status -> {
                    db.update("UPDATE users SET role='STUDENT' WHERE id=3");
                    gate.block();
                }));
                gate.awaitEntry();
                mutation = pool.submit(() -> fileOutcome(() -> files.rename(MEMBER, file.fileId(), "after.pdf")));
            }
            demotion.get(10, TimeUnit.SECONDS);
            assertThat(mutation.get(10, TimeUnit.SECONDS)).isEqualTo("FILE_NOT_FOUND");
        }
        assertThat(row(file.id()).filename()).isEqualTo("before.pdf");
        assertThat(auditCount("FILE_RENAMED")).isZero();
    }

    @Test
    void b7ListingCannotSeeAnUploadWhileVerificationIsPaused() throws Exception {
        var id = ready("file-publication-race", "gate.pdf");
        uploads.complete(OWNER, id);
        duringScan(() -> assertThat(files.list(OWNER, SOURCE, null, null, FileStore.Sort.NEWEST,
                BigInteger.ZERO, 25).items()).isEmpty());
        assertThat(files.list(OWNER, SOURCE, null, null, FileStore.Sort.NEWEST, BigInteger.ZERO, 25).items())
                .extracting(FileService.Metadata::filename).containsExactly("gate.pdf");
    }

    @Test
    void b7UnverifiedActiveRowsAndQuarantinedUploadsNeverAppearInLibraryOrMedia() throws Exception {
        var id = ready("unexpected-active", "unverified.pdf");
        uploads.complete(OWNER, id);
        scanner.mode = UploadTestFixtures.Scanner.Mode.REJECTED;
        uploads.reconcile();
        var upload = row(id);
        assertThat(upload.state()).isEqualTo(State.FAILED);
        api(OWNER, get(filePath(upload.fileId()))).andExpect(status().isNotFound());
        // Even an ACTIVE legacy row with a publication timestamp is insufficient without a verified receipt.
        db.update("""
                UPDATE files SET status='ACTIVE',published_at=UTC_TIMESTAMP(6) WHERE id=?
                """, upload.fileId());
        api(OWNER, get("/api/v1/channels/11/files")).andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
        api(OWNER, post(filePath(upload.fileId()) + "/view-grants")).andExpect(status().isNotFound());
        api(OWNER, delete(filePath(upload.fileId()))).andExpect(status().isNotFound());
    }

    @Test
    void b7MissingObjectPreventsViewingAndRestoration() throws Exception {
        var file = published(OWNER, SOURCE, "missing-object", "missing.pdf");
        var route = filePath(file.fileId());
        storage.delete(file.objectKey());
        api(OWNER, post(route + "/view-grants")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("OBJECT_UNAVAILABLE"));
        api(OWNER, post(route + "/trash")).andExpect(status().isOk());
        api(OWNER, post(route + "/restore")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("OBJECT_UNAVAILABLE"));
        assertThat(fileStatus(file.id())).isEqualTo("TRASHED");
        api(OWNER, delete(route)).andExpect(status().isAccepted());
        deletion.reconcile();
        assertThat(storage.deletions.get()).isOne();
        assertThat(fileStatus(file.id())).isEqualTo("DELETED");
    }

    @Test
    void b7PermanentDeleteIsDurableIdempotentAndKeepsTheChannelBlockedUntilStorageAbsence() throws Exception {
        var file = published(ADMIN, EMPTY, "file-delete", "delete.pdf");
        var other = published(OWNER, SOURCE, "file-keep", "keep.pdf");
        var route = filePath(file.fileId());
        api(OWNER, delete(route)).andExpect(status().isNotFound());
        api(ADMIN, delete(route), "{\"storageKey\":\"other-object\"}").andExpect(status().isBadRequest());
        var results = race(() -> api(ADMIN, delete(route)).andReturn().getResponse().getStatus(),
                () -> api(ADMIN, delete(route)).andReturn().getResponse().getStatus());
        assertThat(results).containsExactly(202, 202);
        api(ADMIN, delete(route)).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.state").value("DELETION_PENDING"));
        api(ADMIN, get(route)).andExpect(status().isNotFound());
        api(ADMIN, post(route + "/restore")).andExpect(status().isConflict());
        assertThat(auditCount("FILE_DELETION_REQUESTED")).isOne();
        assertThat(count("SELECT COUNT(*) FROM outbox_events WHERE event_type='FILE_STORAGE_DELETION'")).isOne();
        storage.failDelete.set(true);
        deletion.reconcile();
        assertThat(fileStatus(file.id())).isEqualTo("DELETION_PENDING");
        assertThat(storage.inspect(file.objectKey())).isPresent();
        expectChannelFileBlock();
        cleanupDue(file.fileId());
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.concurrent.Future<?> attempt;
            try (var gate = new UploadTestFixtures.Gate()) {
                storage.deleteGate = gate;
                attempt = pool.submit(() -> restartedDeletion().reconcile());
                gate.awaitEntry();
                assertThat(pool.submit(deletion::reconcile).get(10, TimeUnit.SECONDS)).isNull();
                expectChannelFileBlock();
            } finally {
                storage.deleteGate = null;
            }
            attempt.get(10, TimeUnit.SECONDS);
        }
        assertThat(storage.deletions.get()).isOne();
        assertThat(storage.inspect(file.objectKey())).isEmpty();
        assertThat(storage.inspect(other.objectKey())).isPresent();
        assertThat(row(file.id()).liveChannelId()).isNull();
        assertThat(row(file.id()).summary().fileId()).isEqualTo(file.fileId().toString());
        assertThat(systemFileAudit("FILE_DELETION_CONFIRMED")).isOne();
        assertThat(noticeCount("FILE_DELETION_CONFIRMED")).isOne();
        deletion.reconcile();
        assertThat(storage.deletions.get()).isOne();
        channels.delete(ADMIN, EMPTY, BigInteger.ZERO, 0);
        api(ADMIN, delete(route)).andExpect(status().isNotFound());
    }

    @Test
    void b7ExpiryUsesDatabaseCutoffAndRefusesToDeleteAnObjectWithWrongOwnership() throws Exception {
        var file = published(ADMIN, EMPTY, "file-expire", "expiration.pdf");
        var id = file.fileId();
        files.trash(ADMIN, id);
        assertThatThrownBy(() -> channels.delete(ADMIN, EMPTY, BigInteger.ZERO, 0))
                .hasMessage("CHANNEL_HAS_FILE_REFERENCES");
        db.update("UPDATE files SET trashed_at=UTC_TIMESTAMP(6)-INTERVAL 29 DAY WHERE id=?", id);
        deletion.reconcile();
        assertThat(fileStatus(file.id())).isEqualTo("TRASHED");
        db.update("UPDATE files SET trashed_at=UTC_TIMESTAMP(6)-INTERVAL 30 DAY WHERE id=?", id);
        api(ADMIN, get("/api/v1/channels/13/trash")).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        api(ADMIN, post(filePath(id) + "/restore")).andExpect(status().isConflict());
        storage.replaceMarker(file.objectKey(), "unowned-object");
        deletion.reconcile();
        assertThat(fileStatus(file.id())).isEqualTo("DELETION_PENDING");
        assertThat(storage.deletions.get()).isZero();
        assertThat(systemFileAudit("FILE_TRASH_EXPIRED")).isOne();
        expectChannelFileBlock();
        storage.replaceMarker(file.objectKey(), file.objectKey());
        cleanupDue(id);
        restartedDeletion().reconcile();
        assertThat(fileStatus(file.id())).isEqualTo("DELETED");
        assertThat(systemFileAudit("FILE_DELETION_CONFIRMED")).isOne();
        assertThat(count("SELECT COUNT(*) FROM channels WHERE id=?", EMPTY)).isOne();
    }

    @Test
    void b7DeleteWinsAgainstInspectedRestoreAndConcurrentTrashRemainsConsistent() throws Exception {
        var file = published(OWNER, SOURCE, "trash-restore-delete", "conflict.pdf");
        var id = file.fileId();
        files.trash(OWNER, id);
        assertThat(race(() -> fileOutcome(() -> files.trash(OWNER, id)),
                () -> fileOutcome(() -> files.restore(OWNER, id)))).containsExactly("OK", "OK");
        files.trash(OWNER, id);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.concurrent.Future<String> restore;
            try (var gate = new UploadTestFixtures.Gate()) {
                storage.inspectGate = gate;
                restore = pool.submit(() -> fileOutcome(() -> files.restore(OWNER, id)));
                gate.awaitEntry();
                files.delete(OWNER, id);
            } finally {
                storage.inspectGate = null;
            }
            assertThat(restore.get(10, TimeUnit.SECONDS)).isEqualTo("FILE_STATE_CONFLICT");
        }
        assertThat(fileStatus(file.id())).isEqualTo("DELETION_PENDING");
        assertThat(auditCount("FILE_DELETION_REQUESTED")).isOne();
        assertThat(auditCount("FILE_RESTORED")).isOne();
    }

    @Test
    void b7AuditAndOutboxFailureRollBackRestoreMoveAndReconcileAfterRemoteDelete() throws Exception {
        var file = published(OWNER, SOURCE, "file-event-rollback", "rollback.pdf");
        var id = file.fileId();
        var unavailable = new DataAccessResourceFailureException("Isolated file event rollback");
        AuditWriter auditTarget = AopTestUtils.getUltimateTargetObject(audit);
        NotificationOutbox outboxTarget = AopTestUtils.getUltimateTargetObject(notices);
        files.trash(OWNER, id);
        doAnswer(call -> {
            call.callRealMethod();
            throw unavailable;
        }).when(auditTarget).recordFileChange(eq(OWNER.userId()), eq(AuditWriter.FileAction.FILE_RESTORED),
                eq(id), eq(SOURCE), eq(SOURCE), any());
        api(OWNER, post(filePath(id) + "/restore")).andExpect(status().isServiceUnavailable());
        assertThat(fileStatus(file.id())).isEqualTo("TRASHED");
        assertThat(auditCount("FILE_RESTORED")).isZero();
        reset(auditTarget);
        files.restore(OWNER, id);
        doAnswer(call -> {
            call.callRealMethod();
            throw unavailable;
        }).when(outboxTarget).enqueue(any(), eq(new NotificationOutbox.Notice(
                NotificationOutbox.Kind.FILE_MOVED, OWNER.userId(), id)));
        api(ADMIN, post(filePath(id) + "/move"), "{\"destinationChannelId\":\"13\"}")
                .andExpect(status().isServiceUnavailable());
        assertThat(row(file.id()).liveChannelId()).isEqualTo(SOURCE);
        assertThat(auditCount("FILE_MOVED")).isZero();
        assertThat(noticeCount("FILE_MOVED")).isZero();
        reset(outboxTarget);
        files.delete(OWNER, id);
        doAnswer(call -> {
            call.callRealMethod();
            throw unavailable;
        }).when(auditTarget).recordFileChange(isNull(), eq(AuditWriter.FileAction.FILE_DELETION_CONFIRMED),
                eq(id), eq(SOURCE), isNull(), any());
        deletion.reconcile();
        assertThat(storage.inspect(file.objectKey())).isEmpty();
        assertThat(fileStatus(file.id())).isEqualTo("DELETION_PENDING");
        assertThat(systemFileAudit("FILE_DELETION_CONFIRMED")).isZero();
        reset(auditTarget);
        cleanupDue(id);
        restartedDeletion().reconcile();
        assertThat(fileStatus(file.id())).isEqualTo("DELETED");
        assertThat(storage.deletions.get()).isOne();
    }

    private void cleanupDue(BigInteger id) {
        db.update("UPDATE outbox_events SET next_attempt_at=UTC_TIMESTAMP(6) WHERE deduplication_key=?",
                "file-storage-deletion:" + id);
    }

    private int systemFileAudit(String action) {
        return count("""
                SELECT COUNT(*) FROM audit_events WHERE action=? AND actor_user_id IS NULL
                  AND JSON_UNQUOTE(JSON_EXTRACT(details,'$.source'))='SYSTEM'
                  AND retention_until=occurred_at+INTERVAL 365 DAY
                """, action);
    }

    private static String fileOutcome(Runnable work) {
        try {
            work.run();
            return "OK";
        } catch (FileService.Rejected failure) {
            return failure.failure().name();
        }
    }

    private FileDeletion restartedDeletion() {
        return new FileDeletion(new FileStore(db), channelStore, audit, notices, storageProvider,
                new UploadOperationLock(dataSource), transactions);
    }

    private ResultActions api(AccessSession actor, MockHttpServletRequestBuilder request) throws Exception {
        return http.perform(request.header("Authorization", bearer(actor)));
    }

    private ResultActions api(AccessSession actor, MockHttpServletRequestBuilder request, String json) throws Exception {
        return api(actor, request.contentType("application/json").content(json));
    }

    private static String filePath(BigInteger id) {
        return "/api/v1/files/" + id;
    }

    private UploadStore.Upload published(AccessSession actor, BigInteger channel, String token, String filename) {
        return published(actor, channel, request(token, filename, PDF.length), PDF);
    }

    private UploadStore.Upload published(AccessSession actor, BigInteger channel, UploadRules.Request request, byte[] bytes) {
        var id = new BigInteger(uploads.create(actor, channel, request).view().session().uploadId());
        uploads.reconcile();
        put(id, 1, bytes);
        uploads.complete(actor, id);
        uploads.reconcile();
        assertThat(fileStatus(id)).isEqualTo("ACTIVE");
        return row(id);
    }

    private UploadService restarted() {
        return new UploadService(new UploadStore(db), channelStore, authentication, audit, notices,
                new UploadOperationLock(dataSource), storageProvider, scannerProvider, transactions);
    }

    private void duringScan(Runnable action) throws Exception {
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.concurrent.Future<?> result;
            try (var gate = new UploadTestFixtures.Gate()) {
                scanner.gate = gate;
                result = pool.submit(uploads::reconcile);
                gate.awaitEntry();
                action.run();
            }
            result.get(12, TimeUnit.SECONDS);
        }
    }

    private void expectChannelFileBlock() {
        assertThat(channels.deletionPreview(ADMIN, EMPTY).files().other()).isOne();
        assertThatThrownBy(() -> channels.delete(ADMIN, EMPTY, BigInteger.ZERO, 0))
                .isInstanceOfSatisfying(ChannelService.Rejected.class, failure ->
                        assertThat(failure.failure()).isEqualTo(ChannelService.Failure.CHANNEL_HAS_FILE_REFERENCES));
    }

    @Test
    void resumesAndAbortsUsingTheFullPersistedR2IdWhenInventoryHandlesChange() throws Exception {
        String providerId = "A+z/0_=-".repeat(42) + "MiX%2F?";
        storage.nextMultipartId = providerId;
        storage.changingMultipartHandles = true;
        var id = create(OWNER, SOURCE, "long-r2-id", "compatibility.pdf", PDF.length);
        uploads.reconcile();
        var durable = new UploadStore(db).find(id).orElseThrow();
        assertThat(durable.state()).isEqualTo(State.UPLOADING);
        assertThat(durable.multipartId()).hasSize(343).isEqualTo(providerId);
        var firstListing = storage.multipartUploads(durable.objectKey());
        assertThat(storage.multipartUploads(durable.objectKey())).isNotEqualTo(firstListing);

        put(id, 1, PDF);
        oldSnapshot(id);
        var rebuilt = restarted();
        assertThat(rebuilt.authorize(OWNER, id, 1).headers()).containsEntry("Content-Length",
                List.of(Integer.toString(PDF.length)));
        assertThat(rebuilt.get(OWNER, id).confirmedParts()).extracting(part -> part.partNumber()).containsExactly(1);
        rebuilt.cancel(OWNER, id);
        rebuilt.reconcile();
        assertThat(storage.aborts.get()).isOne();
        assertThat(storage.multipartUploads(durable.objectKey())).isEmpty();
        assertThat(row(id).cleanupPending()).isFalse();
    }

    private BigInteger ready(String token, String filename) {
        var id = create(OWNER, SOURCE, token, filename, PDF.length);
        uploads.reconcile();
        put(id, 1, PDF);
        return id;
    }

    private BigInteger create(AccessSession actor, BigInteger channel, String token, String filename, long length) {
        return new BigInteger(uploads.create(actor, channel, request(token, filename, length)).view().session().uploadId());
    }

    private static UploadRules.Request request(String token, String filename, long length) {
        return UploadRules.validate(filename, "PDF", "application/pdf", length, token);
    }

    private ResultActions createHttp(AccessSession actor, BigInteger channel, String token, String filename, long length)
            throws Exception {
        return http.perform(post("/api/v1/channels/" + channel + "/uploads").header("Authorization", bearer(actor))
                .header("Idempotency-Key", token).contentType("application/json").content("""
                        {"filename":"%s","category":"PDF","mimeType":"application/pdf","sizeBytes":%d}
                        """.formatted(filename, length)));
    }

    private static BigInteger uploadId(ResultActions response) throws Exception {
        var json = JsonMapper.builder().build().readTree(response.andReturn().getResponse().getContentAsByteArray());
        return new BigInteger(json.get("session").get("uploadId").asString());
    }

    private String bearer(AccessSession owner) {
        return "Bearer " + tokens.issueAccess(owner.userId(), owner.sessionId());
    }

    private static AccessSession session(long id) {
        var user = BigInteger.valueOf(id);
        return new AccessSession(user, user);
    }

    private UploadStore.Upload row(BigInteger id) {
        return store.find(id).orElseThrow();
    }

    private String fileStatus(BigInteger id) { return row(id).fileStatus(); }

    private void put(BigInteger id, int number, byte[] bytes) {
        storage.put(row(id).objectKey(), number, bytes);
    }

    private void oldSnapshot(BigInteger id) {
        db.update("UPDATE upload_sessions SET updated_at=UTC_TIMESTAMP(6)-INTERVAL 3 SECOND WHERE id=?", id);
    }

    private void due(BigInteger id) {
        db.update("UPDATE upload_sessions SET next_attempt_at=UTC_TIMESTAMP(6)-INTERVAL 1 SECOND WHERE id=?", id);
    }

    private int auditCount(String action) {
        return count("SELECT COUNT(*) FROM audit_events WHERE action=?", action);
    }

    private int systemEvents(BigInteger upload, String action) {
        return count("""
                SELECT COUNT(*) FROM audit_events WHERE action=? AND target_id=? AND actor_user_id IS NULL
                  AND JSON_UNQUOTE(JSON_EXTRACT(details,'$.source'))='UPLOAD_WORKFLOW'
                """, action, upload.toString());
    }

    private int noticeCount(String kind) {
        return count("SELECT COUNT(*) FROM outbox_events WHERE JSON_UNQUOTE(JSON_EXTRACT(payload,'$.kind'))=?", kind);
    }

    private int count(String sql, Object... args) {
        return db.queryForObject(sql, Integer.class, args);
    }

    private static boolean poll(UploadService service) {
        service.reconcile();
        return true;
    }

    private static String outcome(java.util.function.Supplier<String> action) {
        try {
            return action.get();
        } catch (UploadService.Rejected rejected) {
            return rejected.failure().name();
        }
    }

    private static void assertUploadFailure(Runnable operation, UploadService.Failure code) {
        assertThatThrownBy(operation::run).isInstanceOfSatisfying(UploadService.Rejected.class,
                failure -> assertThat(failure.failure()).isEqualTo(code));
    }

    private static <T> List<T> race(Callable<T> first, Callable<T> second) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = pool.submit(() -> { barrier.await(10, TimeUnit.SECONDS); return first.call(); });
            var b = pool.submit(() -> { barrier.await(10, TimeUnit.SECONDS); return second.call(); });
            return List.of(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS));
        }
    }
}
