package com.unispace.infrastructure.security;

import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.unispace.administration.application.RoleManagementService;
import com.unispace.administration.application.RoleRequestService;
import com.unispace.audit.persistence.AuditRetention;
import com.unispace.channel.application.ChannelService;
import com.unispace.channel.application.ChannelService.ReviewScope;
import com.unispace.channel.persistence.ChannelStore;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.identity.application.AuthenticationStateService.Role;
import com.unispace.infrastructure.outbox.OutboxWorker;
import com.unispace.infrastructure.outbox.PushOutboxWorker;
import com.unispace.notification.application.PushGateway;
import com.unispace.notification.application.NotificationOutbox;
import com.unispace.notification.application.NotificationOutbox.Kind;
import com.unispace.notification.application.NotificationOutbox.Notice;
import com.unispace.notification.application.NotificationService;
import com.unispace.notification.application.NotificationService.Category;
import com.unispace.notification.persistence.NotificationRetention;
import java.math.BigInteger;
import java.nio.file.Path;
import java.security.Signature;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
@EnabledIfSystemProperty(named = "unispace.mysql.tests", matches = "true")
class NotificationTests {
    private static final String INBOX = "/api/v1/me/notifications";
    private static final String BADGE = INBOX + "/unread-count";
    private static final String MARK_ALL = INBOX + "/mark-all-read";
    private static final String PREFERENCES = "/api/v1/me/notification-preferences";
    private static final String PUSH = "/api/v1/me/push-endpoint";
    private static final JsonMapper JSON = new JsonMapper();
    @Container static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");
    @TempDir static Path keys;

    @Autowired JdbcTemplate db;
    @Autowired WebApplicationContext context;
    @Autowired UniSpaceJwtService tokens;
    @Autowired PlatformTransactionManager transactions;
    @Autowired NotificationService notifications;
    @MockitoSpyBean NotificationOutbox outbox;
    @Autowired OutboxWorker worker;
    @Autowired PushOutboxWorker pushWorker;
    @MockitoBean PushGateway gateway;
    @Autowired NotificationRetention inboxRetention;
    @Autowired AuditRetention auditRetention;
    @Autowired ChannelService channels;
    @Autowired RoleManagementService roles;
    @Autowired RoleRequestService roleRequests;
    @MockitoSpyBean ChannelStore channelStore;
    private MockMvc http;
    private TransactionTemplate transaction;
    private ECKey deviceKey;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) throws Exception {
        properties.add("spring.datasource.url", MYSQL::getJdbcUrl);
        properties.add("spring.datasource.username", MYSQL::getUsername);
        properties.add("spring.datasource.password", MYSQL::getPassword);
        properties.add("spring.flyway.url", MYSQL::getJdbcUrl);
        properties.add("spring.flyway.user", MYSQL::getUsername);
        properties.add("spring.flyway.password", MYSQL::getPassword);
        var key = JwtKeyConfigurationTests.key("notifications-test", 3072);
        var jwt = JwtKeyConfigurationTests.writeKeys(keys, key, key.toPublicJWK());
        properties.add("unispace.jwt.issuer", jwt::issuer);
        properties.add("unispace.jwt.keys.kid", jwt.keys()::kid);
        properties.add("unispace.jwt.keys.signing", jwt.keys()::signing);
        properties.add("unispace.jwt.keys.verification", jwt.keys()::verification);
        properties.add("unispace.push.token-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
    }

    @BeforeEach
    void fixtures() throws Exception {
        http = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        transaction = new TransactionTemplate(transactions);
        for (String table : List.of("push_endpoint_challenges", "device_push_endpoints", "push_token_owners",
                "notifications", "notification_preferences", "outbox_events", "audit_events",
                "membership_requests", "role_requests")) db.update("DELETE FROM " + table);
        db.update("UPDATE channels SET owner_user_id=NULL");
        for (String table : List.of("channel_memberships", "channels", "auth_sessions", "auth_flows",
                "provider_auth_challenges", "trusted_devices", "provider_identities", "users")) {
            db.update("DELETE FROM " + table);
        }
        deviceKey = new ECKeyGenerator(Curve.P_256).generate();
        var key = deviceKey.toPublicJWK();
        var thumbprint = HexFormat.of().formatHex(key.computeThumbprint().decode());
        for (int user = 1; user <= 6; user++) {
            db.update("""
                    INSERT INTO users (id,role,status,first_name,last_name,email_verified_at,created_at,updated_at)
                    VALUES (?,?,'ACTIVE','Test','User',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                    """, user, user <= 2 ? "ADMIN" : "STUDENT");
            db.update("""
                    INSERT INTO provider_identities (user_id,provider,provider_subject,linked_at)
                    VALUES (?,'GOOGLE',?,UTC_TIMESTAMP(6))
                    """, user, "notification-test-" + user);
            db.update("""
                    INSERT INTO trusted_devices (id,user_id,device_key_hash,public_key_jwk,verified_at)
                    VALUES (?,?,?,?,UTC_TIMESTAMP(6))
                    """, user, user, thumbprint, key.toJSONString());
            db.update("""
                    INSERT INTO auth_sessions (id,user_id,device_id,refresh_token_hash,created_at,expires_at)
                    VALUES (?,?,?,SHA2(?,256),UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)+INTERVAL 1 DAY)
                    """, user, user, user, "notification-session-" + user);
        }
    }

    @Test
    void pushRequiresBoundProofAndOptInAndRevokesInvalidTokensAfterRetry() throws Exception {
        String token = "fixture-fcm:registration-token";
        api(3, post(PUSH + "/challenge"), JSON.writeValueAsString(Map.of("token", token, "permissionGranted", false)))
                .andExpect(status().isBadRequest());
        String proof = pushProof(3, token);
        api(4, put(PUSH), proof).andExpect(status().isForbidden());
        api(3, put(PUSH), proof).andExpect(status().isNoContent());
        api(3, put(PUSH), proof).andExpect(status().isForbidden());
        api(4, put(PUSH), pushProof(4, token)).andExpect(status().isConflict());
        assertThat(db.queryForObject("SELECT HEX(token_ciphertext) FROM device_push_endpoints", String.class))
                .doesNotContain(HexFormat.of().withUpperCase().formatHex(token.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));

        enqueue(Kind.ROLE_CHANGED, 3, 3);
        assertThat(worker.processNext()).isTrue();
        assertThat(pushWorker.processNext()).isFalse();
        verifyNoInteractions(gateway);

        api(3, put(PREFERENCES + "/ROLE_UPDATES"), "{\"pushEnabled\":true}").andExpect(status().isOk());
        enqueue(Kind.ROLE_CHANGED, 3, 3);
        assertThat(worker.processNext()).isTrue();
        var reference = db.queryForObject("SELECT BIN_TO_UUID(push_reference) FROM notifications ORDER BY id DESC LIMIT 1", String.class);
        api(3, get(INBOX + "/" + reference + "/destination")).andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("PROFILE"));
        api(4, get(INBOX + "/" + reference + "/destination")).andExpect(status().isNotFound());
        when(gateway.send(token, reference)).thenReturn(new PushGateway.Result(PushGateway.Outcome.RETRY, 120),
                new PushGateway.Result(PushGateway.Outcome.INVALID_TOKEN));
        assertThat(pushWorker.processNext()).isTrue();
        assertThat(db.queryForObject("""
                SELECT TIMESTAMPDIFF(SECOND,UTC_TIMESTAMP(6),next_attempt_at)
                FROM outbox_events WHERE event_type='DEVICE_PUSH' AND status='PENDING'
                """, Long.class)).isBetween(110L, 120L);
        db.update("UPDATE outbox_events SET next_attempt_at=UTC_TIMESTAMP(6) WHERE event_type='DEVICE_PUSH'");
        assertThat(pushWorker.processNext()).isTrue();
        verify(gateway, org.mockito.Mockito.times(2)).send(token, reference);
        assertThat(db.queryForObject("SELECT OCTET_LENGTH(token_ciphertext) FROM device_push_endpoints WHERE revoked_at IS NOT NULL",
                Integer.class)).isZero();
        api(3, get(INBOX)).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(2));
    }

    @Test
    void replacementAndSignOutSuppressQueuedPushWhileInboxStaysAvailable() throws Exception {
        api(3, put(PUSH), pushProof(3, "fixture-first-token")).andExpect(status().isNoContent());
        api(3, put(PREFERENCES + "/ROLE_UPDATES"), "{\"pushEnabled\":true}").andExpect(status().isOk());
        enqueue(Kind.ROLE_CHANGED, 3, 3);
        assertThat(worker.processNext()).isTrue();
        api(3, put(PUSH), pushProof(3, "fixture-successor")).andExpect(status().isNoContent());
        api(4, put(PUSH), pushProof(4, "fixture-first-token")).andExpect(status().isConflict());
        assertThat(pushWorker.processNext()).isTrue();
        verifyNoInteractions(gateway);
        enqueue(Kind.ROLE_CHANGED, 3, 3);
        assertThat(worker.processNext()).isTrue();
        api(3, post("/api/v1/auth/sign-out")).andExpect(status().isNoContent());
        assertThat(pushWorker.processNext()).isTrue();
        verifyNoInteractions(gateway);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM notifications", Integer.class)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM device_push_endpoints WHERE revoked_at IS NOT NULL", Integer.class)).isOne();
    }

    private String pushProof(int user, String token) throws Exception {
        var challenge = JSON.readTree(api(user, post(PUSH + "/challenge"),
                JSON.writeValueAsString(Map.of("token", token, "permissionGranted", true)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        var signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(deviceKey.toECPrivateKey());
        signer.update(Base64.getUrlDecoder().decode(challenge.get("payload").asString()));
        return JSON.writeValueAsString(Map.of("token", token, "permissionGranted", true,
                "challengeId", challenge.get("challengeId").asString(),
                "signature", Base64.getUrlEncoder().withoutPadding().encodeToString(signer.sign())));
    }

    @Test
    void ownerScopedPagesStayStableWhenANewNotificationArrives() throws Exception {
        seed(10, 3, 0);
        seed(11, 3, 0);
        seed(12, 4, 0);
        seed(13, 3, 90);
        seed(14, 3, 0);
        db.update("UPDATE notifications SET read_at=UTC_TIMESTAMP(6) WHERE id=11");
        db.update("UPDATE notifications SET deleted_at=UTC_TIMESTAMP(6) WHERE id=14");
        var first = api(3, get(INBOX).param("limit", "1"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.items[0].notificationId").value("11"))
                .andExpect(jsonPath("$.items[0].read").value(true))
                .andExpect(jsonPath("$.items[0].readAt").isString())
                .andExpect(jsonPath("$.items[0].destination.id").value("42"))
                .andExpect(jsonPath("$.nextCursor").value("11")).andReturn().getResponse().getContentAsString();
        assertThat(first).doesNotContain("targetType", "payload", "userId", "eventKey", "fixture.invalid", "private.pdf");

        enqueue(Kind.FILE_MOVED, 3, 42);
        assertThat(race(worker::processNext, () -> {
            api(3, get(INBOX).param("limit", "1").param("cursor", "11")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(1))
                    .andExpect(jsonPath("$.items[0].notificationId").value("10"))
                    .andExpect(jsonPath("$.items[0].read").value(false))
                    .andExpect(jsonPath("$.nextCursor").value(nullValue()));
            return true;
        })).containsExactly(true, true);
        api(4, get(INBOX)).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].notificationId").value("12"));
        api(3, get(INBOX).param("cursor", "11").param("cursor", "10")).andExpect(status().isBadRequest());
        api(3, get(INBOX).param("limit", "101")).andExpect(status().isBadRequest());
        api(3, get(INBOX).param("recipientId", "4")).andExpect(status().isBadRequest());
    }

    @Test
    void badgeTracksDeliveryReadDeletionAndMarkAllWithoutChangingAudit() throws Exception {
        api(3, get(BADGE)).andExpect(jsonPath("$.unreadCount").value(0));
        seed(11, 3, 0);
        seed(12, 4, 0);
        seed(13, 3, 90);
        enqueue(Kind.ROLE_CHANGED, 3, 3);
        assertThat(worker.processNext()).isTrue();
        assertThat(notifications.unread(session(3))).isEqualTo(2);
        var read = api(3, patch(INBOX + "/11"), "{\"read\":true}").andExpect(status().isOk())
                .andExpect(jsonPath("$.read").value(true)).andReturn().getResponse().getContentAsString();
        assertThat(api(3, patch(INBOX + "/11"), "{\"read\":true}").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).isEqualTo(read);
        api(3, get(BADGE)).andExpect(jsonPath("$.unreadCount").value(1));
        api(3, post(MARK_ALL)).andExpect(jsonPath("$.updatedCount").value(1))
                .andExpect(jsonPath("$.unreadCount").value(0));
        api(3, post(MARK_ALL)).andExpect(jsonPath("$.updatedCount").value(0));
        api(4, get(BADGE)).andExpect(jsonPath("$.unreadCount").value(1));
        seed(15, 3, 0);
        audit(3, "CHANNEL_CREATED", 10);
        api(3, delete(INBOX + "/15")).andExpect(status().isNoContent());
        api(3, delete(INBOX + "/15")).andExpect(status().isNoContent());
        api(3, get(BADGE)).andExpect(jsonPath("$.unreadCount").value(0));
        assertThat(db.queryForObject("SELECT COUNT(*) FROM audit_events", Integer.class)).isOne();
    }

    @Test
    void mutationValidationAndOwnershipHideForeignDeletedAndExpiredRows() throws Exception {
        seed(11, 3, 0);
        seed(12, 4, 0);
        seed(13, 3, 90);
        for (int inaccessible : List.of(12, 13, 900)) {
            api(3, patch(INBOX + "/" + inaccessible), "{\"read\":true}").andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("NOTIFICATION_NOT_FOUND"));
            api(3, delete(INBOX + "/" + inaccessible)).andExpect(status().isNotFound());
        }
        for (String body : List.of("{\"read\":false}", "{\"read\":\"true\"}", "{\"read\":null}",
                "{\"read\":true,\"recipientId\":4}", "{\"read\":true,\"read\":true}")) {
            api(3, patch(INBOX + "/11"), body).andExpect(status().isBadRequest());
        }
        api(3, patch(INBOX + "/18446744073709551616"), "{\"read\":true}").andExpect(status().isBadRequest());
        api(3, delete(INBOX + "/11")).andExpect(status().isNoContent());
        api(3, patch(INBOX + "/11"), "{\"read\":true}").andExpect(status().isNotFound());
        api(4, get(BADGE)).andExpect(jsonPath("$.unreadCount").value(1));
    }

    @Test
    void preferencesAreIndependentAndUnsetRemainsExplicitEvenWithInboxDelivery() throws Exception {
        api(3, get(PREFERENCES)).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(4))
                .andExpect(jsonPath("$.items[0].category").value("CHANNEL_REQUESTS"))
                .andExpect(jsonPath("$.items[1].category").value("ROLE_UPDATES"))
                .andExpect(jsonPath("$.items[2].category").value("FILE_ACTIVITIES"))
                .andExpect(jsonPath("$.items[3].category").value("GENERAL_ANNOUNCEMENTS"))
                .andExpect(jsonPath("$.items[3].pushEnabled").value(nullValue()));
        api(3, put(PREFERENCES + "/ROLE_UPDATES"), "{\"pushEnabled\":true}").andExpect(status().isOk());
        enqueue(Kind.UPLOAD_FAILED, 3, 21);
        assertThat(race(worker::processNext, () -> {
            var preference = notifications.setPreference(session(3), Category.FILE_ACTIVITIES, false);
            return Boolean.FALSE.equals(preference.pushEnabled());
        })).containsExactly(true, true);
        api(3, get(INBOX)).andExpect(jsonPath("$.items[0].category").value("FILE_ACTIVITIES"))
                .andExpect(jsonPath("$.items[0].eventType").value("UPLOAD_FAILED"));
        api(3, get(PREFERENCES)).andExpect(jsonPath("$.items[1].pushEnabled").value(true))
                .andExpect(jsonPath("$.items[2].pushEnabled").value(false));
        api(4, get(PREFERENCES)).andExpect(jsonPath("$.items[1].pushEnabled").value(nullValue()));
        api(4, put(PREFERENCES + "/UPLOAD_UPDATES"), "{\"pushEnabled\":true}").andExpect(status().isBadRequest());
        api(4, put(PREFERENCES + "/FILE_ACTIVITIES"), "{\"pushEnabled\":1}").andExpect(status().isBadRequest());
        api(4, put(PREFERENCES + "/FILE_ACTIVITIES"), "{\"pushEnabled\":true,\"userId\":3}")
                .andExpect(status().isBadRequest());
        assertThat(db.queryForObject("SELECT COUNT(*) FROM notification_preferences WHERE user_id=3", Integer.class))
                .isEqualTo(2);
    }

    @Test
    void allRoutesRejectMissingAndRestrictedCredentialsAndUseCurrentSessionState() throws Exception {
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
        String restricted = "Bearer " + tokens.issueFlow(id(3), id(51), flow);
        for (var route : List.of(get(INBOX), get(BADGE), patch(INBOX + "/11"), post(MARK_ALL), delete(INBOX + "/11"),
                get(PREFERENCES), put(PREFERENCES + "/FILE_ACTIVITIES"))) {
            http.perform(route).andExpect(status().isUnauthorized());
            http.perform(route.header("Authorization", restricted)).andExpect(status().isForbidden());
        }
        api(3, post("/api/v1/auth/sign-out")).andExpect(status().isNoContent());
        api(3, get(INBOX)).andExpect(status().isUnauthorized());
        db.update("UPDATE auth_sessions SET revoked_at=UTC_TIMESTAMP(6) WHERE id=4");
        api(4, get(BADGE)).andExpect(status().isUnauthorized());
        db.update("UPDATE trusted_devices SET revoked_at=UTC_TIMESTAMP(6) WHERE id=5");
        api(5, get(PREFERENCES)).andExpect(status().isUnauthorized());
        db.update("UPDATE users SET status='DISABLED' WHERE id=6");
        api(6, get(INBOX)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"));
    }

    @Test
    void emptyChannelFanoutDeduplicatesAcrossWorkersAndTwoAdminsDecideOnlyOnce() throws Exception {
        var channel = emptyChannel();
        var request = channels.submit(session(5), channel, true).id();
        assertThat(race(worker::processNext, worker::processNext)).containsExactly(true, true);
        assertThat(recipients(Kind.EMPTY_CHANNEL_REQUESTED)).containsExactly(1, 2);
        db.update("UPDATE outbox_events SET status='PENDING',next_attempt_at=UTC_TIMESTAMP(6)");
        assertThat(race(worker::processNext, worker::processNext)).containsExactly(true, true);
        assertThat(recipients(Kind.EMPTY_CHANNEL_REQUESTED)).containsExactly(1, 2);
        assertThat(race(() -> decideEmpty(1, request), () -> decideEmpty(2, request))).containsExactlyInAnyOrder(true, false);
        drain();
        assertThat(recipients(Kind.MEMBERSHIP_REQUEST_DECIDED)).containsExactly(5);
        api(5, get(INBOX)).andExpect(jsonPath("$.items[0].destination.id").value(request.toString()));
        api(6, get(INBOX)).andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void occupiedRequestDeliveryUsesTheNewOwnerAfterAConcurrentTransfer() throws Exception {
        var channel = channels.create(session(3), "Occupied").id();
        var join = channels.submit(session(4), channel, false);
        channels.decide(session(3), channel, join.id(), true);
        drain();
        var pending = channels.submit(session(5), channel, false);
        var version = channels.detail(session(3), channel).version();
        var intercept = new AtomicBoolean(true);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor(); var gate = new UploadTestFixtures.Gate()) {
            ChannelStore target = AopTestUtils.getUltimateTargetObject(channelStore);
            doAnswer(call -> {
                var result = call.callRealMethod();
                if (intercept.compareAndSet(true, false)) gate.block();
                return result;
            }).when(target).channel(channel);
            var inFlight = pool.submit(worker::processNext);
            gate.awaitEntry();
            channels.leave(session(3), channel, version, id(4));
            gate.close();
            assertThat(inFlight.get(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(db.queryForObject("SELECT status FROM outbox_events WHERE aggregate_id=? AND "
                + "payload->>'$.kind'='CHANNEL_MEMBERSHIP_REQUESTED'", String.class, pending.id())).isEqualTo("PENDING");
        assertThat(recipients(Kind.CHANNEL_MEMBERSHIP_REQUESTED)).isEmpty();
        db.update("UPDATE outbox_events SET next_attempt_at=UTC_TIMESTAMP(6) WHERE status='PENDING'");
        drain();
        assertThat(recipients(Kind.CHANNEL_MEMBERSHIP_REQUESTED)).containsExactly(4);
        assertThat(recipients(Kind.CHANNEL_OWNER_ASSIGNED)).containsExactly(4);
        String reference = db.queryForObject("""
                SELECT BIN_TO_UUID(push_reference) FROM notifications
                WHERE user_id=4 AND notification_type='CHANNEL_MEMBERSHIP_REQUESTED'
                """, String.class);
        api(4, get(INBOX + "/" + reference + "/destination")).andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("CHANNEL_REQUEST_REVIEW"))
                .andExpect(jsonPath("$.channelId").value(channel.toString()));
        channels.decide(session(4), channel, pending.id(), false);
        api(4, get(INBOX + "/" + reference + "/destination")).andExpect(status().isNotFound());
        drain();
        assertThat(recipients(Kind.MEMBERSHIP_REQUEST_DECIDED)).containsExactly(4, 5);
    }

    @Test
    void demotedAdminNoLongerReceivesChannelOrRoleReviewButCanReadOwnRoleChange() throws Exception {
        var channel = emptyChannel();
        channels.submit(session(4), channel, true);
        var request = roleRequests.submit(session(5), Role.MANAGEMENT).request().id();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor(); var gate = new UploadTestFixtures.Gate()) {
            NotificationOutbox target = AopTestUtils.getUltimateTargetObject(outbox);
            doAnswer(call -> {
                var result = call.callRealMethod();
                gate.block();
                return result;
            }).when(target).enqueue(any(), argThat(notice -> notice.kind() == Kind.ROLE_CHANGED));
            var demotion = pool.submit(() -> roles.change(session(1), id(2), Role.STUDENT, BigInteger.ZERO));
            gate.awaitEntry();
            var delivery = pool.submit(worker::processNext);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (countProcessing() == 0 && System.nanoTime() < deadline) Thread.sleep(20);
            assertThat(countProcessing()).isOne();
            gate.close();
            assertThat(demotion.get(10, TimeUnit.SECONDS).role()).isEqualTo(Role.STUDENT);
            assertThat(delivery.get(10, TimeUnit.SECONDS)).isTrue();
        }
        drain();
        assertThat(recipients(Kind.EMPTY_CHANNEL_REQUESTED)).containsExactly(1);
        assertThat(recipients(Kind.ROLE_REQUEST_SUBMITTED)).containsExactly(1);
        api(2, get(INBOX)).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].eventType").value("ROLE_CHANGED"));
        roleRequests.decide(session(1), request, RoleRequestService.Decision.REJECT);
        drain();
        assertThat(recipients(Kind.ROLE_REQUEST_DECIDED)).containsExactly(5);
    }

    @Test
    void channelRemovalSwitchAndAdminCancellationNotifyOnlyAffectedUsers() throws Exception {
        var source = channels.create(session(3), "Source").id();
        var target = channels.create(session(4), "Destination").id();
        var join = channels.submit(session(5), source, false);
        channels.decide(session(3), source, join.id(), true);
        var change = channels.submit(session(5), target, false);
        channels.decide(session(4), target, change.id(), true);
        var version = channels.detail(session(4), target).version();
        channels.removeMember(session(4), target, version, id(5));
        channels.leave(session(3), source, channels.detail(session(3), source).version(), null);
        var cancelled = channels.submit(session(6), source, true);
        channels.delete(session(1), source, channels.deletionPreview(session(1), source).version(), 1);
        drain();
        assertThat(recipients(Kind.CHANNEL_SWITCH_APPROVED)).containsExactly(5);
        assertThat(recipients(Kind.CHANNEL_MEMBER_REMOVED)).containsExactly(5);
        assertThat(recipients(Kind.MEMBERSHIP_REQUEST_CANCELLED)).containsExactly(6);
        api(6, get(INBOX)).andExpect(jsonPath("$.items[0].destination.id").value(cancelled.id().toString()));
    }

    @Test
    void markAllAndDeliverySerializeAndReadRacingDeletionCannotReviveTheItem() throws Exception {
        seed(11, 3, 0);
        enqueue(Kind.FILE_MOVED, 3, 42);
        var result = race(() -> notifications.markAllRead(session(3)).updatedCount(),
                () -> worker.processNext() ? 1 : 0);
        assertThat(result.getLast()).isOne();
        assertThat(result.getFirst()).isBetween(1, 2);
        assertThat(notifications.unread(session(3))).isEqualTo(2L - result.getFirst());
        seed(21, 3, 0);
        assertThat(race(() -> api(3, patch(INBOX + "/21"), "{\"read\":true}").andReturn().getResponse().getStatus(),
                () -> api(3, delete(INBOX + "/21")).andReturn().getResponse().getStatus()))
                .satisfies(statuses -> {
                    assertThat(statuses.getFirst()).isIn(200, 404);
                    assertThat(statuses.getLast()).isEqualTo(204);
                });
        assertThat(notifications.unread(session(3))).isEqualTo(2L - result.getFirst());
        assertThat(notifications.list(session(3), BigInteger.ZERO, 25).items()).noneMatch(item -> item.id().equals(id(21)));
    }

    @Test
    void inboxAndAuditCutoffsAreExactAndBoundedAndPreserveOperatorReceipts() throws Exception {
        seed(11, 3, 0);
        seed(12, 3, 0);
        seed(13, 3, 0);
        audit(3, "CHANNEL_CREATED", 0);
        audit(3, "FILE_RENAMED", 0);
        audit(3, "FILE_TRASHED", 0);
        audit(3, "INITIAL_POLICY_SEEDED", 366);
        audit(3, "FIRST_ADMIN_PROVISIONED", 366);
        var channel = channels.create(session(3), "Retention").id();
        transaction.executeWithoutResult(status -> {
            db.execute("SET timestamp=UNIX_TIMESTAMP()+5");
            try {
                db.update("""
                        UPDATE notifications SET
                            created_at=TIMESTAMPADD(MICROSECOND,CAST(id AS SIGNED)-12,UTC_TIMESTAMP(6)-INTERVAL 90 DAY),
                            expires_at=TIMESTAMPADD(MICROSECOND,CAST(id AS SIGNED)-12,UTC_TIMESTAMP(6))
                        """);
                db.update("""
                        UPDATE audit_events SET
                            occurred_at=TIMESTAMPADD(MICROSECOND,
                                CAST(FIELD(action,'CHANNEL_CREATED','FILE_RENAMED','FILE_TRASHED') AS SIGNED)-2,
                                UTC_TIMESTAMP(6)-INTERVAL 365 DAY),
                            retention_until=TIMESTAMPADD(MICROSECOND,
                                CAST(FIELD(action,'CHANNEL_CREATED','FILE_RENAMED','FILE_TRASHED') AS SIGNED)-2,UTC_TIMESTAMP(6))
                        WHERE target_id='fixture' AND action IN ('CHANNEL_CREATED','FILE_RENAMED','FILE_TRASHED')
                        """);
                assertThat(notifications.unread(session(3))).isOne();
                var firstBatch = inboxRetention.purgeBatch(BigInteger.ZERO, 1);
                assertThat(firstBatch).isEqualTo(new NotificationRetention.Batch(id(11), 1));
                assertThat(inboxRetention.purgeBatch(BigInteger.ZERO, 1).removed()).isOne();
                assertThat(inboxRetention.purgeBatch(BigInteger.ZERO, 1).removed()).isZero();
                assertThat(auditRetention.purgeBatch(1)).isOne();
                assertThat(auditRetention.purgeBatch(1)).isOne();
                assertThat(auditRetention.purgeBatch(1)).isZero();
            } finally {
                db.execute("SET timestamp=DEFAULT");
            }
        });
        assertThat(db.queryForList("SELECT action FROM audit_events WHERE target_id='fixture' ORDER BY id", String.class))
                .containsExactly("FILE_TRASHED", "INITIAL_POLICY_SEEDED", "FIRST_ADMIN_PROVISIONED");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM channels WHERE id=?", Integer.class, channel)).isOne();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM users", Integer.class)).isEqualTo(6);
    }

    @Test
    void cleanupCanRaceInboxListingAndOldEventReplayCannotReviveExpiredInboxItems() throws Exception {
        enqueue(Kind.FILE_MOVED, 3, 42);
        drain();
        db.update("""
                UPDATE notifications SET created_at=UTC_TIMESTAMP(6)-INTERVAL 91 DAY,
                    expires_at=UTC_TIMESTAMP(6)-INTERVAL 1 DAY
                """);
        db.update("UPDATE outbox_events SET created_at=UTC_TIMESTAMP(6)-INTERVAL 91 DAY");
        seed(100, 3, 0);
        assertThat(race(() -> inboxRetention.purgeBatch(BigInteger.ZERO, 10).removed(),
                () -> notifications.list(session(3), BigInteger.ZERO, 25).items().size())).containsExactly(1, 1);
        db.update("UPDATE outbox_events SET status='PENDING',next_attempt_at=UTC_TIMESTAMP(6)");
        drain();
        assertThat(notifications.list(session(3), BigInteger.ZERO, 25).items()).hasSize(1)
                .allMatch(item -> item.id().equals(id(100)));
    }

    private boolean decideEmpty(int admin, BigInteger request) {
        try {
            return "APPROVED".equals(channels.decide(session(admin), ReviewScope.ADMIN_EMPTY, request, true).status());
        } catch (ChannelService.Rejected rejected) {
            assertThat(rejected.failure()).isIn(ChannelService.Failure.REQUEST_ALREADY_DECIDED,
                    ChannelService.Failure.CHANNEL_NOT_EMPTY);
            return false;
        } catch (org.springframework.security.access.AccessDeniedException denied) {
            return false;
        }
    }

    private List<Integer> recipients(Kind kind) {
        return db.queryForList("SELECT user_id FROM notifications WHERE notification_type=? ORDER BY user_id",
                Integer.class, kind.name());
    }

    private int countProcessing() {
        return db.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE status='PROCESSING'", Integer.class);
    }

    private BigInteger emptyChannel() {
        var channel = channels.create(session(3), "Empty");
        channels.leave(session(3), channel.id(), channel.version(), null);
        return channel.id();
    }

    private void seed(int id, int user, int ageDays) {
        db.update("""
                INSERT INTO notifications (id,user_id,event_key,category,notification_type,payload,created_at,expires_at)
                VALUES (?,?,?,'FILE_ACTIVITIES','FILE_RENAMED',
                        JSON_OBJECT('targetType','FILE','targetId','42','url','https://fixture.invalid','name','private.pdf'),
                        TIMESTAMPADD(DAY,-?,UTC_TIMESTAMP(6)),TIMESTAMPADD(DAY,90-?,UTC_TIMESTAMP(6)))
                """, id, user, "fixture:" + id, ageDays, ageDays);
    }

    private void audit(int actor, String action, int ageDays) {
        db.update("""
                INSERT INTO audit_events (actor_user_id,action,target_type,target_id,details,occurred_at,retention_until)
                VALUES (?,?,'FIXTURE','fixture',JSON_OBJECT(),TIMESTAMPADD(DAY,-?,UTC_TIMESTAMP(6)),
                        TIMESTAMPADD(DAY,365-?,UTC_TIMESTAMP(6)))
                """, actor, action, ageDays, ageDays);
    }

    private void enqueue(Kind kind, int user, int target) {
        transaction.executeWithoutResult(status -> outbox.enqueue(UUID.randomUUID(), new Notice(kind, id(user), id(target))));
    }

    private void drain() {
        for (int i = 0; i < 20; i++) if (!worker.processNext()) return;
        throw new AssertionError("Inbox worker did not drain its fixture");
    }

    private ResultActions api(int user, MockHttpServletRequestBuilder request) throws Exception {
        return http.perform(request.header("Authorization", "Bearer " + tokens.issueAccess(id(user), id(user))));
    }

    private ResultActions api(int user, MockHttpServletRequestBuilder request, String json) throws Exception {
        return api(user, request.contentType("application/json").content(json));
    }

    private static BigInteger id(int value) {
        return BigInteger.valueOf(value);
    }

    private static AccessSession session(int user) {
        return new AccessSession(id(user), id(user));
    }

    private static <T> List<T> race(Callable<T> first, Callable<T> second) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var one = executor.submit(() -> { barrier.await(10, TimeUnit.SECONDS); return first.call(); });
            var two = executor.submit(() -> { barrier.await(10, TimeUnit.SECONDS); return second.call(); });
            return List.of(one.get(20, TimeUnit.SECONDS), two.get(20, TimeUnit.SECONDS));
        }
    }
}
