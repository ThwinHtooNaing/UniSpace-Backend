package com.unispace.notification.api;

import com.unispace.administration.api.AdministrationHttp.InvalidRequest;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.identity.application.AuthenticationStateService.DisabledAccountException;
import com.unispace.notification.application.NotificationOutbox.Kind;
import com.unispace.notification.application.NotificationDestinations;
import com.unispace.notification.application.NotificationService;
import com.unispace.notification.application.NotificationService.Category;
import com.unispace.notification.application.NotificationService.MarkAll;
import com.unispace.notification.persistence.NotificationStore.Item;
import com.unispace.notification.persistence.NotificationStore.Preference;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.TransactionException;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static com.unispace.administration.api.AdministrationHttp.pageBounds;
import static com.unispace.administration.api.AdministrationHttp.parseId;
import static com.unispace.administration.api.AdministrationHttp.problem;
import static com.unispace.administration.api.AdministrationHttp.readJsonObject;
import static com.unispace.administration.api.AdministrationHttp.requireParameters;

@RestController
@RequestMapping("/api/v1/me")
public class NotificationsController {
    private final NotificationService notifications;
    private final NotificationDestinations destinations;

    public NotificationsController(NotificationService notifications, NotificationDestinations destinations) {
        this.notifications = notifications;
        this.destinations = destinations;
    }

    record Destination(String type, String id) {}
    record Notification(String notificationId, String category, String eventType, String createdAt, boolean read,
                        String readAt, Destination destination) {}
    record Page(List<Notification> items, String nextCursor) {}
    record Badge(long unreadCount) {}
    record ReadState(String notificationId, boolean read, String readAt) {}
    record Preferences(List<Preference> items) {}

    @GetMapping("/notifications")
    ResponseEntity<Page> list(@AuthenticationPrincipal AccessSession session,
                              @RequestParam MultiValueMap<String, String> query) {
        var bounds = pageBounds(query);
        var page = notifications.list(session, bounds.afterId(), bounds.limit());
        return ok(new Page(page.items().stream().map(NotificationsController::wire).toList(),
                page.nextCursor() == null ? null : page.nextCursor().toString()));
    }

    @GetMapping("/notifications/unread-count")
    ResponseEntity<Badge> unread(@AuthenticationPrincipal AccessSession session,
                                 @RequestParam MultiValueMap<String, String> query) {
        requireParameters(query, Set.of());
        return ok(new Badge(notifications.unread(session)));
    }

    @GetMapping("/notifications/{notificationId}/destination")
    ResponseEntity<NotificationDestinations.Destination> resolve(@AuthenticationPrincipal AccessSession session,
            @PathVariable String notificationId, @RequestParam MultiValueMap<String, String> query) {
        requireParameters(query, Set.of());
        return ok(destinations.resolve(session, notificationId).orElseThrow(NotificationService.NotFound::new));
    }

    @PatchMapping(path = "/notifications/{notificationId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ReadState> markRead(@AuthenticationPrincipal AccessSession session,
                                       @PathVariable String notificationId, HttpServletRequest request) {
        var id = parseId(notificationId);
        if (!booleanField(request, "read")) throw new InvalidRequest();
        return ok(new ReadState(id.toString(), true, utc(notifications.markRead(session, id))));
    }

    @PostMapping("/notifications/mark-all-read")
    ResponseEntity<MarkAll> markAllRead(@AuthenticationPrincipal AccessSession session,
                                       @RequestParam MultiValueMap<String, String> query) {
        requireParameters(query, Set.of());
        return ok(notifications.markAllRead(session));
    }

    @DeleteMapping("/notifications/{notificationId}")
    ResponseEntity<Void> delete(@AuthenticationPrincipal AccessSession session, @PathVariable String notificationId,
                                @RequestParam MultiValueMap<String, String> query) {
        requireParameters(query, Set.of());
        notifications.delete(session, parseId(notificationId));
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @GetMapping("/notification-preferences")
    ResponseEntity<Preferences> preferences(@AuthenticationPrincipal AccessSession session,
                                            @RequestParam MultiValueMap<String, String> query) {
        requireParameters(query, Set.of());
        return ok(new Preferences(notifications.preferences(session)));
    }

    @PutMapping(path = "/notification-preferences/{category}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Preference> setPreference(@AuthenticationPrincipal AccessSession session,
                                             @PathVariable String category, HttpServletRequest request) {
        Category parsed;
        try {
            parsed = Category.valueOf(category);
        } catch (IllegalArgumentException invalid) {
            throw new InvalidRequest();
        }
        return ok(notifications.setPreference(session, parsed, booleanField(request, "pushEnabled")));
    }

    private static boolean booleanField(HttpServletRequest request, String field) {
        var value = readJsonObject(request, Set.of(field)).get(field);
        if (!value.isBoolean()) throw new InvalidRequest();
        return value.asBoolean();
    }

    private static Notification wire(Item item) {
        String category = "UPLOAD_UPDATES".equals(item.category()) ? Category.FILE_ACTIVITIES.name() : item.category();
        return new Notification(item.id().toString(), category, item.type(), utc(item.createdAt()),
                item.readAt() != null, utc(item.readAt()), destination(item));
    }

    private static Destination destination(Item item) {
        try {
            var kind = Kind.valueOf(item.type());
            if (!kind.targetType().equals(item.targetType())) return null;
            return new Destination(kind.targetType(), parseId(item.targetId()).toString());
        } catch (InvalidRequest | IllegalArgumentException invalid) {
            return null;
        }
    }

    private static String utc(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC).toString();
    }

    private static <T> ResponseEntity<T> ok(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    @ExceptionHandler(InvalidRequest.class)
    ResponseEntity<Map<String, Object>> invalid() {
        return problem(HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
    }

    @ExceptionHandler(NotificationService.NotFound.class)
    ResponseEntity<Map<String, Object>> notFound() {
        return problem(HttpStatus.NOT_FOUND, "NOTIFICATION_NOT_FOUND");
    }

    @ExceptionHandler({AccessDeniedException.class, DisabledAccountException.class})
    ResponseEntity<Map<String, Object>> denied() {
        return problem(HttpStatus.FORBIDDEN, "ACCESS_DENIED");
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<Map<String, Object>> unavailable() {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "NOTIFICATIONS_UNAVAILABLE");
    }
}
