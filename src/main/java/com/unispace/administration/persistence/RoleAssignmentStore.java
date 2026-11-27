package com.unispace.administration.persistence;

import com.unispace.identity.application.AuthenticationStateService.Role;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class RoleAssignmentStore {
    private static final String ACTIVE_VERIFIED = """
            CAST(u.status AS BINARY)='ACTIVE' AND u.email_verified_at<=UTC_TIMESTAMP(6)
            """;
    private static final String SUPPORTED_PROVIDER = """
            EXISTS (SELECT 1 FROM provider_identities p WHERE p.user_id=u.id
                AND CAST(p.provider AS BINARY) IN ('GOOGLE','APPLE')
                AND p.provider_subject<>'' AND p.linked_at<=UTC_TIMESTAMP(6))
            """;
    private static final String FUNCTIONING_ADMIN =
            "u.role='ADMIN' AND CAST(u.role AS BINARY)='ADMIN' AND " + ACTIVE_VERIFIED + " AND " + SUPPORTED_PROVIDER;

    public record Guard(String seedOperationId, String grantOperationId, BigInteger grantedUserId) {}
    public record UserRole(String role, BigInteger version) {}

    private final JdbcTemplate jdbc;

    public RoleAssignmentStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Guard lockGuard() {
        return jdbc.queryForObject("""
                SELECT BIN_TO_UUID(policy_seed_operation_id),BIN_TO_UUID(first_admin_operation_id),first_admin_user_id
                FROM administration_guard WHERE id=1 FOR UPDATE
                """, (row, index) -> {
            BigDecimal user = row.getBigDecimal(3);
            return new Guard(row.getString(1), row.getString(2), user == null ? null : user.toBigIntegerExact());
        });
    }

    public Optional<UserRole> lockUser(BigInteger userId) {
        return jdbc.query("SELECT role,role_version FROM users WHERE id=? FOR UPDATE",
                row -> row.next() ? Optional.of(new UserRole(row.getString(1), row.getBigDecimal(2).toBigIntegerExact()))
                        : Optional.empty(), new BigDecimal(userId));
    }

    public boolean eligible(BigInteger userId, Role targetRole) {
        return exists("SELECT EXISTS (SELECT 1 FROM users u WHERE u.id=? AND " + ACTIVE_VERIFIED
                + (targetRole == Role.STUDENT ? "" : " AND " + SUPPORTED_PROVIDER) + ")", new BigDecimal(userId));
    }

    public boolean hasOtherFunctioningAdmin(BigInteger userId) {
        return exists("SELECT EXISTS (SELECT 1 FROM users u WHERE u.id<>? AND " + FUNCTIONING_ADMIN + ")",
                new BigDecimal(userId));
    }

    public List<BigInteger> functioningAdmins() {
        return jdbc.query("SELECT u.id FROM users u WHERE " + FUNCTIONING_ADMIN + " ORDER BY u.id",
                (row, index) -> row.getBigDecimal(1).toBigIntegerExact());
    }

    public boolean hasMembership(BigInteger userId) {
        // The V1 owner FK requires the owner's membership to exist until ownership is transferred or cleared.
        return exists("SELECT EXISTS (SELECT 1 FROM channel_memberships WHERE user_id=?)", new BigDecimal(userId));
    }

    public boolean hasPendingRequests(BigInteger userId) {
        // Channel and role request writers must lock the affected user before reading authority or changing requests.
        var id = new BigDecimal(userId);
        return exists("""
                SELECT EXISTS (SELECT 1 FROM membership_requests WHERE requester_user_id=? AND status='PENDING')
                    OR EXISTS (SELECT 1 FROM role_requests WHERE requester_user_id=? AND status='PENDING')
                """, id, id);
    }

    public boolean assign(BigInteger userId, Role previousRole, Role role, BigInteger version) {
        return jdbc.update("""
                UPDATE users SET role=?,role_version=role_version+1,updated_at=UTC_TIMESTAMP(6)
                WHERE id=? AND CAST(role AS BINARY)=? AND role_version=? AND role_version<18446744073709551615
                """, role.name(), new BigDecimal(userId), previousRole.name(), new BigDecimal(version)) == 1;
    }

    private boolean exists(String sql, Object... args) {
        return Boolean.TRUE.equals(jdbc.queryForObject(sql, Boolean.class, args));
    }
}
