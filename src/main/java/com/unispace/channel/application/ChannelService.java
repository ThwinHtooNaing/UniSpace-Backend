package com.unispace.channel.application;

import com.unispace.administration.persistence.RoleAssignmentStore;
import com.unispace.audit.application.AuditWriter;
import com.unispace.audit.application.AuditWriter.Action;
import com.unispace.channel.persistence.ChannelStore;
import com.unispace.channel.persistence.ChannelStore.Channel;
import com.unispace.channel.persistence.ChannelStore.Member;
import com.unispace.channel.persistence.ChannelStore.Membership;
import com.unispace.channel.persistence.ChannelStore.Request;
import com.unispace.filemanagement.persistence.ChannelFileReferences;
import com.unispace.identity.application.AuthenticationStateService;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.identity.application.AuthenticationStateService.DisabledAccountException;
import com.unispace.identity.application.AuthenticationStateService.Role;
import com.unispace.infrastructure.security.AdminAuthorization;
import com.unispace.notification.application.NotificationOutbox;
import com.unispace.notification.application.NotificationOutbox.Kind;
import com.unispace.notification.application.NotificationOutbox.Notice;
import java.math.BigInteger;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ChannelService {
    public static final int CAPACITY = 6;

    public enum ReviewScope { OWNER, ADMIN_EMPTY }
    public enum RequestType { JOIN, SWITCH }

    public enum Failure {
        INVALID_CHANNEL_NAME, DUPLICATE_CHANNEL_NAME, CHANNEL_NOT_FOUND, MEMBERSHIP_REQUIRED,
        ALREADY_A_MEMBER, CHANNEL_FULL, REQUEST_NOT_FOUND, REQUEST_ALREADY_DECIDED,
        MEMBERSHIP_REQUEST_ALREADY_PENDING, MEMBERSHIP_REQUEST_TYPE_MISMATCH,
        EMPTY_CHANNEL_ACKNOWLEDGEMENT_REQUIRED, REQUESTER_INELIGIBLE, SOURCE_MEMBERSHIP_CHANGED,
        SUCCESSOR_REQUIRED, INVALID_SUCCESSOR, STALE_CHANNEL,
        CHANNEL_NOT_EMPTY, CHANNEL_HAS_FILE_REFERENCES
    }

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

    public record Preview(BigInteger id, String name, int memberCount) {
        public int capacity() { return CAPACITY; }
        public String displayCount() { return memberCount + "/" + CAPACITY; }
    }

    public record Detail(BigInteger id, String name, int memberCount, BigInteger ownerId,
                         BigInteger version, boolean member, boolean mayBecomeOwner, BigInteger pendingRequestId,
                         List<Member> roster) {
        public int capacity() { return CAPACITY; }
        public String displayCount() { return memberCount + "/" + CAPACITY; }
    }

    public record Page<T>(List<T> items, BigInteger nextCursor) {}
    public record Submission(Request request, boolean created) {}
    public record DeletionPreview(BigInteger version, int members, ChannelFileReferences.Counts files,
                                  int pendingRequests) {}
    public record ManagedChannel(Channel channel, ChannelFileReferences.Counts files, int pendingRequests) {}
    public record Roster(BigInteger channelId, BigInteger ownerId, BigInteger version, List<Member> members) {}

    private final ChannelStore store;
    private final RoleAssignmentStore users;
    private final ChannelFileReferences files;
    private final AuthenticationStateService authentication;
    private final AdminAuthorization admins;
    private final AuditWriter audit;
    private final NotificationOutbox notices;

    public ChannelService(ChannelStore store, RoleAssignmentStore users, ChannelFileReferences files,
                          AuthenticationStateService authentication, AdminAuthorization admins,
                          AuditWriter audit, NotificationOutbox notices) {
        this.store = store;
        this.users = users;
        this.files = files;
        this.authentication = authentication;
        this.admins = admins;
        this.audit = audit;
        this.notices = notices;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Detail create(AccessSession session, String name) {
        var actor = actor(session);
        lockUsers(actor);
        requireRole(session, Role.STUDENT);
        if (store.membership(actor).isPresent()) throw new Rejected(Failure.ALREADY_A_MEMBER);
        var value = ChannelName.parse(name);
        BigInteger id;
        try {
            id = store.create(value.display(), value.normalized(), actor);
        } catch (DuplicateKeyException duplicate) {
            throw new Rejected(Failure.DUPLICATE_CHANNEL_NAME);
        }
        store.join(id, actor);
        store.updateOwnerAndVersion(id, actor);
        audit.record(actor, Action.CHANNEL_CREATED, id, UUID.randomUUID());
        return detail(channel(id), actor, Role.STUDENT);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<Preview> discover(AccessSession session, String search, BigInteger cursor, int limit) {
        currentRole(session, false);
        requirePage(cursor, limit);
        var rows = store.discover(searchPrefix(search), cursor, limit + 1).stream()
                .map(c -> new Preview(c.id(), c.name(), c.memberCount())).toList();
        return page(rows, limit, Preview::id);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Detail detail(AccessSession session, BigInteger id) {
        var role = currentRole(session, false);
        return detail(channel(id), session.userId(), role);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Roster members(AccessSession session, BigInteger channelId) {
        var role = currentRole(session, false);
        var channel = channel(channelId);
        if (role != Role.ADMIN && store.membership(session.userId())
                .filter(m -> channelId.equals(m.channelId())).isEmpty()) throw denied();
        return new Roster(channelId, channel.ownerId(), channel.version(), store.roster(channelId));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<ManagedChannel> manage(AccessSession session, String search, BigInteger cursor, int limit) {
        if (currentRole(session, false) != Role.ADMIN) throw denied();
        requirePage(cursor, limit);
        var rows = store.adminChannels(searchPrefix(search), cursor, limit + 1);
        var counts = files.inspectPage(rows.stream().map(r -> r.channel().id()).toList());
        var channels = rows.stream().map(r -> new ManagedChannel(r.channel(),
                counts.getOrDefault(r.channel().id(), new ChannelFileReferences.Counts(0, 0, 0)),
                r.pendingRequests())).toList();
        return page(channels, limit, r -> r.channel().id());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Request submit(AccessSession session, BigInteger targetId, boolean acknowledgedEmpty) {
        return submit(session, targetId, null, acknowledgedEmpty, null).request();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Submission submit(AccessSession session, BigInteger targetId, RequestType type, boolean acknowledgedEmpty,
                             BigInteger successor) {
        var actor = actor(session);
        // Snapshot the Admin fan-out under the same guard that serializes role changes.
        users.lockGuard();
        lockUsers(actor, successor);
        requireRole(session, Role.STUDENT);
        var membership = store.membership(actor).orElse(null);
        var source = membership == null ? null : membership.channelId();
        lockChannels(false, targetId, source);
        var target = channel(targetId);
        if (targetId.equals(source)) throw new Rejected(Failure.ALREADY_A_MEMBER);

        var matching = store.pendingRequest(actor, targetId);
        if (matching.isPresent()) return new Submission(matching.get(), false);
        if (store.hasPendingRequest(actor)) throw new Rejected(Failure.MEMBERSHIP_REQUEST_ALREADY_PENDING);
        if (type != null && type != (source == null ? RequestType.JOIN : RequestType.SWITCH)) {
            throw new Rejected(Failure.MEMBERSHIP_REQUEST_TYPE_MISMATCH);
        }
        if (target.memberCount() == 0 && !acknowledgedEmpty) {
            throw new Rejected(Failure.EMPTY_CHANNEL_ACKNOWLEDGEMENT_REQUIRED);
        }
        if (source != null) validateSuccessor(channel(source), actor, successor);
        else if (successor != null) throw new Rejected(Failure.INVALID_SUCCESSOR);

        var id = store.submit(actor, targetId, source, successor);
        var change = UUID.randomUUID();
        audit.record(actor, Action.MEMBERSHIP_REQUEST_SUBMITTED, id, change);
        if (target.ownerId() == null) {
            var admins = store.activeAdmins();
            // Preserve an intent even if no Admin is currently active. Delivery resolves the recipients later.
            for (var recipient : admins.isEmpty() ? List.of(actor) : admins) {
                notices.enqueue(change, new Notice(Kind.EMPTY_CHANNEL_REQUESTED, recipient, id));
            }
        } else {
            notices.enqueue(change, new Notice(Kind.CHANNEL_MEMBERSHIP_REQUESTED, target.ownerId(), id));
        }
        return new Submission(request(id), true);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<Request> myRequests(AccessSession session, BigInteger cursor, int limit) {
        currentRole(session, false);
        requirePage(cursor, limit);
        return page(store.ownRequests(session.userId(), cursor, limit + 1), limit, Request::id);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<Request> queue(AccessSession session, ReviewScope scope, BigInteger ownerChannelId,
                               BigInteger cursor, int limit) {
        requirePage(cursor, limit);
        var role = currentRole(session, false);
        if (scope == ReviewScope.ADMIN_EMPTY) {
            if (role != Role.ADMIN) throw denied();
            return page(store.adminQueue(cursor, limit + 1), limit, Request::id);
        }
        requireApprover(scope, role, session.userId(), channel(ownerChannelId));
        return page(store.channelQueue(ownerChannelId, cursor, limit + 1), limit, Request::id);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<Request> queue(AccessSession session, BigInteger channelId, BigInteger cursor, int limit) {
        requirePage(cursor, limit);
        var role = currentRole(session, false);
        requireApprover(reviewScope(role), role, session.userId(), channel(channelId));
        return page(store.channelQueue(channelId, cursor, limit + 1), limit, Request::id);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void cancel(AccessSession session, BigInteger requestId) {
        var actor = actor(session);
        // Decisions, submission, and channel deletion use this same requester lock.
        lockUsers(actor);
        currentRole(session, true);
        var pending = request(requestId);
        if (!actor.equals(pending.requesterId())) throw new Rejected(Failure.REQUEST_NOT_FOUND);
        if (!store.resolve(requestId, actor, "CANCELLED")) throw new Rejected(Failure.REQUEST_ALREADY_DECIDED);
        audit.record(actor, Action.MEMBERSHIP_REQUEST_CANCELLED, requestId, UUID.randomUUID());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Request review(AccessSession session, ReviewScope scope, BigInteger requestId) {
        var role = currentRole(session, false);
        requireReviewRole(scope, role);
        var request = request(requestId);
        requireApprover(scope, role, session.userId(), channel(request.targetId()));
        if (!"PENDING".equals(request.status())) throw new Rejected(Failure.REQUEST_NOT_FOUND);
        return request;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Request decide(AccessSession session, ReviewScope scope, BigInteger requestId, boolean approve) {
        return decide(session, scope, null, requestId, approve);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Request decide(AccessSession session, BigInteger channelId, BigInteger requestId, boolean approve) {
        var role = currentRole(session, false);
        var scope = reviewScope(role);
        requireApprover(scope, role, session.userId(), channel(channelId));
        return decide(session, scope, channelId, requestId, approve);
    }

    private Request decide(AccessSession session, ReviewScope scope, BigInteger channelId, BigInteger requestId,
                           boolean approve) {
        var actor = actor(session);
        if (scope == ReviewScope.ADMIN_EMPTY) users.lockGuard();
        var candidate = store.request(requestId).orElse(null);
        var requester = candidate == null ? null : candidate.requesterId();
        lockUsers(actor, requester, approve && candidate != null ? candidate.successorId() : null);
        Role role;
        if (scope == ReviewScope.ADMIN_EMPTY) {
            admins.requireForMutation(session);
            role = Role.ADMIN;
        } else {
            role = currentRole(session, true);
            requireReviewRole(scope, role);
        }
        var pending = request(requestId);
        // Request IDs can become visible between discovery and authorization. Never proceed without its user lock.
        if (requester == null) throw new Rejected(Failure.REQUEST_NOT_FOUND);
        if (channelId != null && !channelId.equals(pending.targetId())) throw new Rejected(Failure.REQUEST_NOT_FOUND);
        lockChannels(true, pending.targetId(), approve && "PENDING".equals(pending.status()) ? pending.sourceId() : null);
        var target = channel(pending.targetId());
        requireApprover(scope, role, actor, target);
        var change = UUID.randomUUID();
        if (!store.resolve(requestId, actor, approve ? "APPROVED" : "REJECTED")) {
            throw new Rejected(Failure.REQUEST_ALREADY_DECIDED);
        }
        if (approve) admit(actor, pending, target, change);
        audit.recordMembershipRequestDecision(actor, requestId, approve, change);
        var kind = approve && pending.sourceId() != null ? Kind.CHANNEL_SWITCH_APPROVED : Kind.MEMBERSHIP_REQUEST_DECIDED;
        notices.enqueue(change, new Notice(kind, requester, requestId));
        return request(requestId);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void leave(AccessSession session, BigInteger channelId, BigInteger version, BigInteger successor) {
        var actor = actor(session);
        lockUsers(actor, successor);
        requireRole(session, Role.STUDENT);
        lockChannels(true, channelId);
        var channel = channel(channelId);
        requireVersion(channel, version);
        depart(actor, channel, actor, successor, Action.CHANNEL_MEMBER_LEFT, UUID.randomUUID());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void removeMember(AccessSession session, BigInteger channelId, BigInteger version, BigInteger member) {
        var actor = actor(session);
        lockUsers(actor, member);
        requireRole(session, Role.STUDENT);
        lockChannels(true, channelId);
        var channel = channel(channelId);
        if (!actor.equals(channel.ownerId()) || actor.equals(member)) throw denied();
        requireVersion(channel, version);
        var change = UUID.randomUUID();
        depart(actor, channel, member, null, Action.CHANNEL_MEMBER_REMOVED, change);
        notices.enqueue(change, new Notice(Kind.CHANNEL_MEMBER_REMOVED, member, channelId));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void removeOwner(AccessSession session, BigInteger channelId, BigInteger expectedOwner,
                            BigInteger expectedVersion, BigInteger successor) {
        var actor = actor(session);
        users.lockGuard();
        lockUsers(actor, expectedOwner, successor);
        admins.requireForMutation(session);
        lockChannels(true, channelId);
        var channel = channel(channelId);
        requireVersion(channel, expectedVersion);
        if (expectedOwner == null || !expectedOwner.equals(channel.ownerId())) throw new Rejected(Failure.STALE_CHANNEL);
        var change = UUID.randomUUID();
        depart(actor, channel, expectedOwner, successor, Action.CHANNEL_OWNER_REMOVED, change);
        notices.enqueue(change, new Notice(Kind.CHANNEL_OWNER_REMOVED, expectedOwner, channelId));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void rename(AccessSession session, BigInteger channelId, BigInteger version, String name) {
        var actor = actor(session);
        users.lockGuard();
        lockUsers(actor);
        admins.requireForMutation(session);
        lockChannels(true, channelId);
        var channel = channel(channelId);
        requireVersion(channel, version);
        var value = ChannelName.parse(name);
        if (channel.name().equals(value.display())) return;
        try {
            store.rename(channelId, value.display(), value.normalized());
        } catch (DuplicateKeyException duplicate) {
            throw new Rejected(Failure.DUPLICATE_CHANNEL_NAME);
        }
        audit.record(actor, Action.CHANNEL_RENAMED, channelId, UUID.randomUUID());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public DeletionPreview deletionPreview(AccessSession session, BigInteger channelId) {
        if (currentRole(session, false) != Role.ADMIN) throw denied();
        var channel = channel(channelId);
        return new DeletionPreview(channel.version(), channel.memberCount(), files.inspect(channelId),
                store.pendingReferences(channelId).size());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(AccessSession session, BigInteger channelId, BigInteger version, int expectedPending) {
        var actor = actor(session);
        users.lockGuard();
        var candidates = store.pendingReferences(channelId);
        var affected = candidates.stream().map(Request::requesterId).collect(Collectors.toSet());
        lockUsers(Stream.concat(Stream.of(actor), affected.stream()).toArray(BigInteger[]::new));
        admins.requireForMutation(session);
        lockChannels(true, channelId);
        var channel = channel(channelId);
        requireVersion(channel, version);
        if (channel.memberCount() != 0) throw new Rejected(Failure.CHANNEL_NOT_EMPTY);
        var pending = store.pendingReferences(channelId);
        if (pending.size() != expectedPending || pending.stream().anyMatch(r -> !affected.contains(r.requesterId()))) {
            throw new Rejected(Failure.STALE_CHANNEL);
        }
        if (files.lockAndCheckReferences(channelId)) throw new Rejected(Failure.CHANNEL_HAS_FILE_REFERENCES);
        for (var request : pending) {
            if (!store.resolve(request.id(), actor, "CANCELLED")) throw new Rejected(Failure.STALE_CHANNEL);
            var change = UUID.randomUUID();
            audit.record(actor, Action.MEMBERSHIP_REQUEST_CANCELLED, request.id(), change);
            notices.enqueue(change, new Notice(Kind.MEMBERSHIP_REQUEST_CANCELLED, request.requesterId(), request.id()));
        }
        store.delete(channelId);
        audit.record(actor, Action.CHANNEL_DELETED, channelId, UUID.randomUUID());
    }

    private void admit(BigInteger actor, Request request, Channel target, UUID change) {
        var requester = request.requesterId();
        if (!eligibleStudent(requester)) throw new Rejected(Failure.REQUESTER_INELIGIBLE);
        if (target.memberCount() >= CAPACITY) throw new Rejected(Failure.CHANNEL_FULL);
        var membership = store.membership(requester).orElse(null);
        if (request.sourceId() == null) {
            if (!"JOIN".equals(request.type()) || membership != null) throw new Rejected(Failure.SOURCE_MEMBERSHIP_CHANGED);
        } else {
            if (!"SWITCH".equals(request.type()) || membership == null || !membership.channelId().equals(request.sourceId())
                    || membership.joinedAt().isAfter(request.requestedAt())) {
                throw new Rejected(Failure.SOURCE_MEMBERSHIP_CHANGED);
            }
            var source = channel(request.sourceId());
            var successor = request.successorId();
            if (successor != null && store.membership(successor)
                    .filter(m -> m.joinedAt().isAfter(request.requestedAt())).isPresent()) {
                throw new Rejected(Failure.INVALID_SUCCESSOR);
            }
            depart(actor, source, requester, successor, Action.CHANNEL_MEMBER_LEFT, change);
        }
        boolean assignsOwner = target.memberCount() == 0;
        store.join(target.id(), requester);
        if (assignsOwner) store.updateOwnerAndVersion(target.id(), requester);
        else store.advanceVersion(target.id());
        audit.recordChannelMembershipChange(actor, Action.CHANNEL_MEMBER_ADMITTED, target.id(), requester,
                assignsOwner ? requester : null, change);
    }

    private void depart(BigInteger actor, Channel channel, BigInteger member, BigInteger successor,
                        Action action, UUID change) {
        Membership membership = store.membership(member).orElseThrow(() -> new Rejected(Failure.MEMBERSHIP_REQUIRED));
        if (!channel.id().equals(membership.channelId())) throw new Rejected(Failure.MEMBERSHIP_REQUIRED);
        validateSuccessor(channel, member, successor);
        if (member.equals(channel.ownerId())) store.updateOwnerAndVersion(channel.id(), successor);
        else store.advanceVersion(channel.id());
        store.leave(channel.id(), member);
        audit.recordChannelMembershipChange(actor, action, channel.id(), member, successor, change);
        if (successor != null) notices.enqueue(change, new Notice(Kind.CHANNEL_OWNER_ASSIGNED, successor, channel.id()));
    }

    private void validateSuccessor(Channel channel, BigInteger member, BigInteger successor) {
        if (member.equals(channel.ownerId()) && channel.memberCount() > 1) {
            if (successor == null) throw new Rejected(Failure.SUCCESSOR_REQUIRED);
            if (member.equals(successor) || !eligibleStudent(successor)
                    || store.membership(successor).filter(m -> channel.id().equals(m.channelId())).isEmpty()) {
                throw new Rejected(Failure.INVALID_SUCCESSOR);
            }
        } else if (successor != null) {
            throw new Rejected(Failure.INVALID_SUCCESSOR);
        }
    }

    private Detail detail(Channel c, BigInteger actor, Role role) {
        boolean member = store.membership(actor).filter(m -> c.id().equals(m.channelId())).isPresent();
        boolean rosterVisible = member || role == Role.ADMIN;
        var pending = store.pendingRequest(actor, c.id());
        return new Detail(c.id(), c.name(), c.memberCount(), rosterVisible ? c.ownerId() : null,
                c.version(), member, role == Role.STUDENT && c.memberCount() == 0,
                pending.map(Request::id).orElse(null), rosterVisible ? store.roster(c.id()) : List.of());
    }

    private Role currentRole(AccessSession session, boolean lock) {
        var actor = actor(session);
        try {
            return (lock ? authentication.lockAccessRole(actor, session.sessionId())
                    : authentication.accessRole(actor, session.sessionId())).orElseThrow(ChannelService::denied);
        } catch (DisabledAccountException disabled) {
            throw denied();
        }
    }

    private boolean eligibleStudent(BigInteger user) {
        return users.lockUser(user).filter(role -> Role.STUDENT.name().equals(role.role())).isPresent()
                && users.eligible(user, Role.STUDENT);
    }

    private void requireRole(AccessSession session, Role role) {
        if (currentRole(session, true) != role) throw denied();
    }

    private static void requireReviewRole(ReviewScope scope, Role role) {
        if ((scope != ReviewScope.ADMIN_EMPTY || role != Role.ADMIN) && (scope != ReviewScope.OWNER || role != Role.STUDENT)) {
            throw denied();
        }
    }

    private static void requireApprover(ReviewScope scope, Role role, BigInteger actor, Channel channel) {
        requireReviewRole(scope, role);
        if (scope == ReviewScope.ADMIN_EMPTY ? channel.memberCount() != 0 : !actor.equals(channel.ownerId())) throw denied();
    }

    private Channel channel(BigInteger id) {
        var c = store.channel(id).orElseThrow(() -> new Rejected(Failure.CHANNEL_NOT_FOUND));
        if ((c.memberCount() == 0) != (c.ownerId() == null) || c.memberCount() > CAPACITY) {
            throw new IllegalStateException("Channel membership and ownership are inconsistent");
        }
        return c;
    }

    private Request request(BigInteger id) {
        return store.request(id).orElseThrow(() -> new Rejected(Failure.REQUEST_NOT_FOUND));
    }

    private void lockUsers(BigInteger... ids) {
        // Same exclusive PK ordering as Administration, before session/device or channel locks.
        Arrays.stream(ids).filter(Objects::nonNull).distinct().sorted().forEach(users::lockUser);
    }

    private void lockChannels(boolean exclusive, BigInteger... ids) {
        for (var id : Arrays.stream(ids).filter(Objects::nonNull).distinct().sorted().toList()) {
            if (!store.lockChannel(id, exclusive)) throw new Rejected(Failure.CHANNEL_NOT_FOUND);
        }
    }

    private static ReviewScope reviewScope(Role role) {
        return role == Role.ADMIN ? ReviewScope.ADMIN_EMPTY : ReviewScope.OWNER;
    }

    private static void requireVersion(Channel channel, BigInteger expected) {
        if (!channel.version().equals(expected)) throw new Rejected(Failure.STALE_CHANNEL);
    }

    private static BigInteger actor(AccessSession session) {
        if (session == null) throw denied();
        return session.userId();
    }

    private static AccessDeniedException denied() {
        return new AccessDeniedException("Current channel access is required");
    }

    private static void requirePage(BigInteger cursor, int limit) {
        if (cursor == null || cursor.signum() < 0 || cursor.bitLength() > Long.SIZE || limit < 1 || limit > 100) {
            throw new IllegalArgumentException("Invalid channel page bounds");
        }
    }

    private static String searchPrefix(String search) {
        var prefix = search == null ? "" : ChannelName.strip(search).toLowerCase(Locale.ROOT);
        if (prefix.codePointCount(0, prefix.length()) > 120) throw new Rejected(Failure.INVALID_CHANNEL_NAME);
        return prefix;
    }

    private static <T> Page<T> page(List<T> rows, int limit, Function<T, BigInteger> id) {
        var items = rows.stream().limit(limit).toList();
        return new Page<>(items, rows.size() > limit ? id.apply(items.getLast()) : null);
    }

    private record ChannelName(String display, String normalized) {
        static ChannelName parse(String input) {
            if (input == null) throw new Rejected(Failure.INVALID_CHANNEL_NAME);
            var name = strip(input);
            var normalized = name.toLowerCase(Locale.ROOT);
            if (name.isEmpty() || name.codePointCount(0, name.length()) > 120
                    || normalized.codePointCount(0, normalized.length()) > 120
                    || name.codePoints().anyMatch(c -> Character.isISOControl(c) || (c >= 0xD800 && c <= 0xDFFF))) {
                throw new Rejected(Failure.INVALID_CHANNEL_NAME);
            }
            return new ChannelName(name, normalized);
        }

        static String strip(String value) {
            int start = 0;
            int end = value.length();
            while (start < end && isSpace(value.codePointAt(start))) start += Character.charCount(value.codePointAt(start));
            while (start < end && isSpace(value.codePointBefore(end))) end -= Character.charCount(value.codePointBefore(end));
            return value.substring(start, end);
        }

        private static boolean isSpace(int codePoint) {
            return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint);
        }
    }
}
