package com.unispace.infrastructure.security;

import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.unispace.identity.application.RegistrationEmailSender;
import com.unispace.identity.persistence.OnboardingRepository;
import java.math.BigInteger;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
@EnabledIfSystemProperty(named = "unispace.mysql.tests", matches = "true")
@Import(OnboardingTests.MailFixture.class)
class OnboardingTests {
    private static final String ROOT = "/api/v1/me";
    private static final JsonMapper JSON = new JsonMapper();
    private static final AtomicLong IDS = new AtomicLong(1000);
    @Container static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");
    @TempDir static Path keys;
    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate db;
    @Autowired UniSpaceJwtService tokens;
    @Autowired Mailbox mailbox;
    @MockitoSpyBean OnboardingRepository store;
    MockMvc http;
    BigInteger user;
    String token;
    String email;

    @DynamicPropertySource
    static void config(DynamicPropertyRegistry properties) throws Exception {
        properties.add("spring.datasource.url", OnboardingTests::disposableJdbcUrl);
        properties.add("spring.datasource.username", MYSQL::getUsername);
        properties.add("spring.datasource.password", MYSQL::getPassword);
        properties.add("spring.flyway.url", OnboardingTests::disposableJdbcUrl);
        properties.add("spring.flyway.user", MYSQL::getUsername);
        properties.add("spring.flyway.password", MYSQL::getPassword);
        var kp = JwtKeyConfigurationTests.key("onboarding", 3072);
        var p = JwtKeyConfigurationTests.writeKeys(keys, kp, kp.toPublicJWK());
        properties.add("unispace.jwt.issuer", p::issuer);
        properties.add("unispace.jwt.keys.kid", p.keys()::kid);
        properties.add("unispace.jwt.keys.signing", p.keys()::signing);
        properties.add("unispace.jwt.keys.verification", p.keys()::verification);
        var secret = new byte[32];
        new SecureRandom().nextBytes(secret);
        properties.add("unispace.auth.otp.hmac.key", () -> Base64.getEncoder().encodeToString(secret));
    }

    private static String disposableJdbcUrl() {
        int port = MYSQL.getMappedPort(3306);
        if (port == 3308 || port == 3309 || !List.of("localhost", "127.0.0.1").contains(MYSQL.getHost())) {
            throw new IllegalStateException("Onboarding tests require a disposable loopback MySQL target.");
        }
        return MYSQL.getJdbcUrl();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class MailFixture {
        @Bean Mailbox mailbox() { return new Mailbox(); }
    }

    static class Mailbox implements RegistrationEmailSender {
        final Map<String, String> delivered = new ConcurrentHashMap<>();
        volatile boolean fail;

        @Override
        public void send(String destination, String code) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            if (fail) throw new DeliveryFailed();
            delivered.put(destination, code);
        }
    }

    @BeforeEach
    void prepare() {
        http = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mailbox.fail = false;
        user = newUser();
        email = "s" + user + "@university.example";
        token = newFlow(user);
        db.update("DELETE FROM institutional_policies");
        db.update("""
                INSERT INTO institutional_policies (student_id_pattern,allowed_email_domains,revision,updated_by_user_id,updated_at)
                VALUES (?,JSON_ARRAY('university.example'),1,?,UTC_TIMESTAMP(6))
                """, "ST[0-9]{4,}", user);
    }

    @Test
    void completesOnboardingWithoutCreatingAFullSession() throws Exception {
        request(get(ROOT + "/onboarding"), token).andExpect(status().isOk())
                .andExpect(jsonPath("$.nextAction").value("PROFILE_REQUIRED"))
                .andExpect(jsonPath("$.activeOtpChallenge").doesNotExist())
                .andExpect(jsonPath("$.resendAfterSeconds").doesNotExist());
        saveProfile().andExpect(status().isOk()).andExpect(jsonPath("$.nextAction").value("EMAIL_REQUIRED"));
        String challenge = issue();
        request(get(ROOT + "/onboarding"), token).andExpect(status().isOk())
                .andExpect(jsonPath("$.nextAction").value("EMAIL_VERIFICATION_REQUIRED"))
                .andExpect(jsonPath("$.universityEmailMasked").value("***@university.example"));
        verify(challenge, mailbox.delivered.get(email)).andExpect(status().isOk())
                .andExpect(jsonPath("$.accountStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.emailVerified").value(true))
                .andExpect(jsonPath("$.nextAction").value("DEVICE_KEY_REGISTRATION_REQUIRED"))
                .andExpect(jsonPath("$.accessToken").doesNotExist()).andExpect(jsonPath("$.refreshToken").doesNotExist());
        assertThat(db.queryForObject("""
                SELECT COUNT(*) FROM device_enrollments WHERE auth_flow_id=? AND authorization_verified_at IS NOT NULL
                    AND public_key_jwk IS NULL AND completed_at IS NULL
                """, Integer.class, tokens.verify(token).bindingId())).isOne();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM auth_sessions WHERE user_id=?", Integer.class, user)).isZero();
        verify(challenge, mailbox.delivered.get(email)).andExpect(status().isForbidden());
        request(get(ROOT + "/linked-providers"), token).andExpect(status().isForbidden());
        request(get(ROOT + "/profile"), token).andExpect(status().isForbidden());
    }

    @Test
    void recoversTheDeliveredCodeWhenTheIssueResponseIsLost() throws Exception {
        saveProfile().andExpect(status().isOk());
        challenge(email).andExpect(status().isCreated());

        // The client discards the issue response and has only the restricted flow token.
        var recovered = progress().get("activeOtpChallenge");
        assertThat(recovered).isNotNull();
        assertThat(recovered.propertyNames()).containsExactlyInAnyOrder("challengeId", "expiresAt", "remainingAttempts");
        String id = recovered.get("challengeId").asString();
        verify(id, mailbox.delivered.get(email)).andExpect(status().isOk())
                .andExpect(jsonPath("$.emailVerified").value(true));
        verify(id, mailbox.delivered.get(email)).andExpect(status().isForbidden());
    }

    @Test
    void restoresTheCurrentExpiryAttemptsAndCooldown() throws Exception {
        saveProfile().andExpect(status().isOk());
        String id = issue();
        verify(id, "invalid-code").andExpect(status().isBadRequest());
        verify(id, "invalid-code").andExpect(status().isBadRequest());
        var key = new BigInteger(id);
        db.update("""
                UPDATE email_challenges SET resend_available_at=UTC_TIMESTAMP(6)+INTERVAL 37 SECOND WHERE id=?
                """, key);
        var expectedExpiry = db.queryForObject("SELECT expires_at FROM email_challenges WHERE id=?",
                LocalDateTime.class, key).toInstant(ZoneOffset.UTC);

        var restored = progress();
        assertThat(restored.get("nextAction").asString()).isEqualTo("EMAIL_VERIFICATION_REQUIRED");
        assertThat(restored.get("profile").get("studentId").asString()).isEqualTo("ST" + user);
        assertThat(restored.get("resendAfterSeconds")).isNotNull();
        assertThat(restored.get("resendAfterSeconds").asInt()).isBetween(1, 37);
        var active = restored.get("activeOtpChallenge");
        assertThat(active.get("challengeId").asString()).isEqualTo(id);
        assertThat(Instant.parse(active.get("expiresAt").asString())).isEqualTo(expectedExpiry);
        assertThat(active.get("remainingAttempts").asInt()).isEqualTo(3);
        saveProfile().andExpect(status().isOk()).andExpect(jsonPath("$.activeOtpChallenge.challengeId").value(id))
                .andExpect(jsonPath("$.activeOtpChallenge.remainingAttempts").value(3));

        var resendAt = db.queryForObject("SELECT resend_available_at FROM email_challenges WHERE id=?",
                LocalDateTime.class, key);
        doReturn(resendAt.minusNanos(1_000)).when(store).now();
        assertThat(progress().get("resendAfterSeconds").asInt()).isEqualTo(1);
    }

    @Test
    void expiredChallengeIsNotRecoverableAndResendIsAvailable() throws Exception {
        saveProfile().andExpect(status().isOk());
        String id = issue();
        db.update("""
                UPDATE email_challenges SET expires_at=UTC_TIMESTAMP(6),resend_available_at=UTC_TIMESTAMP(6) WHERE id=?
                """, new BigInteger(id));

        request(get(ROOT + "/onboarding"), token).andExpect(status().isOk())
                .andExpect(jsonPath("$.nextAction").value("EMAIL_REQUIRED"))
                .andExpect(jsonPath("$.activeOtpChallenge").doesNotExist())
                .andExpect(jsonPath("$.resendAfterSeconds").value(0));
        verify(id, mailbox.delivered.get(email)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("OTP_EXPIRED"));
    }

    @Test
    void exposesTheChallengeOnlyToItsOwningRestrictedFlow() throws Exception {
        saveProfile().andExpect(status().isOk());
        String owningFlow = token;
        String id = issue();
        String code = mailbox.delivered.get(email);

        token = newFlow(user);
        var otherFlow = progress();
        assertThat(otherFlow.get("nextAction").asString()).isEqualTo("EMAIL_REQUIRED");
        assertThat(otherFlow.get("activeOtpChallenge")).isNull();
        assertThat(otherFlow.get("universityEmailMasked")).isNull();
        assertThat(otherFlow.get("resendAfterSeconds").asInt()).isBetween(1, 60);
        verify(id, code).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("OTP_INVALID"));

        user = newUser();
        token = newFlow(user);
        saveProfile().andExpect(status().isOk());
        request(get(ROOT + "/onboarding"), token).andExpect(status().isOk())
                .andExpect(jsonPath("$.activeOtpChallenge").doesNotExist())
                .andExpect(jsonPath("$.universityEmailMasked").doesNotExist())
                .andExpect(jsonPath("$.resendAfterSeconds").value(0));
        verify(id, code).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("OTP_INVALID"));
        http.perform(get(ROOT + "/onboarding")).andExpect(status().isUnauthorized());

        request(get(ROOT + "/onboarding"), owningFlow).andExpect(status().isOk())
                .andExpect(jsonPath("$.activeOtpChallenge.challengeId").value(id))
                .andExpect(jsonPath("$.activeOtpChallenge.remainingAttempts").value(5));
    }

    @Test
    void checksAuthorizationPolicyAndProfileFields() throws Exception {
        http.perform(get(ROOT + "/onboarding")).andExpect(status().isUnauthorized());
        request(get(ROOT + "/onboarding"), tokens.issueAccess(user, user)).andExpect(status().isUnauthorized());
        challenge(email).andExpect(status().isForbidden());
        form(put(ROOT + "/onboarding/profile"), Map.of("firstName", "Ada", "lastName", "Lovelace"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        assertThat(readStatus()).isEqualTo("PENDING_PROFILE");
        form(put(ROOT + "/onboarding/profile"), Map.of("firstName","Ada","lastName","Lovelace","studentId","bad"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("STUDENT_ID_INVALID"));
        form(put(ROOT + "/onboarding/profile"), Map.of("firstName","Ada","lastName","Lovelace","studentId","ST"+user,"role","ADMIN"))
                .andExpect(status().isBadRequest());
        db.update("DELETE FROM institutional_policies");
        saveProfile().andExpect(status().isServiceUnavailable());
        assertThat(readStatus()).isEqualTo("PENDING_PROFILE");
    }

    @Test
    void institutionalPolicyChangesApplyToPendingAndFutureRegistrationsWithoutChangingExistingAccounts() throws Exception {
        saveProfile().andExpect(status().isOk());
        String verifiedChallenge = issue();
        verify(verifiedChallenge, mailbox.delivered.get(email)).andExpect(status().isOk());
        var registeredUser = user;
        var registeredEmail = email;
        storeAccessSession(registeredUser);
        String existingAccess = tokens.issueAccess(registeredUser, registeredUser);
        var accountBefore = db.queryForMap("""
                SELECT status,student_id,student_id_normalized,university_email,email_normalized,email_verified_at,updated_at
                FROM users WHERE id=?
                """, registeredUser);
        var sessionBefore = db.queryForMap("""
                SELECT device_id,expires_at,revoked_at FROM auth_sessions WHERE id=?
                """, registeredUser);

        user = newUser();
        email = "s" + user + "@university.example";
        token = newFlow(user);
        saveProfile().andExpect(status().isOk());
        String pendingChallenge = issue();

        var admin = newUser();
        db.update("""
                UPDATE users SET role='ADMIN',status='ACTIVE',email_verified_at=UTC_TIMESTAMP(6) WHERE id=?
                """, admin);
        storeAccessSession(admin);
        request(put("/api/v1/admin/institutional-policy").contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("expectedRevision", "1", "studentIdPattern", "NEXT-[0-9]{5}",
                        "allowedEmailDomains", List.of(" NEW.EXAMPLE ")))), tokens.issueAccess(admin, admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value("2"));

        request(get(ROOT + "/authorization"), existingAccess).andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("STUDENT"));
        assertThat(db.queryForMap("""
                SELECT status,student_id,student_id_normalized,university_email,email_normalized,email_verified_at,updated_at
                FROM users WHERE id=?
                """, registeredUser)).isEqualTo(accountBefore).containsEntry("university_email", registeredEmail);
        assertThat(db.queryForMap("""
                SELECT device_id,expires_at,revoked_at FROM auth_sessions WHERE id=?
                """, registeredUser)).isEqualTo(sessionBefore);

        verify(pendingChallenge, mailbox.delivered.get(email)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("STUDENT_ID_INVALID"));
        form(put(ROOT + "/onboarding/profile"), Map.of("firstName", "Ada", "lastName", "Lovelace",
                "studentId", "NEXT-12345")).andExpect(status().isOk());
        verify(pendingChallenge, mailbox.delivered.get(email)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EMAIL_DOMAIN_NOT_ALLOWED"));
        assertThat(readStatus()).isEqualTo("PENDING_EMAIL_VERIFICATION");

        user = newUser();
        token = newFlow(user);
        saveProfile().andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("STUDENT_ID_INVALID"));
        form(put(ROOT + "/onboarding/profile"), Map.of("firstName", "Ada", "lastName", "Lovelace",
                "studentId", "extra-NEXT-12346")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("STUDENT_ID_INVALID"));
        form(put(ROOT + "/onboarding/profile"), Map.of("firstName", "Ada", "lastName", "Lovelace",
                "studentId", "NEXT-12346")).andExpect(status().isOk());
        challenge("person@sub.new.example").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EMAIL_DOMAIN_NOT_ALLOWED"));
        email = "fixture@NEW.EXAMPLE";
        String newChallenge = issue();
        verify(newChallenge, mailbox.delivered.get(email)).andExpect(status().isOk())
                .andExpect(jsonPath("$.accountStatus").value("ACTIVE"));
    }

    private void storeAccessSession(BigInteger userId) throws Exception {
        var key = new ECKeyGenerator(Curve.P_256).generate().toPublicJWK();
        db.update("""
                INSERT INTO trusted_devices(id,user_id,device_key_hash,public_key_jwk,verified_at)
                VALUES (?,?,?,?,UTC_TIMESTAMP(6))
                """, userId, userId, HexFormat.of().formatHex(key.computeThumbprint().decode()), key.toJSONString());
        db.update("""
                INSERT INTO auth_sessions(id,user_id,device_id,refresh_token_hash,created_at,expires_at)
                VALUES (?,?,?,SHA2(?,256),UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)+INTERVAL 1 DAY)
                """, userId, userId, userId, "policy-test-" + userId);
    }

    @Test
    void rejectsDuplicateStudentIdAndDisallowedDomains() throws Exception {
        db.update("UPDATE users SET student_id_normalized=? WHERE id=?", "ST"+user, newUser());
        saveProfile().andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STUDENT_ID_CONFLICT"));
        assertThat(readStatus()).isEqualTo("PENDING_PROFILE");
        db.update("UPDATE users SET student_id_normalized=NULL WHERE student_id_normalized=?", "ST"+user);
        saveProfile().andExpect(status().isOk());
        challenge("person@university.example.attacker.example").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EMAIL_DOMAIN_NOT_ALLOWED"));
    }

    @Test
    void enforcesCooldownReplacementAndFlowBindingAcrossInterruptedSessions() throws Exception {
        saveProfile();
        String first = issue();
        String originalFlow = token;
        token = newFlow(user);
        request(get(ROOT + "/onboarding"), token).andExpect(status().isOk())
                .andExpect(jsonPath("$.profile.studentId").value("ST"+user));
        verify(first, mailbox.delivered.get(email)).andExpect(status().isBadRequest());
        challenge(email).andExpect(status().isTooManyRequests());
        db.update("UPDATE email_challenges SET resend_available_at=UTC_TIMESTAMP(6) WHERE id=?", new BigInteger(first));
        String second = issue();
        assertThat(second).isNotEqualTo(first);
        String newFlow = token;
        token = originalFlow;
        verify(first, mailbox.delivered.get(email)).andExpect(status().isBadRequest());
        token = newFlow;
        verify(second, mailbox.delivered.get(email)).andExpect(status().isOk());
    }

    @Test
    void expiresAndInvalidatesAfterFiveIncorrectAttempts() throws Exception {
        saveProfile();
        String first = issue();
        db.update("UPDATE email_challenges SET expires_at=UTC_TIMESTAMP(6),resend_available_at=UTC_TIMESTAMP(6) WHERE id=?",
                new BigInteger(first));
        verify(first, mailbox.delivered.get(email)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("OTP_EXPIRED"));
        String fresh = issue();
        for (int attempt=1; attempt<=5; attempt++) {
            verify(fresh, "invalid-code").andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value(attempt == 5 ? "OTP_ATTEMPTS_EXCEEDED" : "OTP_INVALID"));
        }
        verify(fresh, mailbox.delivered.get(email)).andExpect(status().isBadRequest());
        request(get(ROOT + "/onboarding"), token).andExpect(status().isOk())
                .andExpect(jsonPath("$.nextAction").value("EMAIL_REQUIRED"))
                .andExpect(jsonPath("$.activeOtpChallenge").doesNotExist());
        assertThat(db.queryForObject("SELECT attempt_count FROM email_challenges WHERE id=?", Integer.class,
                new BigInteger(fresh))).isEqualTo(5);
        assertThat(readStatus()).isEqualTo("PENDING_EMAIL_VERIFICATION");
    }

    @Test
    void failedDeliveryReleasesCooldownAndLeavesChallengeUnusable() throws Exception {
        saveProfile();
        mailbox.fail = true;
        challenge(email).andExpect(status().isServiceUnavailable());
        assertThat(db.queryForObject("SELECT COUNT(*) FROM email_challenges WHERE user_id=? AND invalidated_at IS NULL",
                Integer.class,user)).isZero();
        request(get(ROOT + "/onboarding"), token).andExpect(status().isOk())
                .andExpect(jsonPath("$.activeOtpChallenge").doesNotExist())
                .andExpect(jsonPath("$.resendAfterSeconds").value(0));
        mailbox.fail = false;
        issue();
    }

    @Test
    void bindsTheDigestToTheDestinationAndRejectsEmailCollisions() throws Exception {
        saveProfile();
        String challenge = issue();
        String code = mailbox.delivered.get(email);
        String alternate = "alt@university.example";
        var id = new BigInteger(challenge);
        db.update("UPDATE email_challenges SET destination_email=? WHERE id=?", alternate, id);
        verify(challenge, code).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("OTP_INVALID"));
        db.update("UPDATE email_challenges SET destination_email=? WHERE id=?", email, id);
        db.update("UPDATE users SET university_email=?,email_normalized=? WHERE id=?", email, email, newUser());
        verify(challenge, code).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("EMAIL_CONFLICT"));
        assertThat(readStatus()).isEqualTo("PENDING_EMAIL_VERIFICATION");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM email_challenges WHERE id=? AND consumed_at IS NULL",
                Integer.class,id)).isOne();
    }

    @Test
    void rollsBackActivationAndConsumptionWhenEnrollmentWriteFails() throws Exception {
        saveProfile();
        String challenge = issue();
        doThrow(new DataAccessResourceFailureException("internal fixture")).when(store).establishEnrollment(any());
        verify(challenge, mailbox.delivered.get(email)).andExpect(status().isServiceUnavailable());
        assertThat(readStatus()).isEqualTo("PENDING_EMAIL_VERIFICATION");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM email_challenges WHERE id=? AND consumed_at IS NULL", Integer.class,
                new BigInteger(challenge))).isOne();
        reset(store);
        verify(challenge, mailbox.delivered.get(email)).andExpect(status().isOk());
    }

    @Test
    void concurrentVerificationCanSucceedOnlyOnce() throws Exception {
        saveProfile();
        String challenge = issue();
        String code = mailbox.delivered.get(email);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(() -> verify(challenge, code).andReturn().getResponse().getStatus());
            var second = pool.submit(() -> verify(challenge, code).andReturn().getResponse().getStatus());
            assertThat(java.util.List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 403);
        }
    }

    private BigInteger newUser() {
        long id = IDS.incrementAndGet();
        db.update("""
                INSERT INTO users (id,role,status,created_at,updated_at)
                VALUES (?,'STUDENT','PENDING_PROFILE',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """,id);
        return BigInteger.valueOf(id);
    }

    private String newFlow(BigInteger uid) {
        long id = IDS.incrementAndGet();
        db.update("""
                INSERT INTO provider_auth_challenges(id,challenge_id_digest,provider,purpose,nonce_digest,created_at,expires_at,consumed_at)
                VALUES (?,UNHEX(SHA2(?,256)),'GOOGLE','SIGN_IN',UNHEX(SHA2(?,256)),UTC_TIMESTAMP(6),
                    UTC_TIMESTAMP(6)+INTERVAL 5 MINUTE,UTC_TIMESTAMP(6))
                """,id,"challenge"+id,"nonce"+id);
        var reservation = tokens.prepareFlow();
        db.update("""
                INSERT INTO auth_flows(id,user_id,source_challenge_id,flow_jti_digest,created_at,expires_at)
                VALUES (?,?,?,?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)+INTERVAL 15 MINUTE)
                """,id,uid,id,reservation.jtiDigest());
        return reservation.sign().apply(uid,BigInteger.valueOf(id));
    }

    private String readStatus() { return db.queryForObject("SELECT status FROM users WHERE id=?", String.class,user); }
    private ResultActions saveProfile() throws Exception {
        return form(put(ROOT + "/onboarding/profile"), Map.of("firstName","Ada","lastName","Lovelace","studentId","ST"+user));
    }
    private ResultActions challenge(String address) throws Exception {
        return form(post(ROOT + "/university-email/challenges"), Map.of("email",address));
    }
    private ResultActions verify(String id, String code) throws Exception {
        return form(post(ROOT + "/university-email/verify"), Map.of("challengeId",id,"code",code));
    }
    private String issue() throws Exception {
        JsonNode json = JSON.readTree(challenge(email).andExpect(status().isCreated())
                .andExpect(jsonPath("$.expiresInSeconds").value(600)).andExpect(jsonPath("$.resendAfterSeconds").value(60))
                .andExpect(jsonPath("$.code").doesNotExist()).andReturn().getResponse().getContentAsByteArray());
        return json.get("challengeId").asString();
    }
    private JsonNode progress() throws Exception {
        return JSON.readTree(request(get(ROOT + "/onboarding"), token).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andReturn().getResponse().getContentAsByteArray());
    }
    private ResultActions form(MockHttpServletRequestBuilder request, Map<String,String> body) throws Exception {
        return request(request.contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body)),token);
    }
    private ResultActions request(MockHttpServletRequestBuilder request, String credential) throws Exception {
        return http.perform(request.header("Authorization","Bearer "+credential));
    }
}
