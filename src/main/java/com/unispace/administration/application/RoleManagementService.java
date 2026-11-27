package com.unispace.administration.application;

import com.unispace.administration.persistence.RoleAssignmentStore;
import com.unispace.audit.application.AuditWriter;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.identity.application.AuthenticationStateService.Role;
import com.unispace.infrastructure.security.AdminAuthorization;
import com.unispace.notification.application.NotificationOutbox;
import com.unispace.notification.application.NotificationOutbox.Kind;
import com.unispace.notification.application.NotificationOutbox.Notice;
import java.math.BigInteger;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.dao.DataAccessException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class RoleManagementService {
    public enum Failure {
        SELF_ROLE_CHANGE_FORBIDDEN, USER_NOT_FOUND, STALE_ROLE_VERSION, TARGET_NOT_ELIGIBLE,
        MEMBERSHIP_EXIT_REQUIRED, PENDING_REQUESTS_REQUIRE_RESOLUTION, LAST_ACTIVE_ADMIN,
        AUTH_STATE_UNAVAILABLE, ROLE_CHANGE_UNAVAILABLE
    }

    public static final class Rejected extends RuntimeException {
        private final Failure failure;

        public Rejected(Failure failure) {
            super(failure.name());
            this.failure = failure;
        }

        public Failure failure() {
            return failure;
        }
    }

    public record Result(String userId, Role previousRole, Role role, String roleVersion, boolean changed) {}

    record LockedTarget(BigInteger actorId, BigInteger userId, RoleAssignmentStore.UserRole current) {}

    private final RoleAssignmentStore store;
    private final AdminAuthorization admins;
    private final AuditWriter audit;
    private final NotificationOutbox notices;
    private final TransactionTemplate transaction;

    public RoleManagementService(RoleAssignmentStore store, AdminAuthorization admins, AuditWriter audit,
                                 NotificationOutbox notices, PlatformTransactionManager manager) {
        this.store = store;
        this.admins = admins;
        this.audit = audit;
        this.notices = notices;
        transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Transactional(propagation = Propagation.NEVER)
    public Result change(AccessSession session, BigInteger targetId, Role role, BigInteger expectedVersion) {
        return withGuard(session, () -> {
            var target = lockAuthorizedTarget(session, targetId);
            UUID changeId = UUID.randomUUID();
            var result = assign(target, role, expectedVersion, changeId);
            if (result.changed()) notices.enqueue(changeId, new Notice(Kind.ROLE_CHANGED, targetId, targetId));
            return result;
        });
    }

    <T> T withGuard(AccessSession session, Supplier<T> work) {
        if (session == null) throw new AccessDeniedException("Current Admin access is required");
        return transaction.execute(status -> {
            store.lockGuard();
            return work.get();
        });
    }

    LockedTarget lockAuthorizedTarget(AccessSession session, BigInteger targetId) {
        // Individual PK lookups acquire the user locks in ID order, before any session or device locks.
        BigInteger actorId = session.userId();
        int order = actorId.compareTo(targetId);
        if (order < 0) store.lockUser(actorId);
        var target = store.lockUser(targetId);
        if (order > 0) store.lockUser(actorId);

        requireAdmin(session);
        if (order == 0) throw new Rejected(Failure.SELF_ROLE_CHANGE_FORBIDDEN);
        return new LockedTarget(actorId, targetId, target.orElseThrow(() -> new Rejected(Failure.USER_NOT_FOUND)));
    }

    void requireAdmin(AccessSession session) {
        try {
            admins.requireForMutation(session);
        } catch (DataAccessException unavailable) {
            throw new Rejected(Failure.AUTH_STATE_UNAVAILABLE);
        }
    }

    Result assign(LockedTarget target, Role role, BigInteger expectedVersion, UUID changeId) {
        var targetId = target.userId();
        var current = target.current();
        if (!current.version().equals(expectedVersion)) throw new Rejected(Failure.STALE_ROLE_VERSION);
        if (!store.eligible(targetId, role)) throw new Rejected(Failure.TARGET_NOT_ELIGIBLE);

        Role previousRole;
        try {
            previousRole = Role.valueOf(current.role());
        } catch (IllegalArgumentException invalidRole) {
            throw new Rejected(Failure.ROLE_CHANGE_UNAVAILABLE);
        }
        if (previousRole == role) {
            return new Result(targetId.toString(), role, role, expectedVersion.toString(), false);
        }
        if (previousRole == Role.STUDENT && store.hasMembership(targetId)) {
            throw new Rejected(Failure.MEMBERSHIP_EXIT_REQUIRED);
        }
        if (store.hasPendingRequests(targetId)) {
            throw new Rejected(Failure.PENDING_REQUESTS_REQUIRE_RESOLUTION);
        }
        if (role != Role.ADMIN && !store.hasOtherFunctioningAdmin(targetId)) {
            throw new Rejected(Failure.LAST_ACTIVE_ADMIN);
        }

        BigInteger nextVersion = expectedVersion.add(BigInteger.ONE);
        if (nextVersion.bitLength() > Long.SIZE) throw new Rejected(Failure.ROLE_CHANGE_UNAVAILABLE);
        if (!store.assign(targetId, previousRole, role, expectedVersion)) throw new Rejected(Failure.STALE_ROLE_VERSION);

        audit.recordRoleChanged(target.actorId(), targetId, previousRole.name(), role.name(), nextVersion, changeId);
        return new Result(targetId.toString(), previousRole, role, nextVersion.toString(), true);
    }
}
