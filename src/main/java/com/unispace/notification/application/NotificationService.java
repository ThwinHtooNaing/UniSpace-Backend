package com.unispace.notification.application;

import com.unispace.identity.application.AuthenticationStateService;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.notification.persistence.NotificationStore;
import com.unispace.notification.persistence.NotificationStore.Item;
import com.unispace.notification.persistence.NotificationStore.Preference;
import java.math.BigInteger;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
public class NotificationService {
    public enum Category { CHANNEL_REQUESTS, ROLE_UPDATES, FILE_ACTIVITIES, GENERAL_ANNOUNCEMENTS }
    public record Page(List<Item> items, BigInteger nextCursor) {}
    public record MarkAll(int updatedCount, long unreadCount) {}

    public static final class NotFound extends RuntimeException {}

    private final AuthenticationStateService authentication;
    private final NotificationStore store;

    public NotificationService(AuthenticationStateService authentication, NotificationStore store) {
        this.authentication = authentication;
        this.store = store;
    }

    public Page list(AccessSession session, BigInteger cursor, int limit) {
        var user = authorize(session, false);
        if (cursor.signum() < 0 || cursor.bitLength() > Long.SIZE || limit < 1 || limit > 100) {
            throw new IllegalArgumentException("Invalid notification page bounds");
        }
        var items = store.list(user, cursor, limit + 1);
        if (items.size() <= limit) return new Page(items, null);
        return new Page(List.copyOf(items.subList(0, limit)), items.get(limit - 1).id());
    }

    public long unread(AccessSession session) {
        return store.unread(authorize(session, false));
    }

    public LocalDateTime markRead(AccessSession session, BigInteger id) {
        return store.markRead(authorize(session, true), id).orElseThrow(NotFound::new);
    }

    public MarkAll markAllRead(AccessSession session) {
        var user = authorize(session, true);
        return new MarkAll(store.markAllRead(user), store.unread(user));
    }

    public void delete(AccessSession session, BigInteger id) {
        if (!store.delete(authorize(session, true), id)) throw new NotFound();
    }

    public List<Preference> preferences(AccessSession session) {
        var configured = store.preferences(authorize(session, false)).stream()
                .collect(Collectors.toMap(Preference::category, Preference::pushEnabled));
        return Arrays.stream(Category.values())
                .map(category -> new Preference(category.name(), configured.get(category.name()))).toList();
    }

    public Preference setPreference(AccessSession session, Category category, boolean enabled) {
        store.setPreference(authorize(session, true), category.name(), enabled);
        return new Preference(category.name(), enabled);
    }

    private BigInteger authorize(AccessSession session, boolean write) {
        if (session == null) throw new AccessDeniedException("Current access required");
        var user = session.userId();
        // The recipient row comes before device/session and inbox rows, and also serializes inbox inserts.
        if ((write && !store.lockRecipient(user)) || authentication.lockAccessRole(user, session.sessionId()).isEmpty()) {
            throw new AccessDeniedException("Current access required");
        }
        return user;
    }
}
