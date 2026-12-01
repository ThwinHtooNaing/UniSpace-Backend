package com.unispace.administration;

import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.unispace.administration.application.FirstAdminApprovalAuthority;
import com.unispace.administration.application.FirstAdminApprovalAuthority.ApprovedGrant;
import com.unispace.administration.application.FirstAdminApprovalAuthority.Nomination;
import com.unispace.administration.application.FirstAdminCandidateCheck;
import com.unispace.administration.application.FirstAdminProvisioningService;
import com.unispace.administration.application.FirstAdminProvisioningService.Result;
import com.unispace.administration.application.InitialPolicySeedService;
import com.unispace.administration.application.PolicySeedApprovalAuthority;
import com.unispace.administration.application.PolicySeedApprovalAuthority.Operator;
import com.unispace.administration.infrastructure.OperatorCommand;
import com.unispace.administration.persistence.FirstAdminGrantStore;
import com.unispace.administration.persistence.InitialPolicySeedStore;
import com.unispace.audit.application.AuditWriter;
import com.unispace.identity.application.AuthenticationStateService;
import com.unispace.identity.application.AuthenticationStateService.Role;
import com.unispace.infrastructure.outbox.JdbcOutbox;
import com.unispace.notification.application.NotificationOutbox;
import com.unispace.notification.application.NotificationOutbox.Kind;
import com.unispace.notification.application.NotificationOutbox.Notice;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Date;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("test")
@EnabledIfSystemProperty(named = "unispace.mysql.tests", matches = "true")
@Testcontainers
class FirstAdminProvisioningTests {
    @Container
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");
    private static final AtomicLong IDS = new AtomicLong(100);
    private static final String CHANGE = "test/first-admin";
    private static final Operator OPERATOR = new Operator("deployment.example", "verified-operator-fixture");

    @Autowired FirstAdminProvisioningService service;
    @Autowired FirstAdminGrantStore store;
    @Autowired InitialPolicySeedStore policyStore;
    @Autowired FirstAdminCandidateCheck candidates;
    @Autowired AuditWriter audit;
    @Autowired NotificationOutbox notices;
    @Autowired AuthenticationStateService authentication;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JdbcTemplate db;
    @MockitoBean FirstAdminApprovalAuthority authority;
    @MockitoSpyBean JdbcOutbox outbox;
    private long user;
    private String email;
    private Nomination nomination;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", MYSQL::getJdbcUrl);
        properties.add("spring.datasource.username", MYSQL::getUsername);
        properties.add("spring.datasource.password", MYSQL::getPassword);
        properties.add("spring.flyway.url", MYSQL::getJdbcUrl);
        properties.add("spring.flyway.user", MYSQL::getUsername);
        properties.add("spring.flyway.password", MYSQL::getPassword);
    }

    @Test
    void approvedNonWebCommandSeedsPolicyThenGrantsTheEligibleNomination(@TempDir Path directory) throws Exception {
        var key = new RSAKeyGenerator(3072).keyID("operator-fixture").generate();
        var publicKeys = Files.writeString(directory.resolve("verification.json"), new JWKSet(key.toPublicJWK()).toString());
        var assertion = directory.resolve("approval");
        var properties = new MockEnvironment().withProperty("unispace.operator.issuer", OPERATOR.issuer())
                .withProperty("unispace.operator.target", "disposable")
                .withProperty("unispace.operator.verification-jwks", publicKeys.toString())
                .withProperty("unispace.operator.approval-file", assertion.toString())
                .withProperty("unispace.operator.designated-email", email)
                .withProperty("unispace.operator.student-id-pattern", "ST[0-9]{4}");
        var authorities = new StaticListableBeanFactory();
        var operations = new StaticListableBeanFactory();
        var command = new OperatorCommand(properties, operations.getBeanProvider(InitialPolicySeedService.class),
                operations.getBeanProvider(FirstAdminProvisioningService.class));
        authorities.addBean("approval", command);
        operations.addBean("policy", new InitialPolicySeedService(authorities.getBeanProvider(PolicySeedApprovalAuthority.class),
                policyStore, audit, transactions));
        operations.addBean("admin", new FirstAdminProvisioningService(authorities.getBeanProvider(FirstAdminApprovalAuthority.class),
                store, candidates, audit, notices, transactions));
        var args = new DefaultApplicationArguments();
        var seed = UUID.randomUUID();
        String digest = db.queryForObject("SELECT SHA2(?,256)", String.class, "rsu.ac.th\nST[0-9]{4}");
        try {
            approve(assertion, key, "INITIAL_POLICY_SEEDED", seed, "disposable", "policyDigest", digest);
            command.run(args);
            assertThat(db.queryForObject("SELECT student_id_pattern FROM institutional_policies", String.class)).isEqualTo("ST[0-9]{4}");
            approve(assertion, key, "FIRST_ADMIN_PROVISIONED", nomination.operationId(), "wrong-target",
                    "userId", nomination.userId().toString(), "sessionId", nomination.sessionId().toString());
            assertThatThrownBy(() -> command.run(args)).isInstanceOf(SecurityException.class);
            assertThat(authentication.accessRole(nomination.userId(), nomination.sessionId())).contains(Role.STUDENT);
            approve(assertion, key, "FIRST_ADMIN_PROVISIONED", nomination.operationId(), "disposable",
                    "userId", nomination.userId().toString(), "sessionId", nomination.sessionId().toString());
            command.run(args);
            command.run(args);
            assertThat(authentication.accessRole(nomination.userId(), nomination.sessionId())).contains(Role.ADMIN);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM operator_receipts", Integer.class)).isEqualTo(2);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM outbox_events", Integer.class)).isOne();
        } finally {
            db.update("DELETE FROM institutional_policies");
        }
    }

    private static void approve(Path assertion, RSAKey key, String kind, UUID id, String target, String... claims) throws Exception {
        var now = Instant.now();
        var approval = new JWTClaimsSet.Builder().issuer(OPERATOR.issuer()).subject(OPERATOR.subject())
                .audience("unispace-operator").issueTime(Date.from(now.minusSeconds(1)))
                .expirationTime(Date.from(now.plusSeconds(120))).claim("operation", kind)
                .claim("operationId", id.toString()).claim("target", target).claim("changeReference", CHANGE);
        for (int i = 0; i < claims.length; i += 2) approval.claim(claims[i], claims[i + 1]);
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), approval.build());
        jwt.sign(new RSASSASigner(key));
        Files.writeString(assertion, jwt.serialize());
    }

    @BeforeEach
    void prepare() throws Exception {
        db.update("DELETE FROM outbox_events");
        db.update("DELETE FROM audit_events");
        db.update("DELETE FROM operator_receipts");
        db.update("UPDATE users SET role='STUDENT' WHERE role='ADMIN'");
        db.update("""
                UPDATE administration_guard SET first_admin_operation_id=NULL,first_admin_user_id=NULL,
                    first_admin_provisioned_at=NULL,policy_seed_operation_id=NULL,policy_seeded_at=NULL
                """);
        user = IDS.incrementAndGet();
        email = "first-admin-fixture-" + user + "@rsu.ac.th";
        nomination = new Nomination(UUID.randomUUID(), CHANGE, BigInteger.valueOf(user), BigInteger.valueOf(user));
        seedCompletedEnrollment();
    }

    @Test
    void approvedExactIdentityProducesOneRoleVersionAuditReceiptAndOutboxEvent() {
        approve(nomination);
        assertThat(service.provision(nomination)).isEqualTo(Result.GRANTED);
        assertGrant();
        assertThat(authentication.accessRole(nomination.userId(), nomination.sessionId())).contains(Role.ADMIN);
    }

    @Test
    void acceptsANewDeviceOtpFromTheSameCompletedEnrollment() {
        approve(nomination);
        db.update("UPDATE users SET email_verified_at=email_verified_at-INTERVAL 1 DAY WHERE id=?", user);
        db.update("""
                UPDATE device_enrollments SET authorization_verified_at=authorization_verified_at-INTERVAL 1 SECOND,
                    created_at=created_at-INTERVAL 2 SECOND WHERE id=?
                """, user);
        db.update("UPDATE email_challenges SET purpose='NEW_DEVICE' WHERE id=?", user);
        assertThat(service.provision(nomination)).isEqualTo(Result.GRANTED);
        assertGrant();
    }

    @Test
    void rejectsMissingAuthorityUnapprovedChangeAndMissingAttribution() {
        var missing = new FirstAdminProvisioningService(
                new StaticListableBeanFactory().getBeanProvider(FirstAdminApprovalAuthority.class),
                store, candidates, audit, notices, transactions);
        assertThatThrownBy(() -> missing.provision(nomination)).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> service.provision(nomination)).isInstanceOf(SecurityException.class);
        when(authority.authorizeFirstAdmin(nomination))
                .thenReturn(Optional.of(new ApprovedGrant(new Operator("deployment.example", ""), email)));
        assertThatThrownBy(() -> service.provision(nomination)).isInstanceOf(SecurityException.class);
        assertNoGrant();
    }

    @Test
    void validatesOperationAndChangeReferenceBeforeConsultingApproval() {
        assertThatThrownBy(() -> service.provision(new Nomination(new UUID(0, 0), CHANGE,
                nomination.userId(), nomination.sessionId()))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.provision(new Nomination(nomination.operationId(), "",
                nomination.userId(), nomination.sessionId()))).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(authority);
        assertNoGrant();
    }

    @Test
    void addressMustMatchTheWholeVerifiedIdentityAndSessionMustBelongToNominee() {
        when(authority.authorizeFirstAdmin(nomination)).thenReturn(Optional.of(new ApprovedGrant(OPERATOR, "other@rsu.ac.th")));
        assertThatThrownBy(() -> service.provision(nomination)).isInstanceOf(SecurityException.class);
        when(authority.authorizeFirstAdmin(nomination)).thenReturn(Optional.of(new ApprovedGrant(OPERATOR, email + ".example")));
        assertThatThrownBy(() -> service.provision(nomination)).isInstanceOf(SecurityException.class);

        long other = IDS.incrementAndGet();
        db.update("""
                INSERT INTO users(id,role,status,email_verified_at,created_at,updated_at)
                VALUES (?,'STUDENT','ACTIVE',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """, other);
        var wrongUser = new Nomination(nomination.operationId(), CHANGE, BigInteger.valueOf(other), nomination.sessionId());
        approve(wrongUser);
        assertThatThrownBy(() -> service.provision(wrongUser)).isInstanceOf(SecurityException.class);
        var wrongSession = new Nomination(nomination.operationId(), CHANGE, nomination.userId(), BigInteger.valueOf(other));
        approve(wrongSession);
        assertThatThrownBy(() -> service.provision(wrongSession)).isInstanceOf(SecurityException.class);
        assertNoGrant();
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            account disabled | UPDATE users SET status='DISABLED' WHERE id=?
            verification absent | UPDATE users SET status='PENDING_EMAIL_VERIFICATION',email_verified_at=NULL WHERE id=?
            verification from the future | UPDATE users SET email_verified_at=UTC_TIMESTAMP(6)+INTERVAL 1 DAY WHERE id=?
            stored address differs | UPDATE users SET university_email='different@rsu.ac.th' WHERE id=?
            linked identity missing | DELETE FROM provider_identities WHERE user_id=?
            linked provider is Apple | UPDATE provider_identities SET provider='APPLE' WHERE user_id=?
            provider linked after session creation | UPDATE provider_identities SET linked_at=UTC_TIMESTAMP(6) WHERE user_id=?
            source provider is Apple | UPDATE provider_auth_challenges SET provider='APPLE' WHERE id=?
            provider proof was never consumed | UPDATE provider_auth_challenges SET consumed_at=NULL WHERE id=?
            provider proof is too old | UPDATE provider_auth_challenges SET created_at=UTC_TIMESTAMP(6)-INTERVAL 16 MINUTE,consumed_at=UTC_TIMESTAMP(6)-INTERVAL 16 MINUTE WHERE id=?
            session is too old despite refresh | UPDATE auth_sessions SET created_at=UTC_TIMESTAMP(6)-INTERVAL 6 MINUTE,last_refreshed_at=UTC_TIMESTAMP(6) WHERE id=?
            session expired | UPDATE auth_sessions SET expires_at=UTC_TIMESTAMP(6)-INTERVAL 1 SECOND WHERE id=?
            session revoked | UPDATE auth_sessions SET revoked_at=UTC_TIMESTAMP(6) WHERE id=?
            device revoked | UPDATE trusted_devices SET revoked_at=UTC_TIMESTAMP(6) WHERE id=?
            legacy trust without key | UPDATE trusted_devices SET public_key_jwk=NULL WHERE id=?
            session provenance absent | UPDATE auth_sessions SET source_auth_flow_id=NULL WHERE id=?
            flow incomplete | UPDATE auth_flows SET completed_at=NULL WHERE id=?
            OTP evidence missing | DELETE FROM email_challenges WHERE id=?
            OTP incorrect and never consumed | UPDATE email_challenges SET attempt_count=4,consumed_at=NULL WHERE id=?
            OTP recipient differs | UPDATE email_challenges SET destination_email='different@rsu.ac.th' WHERE id=?
            OTP past expiry | UPDATE email_challenges SET expires_at=consumed_at WHERE id=?
            OTP wrong enrollment time | UPDATE email_challenges SET purpose='NEW_DEVICE' WHERE id=?
            enrollment incomplete | UPDATE device_enrollments SET completed_at=NULL WHERE id=?
            enrollment key differs | UPDATE device_enrollments SET public_key_thumbprint=UNHEX(REPEAT('00',32)) WHERE id=?
            proof is returning trust instead of enrollment | UPDATE device_signature_challenges SET trusted_device_id=user_id,device_enrollment_id=NULL WHERE id=?
            enrollment proof was never consumed | UPDATE device_signature_challenges SET consumed_at=NULL WHERE id=?
            """)
    void rejectsIneligibleEvidence(String scenario, String sql) {
        approve(nomination);
        assertThat(db.update(sql, user)).as(scenario).isOne();
        assertThatThrownBy(() -> service.provision(nomination)).isInstanceOf(SecurityException.class);
        assertNoGrant();
    }

    @ParameterizedTest(name = "{0} blocks the first grant")
    @ValueSource(strings = {"membership", "pending join", "pending switch", "pending role"})
    void rejectsUnresolvedChannelAndRoleState(String state) {
        approve(nomination);
        db.update("""
                INSERT INTO channels(id,name,name_normalized,creator_user_id,version,created_at,updated_at)
                VALUES (?,?,?,?,1,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """, user, "fixture-" + user, "fixture-" + user, user);
        switch (state) {
            case "membership" -> db.update("""
                    INSERT INTO channel_memberships(user_id,channel_id,joined_at) VALUES (?,?,UTC_TIMESTAMP(6))
                    """, user, user);
            case "pending role" -> db.update("""
                    INSERT INTO role_requests(requester_user_id,requested_role,status,created_at)
                    VALUES (?,'MANAGEMENT','PENDING',UTC_TIMESTAMP(6))
                    """, user);
            default -> db.update("""
                    INSERT INTO membership_requests(requester_user_id,target_channel_id,target_channel_id_snapshot,
                                                    request_type,status,requested_at)
                    VALUES (?,?,?,?,'PENDING',UTC_TIMESTAMP(6))
                    """, user, user, user, state.equals("pending join") ? "JOIN" : "SWITCH");
        }
        assertThatThrownBy(() -> service.provision(nomination)).isInstanceOf(IllegalStateException.class);
        assertNoGrant();
    }

    @Test
    void blocksExistingAdminAndSeedOperationReuse() {
        approve(nomination);
        long existing = IDS.incrementAndGet();
        db.update("""
                INSERT INTO users(id,role,status,created_at,updated_at)
                VALUES (?,'ADMIN','DISABLED',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """, existing);
        assertThatThrownBy(() -> service.provision(nomination)).hasMessageContaining("Existing Admin");
        db.update("UPDATE users SET role='STUDENT' WHERE id=?", existing);
        db.update("""
                UPDATE administration_guard SET policy_seed_operation_id=UUID_TO_BIN(?),policy_seeded_at=UTC_TIMESTAMP(6)
                """, nomination.operationId().toString());
        assertThatThrownBy(() -> service.provision(nomination)).hasMessageContaining("distinct operations");
        assertNoGrant();
    }

    @Test
    void reconcilesLostResponseWithExactOperationAndNeverReopensAfterRecordedGrant() {
        approve(nomination);
        service.provision(nomination);
        db.update("UPDATE auth_sessions SET revoked_at=UTC_TIMESTAMP(6) WHERE id=?", user);
        assertThat(service.provision(nomination)).isEqualTo(Result.ALREADY_RECORDED);
        var changed = new Nomination(nomination.operationId(), CHANGE, nomination.userId(), nomination.sessionId().add(BigInteger.ONE));
        approve(changed);
        assertThatThrownBy(() -> service.provision(changed)).hasMessageContaining("receipt");
        var changedReference = new Nomination(nomination.operationId(), "test/other-change", nomination.userId(), nomination.sessionId());
        approve(changedReference);
        assertThatThrownBy(() -> service.provision(changedReference)).hasMessageContaining("receipt");
        assertGrant();
        db.update("DELETE FROM audit_events");
        assertThat(service.provision(nomination)).isEqualTo(Result.ALREADY_RECORDED);
        db.update("DELETE FROM operator_receipts");
        assertThatThrownBy(() -> service.provision(nomination)).hasMessageContaining("receipt");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM outbox_events", Integer.class)).isOne();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void concurrentGrantsSerializeAtTheGuard(boolean retrySameUuid) throws Exception {
        var other = retrySameUuid ? nomination : new Nomination(UUID.randomUUID(), CHANGE, nomination.userId(), nomination.sessionId());
        approve(nomination);
        approve(other);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> compete(start, nomination));
            var second = executor.submit(() -> compete(start, other));
            start.countDown();
            String winnerOrReplay = retrySameUuid ? "ALREADY_RECORDED" : "BLOCKED";
            assertThat(java.util.List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("GRANTED", winnerOrReplay);
        }
        assertThat(db.queryForObject("SELECT role_version FROM users WHERE id=?", Long.class, user)).isEqualTo(1L);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM audit_events", Integer.class)).isOne();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM outbox_events", Integer.class)).isOne();
    }

    @Test
    void outboxFailureRollsBackRoleAuditAndReceiptBeforeRetry() {
        approve(nomination);
        JdbcOutbox target = AopTestUtils.getUltimateTargetObject(outbox);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new IllegalStateException("fixture outbox failure");
        }).when(target).enqueue(nomination.operationId(), new Notice(Kind.ROLE_CHANGED, nomination.userId(), nomination.userId()));
        assertThatThrownBy(() -> service.provision(nomination)).hasMessageContaining("fixture outbox failure");
        assertNoGrant();
        reset(target);
        assertThat(service.provision(nomination)).isEqualTo(Result.GRANTED);
        assertGrant();
    }

    private String compete(CountDownLatch start, Nomination request) throws InterruptedException {
        if (!start.await(5, TimeUnit.SECONDS)) throw new AssertionError("Competing transaction did not start");
        try {
            return service.provision(request).name();
        } catch (IllegalStateException blocked) {
            assertThat(blocked).hasMessageContaining("receipt");
            return "BLOCKED";
        }
    }

    private void approve(Nomination request) {
        when(authority.authorizeFirstAdmin(request)).thenReturn(Optional.of(new ApprovedGrant(OPERATOR, email)));
    }

    private void assertGrant() {
        assertThat(db.queryForMap("SELECT role,role_version FROM users WHERE id=?", user))
                .containsEntry("role", "ADMIN").containsEntry("role_version", BigInteger.ONE);
        assertThat(db.queryForMap("""
                SELECT actor_user_id,action,target_id,correlation_id,details->>'$.operatorSubject' operator_subject,
                       details->>'$.changeReference' change_reference FROM audit_events
                """)).containsEntry("actor_user_id", null).containsEntry("action", "FIRST_ADMIN_PROVISIONED")
                .containsEntry("target_id", Long.toString(user)).containsEntry("correlation_id", nomination.operationId().toString())
                .containsEntry("operator_subject", OPERATOR.subject()).containsEntry("change_reference", CHANGE);
        assertThat(db.queryForObject("SELECT details FROM audit_events", String.class)).doesNotContain(email);
        assertThat(db.queryForObject("SELECT BIN_TO_UUID(first_admin_operation_id) FROM administration_guard", String.class))
                .isEqualTo(nomination.operationId().toString());
        assertThat(db.queryForObject("SELECT first_admin_user_id FROM administration_guard", Long.class)).isEqualTo(user);
        assertThat(db.queryForMap("""
                SELECT aggregate_id,status,payload->>'$.kind' kind,payload->>'$.recipientId' recipient
                FROM outbox_events
                """)).containsEntry("aggregate_id", Long.toString(user)).containsEntry("status", "PENDING")
                .containsEntry("kind", "ROLE_CHANGED").containsEntry("recipient", Long.toString(user));
    }

    private void assertNoGrant() {
        assertThat(db.queryForMap("SELECT role,role_version FROM users WHERE id=?", user))
                .containsEntry("role", "STUDENT").containsEntry("role_version", BigInteger.ZERO);
        assertThat(db.queryForObject("SELECT first_admin_operation_id FROM administration_guard", byte[].class)).isNull();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM audit_events", Integer.class)).isZero();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM outbox_events", Integer.class)).isZero();
    }

    private void seedCompletedEnrollment() throws Exception {
        // Database evidence fixtures for adversarial mutations. The HTTP journey separately exercises real B3 emission.
        var now = db.queryForObject("SELECT UTC_TIMESTAMP(6)", LocalDateTime.class);
        var key = new ECKeyGenerator(Curve.P_256).generate().toPublicJWK();
        String hash = HexFormat.of().formatHex(key.computeThumbprint().decode());
        db.update("""
                INSERT INTO users(id,role,status,university_email,email_normalized,email_verified_at,created_at,updated_at)
                VALUES (?,'STUDENT','ACTIVE',?,?,?,?,?)
                """, user, email, email, now.minusSeconds(50), now.minusSeconds(70), now.minusSeconds(50));
        db.update("""
                INSERT INTO provider_identities(user_id,provider,provider_subject,linked_at) VALUES (?,'GOOGLE',?,?)
                """, user, "subject-fixture-" + user, now.minusSeconds(70));
        db.update("""
                INSERT INTO provider_auth_challenges(id,challenge_id_digest,provider,purpose,nonce_digest,created_at,expires_at,consumed_at)
                VALUES (?,UNHEX(SHA2(?,256)),'GOOGLE','SIGN_IN',UNHEX(SHA2(?,256)),?,?,?)
                """, user, "challenge-" + user, "provider-nonce-" + user, now.minusSeconds(100), now.plusMinutes(3), now.minusSeconds(70));
        db.update("""
                INSERT INTO auth_flows(id,user_id,source_challenge_id,flow_jti_digest,created_at,expires_at,completed_at)
                VALUES (?,?,?,UNHEX(SHA2(?,256)),?,?,?)
                """, user, user, user, "flow-" + user, now.minusSeconds(69), now.plusMinutes(13), now.minusSeconds(38));
        db.update("""
                INSERT INTO email_challenges(id,user_id,auth_flow_id,purpose,destination_email,code_digest,
                                              created_at,expires_at,resend_available_at,consumed_at)
                VALUES (?,?,?,'REGISTRATION',?,UNHEX(SHA2('fixture-digest',256)),?,?,?,?)
                """, user, user, user, email, now.minusSeconds(60), now.plusMinutes(9), now, now.minusSeconds(50));
        db.update("""
                INSERT INTO device_enrollments(id,auth_flow_id,public_key_jwk,public_key_thumbprint,
                                                authorization_verified_at,created_at,expires_at,completed_at)
                VALUES (?,?,?,UNHEX(?),?,?,?,?)
                """, user, user, key.toJSONString(), hash, now.minusSeconds(49), now.minusSeconds(49),
                now.plusMinutes(13), now.minusSeconds(39));
        db.update("""
                INSERT INTO device_signature_challenges(id,user_id,auth_flow_id,device_enrollment_id,
                                                         challenge_nonce,created_at,expires_at,consumed_at)
                VALUES (?,?,?,?,UNHEX(SHA2(?,256)),?,?,?)
                """, user, user, user, user, "device-nonce-" + user, now.minusSeconds(45), now.plusSeconds(75), now.minusSeconds(40));
        db.update("""
                INSERT INTO trusted_devices(id,user_id,device_key_hash,verified_at,public_key_jwk) VALUES (?,?,?,?,?)
                """, user, user, hash, now.minusSeconds(39), key.toJSONString());
        db.update("""
                INSERT INTO auth_sessions(id,user_id,device_id,refresh_token_hash,created_at,expires_at,source_auth_flow_id)
                VALUES (?,?,?,SHA2(?,256),?,?,?)
                """, user, user, user, "refresh-fixture-" + user, now.minusSeconds(39), now.plusDays(30), user);
    }
}
