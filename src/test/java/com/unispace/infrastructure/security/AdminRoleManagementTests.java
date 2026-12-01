package com.unispace.infrastructure.security;

import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.unispace.administration.application.InstitutionalPolicyService;
import com.unispace.administration.application.InstitutionalPolicyService.Failure;
import com.unispace.administration.application.InstitutionalPolicyService.Rejected;
import com.unispace.administration.persistence.RoleAssignmentStore;
import com.unispace.audit.application.AuditWriter;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.identity.application.AuthenticationStateService.RegistrationFlow;
import com.unispace.identity.application.AuthenticationStateService.Role;
import com.unispace.infrastructure.outbox.OutboxWorker;
import com.unispace.notification.application.NotificationOutbox;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
@EnabledIfSystemProperty(named = "unispace.mysql.tests", matches = "true")
class AdminRoleManagementTests {
    private static final String USERS = "/api/v1/admin/users/";
    private static final String MY_ROLE_REQUESTS = "/api/v1/me/role-requests";
    private static final String ADMIN_ROLE_REQUESTS = "/api/v1/admin/role-requests";
    private static final String INSTITUTIONAL_POLICY = "/api/v1/admin/institutional-policy";
    private static final String MAX_VERSION = "18446744073709551615";
    private static final long ADMIN = 41;
    private static final long TARGET = 42;
    @Container static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");
    @TempDir static Path keyDir;
    private static ECKey deviceKey;
    private static JwtProperties jwtProperties;

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate db;
    @Autowired UniSpaceJwtService tokens;
    @Autowired InstitutionalPolicyService policySettings;
    @Autowired OutboxWorker outboxWorker;
    @MockitoSpyBean RoleAssignmentStore roles;
    @MockitoSpyBean AuditWriter audit;
    @MockitoSpyBean NotificationOutbox notices;
    private MockMvc http;

    @DynamicPropertySource static void configure(DynamicPropertyRegistry properties) throws Exception {
        properties.add("spring.datasource.url", MYSQL::getJdbcUrl);
        properties.add("spring.datasource.username", MYSQL::getUsername);
        properties.add("spring.datasource.password", MYSQL::getPassword);
        properties.add("spring.flyway.url", MYSQL::getJdbcUrl);
        properties.add("spring.flyway.user", MYSQL::getUsername);
        properties.add("spring.flyway.password", MYSQL::getPassword);
        var key = JwtKeyConfigurationTests.key("role-test", 3072);
        jwtProperties = JwtKeyConfigurationTests.writeKeys(keyDir, key, key.toPublicJWK());
        properties.add("unispace.jwt.issuer", jwtProperties::issuer);
        properties.add("unispace.jwt.keys.kid", jwtProperties.keys()::kid);
        properties.add("unispace.jwt.keys.signing", jwtProperties.keys()::signing);
        properties.add("unispace.jwt.keys.verification", jwtProperties.keys()::verification);
    }

    @BeforeAll static void generateDeviceKey() throws Exception {
        deviceKey = new ECKeyGenerator(Curve.P_256).generate().toPublicJWK();
    }

    @BeforeEach void setup() {
        http = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        // Clear only fixtures in this class's disposable container, in foreign-key order.
        for (String table : List.of("notifications", "outbox_events", "audit_events", "institutional_policies",
                "membership_requests", "role_requests")) {
            db.update("DELETE FROM " + table);
        }
        db.update("UPDATE channels SET owner_user_id=NULL");
        for (String table : List.of("channel_memberships", "channels", "auth_sessions", "trusted_devices",
                "auth_flows", "provider_auth_challenges", "provider_identities", "users")) {
            db.update("DELETE FROM " + table);
        }
        account(ADMIN, "ADMIN", "GOOGLE");
        account(TARGET, "STUDENT", "GOOGLE");
    }

    @Test void updatesTheCanonicalWireResponseDirectoryAndCurrentAuthorityWithOneCorrelatedEvent() throws Exception {
        String admin = access(ADMIN);
        String target = access(TARGET);
        setVersion(TARGET, "12");
        http.perform(get(USERS + TARGET).header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.roleVersion").value("12"));
        change(admin, TARGET, "MANAGEMENT", "12").andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().json("""
                        {"userId":"42","previousRole":"STUDENT","role":"MANAGEMENT","roleVersion":"13","changed":true}
                        """, JsonCompareMode.STRICT));
        http.perform(get(USERS + TARGET).header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.roleVersion").value("13"));
        http.perform(get("/api/v1/me/authorization").header("Authorization", "Bearer " + target))
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("MANAGEMENT"));

        var event = db.queryForMap("""
                SELECT actor_user_id,action,target_type,target_id,correlation_id,
                       details->>'$.previousRole' AS previous_role, details->>'$.role' AS role,
                       JSON_TYPE(details->'$.roleVersion') AS version_type, details->>'$.roleVersion' AS role_version,
                       occurred_at<=UTC_TIMESTAMP(6) AND retention_until=occurred_at+INTERVAL 365 DAY AS retained
                FROM audit_events
                """);
        assertThat(event.get("actor_user_id").toString()).isEqualTo("41");
        assertThat(event).containsEntry("action", "ROLE_CHANGED").containsEntry("target_type", "USER")
                .containsEntry("target_id", "42").containsEntry("previous_role", "STUDENT")
                .containsEntry("role", "MANAGEMENT").containsEntry("version_type", "STRING")
                .containsEntry("role_version", "13");
        assertThat(event.get("retained").toString()).isIn("1", "true");
        UUID correlation = UUID.fromString(event.get("correlation_id").toString());
        assertThat(db.queryForMap("""
                SELECT event_type,aggregate_type,aggregate_id,status,deduplication_key,
                       payload->>'$.recipientId' AS recipient_id,payload->>'$.kind' AS kind
                FROM outbox_events
                """)).containsEntry("event_type", "INBOX_NOTIFICATION").containsEntry("aggregate_type", "USER")
                .containsEntry("aggregate_id", "42").containsEntry("status", "PENDING")
                .containsEntry("recipient_id", "42").containsEntry("kind", "ROLE_CHANGED")
                .containsEntry("deduplication_key", "inbox:" + correlation + ":42");
    }

    @Test void rejectsMissingInvalidExpiredAndRevokedAccessBeforeTargetLookup() throws Exception {
        assertProblem(change(null, 999, "ADMIN", "0"), 401, "AUTHENTICATION_REQUIRED");
        assertProblem(change("invalid", 999, "ADMIN", "0"), 401, "AUTHENTICATION_REQUIRED");
        String admin = access(ADMIN);
        String expired = JwtKeyConfiguration.load(jwtProperties, Clock.offset(Clock.systemUTC(), Duration.ofHours(-1)))
                .issueAccess(BigInteger.valueOf(ADMIN), BigInteger.valueOf(ADMIN));
        assertProblem(change(expired, 999, "ADMIN", "0"), 401, "AUTHENTICATION_REQUIRED");
        db.update("UPDATE users SET status='DISABLED' WHERE id=?", ADMIN);
        assertProblem(change(admin, 999, "ADMIN", "0"), 403, "ACCOUNT_DISABLED");
        db.update("UPDATE users SET status='ACTIVE' WHERE id=?", ADMIN);
        db.update("""
                UPDATE auth_sessions SET created_at=UTC_TIMESTAMP(6)-INTERVAL 1 DAY, expires_at=UTC_TIMESTAMP(6)
                WHERE id=?
                """, ADMIN);
        assertProblem(change(admin, 999, "ADMIN", "0"), 401, "AUTHENTICATION_REQUIRED");
        db.update("UPDATE auth_sessions SET expires_at=UTC_TIMESTAMP(6)+INTERVAL 1 DAY, revoked_at=UTC_TIMESTAMP(6) WHERE id=?",
                ADMIN);
        assertProblem(change(admin, 999, "ADMIN", "0"), 401, "AUTHENTICATION_REQUIRED");
        assertCounts(0);
    }

    @Test void deniesEveryNonAdminRestrictedFlowAndBothSelfChangeForms() throws Exception {
        String target = access(TARGET);
        for (Role role : List.of(Role.STUDENT, Role.SUB_MANAGEMENT, Role.MANAGEMENT)) {
            db.update("UPDATE users SET role=? WHERE id=?", role.name(), TARGET);
            assertProblem(change(target, 999, "ADMIN", "0"), 403, "ACCESS_DENIED");
        }
        assertProblem(change(flow(), TARGET, "ADMIN", "0"), 403, "ACCESS_DENIED");
        String admin = access(ADMIN);
        assertProblem(change(admin, ADMIN, "ADMIN", "0"), 403, "SELF_ROLE_CHANGE_FORBIDDEN");
        assertProblem(change(admin, ADMIN, "STUDENT", "0"), 403, "SELF_ROLE_CHANGE_FORBIDDEN");
        assertProblem(change(admin, 999, "ADMIN", "0"), 404, "USER_NOT_FOUND");
        assertProblem(http.perform(patch(USERS + TARGET).header("Authorization", "Bearer " + admin)),
                403, "ACCESS_DENIED");
        assertProblem(http.perform(delete(USERS + TARGET).header("Authorization", "Bearer " + admin)),
                403, "ACCESS_DENIED");
        assertCounts(0);
    }

    @Test void validatesExactJsonTypesFieldsRoleAndUnsignedRange() throws Exception {
        String admin = access(ADMIN);
        for (String invalid : List.of("", "{}", "[]", "null", "{", """
                {"targetRole":"STUDENT","expectedRoleVersion":"0","actorId":"41"}
                """, """
                {"targetRole":"STUDENT","targetRole":"ADMIN","expectedRoleVersion":"0"}
                """, """
                {"targetRole":"STUDENT","expectedRoleVersion":0}
                """, """
                {"targetRole":"STUDENT","expectedRoleVersion":null}
                """, """
                {"targetRole":"STUDENT","expectedRoleVersion":"0"} {}
                """, body("SUPER_ADMIN", "0"), body("student", "0"), body("STUDENT", "00"),
                body("STUDENT", "-1"), body("STUDENT", "18446744073709551616"))) {
            assertProblem(rawChange(admin, USERS + TARGET + "/role", invalid), 400, "VALIDATION_FAILED");
        }
        assertProblem(rawChange(admin, USERS + "18446744073709551616/role", body("STUDENT", "0")),
                400, "VALIDATION_FAILED");
        assertProblem(rawChange(admin, USERS + TARGET + "/role?actorId=99", body("STUDENT", "0")),
                400, "VALIDATION_FAILED");
        assertRole(TARGET, "STUDENT", "0");
        assertCounts(0);
    }

    @Test void enforcesEligibilityAndRejectsVersionOverflowWithoutWriting() throws Exception {
        String admin = access(ADMIN);
        db.update("UPDATE users SET status='DISABLED' WHERE id=?", TARGET);
        assertProblem(change(admin, TARGET, "ADMIN", "0"), 409, "TARGET_NOT_ELIGIBLE");
        db.update("UPDATE users SET status='PENDING_PROFILE',email_verified_at=NULL WHERE id=?", TARGET);
        assertProblem(change(admin, TARGET, "ADMIN", "0"), 409, "TARGET_NOT_ELIGIBLE");
        db.update("UPDATE users SET status='ACTIVE',email_verified_at=UTC_TIMESTAMP(6)+INTERVAL 1 DAY WHERE id=?", TARGET);
        assertProblem(change(admin, TARGET, "ADMIN", "0"), 409, "TARGET_NOT_ELIGIBLE");
        db.update("UPDATE users SET email_verified_at=UTC_TIMESTAMP(6) WHERE id=?", TARGET);
        db.update("UPDATE provider_identities SET provider='UNSUPPORTED' WHERE user_id=?", TARGET);
        assertProblem(change(admin, TARGET, "SUB_MANAGEMENT", "0"), 409, "TARGET_NOT_ELIGIBLE");
        db.update("UPDATE provider_identities SET provider='APPLE' WHERE user_id=?", TARGET);
        setVersion(TARGET, MAX_VERSION);
        change(admin, TARGET, "STUDENT", MAX_VERSION).andExpect(status().isOk()).andExpect(jsonPath("$.changed").value(false));
        assertProblem(change(admin, TARGET, "SUB_MANAGEMENT", MAX_VERSION), 503, "ROLE_CHANGE_UNAVAILABLE");
        assertRole(TARGET, "STUDENT", MAX_VERSION);
        assertCounts(0);
        String penultimate = "18446744073709551614";
        setVersion(TARGET, penultimate);
        change(admin, TARGET, "SUB_MANAGEMENT", penultimate).andExpect(status().isOk())
                .andExpect(jsonPath("$.roleVersion").value(MAX_VERSION));
        assertRole(TARGET, "SUB_MANAGEMENT", MAX_VERSION);
        assertCounts(1);
    }

    @Test void blocksOwnerMembershipAndBothPendingRequestTypesThenAllowsPromotionAndDemotion() throws Exception {
        String admin = access(ADMIN);
        db.update("""
                INSERT INTO channels (id,name,name_normalized,creator_user_id,version,created_at,updated_at)
                VALUES (50,'Fixture','fixture',?,1,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """, TARGET);
        db.update("INSERT INTO channel_memberships (channel_id,user_id,joined_at) VALUES (50,?,UTC_TIMESTAMP(6))", TARGET);
        db.update("UPDATE channels SET owner_user_id=? WHERE id=50", TARGET);
        assertProblem(change(admin, TARGET, "SUB_MANAGEMENT", "0"), 409, "MEMBERSHIP_EXIT_REQUIRED");
        assertThat(db.queryForObject("SELECT owner_user_id FROM channels WHERE id=50", Long.class)).isEqualTo(TARGET);
        db.update("UPDATE channels SET owner_user_id=NULL WHERE id=50");
        assertProblem(change(admin, TARGET, "SUB_MANAGEMENT", "0"), 409, "MEMBERSHIP_EXIT_REQUIRED");
        db.update("DELETE FROM channel_memberships WHERE user_id=?", TARGET);
        db.update("""
                INSERT INTO membership_requests (requester_user_id,target_channel_id,target_channel_id_snapshot,
                                                 request_type,status,requested_at)
                VALUES (?,50,50,'JOIN','PENDING',UTC_TIMESTAMP(6))
                """, TARGET);
        assertProblem(change(admin, TARGET, "SUB_MANAGEMENT", "0"), 409, "PENDING_REQUESTS_REQUIRE_RESOLUTION");
        assertThat(db.queryForObject("SELECT status FROM membership_requests", String.class)).isEqualTo("PENDING");
        db.update("UPDATE membership_requests SET status='CANCELLED'");
        db.update("""
                INSERT INTO role_requests (requester_user_id,requested_role,status,created_at)
                VALUES (?,'SUB_MANAGEMENT','PENDING',UTC_TIMESTAMP(6))
                """, TARGET);
        assertProblem(change(admin, TARGET, "SUB_MANAGEMENT", "0"), 409, "PENDING_REQUESTS_REQUIRE_RESOLUTION");
        assertThat(db.queryForObject("SELECT status FROM role_requests", String.class)).isEqualTo("PENDING");
        assertRole(TARGET, "STUDENT", "0");
        assertCounts(0);
        db.update("UPDATE role_requests SET status='REJECTED'");

        change(admin, TARGET, "SUB_MANAGEMENT", "0").andExpect(status().isOk());
        change(admin, TARGET, "MANAGEMENT", "1").andExpect(status().isOk());
        change(admin, TARGET, "ADMIN", "2").andExpect(status().isOk());
        db.update("UPDATE role_requests SET status='PENDING'");
        assertProblem(change(admin, TARGET, "STUDENT", "3"), 409, "PENDING_REQUESTS_REQUIRE_RESOLUTION");
        db.update("UPDATE role_requests SET status='REJECTED'");
        change(admin, TARGET, "STUDENT", "3").andExpect(status().isOk());
        assertRole(TARGET, "STUDENT", "4");
        assertThat(db.queryForObject("SELECT count(*) FROM channel_memberships", Integer.class)).isZero();
        assertCounts(4);
    }

    @Test void matchingSameRoleIsASideEffectFreeNoOpAndVersionsRejectAbaAndStaleNoOps() throws Exception {
        String admin = access(ADMIN);
        change(admin, TARGET, "STUDENT", "0").andExpect(status().isOk())
                .andExpect(content().json("""
                        {"userId":"42","previousRole":"STUDENT","role":"STUDENT","roleVersion":"0","changed":false}
                        """, JsonCompareMode.STRICT));
        assertCounts(0);
        change(admin, TARGET, "MANAGEMENT", "0").andExpect(status().isOk());
        change(admin, TARGET, "STUDENT", "1").andExpect(status().isOk());
        assertProblem(change(admin, TARGET, "STUDENT", "0"), 409, "STALE_ROLE_VERSION");
        assertProblem(change(admin, TARGET, "MANAGEMENT", "0"), 409, "STALE_ROLE_VERSION");
        change(admin, TARGET, "STUDENT", "2").andExpect(status().isOk()).andExpect(jsonPath("$.changed").value(false));
        assertRole(TARGET, "STUDENT", "2");
        assertCounts(2);
    }

    @Test void onlyFunctioningAdminsCountAndNoLiveSessionIsRequiredForTheRoster() throws Exception {
        String actor = access(ADMIN);
        db.update("DELETE FROM provider_identities WHERE user_id=?", ADMIN);
        db.update("UPDATE users SET role='ADMIN' WHERE id=?", TARGET);
        account(43, "ADMIN", "GOOGLE");
        account(44, "ADMIN", "UNSUPPORTED");
        account(45, "ADMIN", "GOOGLE");
        db.update("UPDATE users SET status='DISABLED' WHERE id=43");
        db.update("UPDATE users SET email_verified_at=UTC_TIMESTAMP(6)+INTERVAL 1 DAY WHERE id=45");

        assertProblem(change(actor, TARGET, "MANAGEMENT", "0"), 409, "LAST_ACTIVE_ADMIN");
        assertRole(TARGET, "ADMIN", "0");
        assertCounts(0);
        account(46, "ADMIN", "APPLE");
        change(actor, TARGET, "MANAGEMENT", "0").andExpect(status().isOk());
        assertRole(TARGET, "MANAGEMENT", "1");
        assertCounts(1);
    }

    @Test void oneConcurrentChangeToTheSameTargetCommits() throws Exception {
        String admin = access(ADMIN);
        compete(() -> change(admin, TARGET, "MANAGEMENT", "0"), () -> change(admin, TARGET, "ADMIN", "0"),
                problem(409, "STALE_ROLE_VERSION"));
        assertRole(TARGET, "MANAGEMENT", "1");
        assertCounts(1);
    }

    @Test void competingAdminsCannotDemoteEachOtherAndAnExistingTokenLosesAdminAccess() throws Exception {
        db.update("UPDATE users SET role='ADMIN' WHERE id=?", TARGET);
        String first = access(ADMIN);
        String second = access(TARGET);
        compete(() -> change(first, TARGET, "MANAGEMENT", "0"), () -> change(second, ADMIN, "MANAGEMENT", "0"),
                problem(403, "ACCESS_DENIED"));
        assertRole(ADMIN, "ADMIN", "0");
        assertRole(TARGET, "MANAGEMENT", "1");
        http.perform(get("/api/v1/me/authorization").header("Authorization", "Bearer " + second))
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("MANAGEMENT"));
        assertProblem(change(second, ADMIN, "STUDENT", "0"), 403, "ACCESS_DENIED");
        assertCounts(1);
    }

    @Test void signOutAfterHttpAuthorizationPreventsTheInFlightRoleChange() throws Exception {
        String admin = access(ADMIN);
        var guardHeld = new CountDownLatch(1);
        var signedOut = new CountDownLatch(1);
        RoleAssignmentStore store = AopTestUtils.getUltimateTargetObject(roles);
        doAnswer(invocation -> {
            var guard = invocation.callRealMethod();
            guardHeld.countDown();
            await(signedOut);
            return guard;
        }).when(store).lockGuard();

        try (var threads = Executors.newFixedThreadPool(2)) {
            var mutation = threads.submit(() -> change(admin, TARGET, "MANAGEMENT", "0"));
            try {
                await(guardHeld);
                var signOut = threads.submit(() -> http.perform(post("/api/v1/auth/sign-out")
                        .header("Authorization", "Bearer " + admin)));
                signOut.get(5, TimeUnit.SECONDS).andExpect(status().isNoContent());
            } finally {
                signedOut.countDown();
            }
            assertProblem(mutation.get(10, TimeUnit.SECONDS), 403, "ACCESS_DENIED");
        }

        assertProblem(change(admin, TARGET, "MANAGEMENT", "0"), 401, "AUTHENTICATION_REQUIRED");
        assertRole(TARGET, "STUDENT", "0");
        assertThat(db.queryForList("SELECT action FROM audit_events", String.class)).containsExactly("AUTH_SIGN_OUT");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM outbox_events", Integer.class)).isZero();
    }

    @Test void auditFailureRollsBackRoleVersionAndReleasesTheGuard() throws Exception {
        AuditWriter writer = AopTestUtils.getUltimateTargetObject(audit);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new DataAccessResourceFailureException("private audit failure");
        }).doCallRealMethod().when(writer).recordRoleChanged(any(), any(), any(), any(), any(), any());
        verifyRollbackAndRetry();
    }

    @Test void outboxFailureRollsBackRoleVersionAuditAndOutboxAndReleasesTheGuard() throws Exception {
        NotificationOutbox outbox = AopTestUtils.getUltimateTargetObject(notices);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new DataAccessResourceFailureException("private outbox failure");
        }).doCallRealMethod().when(outbox).enqueue(any(), any());
        verifyRollbackAndRetry();
    }

    @Test void roleRequestSubmissionNotifiesEligibleAdminsOnceAndPreservesTheStudentRole() throws Exception {
        account(43, "ADMIN", "APPLE");
        account(44, "ADMIN", "GOOGLE");
        account(45, "ADMIN", "UNSUPPORTED");
        account(46, "ADMIN", "GOOGLE");
        account(47, "MANAGEMENT", "GOOGLE");
        db.update("UPDATE users SET status='DISABLED' WHERE id=44");
        db.update("UPDATE users SET email_verified_at=UTC_TIMESTAMP(6)+INTERVAL 1 DAY WHERE id=46");

        String student = access(TARGET);
        var created = submitRoleRequest(student, "MANAGEMENT").andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.requesterUserId").value("42"))
                .andExpect(jsonPath("$.currentRole").value("STUDENT"))
                .andExpect(jsonPath("$.roleVersion").value("0"))
                .andExpect(jsonPath("$.requestedRole").value("MANAGEMENT"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.decidedAt").isEmpty());
        String id = requestId(created);
        submitRoleRequest(student, "MANAGEMENT").andExpect(status().isOk()).andExpect(jsonPath("$.requestId").value(id));
        assertProblem(submitRoleRequest(student, "SUB_MANAGEMENT"), 409, "ROLE_REQUEST_ALREADY_PENDING");
        assertThat(db.queryForObject("SELECT count(*) FROM role_requests", Integer.class)).isEqualTo(1);
        assertRole(TARGET, "STUDENT", "0");
        assertThat(db.queryForList("""
                SELECT payload->>'$.recipientId' FROM outbox_events
                WHERE payload->>'$.kind'='ROLE_REQUEST_SUBMITTED' AND aggregate_id=? ORDER BY id
                """, String.class, id)).containsExactly("41", "43");
        assertThat(outboxWorker.processNext()).isTrue();
        assertThat(outboxWorker.processNext()).isTrue();
        assertThat(outboxWorker.processNext()).isFalse();
        assertThat(db.queryForList("""
                SELECT user_id FROM notifications WHERE notification_type='ROLE_REQUEST_SUBMITTED' ORDER BY user_id
                """, Long.class)).containsExactly(41L, 43L);
    }

    @Test void roleRequestRoutesEnforceCurrentFullSessionsAndStrictBodies() throws Exception {
        String student = access(TARGET);
        String admin = access(ADMIN);
        assertProblem(submitRoleRequest(null, "MANAGEMENT"), 401, "AUTHENTICATION_REQUIRED");
        assertProblem(submitRoleRequest(flow(), "MANAGEMENT"), 403, "ACCESS_DENIED");
        assertProblem(submitRoleRequest(admin, "MANAGEMENT"), 403, "ACCESS_DENIED");
        for (String invalid : List.of("""
                {"requestedRole":"ADMIN"}
                """, """
                {"requestedRole":"SUB_MANAGEMENT","userId":"41"}
                """, """
                {"requestedRole":"MANAGEMENT","requestedRole":"SUB_MANAGEMENT"}
                """, """
                {"requestedRole":null}
                """, """
                {"requestedRole":"MANAGEMENT"} {}
                """, "{}")) {
            assertProblem(roleRequestPost(student, MY_ROLE_REQUESTS, invalid), 400, "VALIDATION_FAILED");
        }
        assertProblem(roleRequestGet(student, ADMIN_ROLE_REQUESTS), 403, "ACCESS_DENIED");
        assertProblem(roleRequestGet(student, ADMIN_ROLE_REQUESTS + "/99999"), 403, "ACCESS_DENIED");
        assertProblem(decideRoleRequest(student, "99999", "APPROVE"), 403, "ACCESS_DENIED");
        assertProblem(decideRoleRequest(admin, "99999", "APPROVE"), 404, "ROLE_REQUEST_NOT_FOUND");
        assertProblem(roleRequestGet(admin, ADMIN_ROLE_REQUESTS + "/18446744073709551616"), 400, "VALIDATION_FAILED");
        assertProblem(roleRequestGet(admin, ADMIN_ROLE_REQUESTS + "?limit=1&limit=2"), 400, "VALIDATION_FAILED");
        assertProblem(decideRoleRequest(admin, "99999", "APPROVED"), 400, "VALIDATION_FAILED");
        assertProblem(roleRequestPost(admin, ADMIN_ROLE_REQUESTS + "/1/decision", """
                {"decision":"APPROVE","expectedRoleVersion":"0"}
                """), 400, "VALIDATION_FAILED");
        db.update("UPDATE users SET role='SUB_MANAGEMENT' WHERE id=?", TARGET);
        assertProblem(submitRoleRequest(student, "MANAGEMENT"), 403, "ACCESS_DENIED");
        db.update("UPDATE users SET role='MANAGEMENT' WHERE id=?", TARGET);
        assertProblem(submitRoleRequest(student, "MANAGEMENT"), 403, "ACCESS_DENIED");
        db.update("UPDATE users SET role='STUDENT',status='DISABLED' WHERE id=?", TARGET);
        assertProblem(submitRoleRequest(student, "MANAGEMENT"), 403, "ACCOUNT_DISABLED");
        db.update("UPDATE users SET status='ACTIVE' WHERE id=?", TARGET);
        db.update("UPDATE auth_sessions SET revoked_at=UTC_TIMESTAMP(6) WHERE id=?", TARGET);
        assertProblem(submitRoleRequest(student, "MANAGEMENT"), 401, "AUTHENTICATION_REQUIRED");
        assertThat(db.queryForObject("SELECT count(*) FROM role_requests", Integer.class)).isZero();
        assertCounts(0);
    }

    @Test void roleRequestRejectionPreservesHistoryAndAllowsANewRequest() throws Exception {
        String student = access(TARGET);
        String admin = access(ADMIN);
        account(43, "STUDENT", "GOOGLE");
        String other = access(43);
        String firstId = requestId(submitRoleRequest(student, "MANAGEMENT").andExpect(status().isCreated()));
        String otherId = requestId(submitRoleRequest(other, "SUB_MANAGEMENT").andExpect(status().isCreated()));
        roleRequestGet(admin, ADMIN_ROLE_REQUESTS + "?limit=1").andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].requestId").value(firstId))
                .andExpect(jsonPath("$.nextCursor").value(firstId));
        roleRequestGet(admin, ADMIN_ROLE_REQUESTS + "?limit=1&cursor=" + firstId).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].requestId").value(otherId))
                .andExpect(jsonPath("$.nextCursor").isEmpty());
        roleRequestGet(admin, ADMIN_ROLE_REQUESTS + "/" + firstId).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"));
        decideRoleRequest(admin, firstId, "REJECT").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.decidedAt").isNotEmpty());
        assertRole(TARGET, "STUDENT", "0");
        assertProblem(decideRoleRequest(admin, firstId, "APPROVE"), 409, "ROLE_REQUEST_ALREADY_DECIDED");
        roleRequestGet(admin, ADMIN_ROLE_REQUESTS).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].requestId").value(otherId))
                .andExpect(jsonPath("$.items[1]").doesNotExist());
        String thirdId = requestId(submitRoleRequest(student, "SUB_MANAGEMENT").andExpect(status().isCreated()));
        roleRequestGet(student, MY_ROLE_REQUESTS + "?limit=1").andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].requestId").value(firstId))
                .andExpect(jsonPath("$.items[0].status").value("REJECTED"))
                .andExpect(jsonPath("$.nextCursor").value(firstId));
        roleRequestGet(student, MY_ROLE_REQUESTS + "?cursor=" + firstId).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].requestId").value(thirdId))
                .andExpect(jsonPath("$.items[1]").doesNotExist());
        assertThat(requestAuditStatuses()).containsExactly("REJECTED");
        assertThat(decisionNoticeCount()).isEqualTo(1);
    }

    @Test void roleRequestApprovalUpdatesCurrentAuthorityAndCorrelatesExactlyOneOutcomeNotice() throws Exception {
        String student = access(TARGET);
        String admin = access(ADMIN);
        String id = requestId(submitRoleRequest(student, "MANAGEMENT").andExpect(status().isCreated()));
        decideRoleRequest(admin, id, "APPROVE").andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.currentRole").value("MANAGEMENT"))
                .andExpect(jsonPath("$.roleVersion").value("1"))
                .andExpect(jsonPath("$.status").value("APPROVED"));
        assertRole(TARGET, "MANAGEMENT", "1");
        roleRequestGet(student, "/api/v1/me/authorization").andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("MANAGEMENT"));
        roleRequestGet(student, MY_ROLE_REQUESTS).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].status").value("APPROVED"));
        assertProblem(submitRoleRequest(student, "SUB_MANAGEMENT"), 403, "ACCESS_DENIED");
        assertProblem(decideRoleRequest(admin, id, "APPROVE"), 409, "ROLE_REQUEST_ALREADY_DECIDED");
        assertThat(requestAuditStatuses()).containsExactly("APPROVED");
        var correlation = db.queryForObject("SELECT correlation_id FROM audit_events WHERE action='ROLE_CHANGED'",
                String.class);
        var decisionAudit = db.queryForMap("""
                SELECT actor_user_id,target_id,correlation_id FROM audit_events WHERE action='ROLE_REQUEST_DECIDED'
                """);
        assertThat(decisionAudit).containsEntry("target_id", id).containsEntry("correlation_id", correlation);
        assertThat(decisionAudit.get("actor_user_id").toString()).isEqualTo("41");
        assertThat(db.queryForMap("""
                SELECT payload->>'$.recipientId' AS recipient, aggregate_id, deduplication_key
                FROM outbox_events WHERE payload->>'$.kind'='ROLE_REQUEST_DECIDED'
                """)).containsEntry("recipient", "42").containsEntry("aggregate_id", id)
                .containsEntry("deduplication_key", "inbox:" + correlation + ":42");
        assertThat(outboxWorker.processNext()).isTrue();
        assertThat(outboxWorker.processNext()).isTrue();
        assertThat(db.queryForObject("""
                SELECT user_id FROM notifications WHERE notification_type='ROLE_REQUEST_DECIDED'
                """, Long.class)).isEqualTo(TARGET);
        change(admin, TARGET, "STUDENT", "1").andExpect(status().isOk());
        submitRoleRequest(student, "SUB_MANAGEMENT").andExpect(status().isCreated());
    }

    @Test void roleRequestApprovalLeavesTheRequestPendingUntilAllOtherPrerequisitesAreResolved() throws Exception {
        String admin = access(ADMIN);
        String id = requestId(submitRoleRequest(access(TARGET), "SUB_MANAGEMENT").andExpect(status().isCreated()));
        assertProblem(change(admin, TARGET, "MANAGEMENT", "0"), 409, "PENDING_REQUESTS_REQUIRE_RESOLUTION");
        db.update("""
                INSERT INTO channels (id,name,name_normalized,creator_user_id,version,created_at,updated_at)
                VALUES (50,'Request Fixture','request fixture',?,1,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """, TARGET);
        db.update("INSERT INTO channel_memberships (channel_id,user_id,joined_at) VALUES (50,?,UTC_TIMESTAMP(6))", TARGET);
        db.update("UPDATE channels SET owner_user_id=? WHERE id=50", TARGET);
        assertProblem(decideRoleRequest(admin, id, "APPROVE"), 409, "MEMBERSHIP_EXIT_REQUIRED");
        db.update("UPDATE channels SET owner_user_id=NULL WHERE id=50");
        db.update("DELETE FROM channel_memberships WHERE user_id=?", TARGET);
        db.update("""
                INSERT INTO membership_requests (requester_user_id,target_channel_id,target_channel_id_snapshot,
                                                 request_type,status,requested_at)
                VALUES (?,50,50,'JOIN','PENDING',UTC_TIMESTAMP(6))
                """, TARGET);
        assertProblem(decideRoleRequest(admin, id, "APPROVE"), 409, "PENDING_REQUESTS_REQUIRE_RESOLUTION");
        db.update("UPDATE membership_requests SET status='REJECTED'");
        db.update("""
                INSERT INTO role_requests (requester_user_id,requested_role,status,created_at)
                VALUES (?,'MANAGEMENT','PENDING',UTC_TIMESTAMP(6))
                """, TARGET);
        assertProblem(decideRoleRequest(admin, id, "APPROVE"), 409, "PENDING_REQUESTS_REQUIRE_RESOLUTION");
        db.update("UPDATE role_requests SET status='REJECTED' WHERE id<>?", new BigDecimal(id));
        db.update("UPDATE users SET role='MANAGEMENT',role_version=1 WHERE id=?", TARGET);
        assertProblem(decideRoleRequest(admin, id, "APPROVE"), 409, "TARGET_NOT_ELIGIBLE");
        assertThat(requestAuditStatuses()).isEmpty();
        assertThat(decisionNoticeCount()).isZero();
        roleRequestGet(admin, ADMIN_ROLE_REQUESTS + "/" + id).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"));
        assertRole(TARGET, "MANAGEMENT", "1");
        decideRoleRequest(admin, id, "REJECT").andExpect(status().isOk());
        assertRole(TARGET, "MANAGEMENT", "1");
    }

    @Test void concurrentRoleRequestSubmissionsShareOnePendingRequestAndOneNotification() throws Exception {
        String student = access(TARGET);
        var start = new CyclicBarrier(2);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var first = threads.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return submitRoleRequest(student, "MANAGEMENT");
            });
            var second = threads.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return submitRoleRequest(student, "MANAGEMENT");
            });
            var left = first.get(10, TimeUnit.SECONDS);
            var right = second.get(10, TimeUnit.SECONDS);
            assertThat(List.of(responseStatus(left), responseStatus(right))).containsExactlyInAnyOrder(201, 200);
            assertThat(requestId(left)).isEqualTo(requestId(right));
        }
        assertThat(db.queryForObject("SELECT count(*) FROM role_requests", Integer.class)).isEqualTo(1);
        assertThat(db.queryForObject("SELECT count(*) FROM outbox_events", Integer.class)).isEqualTo(1);
        assertProblem(submitRoleRequest(student, "SUB_MANAGEMENT"), 409, "ROLE_REQUEST_ALREADY_PENDING");
    }

    @Test void concurrentRoleRequestDecisionsCommitOnlyOneTerminalOutcome() throws Exception {
        account(43, "ADMIN", "GOOGLE");
        String id = requestId(submitRoleRequest(access(TARGET), "MANAGEMENT"));
        String firstAdmin = access(ADMIN);
        String secondAdmin = access(43);
        var start = new CyclicBarrier(2);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var approve = threads.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return decideRoleRequest(firstAdmin, id, "APPROVE");
            });
            var reject = threads.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return decideRoleRequest(secondAdmin, id, "REJECT");
            });
            var approval = approve.get(10, TimeUnit.SECONDS);
            var rejection = reject.get(10, TimeUnit.SECONDS);
            assertThat(List.of(responseStatus(approval), responseStatus(rejection))).containsExactlyInAnyOrder(200, 409);
            if (responseStatus(approval) == 200) {
                assertProblem(rejection, 409, "ROLE_REQUEST_ALREADY_DECIDED");
                assertRole(TARGET, "MANAGEMENT", "1");
                assertThat(requestAuditStatuses()).containsExactly("APPROVED");
            } else {
                assertProblem(approval, 409, "ROLE_REQUEST_ALREADY_DECIDED");
                assertRole(TARGET, "STUDENT", "0");
                assertThat(requestAuditStatuses()).containsExactly("REJECTED");
            }
        }
        assertThat(decisionNoticeCount()).isEqualTo(1);
    }

    @Test void roleRequestPersistenceFailuresRollbackSubmissionAndApproval() throws Exception {
        String student = access(TARGET);
        String admin = access(ADMIN);
        NotificationOutbox outbox = AopTestUtils.getUltimateTargetObject(notices);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new DataAccessResourceFailureException("private request outbox failure");
        }).when(outbox).enqueue(any(), any());
        submitRoleRequest(student, "MANAGEMENT").andExpect(problem(503, "ROLE_REQUEST_UNAVAILABLE"))
                .andExpect(content().string(not(containsString("private"))));
        assertThat(db.queryForObject("SELECT count(*) FROM role_requests", Integer.class)).isZero();
        assertCounts(0);
        doCallRealMethod().when(outbox).enqueue(any(), any());
        String id = requestId(submitRoleRequest(student, "MANAGEMENT").andExpect(status().isCreated()));
        AuditWriter writer = AopTestUtils.getUltimateTargetObject(audit);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new DataAccessResourceFailureException("private request audit failure");
        }).doCallRealMethod().when(writer).recordRoleRequestDecision(any(), any(), anyBoolean(), any());
        assertProblem(decideRoleRequest(admin, id, "APPROVE"), 503, "ROLE_REQUEST_UNAVAILABLE");
        assertPendingWithoutDecision(admin, id);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new DataAccessResourceFailureException("private request outbox failure");
        }).doCallRealMethod().when(outbox).enqueue(any(), any());
        assertProblem(decideRoleRequest(admin, id, "APPROVE"), 503, "ROLE_REQUEST_UNAVAILABLE");
        assertPendingWithoutDecision(admin, id);
        decideRoleRequest(admin, id, "APPROVE").andExpect(status().isOk());
    }

    private void assertPendingWithoutDecision(String admin, String id) throws Exception {
        assertRole(TARGET, "STUDENT", "0");
        roleRequestGet(admin, ADMIN_ROLE_REQUESTS + "/" + id).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"));
        assertThat(db.queryForObject("SELECT count(*) FROM audit_events", Integer.class)).isZero();
        assertThat(decisionNoticeCount()).isZero();
    }

    private ResultActions submitRoleRequest(String bearer, String role) throws Exception {
        return roleRequestPost(bearer, MY_ROLE_REQUESTS, """
                {"requestedRole":"%s"}
                """.formatted(role));
    }

    private ResultActions decideRoleRequest(String bearer, String id, String decision) throws Exception {
        return roleRequestPost(bearer, ADMIN_ROLE_REQUESTS + "/" + id + "/decision", """
                {"decision":"%s"}
                """.formatted(decision));
    }

    private ResultActions roleRequestPost(String bearer, String path, String body) throws Exception {
        var request = post(path).contentType(MediaType.APPLICATION_JSON).content(body);
        if (bearer != null) request.header("Authorization", "Bearer " + bearer);
        return http.perform(request);
    }

    private ResultActions roleRequestGet(String bearer, String path) throws Exception {
        return http.perform(get(path).header("Authorization", "Bearer " + bearer));
    }

    private static String requestId(ResultActions response) throws Exception {
        return tools.jackson.databind.json.JsonMapper.shared()
                .readTree(response.andReturn().getResponse().getContentAsString()).get("requestId").asString();
    }

    private static int responseStatus(ResultActions response) {
        return response.andReturn().getResponse().getStatus();
    }

    private List<String> requestAuditStatuses() {
        return db.queryForList("SELECT details->>'$.status' FROM audit_events WHERE action='ROLE_REQUEST_DECIDED'",
                String.class);
    }

    private int decisionNoticeCount() {
        return db.queryForObject("SELECT count(*) FROM outbox_events WHERE payload->>'$.kind'='ROLE_REQUEST_DECIDED'",
                Integer.class);
    }

    @Test void institutionalPolicyRequiresAFullCurrentAdminSessionForReadAndUpdate() throws Exception {
        storeInstitutionalPolicy();
        access(ADMIN);
        access(TARGET);
        var admin = session(ADMIN);
        assertThat(policySettings.read(admin).revision()).isEqualTo(BigInteger.ONE);
        flow();
        var restricted = new RegistrationFlow(BigInteger.valueOf(ADMIN), BigInteger.valueOf(51), new byte[32]);
        for (var principal : java.util.Arrays.asList(null, restricted, session(TARGET))) {
            assertThatThrownBy(() -> policySettings.read(principal)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> policySettings.replace(principal, BigInteger.ONE, "S[0-9]{4}", List.of("new.example")))
                    .isInstanceOf(AccessDeniedException.class);
        }
        for (String role : List.of("SUB_MANAGEMENT", "MANAGEMENT")) {
            db.update("UPDATE users SET role=? WHERE id=?", role, TARGET);
            assertThatThrownBy(() -> policySettings.read(session(TARGET))).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> policySettings.replace(session(TARGET), BigInteger.ONE, "S[0-9]{4}",
                    List.of("new.example"))).isInstanceOf(AccessDeniedException.class);
        }
        db.update("""
                UPDATE auth_sessions SET created_at=UTC_TIMESTAMP(6)-INTERVAL 1 DAY,expires_at=UTC_TIMESTAMP(6)
                WHERE id=?
                """, ADMIN);
        assertThatThrownBy(() -> policySettings.read(admin)).isInstanceOf(AccessDeniedException.class);
        db.update("""
                UPDATE auth_sessions SET expires_at=UTC_TIMESTAMP(6)+INTERVAL 1 DAY,revoked_at=UTC_TIMESTAMP(6) WHERE id=?
                """, ADMIN);
        assertThatThrownBy(() -> policySettings.replace(admin, BigInteger.ONE, "S[0-9]{4}", List.of("new.example")))
                .isInstanceOf(AccessDeniedException.class);
        assertCounts(0);
    }

    @Test void institutionalPolicyUpdateNormalizesDomainsAndRecordsOneRevisionAndBoundedAudit() throws Exception {
        storeInstitutionalPolicy();
        access(ADMIN);
        var admin = session(ADMIN);
        var initial = policySettings.read(admin);
        assertThat(initial.studentIdPattern()).isEqualTo("R[0-9]{4}");
        assertThat(initial.allowedEmailDomains()).containsExactly("rsu.ac.th");
        var updated = policySettings.replace(admin, BigInteger.ONE, "^N[0-9]{3,5}$",
                List.of(" SECOND.EXAMPLE ", "New.Example"));
        assertThat(updated.revision()).isEqualTo(BigInteger.TWO);
        assertThat(updated.allowedEmailDomains()).containsExactly("new.example", "second.example");
        assertThat(updated).isEqualTo(policySettings.read(admin));
        assertThat(policySettings.replace(admin, BigInteger.TWO, "^N[0-9]{3,5}$",
                List.of("new.example", " SECOND.EXAMPLE "))).isEqualTo(updated);
        assertPolicyFailure(() -> policySettings.replace(admin, BigInteger.ONE, "^N[0-9]{3,5}$",
                List.of("new.example", "second.example")), Failure.STALE_POLICY_REVISION);
        assertThat(db.queryForObject("SELECT updated_by_user_id FROM institutional_policies", Long.class)).isEqualTo(ADMIN);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM institutional_policies", Integer.class)).isOne();
        var event = db.queryForMap("""
                SELECT actor_user_id,action,target_type,target_id,correlation_id,
                       JSON_LENGTH(details) AS detail_count,details->>'$.previousRevision' AS previous_revision,
                       details->>'$.revision' AS revision,occurred_at
                FROM audit_events
                """);
        assertThat(event).containsEntry("action", "INSTITUTIONAL_POLICY_CHANGED")
                .containsEntry("target_type", "INSTITUTIONAL_POLICY").containsEntry("target_id", "1")
                .containsEntry("previous_revision", "1").containsEntry("revision", "2");
        assertThat(event.get("actor_user_id").toString()).isEqualTo("41");
        assertThat(event.get("detail_count").toString()).isEqualTo("2");
        assertThat(UUID.fromString(event.get("correlation_id").toString())).isNotNull();
        assertThat(event.get("occurred_at")).isNotNull();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM outbox_events", Integer.class)).isZero();
    }

    @Test void institutionalPolicyRejectsInvalidPatternsAndAllowListsWithoutChangingTheEffectiveRow() throws Exception {
        storeInstitutionalPolicy();
        access(ADMIN);
        var admin = session(ADMIN);
        var initial = policySettings.read(admin);
        for (String invalid : List.of("", "(A+)+", "[0-9]{4,}", "A{1,3}B{1,3}", "[z-a]", "A{65}",
                "x".repeat(513), "^A")) {
            assertPolicyFailure(() -> policySettings.replace(admin, BigInteger.ONE, invalid, List.of("new.example")),
                    Failure.INVALID_STUDENT_ID_PATTERN);
        }
        for (List<String> invalid : List.of(List.<String>of(), List.of(""), List.of("domain"),
                List.of("new.example", " NEW.EXAMPLE "), List.of("*.example.org"), List.of("mail@new.example"),
                List.of("new.example."), List.of("https://new.example"), List.of("127.0.0.1"),
                List.of("a".repeat(64) + ".example"), List.of("-new.example"), List.of("new.example\n"))) {
            assertPolicyFailure(() -> policySettings.replace(admin, BigInteger.ONE, "A[0-9]{4}", invalid),
                    Failure.INVALID_EMAIL_DOMAINS);
        }
        assertThat(policySettings.read(admin)).isEqualTo(initial);
        assertCounts(0);
    }

    @Test void institutionalPolicyFailsClosedForMissingAmbiguousOrExhaustedPolicy() throws Exception {
        access(ADMIN);
        var admin = session(ADMIN);
        assertPolicyFailure(() -> policySettings.read(admin), Failure.INSTITUTIONAL_POLICY_UNAVAILABLE);
        assertPolicyFailure(() -> policySettings.replace(admin, BigInteger.ONE, "A[0-9]{4}", List.of("new.example")),
                Failure.INSTITUTIONAL_POLICY_UNAVAILABLE);
        storeInstitutionalPolicy();
        db.update("""
                INSERT INTO institutional_policies(student_id_pattern,allowed_email_domains,revision,updated_at)
                VALUES ('A[0-9]{4}',JSON_ARRAY('new.example'),1,UTC_TIMESTAMP(6))
                """);
        assertPolicyFailure(() -> policySettings.read(admin), Failure.INSTITUTIONAL_POLICY_UNAVAILABLE);
        assertPolicyFailure(() -> policySettings.replace(admin, BigInteger.ONE, "B[0-9]{4}", List.of("new.example")),
                Failure.INSTITUTIONAL_POLICY_UNAVAILABLE);
        db.update("DELETE FROM institutional_policies WHERE id<>1");
        db.update("UPDATE institutional_policies SET revision=?", new BigDecimal(MAX_VERSION));
        assertPolicyFailure(() -> policySettings.replace(admin, new BigInteger(MAX_VERSION), "B[0-9]{4}",
                List.of("new.example")), Failure.INSTITUTIONAL_POLICY_UNAVAILABLE);
        assertThat(policySettings.read(admin).revision()).isEqualTo(new BigInteger(MAX_VERSION));
        assertCounts(0);
    }

    @Test void concurrentInstitutionalPolicyUpdatesAllowOnlyOneMatchingRevision() throws Exception {
        storeInstitutionalPolicy();
        account(43, "ADMIN", "GOOGLE");
        access(ADMIN);
        access(43);
        var start = new CyclicBarrier(2);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var first = threads.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return replacePolicyOrConflict(session(ADMIN), "first.example");
            });
            var second = threads.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return replacePolicyOrConflict(session(43), "second.example");
            });
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("2", Failure.STALE_POLICY_REVISION.name());
        }
        assertThat(policySettings.read(session(ADMIN)).revision()).isEqualTo(BigInteger.TWO);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM audit_events", Integer.class)).isOne();
    }

    @Test void institutionalPolicyUpdateRechecksAdminAfterConcurrentDemotion() throws Exception {
        storeInstitutionalPolicy();
        db.update("UPDATE users SET role='ADMIN' WHERE id=?", TARGET);
        String approvingAdmin = access(ADMIN);
        String demotedAdmin = access(TARGET);
        compete(() -> change(approvingAdmin, TARGET, "STUDENT", "0"),
                () -> replaceInstitutionalPolicy(demotedAdmin, institutionalPolicyBody("1")),
                problem(403, "ACCESS_DENIED"));
        assertThat(policySettings.read(session(ADMIN)).revision()).isEqualTo(BigInteger.ONE);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM audit_events WHERE action='INSTITUTIONAL_POLICY_CHANGED'",
                Integer.class)).isZero();
    }

    @Test void institutionalPolicyHttpReturnsCanonicalSettingsAndHandlesNoOpAndStaleRevisions() throws Exception {
        storeInstitutionalPolicy();
        String admin = access(ADMIN);
        var initial = readInstitutionalPolicy(admin).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store")).andReturn();
        var updatedAt = tools.jackson.databind.json.JsonMapper.shared()
                .readTree(initial.getResponse().getContentAsString()).get("updatedAt").asString();
        assertThat(java.time.Instant.parse(updatedAt)).isNotNull();
        content().json("""
                {"revision":"1","studentIdPattern":"R[0-9]{4}","allowedEmailDomains":["rsu.ac.th"],"updatedAt":"%s"}
                """.formatted(updatedAt), JsonCompareMode.STRICT)
                .match(initial);

        var updated = replaceInstitutionalPolicy(admin, institutionalPolicyBody("1"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.revision").value("2"))
                .andExpect(jsonPath("$.studentIdPattern").value("S[0-9]{4}"))
                .andExpect(jsonPath("$.allowedEmailDomains[0]").value("new.example"))
                .andReturn().getResponse().getContentAsString();
        readInstitutionalPolicy(admin).andExpect(status().isOk()).andExpect(content().json(updated, JsonCompareMode.STRICT));
        replaceInstitutionalPolicy(admin, institutionalPolicyBody("2")).andExpect(status().isOk())
                .andExpect(content().json(updated, JsonCompareMode.STRICT));
        assertProblem(replaceInstitutionalPolicy(admin, institutionalPolicyBody("1")), 409, "STALE_POLICY_REVISION");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM audit_events", Integer.class)).isOne();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM outbox_events", Integer.class)).isZero();
    }

    @Test void institutionalPolicyHttpRequiresAFullCurrentAdminSession() throws Exception {
        storeInstitutionalPolicy();
        String admin = access(ADMIN);
        String target = access(TARGET);
        String restricted = flow();
        assertProblem(readInstitutionalPolicy(null), 401, "AUTHENTICATION_REQUIRED");
        assertProblem(replaceInstitutionalPolicy(null, institutionalPolicyBody("1")), 401, "AUTHENTICATION_REQUIRED");
        assertProblem(readInstitutionalPolicy(restricted), 403, "ACCESS_DENIED");
        assertProblem(replaceInstitutionalPolicy(restricted, institutionalPolicyBody("1")), 403, "ACCESS_DENIED");
        for (Role role : List.of(Role.STUDENT, Role.SUB_MANAGEMENT, Role.MANAGEMENT)) {
            db.update("UPDATE users SET role=? WHERE id=?", role.name(), TARGET);
            assertProblem(readInstitutionalPolicy(target), 403, "ACCESS_DENIED");
            assertProblem(replaceInstitutionalPolicy(target, institutionalPolicyBody("1")), 403, "ACCESS_DENIED");
        }
        db.update("UPDATE auth_sessions SET revoked_at=UTC_TIMESTAMP(6) WHERE id=?", ADMIN);
        assertProblem(readInstitutionalPolicy(admin), 401, "AUTHENTICATION_REQUIRED");
        assertProblem(replaceInstitutionalPolicy(admin, institutionalPolicyBody("1")), 401, "AUTHENTICATION_REQUIRED");
        assertCounts(0);
    }

    @Test void institutionalPolicyHttpValidatesTheCompleteReplacementAndCanonicalUnsignedRevision() throws Exception {
        storeInstitutionalPolicy();
        String admin = access(ADMIN);
        for (String malformed : List.of(
                "{}",
                """
                {"expectedRevision":"1","studentIdPattern":"S[0-9]{4}"}
                """,
                """
                {"expectedRevision":"1","studentIdPattern":"S[0-9]{4}","allowedEmailDomains":[null]}
                """,
                """
                {"expectedRevision":"1","studentIdPattern":"S[0-9]{4}","allowedEmailDomains":"new.example"}
                """,
                """
                {"expectedRevision":"1","expectedRevision":"1","studentIdPattern":"S[0-9]{4}","allowedEmailDomains":[]}
                """,
                """
                {"expectedRevision":1,"studentIdPattern":"S[0-9]{4}","allowedEmailDomains":[]}
                """,
                """
                {"expectedRevision":"1","studentIdPattern":"S[0-9]{4}","allowedEmailDomains":[],"updatedBy":"41"}
                """, institutionalPolicyBody("01"), institutionalPolicyBody("18446744073709551616"),
                institutionalPolicyBody("1") + "{}")) {
            assertProblem(replaceInstitutionalPolicy(admin, malformed), 400, "VALIDATION_FAILED");
        }
        assertProblem(replaceInstitutionalPolicy(admin, """
                {"expectedRevision":"1","studentIdPattern":"S[0-9]{4}","allowedEmailDomains":["NEW.EXAMPLE","new.example"]}
                """), 400, "INVALID_EMAIL_DOMAINS");
        assertProblem(replaceInstitutionalPolicy(admin, """
                {"expectedRevision":"1","studentIdPattern":"(A+)+","allowedEmailDomains":["new.example"]}
                """), 400, "INVALID_STUDENT_ID_PATTERN");
        assertThat(policySettings.read(session(ADMIN)).revision()).isEqualTo(BigInteger.ONE);
        assertCounts(0);
    }

    @Test void institutionalPolicyHttpSanitizesUnavailablePolicyAndRollsBackAuditFailure() throws Exception {
        String admin = access(ADMIN);
        assertProblem(readInstitutionalPolicy(admin), 503, "INSTITUTIONAL_POLICY_UNAVAILABLE");
        assertProblem(replaceInstitutionalPolicy(admin, institutionalPolicyBody("1")), 503,
                "INSTITUTIONAL_POLICY_UNAVAILABLE");
        storeInstitutionalPolicy();
        AuditWriter writer = AopTestUtils.getUltimateTargetObject(audit);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new DataAccessResourceFailureException("private policy audit failure");
        }).when(writer).recordInstitutionalPolicyChange(any(), any(), any(), any(), any());
        replaceInstitutionalPolicy(admin, institutionalPolicyBody("1"))
                .andExpect(problem(503, "INSTITUTIONAL_POLICY_UNAVAILABLE"))
                .andExpect(content().string(not(containsString("private"))));
        readInstitutionalPolicy(admin).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value("1"))
                .andExpect(jsonPath("$.allowedEmailDomains[0]").value("rsu.ac.th"));
        assertCounts(0);
    }

    private ResultActions readInstitutionalPolicy(String bearer) throws Exception {
        var request = get(INSTITUTIONAL_POLICY);
        if (bearer != null) request.header("Authorization", "Bearer " + bearer);
        return http.perform(request);
    }

    private ResultActions replaceInstitutionalPolicy(String bearer, String body) throws Exception {
        var request = put(INSTITUTIONAL_POLICY).contentType(MediaType.APPLICATION_JSON).content(body);
        if (bearer != null) request.header("Authorization", "Bearer " + bearer);
        return http.perform(request);
    }

    private static String institutionalPolicyBody(String revision) {
        return """
                {"expectedRevision":"%s","studentIdPattern":"S[0-9]{4}","allowedEmailDomains":[" New.Example "]}
                """.formatted(revision);
    }

    @Test void institutionalPolicyAuditFailureRollsBackTheEffectivePolicy() throws Exception {
        storeInstitutionalPolicy();
        access(ADMIN);
        var admin = session(ADMIN);
        var initial = policySettings.read(admin);
        AuditWriter writer = AopTestUtils.getUltimateTargetObject(audit);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new DataAccessResourceFailureException("private audit fixture");
        }).doCallRealMethod().when(writer).recordInstitutionalPolicyChange(any(), any(), any(), any(), any());
        assertThatThrownBy(() -> policySettings.replace(admin, BigInteger.ONE, "A[0-9]{4}", List.of("new.example")))
                .isInstanceOf(DataAccessResourceFailureException.class);
        assertThat(policySettings.read(admin)).isEqualTo(initial);
        assertCounts(0);
        assertThat(policySettings.replace(admin, BigInteger.ONE, "A[0-9]{4}", List.of("new.example")).revision())
                .isEqualTo(BigInteger.TWO);
    }

    private void storeInstitutionalPolicy() {
        db.update("""
                INSERT INTO institutional_policies(id,student_id_pattern,allowed_email_domains,revision,updated_at)
                VALUES (1,'R[0-9]{4}',JSON_ARRAY('rsu.ac.th'),1,UTC_TIMESTAMP(6))
                """);
    }

    private static AccessSession session(long userId) {
        var id = BigInteger.valueOf(userId);
        return new AccessSession(id, id);
    }

    private static void assertPolicyFailure(org.assertj.core.api.ThrowableAssert.ThrowingCallable operation,
                                            Failure failure) {
        assertThatThrownBy(operation).isInstanceOfSatisfying(Rejected.class,
                rejection -> assertThat(rejection.failure()).isEqualTo(failure));
    }

    private String replacePolicyOrConflict(AccessSession admin, String domain) {
        try {
            return policySettings.replace(admin, BigInteger.ONE, "S[0-9]{4}", List.of(domain)).revision().toString();
        } catch (Rejected rejected) {
            return rejected.failure().name();
        }
    }

    private void verifyRollbackAndRetry() throws Exception {
        String actor = access(ADMIN);
        change(actor, TARGET, "ADMIN", "0").andExpect(problem(503, "ROLE_CHANGE_UNAVAILABLE"))
                .andExpect(content().string(not(containsString("private"))));
        assertRole(TARGET, "STUDENT", "0");
        assertCounts(0);
        change(actor, TARGET, "ADMIN", "0").andExpect(status().isOk());
        assertRole(TARGET, "ADMIN", "1");
        assertCounts(1);
    }

    @FunctionalInterface
    private interface Attempt {
        ResultActions run() throws Exception;
    }

    private void compete(Attempt first, Attempt second, ResultMatcher expectedSecond) throws Exception {
        var firstHasMutated = new CountDownLatch(1);
        var secondAtGuard = new CountDownLatch(1);
        var releaseFirst = new CountDownLatch(1);
        var guardAttempts = new AtomicInteger();
        RoleAssignmentStore store = AopTestUtils.getUltimateTargetObject(roles);
        AuditWriter writer = AopTestUtils.getUltimateTargetObject(audit);
        doAnswer(invocation -> {
            if (guardAttempts.incrementAndGet() == 2) secondAtGuard.countDown();
            return invocation.callRealMethod();
        }).when(store).lockGuard();
        doAnswer(invocation -> {
            firstHasMutated.countDown();
            await(releaseFirst);
            return invocation.callRealMethod();
        }).doCallRealMethod().when(writer).recordRoleChanged(any(), any(), any(), any(), any(), any());
        try (var threads = Executors.newFixedThreadPool(2)) {
            var committed = threads.submit(first::run);
            try {
                await(firstHasMutated);
                var competing = threads.submit(second::run);
                await(secondAtGuard);
                releaseFirst.countDown();
                committed.get(10, TimeUnit.SECONDS).andExpect(status().isOk());
                competing.get(10, TimeUnit.SECONDS).andExpect(expectedSecond);
            } finally {
                releaseFirst.countDown();
            }
        }
    }

    private static void await(CountDownLatch latch) throws InterruptedException {
        assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
    }

    private void account(long id, String role, String provider) {
        db.update("""
                INSERT INTO users (id,role,status,university_email,email_verified_at,created_at,updated_at)
                VALUES (?,?,'ACTIVE',?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """, id, role, "fixture-" + id + "@example.edu");
        db.update("""
                INSERT INTO provider_identities (user_id,provider,provider_subject,linked_at)
                VALUES (?,?,?,UTC_TIMESTAMP(6))
                """, id, provider, "fixture-" + id);
    }

    private String access(long id) throws Exception {
        db.update("""
                INSERT INTO trusted_devices (id,user_id,device_key_hash,public_key_jwk,verified_at)
                VALUES (?,?,?,?,UTC_TIMESTAMP(6))
                """, id, id, HexFormat.of().formatHex(deviceKey.computeThumbprint().decode()), deviceKey.toJSONString());
        db.update("""
                INSERT INTO auth_sessions (id,user_id,device_id,refresh_token_hash,created_at,expires_at)
                VALUES (?,?,?,SHA2(?,256),UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)+INTERVAL 1 DAY)
                """, id, id, id, "fixture-" + id);
        var key = BigInteger.valueOf(id);
        return tokens.issueAccess(key, key);
    }

    private String flow() {
        var flowToken = tokens.newFlowTokenId();
        db.update("""
                INSERT INTO provider_auth_challenges
                (id,provider,purpose,challenge_id_digest,nonce_digest,created_at,expires_at,consumed_at)
                VALUES (51,'GOOGLE','SIGN_IN',UNHEX(SHA2('challenge',256)),UNHEX(SHA2('nonce',256)),UTC_TIMESTAMP(6),
                        UTC_TIMESTAMP(6)+INTERVAL 5 MINUTE,UTC_TIMESTAMP(6))
                """);
        db.update("""
                INSERT INTO auth_flows (id,user_id,source_challenge_id,flow_jti_digest,created_at,expires_at)
                VALUES (51,?,51,?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)+INTERVAL 15 MINUTE)
                """, ADMIN, flowToken.digest());
        return tokens.issueFlow(BigInteger.valueOf(ADMIN), BigInteger.valueOf(51), flowToken);
    }

    private ResultActions change(String bearer, long targetId, String role, String version) throws Exception {
        return rawChange(bearer, USERS + targetId + "/role", body(role, version));
    }

    private static String body(String role, String version) {
        return """
                {"targetRole":"%s","expectedRoleVersion":"%s"}
                """.formatted(role, version);
    }

    private ResultActions rawChange(String bearer, String path, String body) throws Exception {
        var request = put(path).contentType(MediaType.APPLICATION_JSON).content(body);
        if (bearer != null) request.header("Authorization", "Bearer " + bearer);
        return http.perform(request);
    }

    private static void assertProblem(ResultActions response, int status, String code) throws Exception {
        response.andExpect(problem(status, code));
    }

    private static ResultMatcher problem(int status, String code) {
        return result -> {
            status().is(status).match(result);
            header().string("Cache-Control", "no-store").match(result);
            content().contentType(MediaType.APPLICATION_PROBLEM_JSON).match(result);
            content().json("""
                    {"type":"about:blank","title":"%s","status":%d,"code":"%s","traceId":"%s"}
                    """.formatted(org.springframework.http.HttpStatus.valueOf(status).getReasonPhrase(), status, code,
                    UUID.fromString(tools.jackson.databind.json.JsonMapper.shared()
                            .readTree(result.getResponse().getContentAsString()).get("traceId").asString())),
                    JsonCompareMode.STRICT).match(result);
        };
    }

    private void assertRole(long id, String role, String version) {
        assertThat(db.queryForObject("SELECT role FROM users WHERE id=?", String.class, id)).isEqualTo(role);
        assertThat(db.queryForObject("SELECT role_version FROM users WHERE id=?", BigDecimal.class, id))
                .isEqualByComparingTo(version);
    }

    private void setVersion(long id, String version) {
        db.update("UPDATE users SET role_version=? WHERE id=?", new BigDecimal(version), id);
    }

    private void assertCounts(int expected) {
        assertThat(db.queryForObject("SELECT count(*) FROM audit_events", Integer.class)).isEqualTo(expected);
        assertThat(db.queryForObject("SELECT count(*) FROM outbox_events", Integer.class)).isEqualTo(expected);
    }
}
