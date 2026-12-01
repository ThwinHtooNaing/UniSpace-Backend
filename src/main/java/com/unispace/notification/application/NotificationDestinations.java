package com.unispace.notification.application;

import com.unispace.administration.application.RoleRequestService;
import com.unispace.administration.persistence.RoleRequestStore;
import com.unispace.channel.application.ChannelService;
import com.unispace.channel.application.ChannelService.ReviewScope;
import com.unispace.channel.persistence.ChannelStore;
import com.unispace.filemanagement.application.FileService;
import com.unispace.identity.application.AuthenticationStateService;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.identity.application.AuthenticationStateService.DisabledAccountException;
import com.unispace.notification.application.NotificationOutbox.Kind;
import com.unispace.notification.persistence.NotificationStore;
import com.unispace.uploads.persistence.UploadStore;
import java.math.BigInteger;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class NotificationDestinations {
    public record Destination(String type, String id, String channelId) {}
    private final NotificationStore inbox;
    private final AuthenticationStateService auth;
    private final ChannelService channels;
    private final ChannelStore channelStore;
    private final RoleRequestService roles;
    private final RoleRequestStore roleStore;
    private final ObjectProvider<FileService> files;
    private final ObjectProvider<UploadStore> uploads;
    private final TransactionTemplate transaction;

    public NotificationDestinations(NotificationStore inbox, AuthenticationStateService auth, ChannelService channels,
            ChannelStore channelStore, RoleRequestService roles, RoleRequestStore roleStore,
            ObjectProvider<FileService> files, ObjectProvider<UploadStore> uploads, PlatformTransactionManager manager) {
        this.inbox = inbox;
        this.auth = auth;
        this.channels = channels;
        this.channelStore = channelStore;
        this.roles = roles;
        this.roleStore = roleStore;
        this.files = files;
        this.uploads = uploads;
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setReadOnly(true);
    }

    public Optional<Destination> resolve(AccessSession session, String reference) {
        try {
            if (session == null || auth.accessRole(session.userId(), session.sessionId()).isEmpty()) return Optional.empty();
            var item = transaction.execute(status -> reference.length() == 36
                    ? inbox.find(session.userId(), UUID.fromString(reference)) : inbox.find(session.userId(), unsignedId(reference)));
            return item.map(value -> destination(session, value));
        } catch (IllegalArgumentException | AccessDeniedException | DisabledAccountException | ChannelService.Rejected
                 | RoleRequestService.Rejected | FileService.Rejected inaccessible) {
            return Optional.empty();
        }
    }

    private Destination destination(AccessSession session, NotificationStore.Item item) {
        var kind = Kind.valueOf(item.type());
        if (!kind.targetType().equals(item.targetType())) return null;
        BigInteger target = unsignedId(item.targetId());
        String id = target.toString();
        return switch (kind) {
            case CHANNEL_MEMBERSHIP_REQUESTED, EMPTY_CHANNEL_REQUESTED -> {
                boolean empty = kind == Kind.EMPTY_CHANNEL_REQUESTED;
                var request = channels.review(session, empty ? ReviewScope.ADMIN_EMPTY : ReviewScope.OWNER, target);
                yield new Destination(empty ? "EMPTY_CHANNEL_REQUEST_REVIEW" : "CHANNEL_REQUEST_REVIEW", id,
                        request.targetId().toString());
            }
            case MEMBERSHIP_REQUEST_DECIDED, MEMBERSHIP_REQUEST_CANCELLED, CHANNEL_SWITCH_APPROVED ->
                    channelStore.request(target).filter(request -> session.userId().equals(request.requesterId()))
                            .map(request -> new Destination("OWN_MEMBERSHIP_REQUEST", id, null)).orElse(null);
            case ROLE_REQUEST_SUBMITTED -> roles.review(session, target).filter(review -> "PENDING".equals(review.status()))
                    .map(review -> new Destination("ROLE_REQUEST_REVIEW", id, null)).orElse(null);
            case ROLE_REQUEST_DECIDED -> roleStore.find(target).filter(review -> session.userId().equals(review.requesterId()))
                    .map(review -> new Destination("OWN_ROLE_REQUEST", id, null)).orElse(null);
            case ROLE_CHANGED -> session.userId().equals(target) ? new Destination("PROFILE", id, null) : null;
            case CHANNEL_MEMBER_REMOVED, CHANNEL_OWNER_REMOVED, CHANNEL_OWNER_ASSIGNED -> {
                channels.detail(session, target);
                yield new Destination("CHANNEL", id, null);
            }
            case UPLOAD_FAILED -> {
                var store = uploads.getIfAvailable();
                yield store != null && store.find(target).filter(upload -> session.userId().equals(upload.userId())).isPresent()
                        ? new Destination("UPLOAD", id, null) : null;
            }
            case UPLOAD_COMPLETED, FILE_RENAMED, FILE_MOVED, FILE_RESTORED -> {
                var library = files.getIfAvailable();
                yield library == null ? null : new Destination("FILE", id, library.metadata(session, target).channelId());
            }
            case FILE_TRASHED, FILE_DELETION_CONFIRMED -> null;
        };
    }

    private static BigInteger unsignedId(String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,19}")) throw new IllegalArgumentException();
        BigInteger id = new BigInteger(value);
        if (id.bitLength() > Long.SIZE) throw new IllegalArgumentException();
        return id;
    }
}
