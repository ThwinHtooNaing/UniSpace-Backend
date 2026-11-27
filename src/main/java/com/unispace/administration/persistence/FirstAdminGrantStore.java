package com.unispace.administration.persistence;

import com.unispace.identity.application.AuthenticationStateService.Role;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class FirstAdminGrantStore {
    private final JdbcTemplate jdbc;
    private final RoleAssignmentStore roles;

    public FirstAdminGrantStore(JdbcTemplate jdbc, RoleAssignmentStore roles) {
        this.jdbc = jdbc;
        this.roles = roles;
    }

    public RoleAssignmentStore.Guard lockGuard() {
        return roles.lockGuard();
    }

    public boolean adminAlreadyExists() {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM users WHERE role='ADMIN')
                """, Boolean.class));
    }

    public Optional<BigInteger> lockCandidate(BigInteger userId) {
        return roles.lockUser(userId).map(RoleAssignmentStore.UserRole::version);
    }

    public boolean hasMembership(BigInteger userId) {
        return roles.hasMembership(userId);
    }

    public boolean hasPendingRequests(BigInteger userId) {
        return roles.hasPendingRequests(userId);
    }

    public void grant(BigInteger userId, BigInteger expectedVersion) {
        if (!roles.assign(userId, Role.STUDENT, Role.ADMIN, expectedVersion)) {
            throw new IllegalStateException("First Admin role could not be recorded");
        }
    }

    public void recordReceipt(UUID operationId, BigInteger userId) {
        if (jdbc.update("""
                UPDATE administration_guard SET first_admin_operation_id=UUID_TO_BIN(?),first_admin_user_id=?,
                                             first_admin_provisioned_at=UTC_TIMESTAMP(6)
                WHERE id=1 AND first_admin_operation_id IS NULL
                """, operationId.toString(), new BigDecimal(userId)) != 1) {
            throw new IllegalStateException("First Admin receipt could not be recorded");
        }
    }
}
