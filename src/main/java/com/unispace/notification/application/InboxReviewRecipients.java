package com.unispace.notification.application;

import com.unispace.administration.persistence.RoleAssignmentStore;
import com.unispace.administration.persistence.RoleRequestStore;
import com.unispace.channel.persistence.ChannelStore;
import com.unispace.identity.application.AuthenticationStateService.Role;
import com.unispace.notification.application.NotificationOutbox.Kind;
import com.unispace.notification.application.NotificationOutbox.Notice;
import java.math.BigInteger;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

@Service
public class InboxReviewRecipients {
    private final ChannelStore channels;
    private final RoleAssignmentStore roles;
    private final RoleRequestStore roleRequests;

    public InboxReviewRecipients(ChannelStore channels, RoleAssignmentStore roles, RoleRequestStore roleRequests) {
        this.channels = channels;
        this.roles = roles;
        this.roleRequests = roleRequests;
    }

    public static boolean requiresResolution(Kind kind) {
        return kind == Kind.ROLE_REQUEST_SUBMITTED || kind == Kind.EMPTY_CHANNEL_REQUESTED
                || kind == Kind.CHANNEL_MEMBERSHIP_REQUESTED;
    }

    /** Resolve while holding the administration guard and following the users-before-channels lock order. */
    public List<Notice> current(Notice notice) {
        var id = notice.targetId();
        if (notice.kind() == Kind.ROLE_REQUEST_SUBMITTED) {
            var request = roleRequests.find(id).orElse(null);
            if (request == null || !"PENDING".equals(request.status())) return List.of();
            var admins = roles.functioningAdmins();
            lockUsers(request.requesterId(), admins);
            if (roleRequests.find(id).filter(current -> "PENDING".equals(current.status())).isEmpty()) return List.of();
            return adminNotices(Kind.ROLE_REQUEST_SUBMITTED, id, admins, roles.functioningAdmins());
        }
        var request = channels.request(id).orElse(null);
        if (request == null || !"PENDING".equals(request.status())) return List.of();
        var channel = channels.channel(request.targetId()).orElse(null);
        if (channel == null) return List.of();
        var owner = channel.ownerId();
        var candidates = owner == null ? channels.activeAdmins() : List.of(owner);
        lockUsers(request.requesterId(), candidates);
        if (!channels.lockChannel(channel.id(), false)
                || channels.request(id).filter(current -> "PENDING".equals(current.status())).isEmpty()) return List.of();
        var current = channels.channel(channel.id()).orElseThrow();
        if (!Objects.equals(owner, current.ownerId())) {
            // A transfer won before the channel lock. Retry from the beginning with the new recipient lock order.
            throw new IllegalStateException("Channel review authority changed during delivery");
        }
        if (owner == null) {
            return adminNotices(Kind.EMPTY_CHANNEL_REQUESTED, id, candidates, channels.activeAdmins());
        }
        if (!roles.eligible(owner, Role.STUDENT)) throw new IllegalStateException("Channel owner is unavailable");
        return List.of(new Notice(Kind.CHANNEL_MEMBERSHIP_REQUESTED, owner, id));
    }

    private void lockUsers(BigInteger requester, List<BigInteger> candidates) {
        Stream.concat(Stream.of(requester), candidates.stream()).distinct().sorted().forEach(roles::lockUser);
    }

    private static List<Notice> adminNotices(Kind kind, BigInteger target, List<BigInteger> locked,
                                            List<BigInteger> eligible) {
        if (eligible.isEmpty() || !locked.containsAll(eligible)) {
            throw new IllegalStateException("Eligible Admins are unavailable or changed during delivery");
        }
        return eligible.stream().map(recipient -> new Notice(kind, recipient, target)).toList();
    }
}
