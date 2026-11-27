package com.unispace.infrastructure.security;

import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.unispace.administration.application.RoleManagementService;
import com.unispace.audit.application.AuditWriter;
import com.unispace.channel.application.ChannelService;
import com.unispace.channel.application.ChannelService.Rejected;
import com.unispace.channel.application.ChannelService.ReviewScope;
import com.unispace.channel.persistence.ChannelStore.Request;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.identity.application.AuthenticationStateService.Role;
import com.unispace.notification.application.NotificationOutbox;
import java.math.BigInteger;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import static com.unispace.channel.application.ChannelService.Failure.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
@EnabledIfSystemProperty(named = "unispace.mysql.tests", matches = "true")
class ChannelMembershipTests {
    @Container static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");
    @TempDir static Path keyDir;
    @Autowired JdbcTemplate db;
    @Autowired ChannelService channels;
    @Autowired RoleManagementService roles;
    @Autowired WebApplicationContext context;
    @Autowired UniSpaceJwtService tokens;
    @MockitoSpyBean AuditWriter audit;
    @MockitoSpyBean NotificationOutbox notices;
    private MockMvc http;
    private static final String CHANNELS = "/api/v1/channels";
    private static final String OWN_REQUESTS = "/api/v1/me/membership-requests";
    private static final String ADMIN_CHANNELS = "/api/v1/admin/channels";
    private static final String LEAVE = "/api/v1/me/channel-membership/leave";
    private static final String PROFILE = "/api/v1/me/profile";
    private static final String LINKED_PROVIDERS = "/api/v1/me/linked-providers";

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) throws Exception {
        properties.add("spring.datasource.url", MYSQL::getJdbcUrl);
        properties.add("spring.datasource.username", MYSQL::getUsername);
        properties.add("spring.datasource.password", MYSQL::getPassword);
        properties.add("spring.flyway.url", MYSQL::getJdbcUrl);
        properties.add("spring.flyway.user", MYSQL::getUsername);
        properties.add("spring.flyway.password", MYSQL::getPassword);
        var key = JwtKeyConfigurationTests.key("channel-test", 3072);
        var jwt = JwtKeyConfigurationTests.writeKeys(keyDir, key, key.toPublicJWK());
        properties.add("unispace.jwt.issuer", jwt::issuer);
        properties.add("unispace.jwt.keys.kid", jwt.keys()::kid);
        properties.add("unispace.jwt.keys.signing", jwt.keys()::signing);
        properties.add("unispace.jwt.keys.verification", jwt.keys()::verification);
    }

    @BeforeEach
    void fixtures() throws Exception {
        http = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        for (String table : List.of("notifications", "outbox_events", "audit_events", "membership_requests",
                "role_requests", "files")) {
            db.update("DELETE FROM " + table);
        }
        db.update("UPDATE channels SET owner_user_id=NULL");
        for (String table : List.of("channel_memberships", "channels", "auth_sessions", "auth_flows",
                "provider_auth_challenges", "trusted_devices",
                "provider_identities", "users")) {
            db.update("DELETE FROM " + table);
        }
        var key = new ECKeyGenerator(Curve.P_256).generate().toPublicJWK();
        var thumbprint = java.util.HexFormat.of().formatHex(key.computeThumbprint().decode());
        for (int user = 1; user <= 12; user++) {
            db.update("""
                    INSERT INTO users (id,role,status,first_name,last_name,email_verified_at,created_at,updated_at)
                    VALUES (?,?,'ACTIVE',?,'Fixture',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                    """, user, user <= 2 ? "ADMIN" : "STUDENT", "User " + user);
            db.update("""
                    INSERT INTO provider_identities (user_id,provider,provider_subject,linked_at)
                    VALUES (?,'GOOGLE',?,UTC_TIMESTAMP(6))
                    """, user, "channel-test-" + user);
            db.update("""
                    INSERT INTO trusted_devices (id,user_id,device_key_hash,public_key_jwk,verified_at)
                    VALUES (?,?,?,?,UTC_TIMESTAMP(6))
                    """, user, user, thumbprint, key.toJSONString());
            db.update("""
                    INSERT INTO auth_sessions (id,user_id,device_id,refresh_token_hash,created_at,expires_at)
                    VALUES (?,?,?,SHA2(?,256),UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)+INTERVAL 1 DAY)
                    """, user, user, user, "channel-test-session-" + user);
        }
    }

    @Test
    void currentProfileIsPrivateReadOnlyAndIncludesVerifiedIdentityAndCurrentRole() throws Exception {
        completeProfile(3);
        completeProfile(4);
        http.perform(get(PROFILE)).andExpect(status().isUnauthorized());
        api(3, get(PROFILE), null).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.userId").value("3"))
                .andExpect(jsonPath("$.firstName").value("User 3"))
                .andExpect(jsonPath("$.lastName").value("Fixture"))
                .andExpect(jsonPath("$.studentId").value("ST-3"))
                .andExpect(jsonPath("$.universityEmail").value("user3@fixture.example"))
                .andExpect(jsonPath("$.role").value("STUDENT"))
                .andExpect(jsonPath("$.membership").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.providers[0].provider").value("GOOGLE"))
                .andExpect(jsonPath("$.providers[0].linked").value(true))
                .andExpect(jsonPath("$.providers[1].provider").value("APPLE"))
                .andExpect(jsonPath("$.providers[1].linked").value(false))
                .andExpect(jsonPath("$.providers[0].subject").doesNotExist())
                .andExpect(jsonPath("$.sessionId").doesNotExist());
        api(4, get(PROFILE), null).andExpect(jsonPath("$.userId").value("4"))
                .andExpect(jsonPath("$.universityEmail").value("user4@fixture.example"));
        api(3, get(PROFILE).param("userId", "4"), null).andExpect(status().isBadRequest());
        api(3, get(LINKED_PROVIDERS).param("userId", "4"), null).andExpect(status().isBadRequest());
        api(3, get(PROFILE + "/4"), null).andExpect(status().isForbidden());
        api(3, patch(PROFILE), "{\"firstName\":\"Changed\",\"role\":\"ADMIN\"}").andExpect(status().isForbidden());
        api(3, put(PROFILE), "{\"studentId\":\"ST-4\"}").andExpect(status().isForbidden());
        api(3, put("/api/v1/me/onboarding/profile"), "{\"firstName\":\"Changed\"}").andExpect(status().isForbidden());
        assertThat(db.queryForMap("SELECT first_name,student_id FROM users WHERE id=3"))
                .containsEntry("first_name", "User 3").containsEntry("student_id", "ST-3");
        roles.change(session(1), id(3), Role.MANAGEMENT, BigInteger.ZERO);
        api(3, get(PROFILE), null).andExpect(jsonPath("$.role").value("MANAGEMENT"));
        roles.change(session(1), id(3), Role.STUDENT, BigInteger.ONE);
        api(3, get(PROFILE), null).andExpect(jsonPath("$.role").value("STUDENT"));
        api(5, get(PROFILE), null).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PROFILE_UNAVAILABLE"));
    }

    @Test
    void currentMembershipChangesWithJoinOwnershipTransferAndDeparture() throws Exception {
        completeProfile(3);
        completeProfile(4);
        completeProfile(5);
        var channel = channels.create(session(3), "Math").id();
        var join = channels.submit(session(4), channel, false);
        api(4, get(PROFILE), null).andExpect(jsonPath("$.membership").value(org.hamcrest.Matchers.nullValue()));
        channels.decide(session(3), channel, join.id(), true);
        api(3, get(PROFILE), null).andExpect(jsonPath("$.membership.owner").value(true));
        api(4, get(PROFILE), null).andExpect(jsonPath("$.membership.owner").value(false))
                .andExpect(jsonPath("$.membership.channelId").value(channel.toString()))
                .andExpect(jsonPath("$.membership.channelName").value("Math"));
        api(5, get(PROFILE), null).andExpect(jsonPath("$.membership").value(org.hamcrest.Matchers.nullValue()));
        channels.leave(session(3), channel, channels.detail(session(3), channel).version(), id(4));
        api(3, get(PROFILE), null).andExpect(jsonPath("$.membership").value(org.hamcrest.Matchers.nullValue()));
        api(4, get(PROFILE), null).andExpect(jsonPath("$.membership.owner").value(true));
    }

    private void completeProfile(int user) {
        db.update("UPDATE users SET student_id=?,university_email=? WHERE id=?",
                "ST-" + user, "user" + user + "@fixture.example", user);
    }

    @Test
    void creationSearchAndRosterUseCurrentAccessAndActualMembership() {
        assertThatThrownBy(() -> channels.create(null, "Design")).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> channels.create(session(1), "Design")).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> channels.create(session(3), "  ")).isInstanceOf(Rejected.class);
        var first = channels.create(session(3), "  Design  ");
        assertThat(first.name()).isEqualTo("Design");
        assertThat(first.displayCount()).isEqualTo("1/6");
        assertThat(first.ownerId()).isEqualTo(id(3));
        assertThat(db.queryForObject("SELECT role FROM users WHERE id=3", String.class)).isEqualTo("STUDENT");
        assertThat(channels.detail(session(4), first.id()).ownerId()).isNull();
        assertThat(channels.detail(session(4), first.id()).roster()).isEmpty();
        assertThat(channels.detail(session(1), first.id()).roster()).hasSize(1);
        assertThatThrownBy(() -> channels.create(session(4), "dESIGN")).isInstanceOf(Rejected.class)
                .hasMessage(DUPLICATE_CHANNEL_NAME.name());
        channels.create(session(4), "Design Lab");
        channels.leave(session(3), first.id(), first.version(), null);
        var page = channels.discover(session(5), "dEs", BigInteger.ZERO, 1);
        assertThat(page.items()).extracting(ChannelService.Preview::displayCount).containsExactly("0/6");
        assertThat(page.nextCursor()).isEqualTo(first.id());
        assertThat(channels.discover(session(5), "des", page.nextCursor(), 1).items()).hasSize(1);
        assertThat(channels.detail(session(5), first.id()).mayBecomeOwner()).isTrue();
    }

    @Test
    void competingSubmissionsReuseOneRequestAndFanOutOnce() throws Exception {
        var channel = emptyChannel();
        var results = race(() -> channels.submit(session(4), channel, true).id(),
                () -> channels.submit(session(4), channel, true).id());
        assertThat(results.get(0)).isEqualTo(results.get(1));
        assertThat(count("membership_requests")).isEqualTo(1);
        assertThat(count("channel_memberships")).isZero();
        assertThat(count("outbox_events")).isEqualTo(2);
        assertThat(channels.queue(session(1), ReviewScope.ADMIN_EMPTY, null, BigInteger.ZERO, 25).items()).hasSize(1);
    }

    @Test
    void firstApprovalFencesTheSecondAdminAndRoutesRemainingRequestToNewOwner() throws Exception {
        var channel = emptyChannel();
        var first = channels.submit(session(4), channel, true);
        var second = channels.submit(session(5), channel, true);
        var results = race(() -> decide(1, first.id(), ReviewScope.ADMIN_EMPTY),
                () -> decide(2, second.id(), ReviewScope.ADMIN_EMPTY));
        assertThat(results).containsExactlyInAnyOrder("APPROVED", "DENIED");
        var occupied = channels.detail(session(1), channel);
        assertThat(occupied.roster()).hasSize(1);
        var remaining = occupied.ownerId().equals(id(4)) ? second : first;
        assertThat(decide(occupied.ownerId().longValueExact(), remaining.id(), ReviewScope.OWNER)).isEqualTo("APPROVED");
        assertThat(channels.detail(session(1), channel).ownerId()).isEqualTo(occupied.ownerId());
        assertThat(channels.detail(session(1), channel).displayCount()).isEqualTo("2/6");
    }

    @Test
    void competingDecisionsForLastSeatAndForSameRequestCommitOnlyOnce() throws Exception {
        var channel = channels.create(session(3), "Capacity").id();
        for (int user = 4; user <= 7; user++) {
            var request = channels.submit(session(user), channel, false);
            assertThat(decide(3, request.id(), ReviewScope.OWNER)).isEqualTo("APPROVED");
        }
        var first = channels.submit(session(8), channel, false);
        var second = channels.submit(session(9), channel, false);
        assertThat(race(() -> decide(3, first.id(), ReviewScope.OWNER),
                () -> decide(3, second.id(), ReviewScope.OWNER))).containsExactlyInAnyOrder("APPROVED", "CHANNEL_FULL");
        assertThat(channels.detail(session(3), channel).displayCount()).isEqualTo("6/6");

        var empty = emptyChannel(10);
        var pending = channels.submit(session(11), empty, true);
        assertThat(race(() -> decide(1, pending.id(), ReviewScope.ADMIN_EMPTY),
                () -> decide(2, pending.id(), ReviewScope.ADMIN_EMPTY)))
                .containsExactlyInAnyOrder("APPROVED", "DENIED");
        assertThat(channels.detail(session(1), empty).displayCount()).isEqualTo("1/6");
    }

    @Test
    void promotionAndAdmissionCannotBothCommit() throws Exception {
        var channel = emptyChannel();
        var request = channels.submit(session(4), channel, true);
        var results = race(() -> decide(1, request.id(), ReviewScope.ADMIN_EMPTY), () -> {
            try {
                roles.change(session(2), id(4), Role.MANAGEMENT, BigInteger.ZERO);
                return "PROMOTED";
            } catch (RoleManagementService.Rejected rejected) {
                return rejected.failure().name();
            }
        });
        assertThat(results.getFirst()).isEqualTo("APPROVED");
        assertThat(results.getLast()).isIn("MEMBERSHIP_EXIT_REQUIRED", "PENDING_REQUESTS_REQUIRE_RESOLUTION");
        assertThat(channels.detail(session(1), channel).ownerId()).isEqualTo(id(4));
    }

    @Test
    void auditAndOutboxFailuresRollBackMembershipAndDecision() {
        var channel = emptyChannel();
        var pending = channels.submit(session(4), channel, true);
        NotificationOutbox outbox = AopTestUtils.getUltimateTargetObject(notices);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new DataAccessResourceFailureException("test outbox failure");
        }).when(outbox).enqueue(any(), argThat(notice -> notice.kind() == NotificationOutbox.Kind.MEMBERSHIP_REQUEST_DECIDED));
        assertThatThrownBy(() -> decide(1, pending.id(), ReviewScope.ADMIN_EMPTY))
                .isInstanceOf(DataAccessResourceFailureException.class);
        assertThat(channels.detail(session(1), channel).displayCount()).isEqualTo("0/6");
        assertThat(channels.myRequests(session(4), BigInteger.ZERO, 25).items().getFirst().status()).isEqualTo("PENDING");
        assertThat(count("outbox_events")).isEqualTo(2);
        assertThat(audited("MEMBERSHIP_REQUEST_DECIDED")).isZero();
        AuditWriter writer = AopTestUtils.getUltimateTargetObject(audit);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new DataAccessResourceFailureException("test audit failure");
        }).when(writer).record(any(), eq(AuditWriter.Action.CHANNEL_CREATED), any(), any());
        assertThatThrownBy(() -> channels.create(session(5), "Rollback"))
                .isInstanceOf(DataAccessResourceFailureException.class);
        assertThat(count("channels")).isEqualTo(1);
        assertThat(count("channel_memberships")).isZero();
        assertThat(audited("CHANNEL_CREATED")).isEqualTo(1);
    }

    @Test
    void switchKeepsSourceOnRejectionAndMovesOnApproval() {
        var source = channels.create(session(3), "Source").id();
        var rejectedTarget = channels.create(session(5), "Rejected target").id();
        var approvedTarget = channels.create(session(6), "Approved target").id();
        assertThat(decide(3, channels.submit(session(4), source, false).id(), ReviewScope.OWNER)).isEqualTo("APPROVED");
        var pending = channels.submit(session(4), rejectedTarget, false);
        assertThat(pending.type()).isEqualTo("SWITCH");
        assertThat(channels.detail(session(4), source).member()).isTrue();
        assertThat(channels.detail(session(4), rejectedTarget).pendingRequestId()).isEqualTo(pending.id());
        assertThat(channels.decide(session(5), ReviewScope.OWNER, pending.id(), false).status()).isEqualTo("REJECTED");
        assertThat(channels.detail(session(4), source).member()).isTrue();
        var retry = channels.submit(session(4), rejectedTarget, false);
        assertThat(retry.id()).isNotEqualTo(pending.id());
        channels.cancel(session(4), retry.id());
        assertThatThrownBy(() -> channels.submit(session(3), approvedTarget, false))
                .hasMessage(SUCCESSOR_REQUIRED.name());

        var approved = channels.submit(session(4), approvedTarget, false);
        assertThat(decide(6, approved.id(), ReviewScope.OWNER)).isEqualTo("APPROVED");
        assertThat(channels.detail(session(4), source).member()).isFalse();
        assertThat(channels.detail(session(4), approvedTarget).member()).isTrue();
        assertThat(channels.detail(session(1), source).ownerId()).isEqualTo(id(3));
    }

    @Test
    void occupiedChannelReviewRequiresCurrentOwnerAndRetainsApplicantPrivacy() {
        var channel = channels.create(session(3), "Private roster").id();
        var pending = channels.submit(session(4), channel, false);
        assertThat(channels.queue(session(3), ReviewScope.OWNER, channel, BigInteger.ZERO, 25).items())
                .extracting(Request::id).containsExactly(pending.id());
        assertThat(channels.review(session(3), ReviewScope.OWNER, pending.id())).isEqualTo(pending);
        assertThatThrownBy(() -> channels.review(session(5), ReviewScope.OWNER, pending.id()))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(channels.myRequests(session(5), BigInteger.ZERO, 25).items()).isEmpty();
        assertThat(channels.queue(session(1), ReviewScope.ADMIN_EMPTY, null, BigInteger.ZERO, 25).items()).isEmpty();
        assertThat(decide(1, pending.id(), ReviewScope.ADMIN_EMPTY)).isEqualTo("DENIED");
        db.update("UPDATE auth_sessions SET revoked_at=UTC_TIMESTAMP(6) WHERE id=3");
        assertThat(decide(3, pending.id(), ReviewScope.OWNER)).isEqualTo("DENIED");
        assertThat(channels.myRequests(session(4), BigInteger.ZERO, 25).items().getFirst().status()).isEqualTo("PENDING");
    }

    @Test
    void ownerDepartureAndExceptionalRemovalRequireValidSuccessors() {
        var channel = channels.create(session(3), "Succession").id();
        assertThat(decide(3, channels.submit(session(4), channel, false).id(), ReviewScope.OWNER)).isEqualTo("APPROVED");
        assertThat(decide(3, channels.submit(session(5), channel, false).id(), ReviewScope.OWNER)).isEqualTo("APPROVED");
        var occupied = channels.detail(session(3), channel);
        assertThatThrownBy(() -> channels.leave(session(3), channel, occupied.version(), null))
                .hasMessage(SUCCESSOR_REQUIRED.name());
        assertThatThrownBy(() -> channels.leave(session(3), channel, occupied.version(), id(6)))
                .hasMessage(INVALID_SUCCESSOR.name());
        channels.leave(session(3), channel, occupied.version(), id(4));
        var transferred = channels.detail(session(1), channel);
        assertThat(transferred.ownerId()).isEqualTo(id(4));
        assertThat(transferred.displayCount()).isEqualTo("2/6");
        assertThatThrownBy(() -> channels.removeOwner(session(3), channel, id(4), transferred.version(), id(5)))
                .isInstanceOf(AccessDeniedException.class);
        channels.removeOwner(session(1), channel, id(4), transferred.version(), id(5));
        var remaining = channels.detail(session(1), channel);
        assertThat(remaining.ownerId()).isEqualTo(id(5));
        assertThat(remaining.displayCount()).isEqualTo("1/6");
        assertThatThrownBy(() -> channels.removeOwner(session(1), channel, id(4), transferred.version(), id(5)))
                .hasMessage(STALE_CHANNEL.name());
        assertThat(db.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE payload->>'$.kind'='CHANNEL_OWNER_REMOVED'",
                Integer.class)).isEqualTo(1);
    }

    @Test
    void approvalAndOwnerDepartureRevalidateChannelVersionAndAuthority() throws Exception {
        var channel = channels.create(session(3), "Departure race");
        var pending = channels.submit(session(4), channel.id(), false);
        var results = race(() -> decide(3, pending.id(), ReviewScope.OWNER), () -> {
            try {
                channels.leave(session(3), channel.id(), channel.version(), null);
                return "LEFT";
            } catch (Rejected rejected) {
                return rejected.failure().name();
            }
        });
        var current = channels.detail(session(1), channel.id());
        if (results.getFirst().equals("APPROVED")) {
            assertThat(results.getLast()).isEqualTo(STALE_CHANNEL.name());
            assertThat(current.displayCount()).isEqualTo("2/6");
            assertThat(current.ownerId()).isEqualTo(id(3));
        } else {
            assertThat(results).containsExactly("DENIED", "LEFT");
            assertThat(current.displayCount()).isEqualTo("0/6");
            assertThat(current.ownerId()).isNull();
        }
    }

    @Test
    void adminDemotionSerializesWithDecision() throws Exception {
        var channel = emptyChannel();
        var pending = channels.submit(session(4), channel, true);
        var results = race(() -> decide(1, pending.id(), ReviewScope.ADMIN_EMPTY),
                () -> roles.change(session(2), id(1), Role.MANAGEMENT, BigInteger.ZERO).role().name());
        assertThat(results.getLast()).isEqualTo("MANAGEMENT");
        assertThat(results.getFirst()).isIn("APPROVED", "DENIED");
        assertThat(decide(1, pending.id(), ReviewScope.ADMIN_EMPTY)).isEqualTo("DENIED");
        assertThat(channels.detail(session(2), channel).memberCount())
                .isEqualTo(results.getFirst().equals("APPROVED") ? 1 : 0);
    }

    @Test
    void deletionCancelsRequestsPreservesHistoryAndFailsClosedOnFileReferences() {
        var channel = emptyChannel();
        var pending = channels.submit(session(4), channel, true);
        db.update("""
                INSERT INTO files (channel_id,uploader_user_id,filename,filename_normalized,file_category,mime_type,
                                   status,restore_channel_id,created_at,updated_at)
                VALUES (?,3,'sample.pdf','sample.pdf','PDF','application/pdf','TRASHED',?,
                        UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """, channel, channel);
        var preview = channels.deletionPreview(session(1), channel);
        assertThat(preview.files().trashed()).isEqualTo(1);
        assertThat(preview.pendingRequests()).isEqualTo(1);
        assertThatThrownBy(() -> channels.delete(session(1), channel, preview.version(), 1))
                .hasMessage(CHANNEL_HAS_FILE_REFERENCES.name());
        assertThat(channels.myRequests(session(4), BigInteger.ZERO, 25).items().getFirst().status()).isEqualTo("PENDING");
        db.update("UPDATE files SET status='DELETED',channel_id=NULL,restore_channel_id=NULL");
        channels.delete(session(1), channel, preview.version(), 1);
        assertThatThrownBy(() -> channels.detail(session(1), channel)).hasMessage(CHANNEL_NOT_FOUND.name());
        var history = channels.myRequests(session(4), BigInteger.ZERO, 25).items().getFirst();
        assertThat(history.id()).isEqualTo(pending.id());
        assertThat(history.targetId()).isEqualTo(channel);
        assertThat(history.status()).isEqualTo("CANCELLED");
        assertThat(count("files")).isEqualTo(1);
    }

    @Test
    void approvalAndDeletionCannotBothCommit() throws Exception {
        var channel = emptyChannel();
        var pending = channels.submit(session(4), channel, true);
        var preview = channels.deletionPreview(session(2), channel);
        var results = race(() -> decide(1, pending.id(), ReviewScope.ADMIN_EMPTY), () -> {
            try {
                channels.delete(session(2), channel, preview.version(), preview.pendingRequests());
                return "DELETED";
            } catch (Rejected rejected) {
                return rejected.failure().name();
            }
        });
        if (results.getFirst().equals("APPROVED")) {
            assertThat(results.getLast()).isEqualTo(STALE_CHANNEL.name());
            assertThat(channels.detail(session(2), channel).ownerId()).isEqualTo(id(4));
        } else {
            assertThat(results).containsExactly(CHANNEL_NOT_FOUND.name(), "DELETED");
            assertThat(channels.myRequests(session(4), BigInteger.ZERO, 25).items().getFirst().status())
                    .isEqualTo("CANCELLED");
        }
    }

    @Test
    void simultaneousCaseInsensitiveCreationHasOneMemberOwner() throws Exception {
        var results = race(() -> create(3, "Research"), () -> create(4, " rESEARCH "));
        assertThat(results).containsExactlyInAnyOrder("CREATED", DUPLICATE_CHANNEL_NAME.name());
        assertThat(count("channels")).isEqualTo(1);
        assertThat(count("channel_memberships")).isEqualTo(1);
        assertThat(audited("CHANNEL_CREATED")).isEqualTo(1);
    }

    @Test
    void ownerRemovalOfAnotherMemberPreservesFilesAndBasicAuthority() {
        var channel = channels.create(session(3), "Roster").id();
        var request = channels.submit(session(4), channel, false);
        assertThat(decide(3, request.id(), ReviewScope.OWNER)).isEqualTo("APPROVED");
        assertThatThrownBy(() -> channels.submit(session(4), channel, false))
                .hasMessage(ALREADY_A_MEMBER.name());
        var current = channels.detail(session(3), channel);
        assertThatThrownBy(() -> channels.removeMember(session(4), channel, current.version(), id(3)))
                .isInstanceOf(AccessDeniedException.class);
        db.update("""
                INSERT INTO files (channel_id,uploader_user_id,filename,filename_normalized,file_category,mime_type,
                                   status,created_at,updated_at)
                VALUES (?,4,'sample.pdf','sample.pdf','PDF','application/pdf','ACTIVE',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """, channel);
        channels.removeMember(session(3), channel, current.version(), id(4));
        assertThat(channels.detail(session(4), channel).roster()).isEmpty();
        assertThat(channels.detail(session(3), channel).ownerId()).isEqualTo(id(3));
        assertThat(db.queryForObject("SELECT uploader_user_id FROM files", Integer.class)).isEqualTo(4);
        assertThat(audited("CHANNEL_MEMBER_REMOVED")).isEqualTo(1);
    }

    @Test
    void competingSuccessorSelectionsCannotBothRemoveTheOwner() throws Exception {
        var id = channels.create(session(3), "Competing successors").id();
        decide(3, channels.submit(session(4), id, false).id(), ReviewScope.OWNER);
        decide(3, channels.submit(session(5), id, false).id(), ReviewScope.OWNER);
        var version = channels.detail(session(1), id).version();
        var results = race(() -> removeOwner(1, id, version, 4), () -> removeOwner(2, id, version, 5));
        assertThat(results).containsExactlyInAnyOrder("REMOVED", STALE_CHANNEL.name());
        assertThat(channels.detail(session(1), id).ownerId()).isEqualTo(id(results.getFirst().equals("REMOVED") ? 4 : 5));
        assertThat(channels.detail(session(1), id).displayCount()).isEqualTo("2/6");
        assertThat(audited("CHANNEL_OWNER_REMOVED")).isEqualTo(1);
    }

    @Test
    void soleOwnerSwitchTransfersMembershipAndClearsSourceOwner() {
        var source = channels.create(session(3), "Sole owner").id();
        var target = emptyChannel(4);
        var pending = channels.submit(session(3), target, true);
        assertThat(decide(1, pending.id(), ReviewScope.ADMIN_EMPTY)).isEqualTo("APPROVED");
        assertThat(channels.detail(session(1), source).displayCount()).isEqualTo("0/6");
        assertThat(channels.detail(session(1), source).ownerId()).isNull();
        assertThat(channels.detail(session(1), target).ownerId()).isEqualTo(id(3));
        assertThat(count("channel_memberships")).isEqualTo(1);
    }

    @Test
    void staleSourceCannotBeReleasedBySwitchApproval() {
        var source = channels.create(session(3), "Source").id();
        var target = channels.create(session(4), "Target").id();
        var pending = channels.submit(session(3), target, false);
        channels.leave(session(3), source, channels.detail(session(3), source).version(), null);
        assertThat(decide(4, pending.id(), ReviewScope.OWNER)).isEqualTo(SOURCE_MEMBERSHIP_CHANGED.name());
        assertThat(channels.myRequests(session(3), BigInteger.ZERO, 25).items().getFirst().status()).isEqualTo("PENDING");
        assertThat(channels.detail(session(4), target).displayCount()).isEqualTo("1/6");
    }

    @Test
    void invalidOrConflictingSubmissionDoesNotGrantMembershipOrFanOut() {
        var first = emptyChannel();
        var second = emptyChannel(4);
        assertThatThrownBy(() -> channels.submit(session(5), id(9999), true)).hasMessage(CHANNEL_NOT_FOUND.name());
        assertThatThrownBy(() -> channels.submit(session(1), first, true)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> channels.submit(session(5), first, false))
                .hasMessage(EMPTY_CHANNEL_ACKNOWLEDGEMENT_REQUIRED.name());
        channels.submit(session(5), first, true);
        assertThatThrownBy(() -> channels.submit(session(5), second, true))
                .hasMessage(MEMBERSHIP_REQUEST_ALREADY_PENDING.name());
        db.update("UPDATE users SET status='DISABLED' WHERE id=6");
        assertThatThrownBy(() -> channels.submit(session(6), second, true)).isInstanceOf(AccessDeniedException.class);
        assertThat(count("channel_memberships")).isZero();
        assertThat(count("membership_requests")).isEqualTo(1);
        assertThat(count("outbox_events")).isEqualTo(2);
    }

    @Test
    void onlyAdminRenamesOrDeletesAndNameUniquenessIncludesEmptyChannels() {
        var empty = emptyChannel();
        var occupied = channels.create(session(4), "Occupied");
        var version = channels.deletionPreview(session(1), empty).version();
        assertThatThrownBy(() -> channels.delete(session(4), empty, version, 0)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> channels.delete(session(1), occupied.id(), occupied.version(), 0))
                .hasMessage(CHANNEL_NOT_EMPTY.name());
        assertThatThrownBy(() -> channels.rename(session(4), empty, version, "Replacement")).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> channels.rename(session(1), empty, version, " oCCUPIED "))
                .hasMessage(DUPLICATE_CHANNEL_NAME.name());
        assertThatThrownBy(() -> channels.create(session(5), " empty 3 ")).hasMessage(DUPLICATE_CHANNEL_NAME.name());
        channels.rename(session(1), empty, version, "Replacement");
        assertThat(channels.detail(session(1), empty).name()).isEqualTo("Replacement");
        assertThat(audited("CHANNEL_RENAMED")).isEqualTo(1);
    }

    @Test
    void httpCreationDiscoveryDetailsRosterAndFullSessionBoundary() throws Exception {
        http.perform(get(CHANNELS)).andExpect(status().isUnauthorized());
        var flowToken = tokens.newFlowTokenId();
        db.update("""
                INSERT INTO provider_auth_challenges
                (id,provider,purpose,challenge_id_digest,nonce_digest,created_at,expires_at,consumed_at)
                VALUES (51,'GOOGLE','SIGN_IN',UNHEX(SHA2('challenge',256)),UNHEX(SHA2('nonce',256)),
                        UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)+INTERVAL 5 MINUTE,UTC_TIMESTAMP(6))
                """);
        db.update("""
                INSERT INTO auth_flows (id,user_id,source_challenge_id,flow_jti_digest,created_at,expires_at)
                VALUES (51,3,51,?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)+INTERVAL 15 MINUTE)
                """, flowToken.digest());
        http.perform(get(CHANNELS).header("Authorization", "Bearer " + tokens.issueFlow(id(3), id(51), flowToken)))
                .andExpect(status().isForbidden());
        api(1, post(CHANNELS), "{\"name\":\"Denied\"}").andExpect(status().isForbidden());
        api(3, post(CHANNELS), "{\"name\":\"  Physics  \"}").andExpect(status().isCreated())
                .andExpect(jsonPath("$.membership.displayCount").value("1/6"))
                .andExpect(jsonPath("$.ownerUserId").value("3"))
                .andExpect(header().string("Cache-Control", "no-store"));
        var channel = channels.discover(session(3), null, BigInteger.ZERO, 10).items().getFirst().id();
        api(4, get(CHANNELS).param("q", "pHy").param("limit", "1"), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].channelId").value(channel.toString()))
                .andExpect(jsonPath("$.items[0].membership.capacity").value(6));
        api(4, get(CHANNELS + "/" + channel), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.member").value(false)).andExpect(jsonPath("$.ownerUserId").doesNotExist());
        api(4, get(CHANNELS + "/" + channel + "/members"), null).andExpect(status().isForbidden());
        api(3, get(CHANNELS + "/" + channel + "/members"), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.members[0].userId").value("3"))
                .andExpect(jsonPath("$.members[0].universityEmail").doesNotExist());
        var access = tokens.issueAccess(id(3), id(3));
        db.update("UPDATE auth_sessions SET revoked_at=UTC_TIMESTAMP(6) WHERE id=3");
        http.perform(get(CHANNELS).header("Authorization", "Bearer " + access)).andExpect(status().isUnauthorized());
    }

    @Test
    void httpRequestLifecycleBindsTargetAndActorAndAllowsNewAttempts() throws Exception {
        var target = channels.create(session(3), "Join here").id();
        var other = emptyChannel(7);
        var join = "{\"type\":\"JOIN\"}";
        api(4, post(queuePath(target)), join).andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("PENDING"));
        var pending = channels.myRequests(session(4), BigInteger.ZERO, 25).items().getFirst();
        api(4, post(queuePath(target)), join).andExpect(status().isOk())
                .andExpect(jsonPath("$.requestId").value(pending.id().toString()));
        api(4, post(queuePath(other)), "{\"type\":\"JOIN\",\"acknowledgedEmpty\":true}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(MEMBERSHIP_REQUEST_ALREADY_PENDING.name()));
        api(4, get(OWN_REQUESTS), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].requestId").value(pending.id().toString()));
        api(5, delete(OWN_REQUESTS + "/" + pending.id()), null).andExpect(status().isNotFound());
        api(5, get(queuePath(target)), null).andExpect(status().isForbidden());
        api(3, get(queuePath(target)), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].requesterUserId").value("4"));
        httpDecision(1, other, pending.id(), "APPROVE").andExpect(status().isNotFound());
        httpDecision(1, target, pending.id(), "APPROVE").andExpect(status().isForbidden());
        httpDecision(3, target, pending.id(), "REJECT").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));
        api(4, post(queuePath(target)), join).andExpect(status().isCreated());
        var second = channels.myRequests(session(4), pending.id(), 25).items().getFirst();
        api(4, delete(OWN_REQUESTS + "/" + second.id()), null).andExpect(status().isNoContent());
        api(4, post(queuePath(target)), join).andExpect(status().isCreated());
        var third = channels.myRequests(session(4), second.id(), 25).items().getFirst();
        httpDecision(3, target, third.id(), "APPROVE").andExpect(status().isOk());
        api(4, delete(OWN_REQUESTS + "/" + third.id()), null).andExpect(status().isConflict());
        assertThat(channels.detail(session(4), target).member()).isTrue();
        assertThat(audited("MEMBERSHIP_REQUEST_CANCELLED")).isEqualTo(1);
    }

    @Test
    void httpDepartureAndRemovalEnforceCurrentOwnerAndSuccession() throws Exception {
        var channel = channels.create(session(3), "Departures").id();
        admitTo(channel, 3, 4, 5);
        var current = channels.detail(session(3), channel);
        var removal = CHANNELS + "/" + channel + "/members/5/removal";
        api(4, post(removal), versionBody(current.version())).andExpect(status().isForbidden());
        api(3, post(removal), versionBody(current.version())).andExpect(status().isNoContent());
        var version = channels.detail(session(3), channel).version();
        api(3, post(LEAVE), leaveBody(channel, version, null)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(SUCCESSOR_REQUIRED.name()));
        api(3, post(LEAVE), leaveBody(channel, version, id(4))).andExpect(status().isNoContent());
        assertThat(channels.detail(session(1), channel).ownerId()).isEqualTo(id(4));
    }

    @Test
    void httpAdminListingRenameOwnerRemovalAndDeletionGuard() throws Exception {
        var occupied = channels.create(session(3), "Admin operations");
        var channel = occupied.id();
        api(4, get(ADMIN_CHANNELS), null).andExpect(status().isForbidden());
        api(1, get(ADMIN_CHANNELS).param("q", "adm"), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].pendingRequests").value(0))
                .andExpect(jsonPath("$.items[0].membership.displayCount").value("1/6"));
        var rename = "{\"name\":\"Renamed\",\"expectedVersion\":\"" + occupied.version() + "\"}";
        api(4, patch(ADMIN_CHANNELS + "/" + channel), rename).andExpect(status().isForbidden());
        api(1, patch(ADMIN_CHANNELS + "/" + channel), rename).andExpect(status().isNoContent());
        var renamed = channels.detail(session(1), channel);
        assertThat(renamed.name()).isEqualTo("Renamed");
        var removal = "{\"expectedOwnerUserId\":\"3\",\"expectedVersion\":\"" + renamed.version() + "\"}";
        api(1, post(ADMIN_CHANNELS + "/" + channel + "/owner-removal"), removal).andExpect(status().isNoContent());
        var pending = channels.submit(session(4), channel, true);
        db.update("""
                INSERT INTO files (channel_id,uploader_user_id,filename,filename_normalized,file_category,mime_type,
                                   status,created_at,updated_at)
                VALUES (?,3,'upload.pdf','upload.pdf','PDF','application/pdf','UPLOADING',
                        UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """, channel);
        var preview = channels.deletionPreview(session(1), channel);
        api(1, get(ADMIN_CHANNELS), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].otherFileReferences").value(1))
                .andExpect(jsonPath("$.items[0].pendingRequests").value(1));
        httpDelete(1, channel, preview).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(CHANNEL_HAS_FILE_REFERENCES.name()));
        db.update("UPDATE files SET status='DELETED',channel_id=NULL");
        httpDelete(1, channel, preview).andExpect(status().isNoContent());
        assertThat(channels.myRequests(session(4), BigInteger.ZERO, 25).items().getFirst().id()).isEqualTo(pending.id());
        assertThat(channels.myRequests(session(4), BigInteger.ZERO, 25).items().getFirst().status()).isEqualTo("CANCELLED");
    }

    @Test
    void httpOwnerSwitchPersistsNominationAcrossReviewAndCommitsSuccession() throws Exception {
        var source = channels.create(session(3), "Switch source").id();
        var target = channels.create(session(6), "Switch target").id();
        admitTo(source, 3, 4, 5);
        var body = "{\"type\":\"SWITCH\",\"successorUserId\":\"4\"}";
        api(3, post(queuePath(target)), body).andExpect(status().isCreated())
                .andExpect(jsonPath("$.successorUserId").value("4"));
        var request = channels.myRequests(session(3), BigInteger.ZERO, 25).items().getFirst();
        assertThat(request.successorId()).isEqualTo(id(4));
        assertThat(channels.detail(session(1), source).ownerId()).isEqualTo(id(3));
        api(6, get(queuePath(target)), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].successorUserId").doesNotExist());
        httpDecision(6, target, request.id(), "REJECT").andExpect(status().isOk());
        assertThat(channels.detail(session(1), source).ownerId()).isEqualTo(id(3));
        api(3, post(queuePath(target)), body).andExpect(status().isCreated());
        var next = channels.myRequests(session(3), request.id(), 25).items().getFirst();
        httpDecision(6, target, next.id(), "APPROVE").andExpect(status().isOk());
        assertThat(channels.detail(session(1), source).ownerId()).isEqualTo(id(4));
        assertThat(channels.detail(session(3), source).member()).isFalse();
        assertThat(channels.detail(session(3), target).member()).isTrue();
    }

    @Test
    void httpApprovalRacesApplicantCancellation() throws Exception {
        var channel = channels.create(session(3), "Cancel race").id();
        var pending = channels.submit(session(4), channel, false);
        var results = race(() -> wireStatus(httpDecision(3, channel, pending.id(), "APPROVE")),
                () -> wireStatus(api(4, delete(OWN_REQUESTS + "/" + pending.id()), null)));
        var approved = results.getFirst() == 200;
        assertThat(results).containsExactly(approved ? 200 : 409, approved ? 409 : 204);
        assertThat(channels.detail(session(4), channel).member()).isEqualTo(approved);
        assertThat(audited("MEMBERSHIP_REQUEST_CANCELLED") + audited("MEMBERSHIP_REQUEST_DECIDED")).isEqualTo(1);
    }

    @Test
    void httpOwnerSwitchRacesSuccessorDeparture() throws Exception {
        var source = channels.create(session(3), "Race source").id();
        var target = channels.create(session(6), "Race target").id();
        admitTo(source, 3, 4, 5);
        var pending = channels.submit(session(3), target, ChannelService.RequestType.SWITCH, false, id(4)).request();
        var version = channels.detail(session(1), source).version();
        var results = race(() -> wireStatus(httpDecision(6, target, pending.id(), "APPROVE")),
                () -> wireStatus(api(4, post(LEAVE), leaveBody(source, version, null))));
        var switched = results.getFirst() == 200;
        assertThat(results).containsExactly(switched ? 200 : 409, switched ? 409 : 204);
        assertThat(channels.detail(session(1), source).ownerId()).isEqualTo(id(switched ? 4 : 3));
        assertThat(channels.detail(session(3), target).member()).isEqualTo(switched);
        var result = channels.myRequests(session(3), BigInteger.ZERO, 25).items().getFirst();
        assertThat(result.status()).isEqualTo(switched ? "APPROVED" : "PENDING");
    }

    @Test
    void httpLastSeatAndEmptyChannelRacesRespectCurrentAuthority() throws Exception {
        var occupied = channels.create(session(3), "Last seat").id();
        admitTo(occupied, 3, 4, 5, 6, 7);
        var first = channels.submit(session(8), occupied, false);
        var second = channels.submit(session(9), occupied, false);
        assertThat(race(() -> wireStatus(httpDecision(3, occupied, first.id(), "APPROVE")),
                () -> wireStatus(httpDecision(3, occupied, second.id(), "APPROVE")))).containsExactlyInAnyOrder(200, 409);
        assertThat(channels.detail(session(3), occupied).displayCount()).isEqualTo("6/6");
        var empty = emptyChannel(10);
        var a = channels.submit(session(11), empty, true);
        var b = channels.submit(session(12), empty, true);
        api(1, get(queuePath(empty)), null).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(2));
        assertThat(race(() -> wireStatus(httpDecision(1, empty, a.id(), "APPROVE")),
                () -> wireStatus(httpDecision(2, empty, b.id(), "APPROVE")))).containsExactlyInAnyOrder(200, 403);
        var owner = channels.detail(session(1), empty).ownerId();
        assertThat(owner).isIn(id(11), id(12));
        api(owner.longValueExact(), get(queuePath(empty)), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1));
    }

    @Test
    void httpDeletionRacesApproval() throws Exception {
        var channel = emptyChannel();
        var request = channels.submit(session(4), channel, true);
        var preview = channels.deletionPreview(session(2), channel);
        var results = race(() -> wireStatus(httpDecision(1, channel, request.id(), "APPROVE")),
                () -> wireStatus(httpDelete(2, channel, preview)));
        var approved = results.getFirst() == 200;
        assertThat(results).containsExactly(approved ? 200 : 404, approved ? 409 : 204);
        assertThat(channels.myRequests(session(4), BigInteger.ZERO, 25).items().getFirst().status())
                .isEqualTo(approved ? "APPROVED" : "CANCELLED");
    }

    @Test
    void httpPromotionRacesAdmissionWithoutCreatingStaffMembership() throws Exception {
        var channel = emptyChannel();
        var request = channels.submit(session(4), channel, true);
        var results = race(() -> wireStatus(httpDecision(1, channel, request.id(), "APPROVE")),
                () -> wireStatus(api(2, put("/api/v1/admin/users/4/role"),
                        "{\"targetRole\":\"MANAGEMENT\",\"expectedRoleVersion\":\"0\"}")));
        assertThat(results).containsExactly(200, 409);
        assertThat(db.queryForObject("SELECT role FROM users WHERE id=4", String.class)).isEqualTo("STUDENT");
        assertThat(channels.detail(session(1), channel).ownerId()).isEqualTo(id(4));
    }

    @Test
    void httpSimultaneousDifferentDestinationSubmissionsCreateOnePendingRequest() throws Exception {
        var first = channels.create(session(3), "Destination A").id();
        var second = channels.create(session(4), "Destination B").id();
        var body = "{\"type\":\"JOIN\"}";
        assertThat(race(() -> wireStatus(api(5, post(queuePath(first)), body)),
                () -> wireStatus(api(5, post(queuePath(second)), body)))).containsExactlyInAnyOrder(201, 409);
        assertThat(count("membership_requests")).isEqualTo(1);
        assertThat(count("outbox_events")).isEqualTo(1);
    }

    @Test
    void httpSwitchRollbackPreservesSourceMembershipOwnerAndPendingNomination() throws Exception {
        var source = channels.create(session(3), "Rollback source").id();
        var target = channels.create(session(6), "Rollback target").id();
        admitTo(source, 3, 4);
        var pending = channels.submit(session(3), target, ChannelService.RequestType.SWITCH, false, id(4)).request();
        int auditBefore = count("audit_events");
        int outboxBefore = count("outbox_events");
        NotificationOutbox outbox = AopTestUtils.getUltimateTargetObject(notices);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new DataAccessResourceFailureException("test switch outcome failure");
        }).when(outbox).enqueue(any(), argThat(notice -> notice.kind() == NotificationOutbox.Kind.CHANNEL_SWITCH_APPROVED));
        httpDecision(6, target, pending.id(), "APPROVE").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CHANNEL_OPERATION_UNAVAILABLE"));
        assertThat(channels.detail(session(1), source).ownerId()).isEqualTo(id(3));
        assertThat(channels.detail(session(3), source).member()).isTrue();
        assertThat(channels.detail(session(3), target).member()).isFalse();
        var request = channels.myRequests(session(3), BigInteger.ZERO, 25).items().getFirst();
        assertThat(request.status()).isEqualTo("PENDING");
        assertThat(request.successorId()).isEqualTo(id(4));
        assertThat(count("audit_events")).isEqualTo(auditBefore);
        assertThat(count("outbox_events")).isEqualTo(outboxBefore);
    }

    private ResultActions api(long user, MockHttpServletRequestBuilder request, String body) throws Exception {
        if (body != null) request.contentType("application/json").content(body);
        return http.perform(request.header("Authorization", "Bearer " + tokens.issueAccess(id(user), id(user))));
    }

    private ResultActions httpDecision(long user, BigInteger channel, BigInteger request, String decision) throws Exception {
        return api(user, post(queuePath(channel) + "/" + request + "/decision"), "{\"decision\":\"" + decision + "\"}");
    }

    private ResultActions httpDelete(long user, BigInteger channel, ChannelService.DeletionPreview preview) throws Exception {
        return api(user, delete(ADMIN_CHANNELS + "/" + channel)
                .param("expectedVersion", preview.version().toString())
                .param("expectedPendingRequests", Integer.toString(preview.pendingRequests())), null);
    }

    private void admitTo(BigInteger channel, long owner, long... users) {
        for (long user : users) {
            var request = channels.submit(session(user), channel, false);
            assertThat(decide(owner, request.id(), ReviewScope.OWNER)).isEqualTo("APPROVED");
        }
    }

    private static String queuePath(BigInteger channel) {
        return CHANNELS + "/" + channel + "/membership-requests";
    }

    private static String versionBody(BigInteger version) {
        return "{\"expectedVersion\":\"" + version + "\"}";
    }

    private static String leaveBody(BigInteger channel, BigInteger version, BigInteger successor) {
        return "{\"expectedVersion\":\"" + version + "\",\"channelId\":\"" + channel + "\""
                + (successor == null ? "" : ",\"successorUserId\":\"" + successor + "\"") + "}";
    }

    private static int wireStatus(ResultActions result) {
        return result.andReturn().getResponse().getStatus();
    }

    private String create(long user, String name) {
        try {
            channels.create(session(user), name);
            return "CREATED";
        } catch (Rejected rejected) {
            return rejected.failure().name();
        }
    }

    private String removeOwner(long actor, BigInteger channel, BigInteger version, long successor) {
        try {
            channels.removeOwner(session(actor), channel, id(3), version, id(successor));
            return "REMOVED";
        } catch (Rejected rejected) {
            return rejected.failure().name();
        }
    }

    private int audited(String action) {
        return db.queryForObject("SELECT COUNT(*) FROM audit_events WHERE action=?", Integer.class, action);
    }

    private String decide(long user, BigInteger request, ReviewScope scope) {
        try {
            return channels.decide(session(user), scope, request, true).status();
        } catch (AccessDeniedException denied) {
            return "DENIED";
        } catch (Rejected rejected) {
            return rejected.failure().name();
        }
    }

    private int count(String table) {
        return db.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    private BigInteger emptyChannel() {
        return emptyChannel(3);
    }

    private BigInteger emptyChannel(long creator) {
        var channel = channels.create(session(creator), "Empty " + creator);
        channels.leave(session(creator), channel.id(), channel.version(), null);
        return channel.id();
    }

    private static BigInteger id(long value) {
        return BigInteger.valueOf(value);
    }

    private static AccessSession session(long user) {
        return new AccessSession(id(user), id(user));
    }

    private static <T> List<T> race(Callable<T> first, Callable<T> second) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var one = executor.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return first.call();
            });
            var two = executor.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return second.call();
            });
            return List.of(one.get(20, TimeUnit.SECONDS), two.get(20, TimeUnit.SECONDS));
        }
    }
}
