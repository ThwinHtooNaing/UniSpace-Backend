package com.unispace.administration.application;

import com.unispace.administration.persistence.RoleAssignmentStore;
import com.unispace.administration.persistence.RoleRequestStore;
import com.unispace.administration.persistence.RoleRequestStore.Review;
import com.unispace.audit.application.AuditWriter;
import com.unispace.identity.application.AuthenticationStateService;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.identity.application.AuthenticationStateService.DisabledAccountException;
import com.unispace.identity.application.AuthenticationStateService.Role;
import com.unispace.notification.application.NotificationOutbox;
import com.unispace.notification.application.NotificationOutbox.Kind;
import com.unispace.notification.application.NotificationOutbox.Notice;
import java.math.BigInteger;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RoleRequestService {
    public enum Decision {
        APPROVE("APPROVED"), REJECT("REJECTED");

        private final String status;

        Decision(String status) {
            this.status = status;
        }
    }

    public enum Failure { ROLE_REQUEST_NOT_FOUND, ROLE_REQUEST_ALREADY_DECIDED, ROLE_REQUEST_ALREADY_PENDING }

    public record Submission(Review request, boolean created) {}

    public static final class Rejected extends RuntimeException {
        private final Failure failure;

        Rejected(Failure failure) {
            super(failure.name());
            this.failure = failure;
        }

        public Failure failure() {
            return failure;
        }
    }

    private final RoleRequestStore requests;
    private final RoleAssignmentStore assignments;
    private final RoleManagementService roles;
    private final AuthenticationStateService authentication;
    private final AuditWriter audit;
    private final NotificationOutbox notices;

    public RoleRequestService(RoleRequestStore requests, RoleAssignmentStore assignments, RoleManagementService roles,
                              AuthenticationStateService authentication, AuditWriter audit, NotificationOutbox notices) {
        this.requests = requests;
        this.assignments = assignments;
        this.roles = roles;
        this.authentication = authentication;
        this.audit = audit;
        this.notices = notices;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Submission submit(AccessSession session, Role role) {
        if (session == null) throw currentAccessRequired();
        if (role != Role.SUB_MANAGEMENT && role != Role.MANAGEMENT) {
            throw new IllegalArgumentException("Invalid requested role");
        }
        // An exclusive user lock serializes submissions and prevents a race with guarded role changes.
        assignments.lockUser(session.userId());
        if (requireCurrentSession(session) != Role.STUDENT) throw currentAccessRequired();

        var pending = requests.pendingForRequester(session.userId());
        if (pending.size() == 1 && role.name().equals(pending.getFirst().requestedRole())) {
            var existing = pending.getFirst();
            if (requests.lockPending(existing.id(), session.userId()).isPresent()) {
                return new Submission(existing, false);
            }
        }
        if (!pending.isEmpty()) throw new Rejected(Failure.ROLE_REQUEST_ALREADY_PENDING);

        BigInteger requestId = requests.insert(session.userId(), role);
        UUID changeId = UUID.randomUUID();
        var admins = assignments.functioningAdmins();
        for (BigInteger admin : admins.isEmpty() ? List.of(session.userId()) : admins) {
            notices.enqueue(changeId, new Notice(Kind.ROLE_REQUEST_SUBMITTED, admin, requestId));
        }
        return new Submission(requests.find(requestId).orElseThrow(), true);
    }

    @Transactional
    public List<Review> pending(AccessSession session, BigInteger afterId, int limit) {
        roles.requireAdmin(session);
        requireUnsigned(afterId, true);
        if (limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid review limit");
        return requests.pendingReviews(afterId, limit + 1);
    }

    @Transactional
    public Optional<Review> review(AccessSession session, BigInteger requestId) {
        roles.requireAdmin(session);
        requireUnsigned(requestId, false);
        return requests.find(requestId);
    }

    @Transactional
    public List<Review> history(AccessSession session, BigInteger afterId, int limit) {
        requireCurrentSession(session);
        requireUnsigned(afterId, true);
        if (limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid history limit");
        return requests.ownedReviews(session.userId(), afterId, limit + 1);
    }

    @Transactional(propagation = Propagation.NEVER)
    public Review decide(AccessSession session, BigInteger requestId, Decision decision) {
        requireUnsigned(requestId, false);
        if (decision == null) throw new IllegalArgumentException("A role request decision is required");
        return roles.withGuard(session, () -> decideInTransaction(session, requestId, decision));
    }

    private Review decideInTransaction(AccessSession session, BigInteger requestId, Decision decision) {
        // Read only the owner before locking users. Request writers serialize on that user before touching request rows.
        BigInteger requester = requests.requesterId(requestId).orElseGet(() -> {
            roles.requireAdmin(session);
            throw new Rejected(Failure.ROLE_REQUEST_NOT_FOUND);
        });
        var target = roles.lockAuthorizedTarget(session, requester);
        var pending = requests.lockPending(requestId, requester)
                .orElseThrow(() -> new Rejected(Failure.ROLE_REQUEST_ALREADY_DECIDED));
        Role promotion = decision == Decision.APPROVE ? promotionRole(target, pending) : null;

        // Resolve this request first. Other unresolved requests still block the shared role transition.
        if (!requests.resolve(requestId, requester, target.actorId(), decision.status)) {
            throw new Rejected(Failure.ROLE_REQUEST_ALREADY_DECIDED);
        }
        UUID changeId = UUID.randomUUID();
        if (promotion != null) roles.assign(target, promotion, target.current().version(), changeId);
        audit.recordRoleRequestDecision(target.actorId(), requestId, promotion != null, changeId);
        notices.enqueue(changeId, new Notice(Kind.ROLE_REQUEST_DECIDED, requester, requestId));
        return requests.find(requestId).orElseThrow();
    }

    private static Role promotionRole(RoleManagementService.LockedTarget target, RoleRequestStore.Pending pending) {
        if (!Role.STUDENT.name().equals(target.current().role())) {
            throw new RoleManagementService.Rejected(RoleManagementService.Failure.TARGET_NOT_ELIGIBLE);
        }
        return switch (pending.requestedRole()) {
            case "SUB_MANAGEMENT" -> Role.SUB_MANAGEMENT;
            case "MANAGEMENT" -> Role.MANAGEMENT;
            default -> throw new RoleManagementService.Rejected(RoleManagementService.Failure.TARGET_NOT_ELIGIBLE);
        };
    }

    private Role requireCurrentSession(AccessSession session) {
        if (session == null) throw currentAccessRequired();
        try {
            return authentication.lockAccessRole(session.userId(), session.sessionId())
                    .orElseThrow(RoleRequestService::currentAccessRequired);
        } catch (DisabledAccountException disabled) {
            throw currentAccessRequired();
        }
    }

    private static AccessDeniedException currentAccessRequired() {
        return new AccessDeniedException("Current access is required");
    }

    private static void requireUnsigned(BigInteger value, boolean allowZero) {
        if (value == null || value.signum() < (allowZero ? 0 : 1) || value.bitLength() > Long.SIZE) {
            throw new IllegalArgumentException("Invalid unsigned value");
        }
    }
}
