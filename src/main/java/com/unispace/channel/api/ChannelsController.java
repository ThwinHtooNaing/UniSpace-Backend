package com.unispace.channel.api;

import com.unispace.administration.api.AdministrationHttp.InvalidRequest;
import com.unispace.channel.application.ChannelService;
import com.unispace.channel.application.ChannelService.Page;
import com.unispace.channel.application.ChannelService.RequestType;
import com.unispace.channel.persistence.ChannelStore.Member;
import com.unispace.channel.persistence.ChannelStore.Request;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.notification.application.NotificationOutbox.ConflictingChangeException;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigInteger;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.TransactionException;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import static com.unispace.administration.api.AdministrationHttp.pageBounds;
import static com.unispace.administration.api.AdministrationHttp.parseId;
import static com.unispace.administration.api.AdministrationHttp.parseVersion;
import static com.unispace.administration.api.AdministrationHttp.problem;
import static com.unispace.administration.api.AdministrationHttp.readJson;
import static com.unispace.administration.api.AdministrationHttp.readJsonObject;
import static com.unispace.administration.api.AdministrationHttp.requireParameters;
import static com.unispace.administration.api.AdministrationHttp.searchPageBounds;

@RestController
@RequestMapping("/api/v1")
public class ChannelsController {
    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;
    private static final Set<String> SUCCESSOR = Set.of("successorUserId");
    private final ChannelService channels;

    public ChannelsController(ChannelService channels) {
        this.channels = channels;
    }

    record Count(int memberCount, int capacity, String displayCount) {
        Count(int members) {
            this(members, ChannelService.CAPACITY, members + "/" + ChannelService.CAPACITY);
        }
    }

    record Preview(String channelId, String name, Count membership) {}
    record Detail(String channelId, String name, Count membership, String ownerUserId, String version,
                  boolean member, boolean mayBecomeOwner, String pendingRequestId) {}
    record RosterMember(String userId, String firstName, String lastName) {}
    record Roster(String channelId, String ownerUserId, String version, List<RosterMember> members) {}
    record RequestDetails(String requestId, String requesterUserId, String requesterFirstName, String requesterLastName,
                          String sourceChannelId, String targetChannelId, String targetName, Count targetMembership,
                          String type, String status, String requestedAt, String decidedAt, String successorUserId) {}
    record AdminChannel(String channelId, String name, Count membership, String ownerUserId, String version,
                        long activeFiles, long trashedFiles, long otherFileReferences, int pendingRequests) {}
    record WirePage<T>(List<T> items, String nextCursor) {}

    @PostMapping(path = "/channels", consumes = JSON)
    ResponseEntity<Detail> create(@AuthenticationPrincipal AccessSession session, HttpServletRequest request) {
        var body = readJson(request, Set.of("name"));
        return response(HttpStatus.CREATED, detail(channels.create(session, body.get("name").asString())));
    }

    @GetMapping("/channels")
    ResponseEntity<WirePage<Preview>> discover(@AuthenticationPrincipal AccessSession session,
                                                @RequestParam MultiValueMap<String, String> query) {
        var page = searchPageBounds(query);
        return response(HttpStatus.OK, page(channels.discover(session, query.getFirst("q"), page.afterId(), page.limit()),
                c -> new Preview(id(c.id()), c.name(), new Count(c.memberCount()))));
    }

    @GetMapping("/channels/{channelId}")
    ResponseEntity<Detail> channel(@AuthenticationPrincipal AccessSession session, @PathVariable String channelId) {
        return response(HttpStatus.OK, detail(channels.detail(session, parseId(channelId))));
    }

    @GetMapping("/channels/{channelId}/members")
    ResponseEntity<Roster> members(@AuthenticationPrincipal AccessSession session, @PathVariable String channelId) {
        var roster = channels.members(session, parseId(channelId));
        return response(HttpStatus.OK, new Roster(id(roster.channelId()), id(roster.ownerId()), id(roster.version()),
                roster.members().stream().map(ChannelsController::member).toList()));
    }

    @PostMapping(path = "/channels/{channelId}/membership-requests", consumes = JSON)
    ResponseEntity<RequestDetails> submit(@AuthenticationPrincipal AccessSession session, @PathVariable String channelId,
                                          HttpServletRequest request) {
        var body = readJsonObject(request, Set.of("type"), Set.of("acknowledgedEmpty", "successorUserId"));
        var type = switch (text(body, "type")) {
            case "JOIN" -> RequestType.JOIN;
            case "SWITCH" -> RequestType.SWITCH;
            default -> throw new InvalidRequest();
        };
        var acknowledgement = body.get("acknowledgedEmpty");
        if (acknowledgement != null && !acknowledgement.isBoolean()) throw new InvalidRequest();
        var result = channels.submit(session, parseId(channelId), type,
                acknowledgement != null && acknowledgement.asBoolean(), successor(body));
        return response(result.created() ? HttpStatus.CREATED : HttpStatus.OK, request(result.request(), true));
    }

    @GetMapping("/me/membership-requests")
    ResponseEntity<WirePage<RequestDetails>> history(@AuthenticationPrincipal AccessSession session,
                                                      @RequestParam MultiValueMap<String, String> query) {
        var page = pageBounds(query);
        return response(HttpStatus.OK, page(channels.myRequests(session, page.afterId(), page.limit()),
                r -> request(r, true)));
    }

    @DeleteMapping("/me/membership-requests/{requestId}")
    ResponseEntity<Void> cancel(@AuthenticationPrincipal AccessSession session, @PathVariable String requestId) {
        channels.cancel(session, parseId(requestId));
        return noContent();
    }

    @GetMapping("/channels/{channelId}/membership-requests")
    ResponseEntity<WirePage<RequestDetails>> queue(@AuthenticationPrincipal AccessSession session,
                                                   @PathVariable String channelId,
                                                   @RequestParam MultiValueMap<String, String> query) {
        var page = pageBounds(query);
        return response(HttpStatus.OK, page(channels.queue(session, parseId(channelId), page.afterId(), page.limit()),
                r -> request(r, false)));
    }

    @PostMapping(path = "/channels/{channelId}/membership-requests/{requestId}/decision", consumes = JSON)
    ResponseEntity<RequestDetails> decide(@AuthenticationPrincipal AccessSession session, @PathVariable String channelId,
                                          @PathVariable String requestId, HttpServletRequest request) {
        var body = readJson(request, Set.of("decision"));
        boolean approve = switch (body.get("decision").asString()) {
            case "APPROVE" -> true;
            case "REJECT" -> false;
            default -> throw new InvalidRequest();
        };
        return response(HttpStatus.OK, request(channels.decide(session, parseId(channelId), parseId(requestId), approve),
                false));
    }

    @PostMapping(path = "/me/channel-membership/leave", consumes = JSON)
    ResponseEntity<Void> leave(@AuthenticationPrincipal AccessSession session, HttpServletRequest request) {
        var body = readJsonObject(request, Set.of("channelId", "expectedVersion"), SUCCESSOR);
        channels.leave(session, parseId(text(body, "channelId")), parseVersion(text(body, "expectedVersion")), successor(body));
        return noContent();
    }

    @PostMapping(path = "/channels/{channelId}/members/{userId}/removal", consumes = JSON)
    ResponseEntity<Void> removeMember(@AuthenticationPrincipal AccessSession session, @PathVariable String channelId,
                                      @PathVariable String userId, HttpServletRequest request) {
        var body = readJson(request, Set.of("expectedVersion"));
        channels.removeMember(session, parseId(channelId), parseVersion(body.get("expectedVersion").asString()), parseId(userId));
        return noContent();
    }

    @GetMapping("/admin/channels")
    ResponseEntity<WirePage<AdminChannel>> manage(@AuthenticationPrincipal AccessSession session,
                                                  @RequestParam MultiValueMap<String, String> query) {
        var page = searchPageBounds(query);
        return response(HttpStatus.OK, page(channels.manage(session, query.getFirst("q"), page.afterId(), page.limit()),
                ChannelsController::managed));
    }

    @PatchMapping(path = "/admin/channels/{channelId}", consumes = JSON)
    ResponseEntity<Void> rename(@AuthenticationPrincipal AccessSession session, @PathVariable String channelId,
                                HttpServletRequest request) {
        var body = readJson(request, Set.of("name", "expectedVersion"));
        channels.rename(session, parseId(channelId), parseVersion(body.get("expectedVersion").asString()),
                body.get("name").asString());
        return noContent();
    }

    @DeleteMapping("/admin/channels/{channelId}")
    ResponseEntity<Void> delete(@AuthenticationPrincipal AccessSession session, @PathVariable String channelId,
                                @RequestParam MultiValueMap<String, String> query) {
        requireParameters(query, Set.of("expectedVersion", "expectedPendingRequests"));
        var count = parseVersion(query.getFirst("expectedPendingRequests"));
        if (count.bitLength() > 31) throw new InvalidRequest();
        channels.delete(session, parseId(channelId), parseVersion(query.getFirst("expectedVersion")), count.intValueExact());
        return noContent();
    }

    @PostMapping(path = "/admin/channels/{channelId}/owner-removal", consumes = JSON)
    ResponseEntity<Void> removeOwner(@AuthenticationPrincipal AccessSession session, @PathVariable String channelId,
                                     HttpServletRequest request) {
        var body = readJsonObject(request, Set.of("expectedOwnerUserId", "expectedVersion"), SUCCESSOR);
        channels.removeOwner(session, parseId(channelId), parseId(text(body, "expectedOwnerUserId")),
                parseVersion(text(body, "expectedVersion")), successor(body));
        return noContent();
    }

    @ExceptionHandler(InvalidRequest.class)
    ResponseEntity<Map<String, Object>> invalid() {
        return problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED");
    }

    @ExceptionHandler(ChannelService.Rejected.class)
    ResponseEntity<Map<String, Object>> rejected(ChannelService.Rejected rejection) {
        var status = switch (rejection.failure()) {
            case CHANNEL_NOT_FOUND, REQUEST_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case INVALID_CHANNEL_NAME -> HttpStatus.BAD_REQUEST;
            default -> HttpStatus.CONFLICT;
        };
        return problem(status, rejection.failure().name());
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, ConflictingChangeException.class})
    ResponseEntity<Map<String, Object>> unavailable() {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "CHANNEL_OPERATION_UNAVAILABLE");
    }

    private static String text(JsonNode body, String field) {
        var node = body.get(field);
        if (node == null || !node.isString()) throw new InvalidRequest();
        return node.asString();
    }

    private static BigInteger successor(JsonNode body) {
        return body.has("successorUserId") ? parseId(text(body, "successorUserId")) : null;
    }

    private static String id(BigInteger value) {
        return value == null ? null : value.toString();
    }

    private static String instant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC).toString();
    }

    private static Detail detail(ChannelService.Detail channel) {
        return new Detail(id(channel.id()), channel.name(), new Count(channel.memberCount()), id(channel.ownerId()),
                id(channel.version()), channel.member(), channel.mayBecomeOwner(), id(channel.pendingRequestId()));
    }

    private static RosterMember member(Member member) {
        return new RosterMember(id(member.userId()), member.firstName(), member.lastName());
    }

    private static RequestDetails request(Request request, boolean own) {
        return new RequestDetails(id(request.id()), id(request.requesterId()), request.requesterFirstName(),
                request.requesterLastName(), id(request.sourceId()), id(request.targetId()), request.targetName(),
                request.targetMemberCount() == null ? null : new Count(request.targetMemberCount()), request.type(),
                request.status(), instant(request.requestedAt()), instant(request.decidedAt()),
                own ? id(request.successorId()) : null);
    }

    private static AdminChannel managed(ChannelService.ManagedChannel value) {
        var channel = value.channel();
        return new AdminChannel(id(channel.id()), channel.name(), new Count(channel.memberCount()), id(channel.ownerId()),
                id(channel.version()), value.files().active(), value.files().trashed(), value.files().other(), value.pendingRequests());
    }

    private static <T, R> WirePage<R> page(Page<T> source, Function<T, R> mapper) {
        return new WirePage<>(source.items().stream().map(mapper).toList(), id(source.nextCursor()));
    }

    private static <T> ResponseEntity<T> response(HttpStatus status, T body) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
    }

    private static ResponseEntity<Void> noContent() {
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
