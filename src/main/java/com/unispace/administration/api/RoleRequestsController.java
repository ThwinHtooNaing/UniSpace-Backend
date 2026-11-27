package com.unispace.administration.api;

import com.unispace.administration.api.AdministrationHttp.InvalidRequest;
import com.unispace.administration.application.RoleManagementService;
import com.unispace.administration.application.RoleRequestService;
import com.unispace.administration.application.RoleRequestService.Decision;
import com.unispace.administration.persistence.RoleRequestStore.Review;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.identity.application.AuthenticationStateService.Role;
import com.unispace.notification.application.NotificationOutbox.ConflictingChangeException;
import jakarta.servlet.http.HttpServletRequest;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.TransactionException;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static com.unispace.administration.api.AdministrationHttp.pageBounds;
import static com.unispace.administration.api.AdministrationHttp.parseId;
import static com.unispace.administration.api.AdministrationHttp.problem;
import static com.unispace.administration.api.AdministrationHttp.readJson;
import static com.unispace.administration.api.AdministrationHttp.roleChangeProblem;

@RestController
@RequestMapping("/api/v1")
public class RoleRequestsController {
    private static final Set<String> SUBMISSION_FIELDS = Set.of("requestedRole");
    private static final Set<String> DECISION_FIELDS = Set.of("decision");

    private final RoleRequestService requests;

    public RoleRequestsController(RoleRequestService requests) {
        this.requests = requests;
    }

    record RequestDetails(String requestId, String requesterUserId, String currentRole, String roleVersion,
                          String requestedRole, String status, String createdAt, String decidedAt) {
        static RequestDetails from(Review review) {
            return new RequestDetails(review.id().toString(), review.requesterId().toString(),
                    review.currentRole(), review.roleVersion().toString(), review.requestedRole(), review.status(),
                    review.createdAt().toInstant(ZoneOffset.UTC).toString(),
                    review.decidedAt() == null ? null : review.decidedAt().toInstant(ZoneOffset.UTC).toString());
        }
    }

    record Page(List<RequestDetails> items, String nextCursor) {
        static Page from(List<Review> rows, int limit) {
            var items = rows.stream().limit(limit).map(RequestDetails::from).toList();
            return new Page(items, rows.size() > limit ? items.getLast().requestId() : null);
        }
    }

    @PostMapping("/me/role-requests")
    ResponseEntity<RequestDetails> submit(@AuthenticationPrincipal AccessSession session, HttpServletRequest request) {
        var body = readJson(request, SUBMISSION_FIELDS);
        Role requestedRole = switch (body.get("requestedRole").asString()) {
            case "SUB_MANAGEMENT" -> Role.SUB_MANAGEMENT;
            case "MANAGEMENT" -> Role.MANAGEMENT;
            default -> throw new InvalidRequest();
        };
        var result = requests.submit(session, requestedRole);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .cacheControl(CacheControl.noStore()).body(RequestDetails.from(result.request()));
    }

    @GetMapping("/me/role-requests")
    ResponseEntity<Page> history(@AuthenticationPrincipal AccessSession session,
                                 @RequestParam MultiValueMap<String, String> parameters) {
        var page = pageBounds(parameters);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Page.from(requests.history(session, page.afterId(), page.limit()), page.limit()));
    }

    @GetMapping("/admin/role-requests")
    ResponseEntity<Page> pending(@AuthenticationPrincipal AccessSession session,
                                 @RequestParam MultiValueMap<String, String> parameters) {
        var page = pageBounds(parameters);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Page.from(requests.pending(session, page.afterId(), page.limit()), page.limit()));
    }

    @GetMapping("/admin/role-requests/{requestId}")
    ResponseEntity<?> review(@AuthenticationPrincipal AccessSession session, @PathVariable("requestId") String id) {
        var review = requests.review(session, parseId(id));
        if (review.isEmpty()) return problem(HttpStatus.NOT_FOUND, "ROLE_REQUEST_NOT_FOUND");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(RequestDetails.from(review.get()));
    }

    @PostMapping("/admin/role-requests/{requestId}/decision")
    ResponseEntity<RequestDetails> decide(@AuthenticationPrincipal AccessSession session,
                                          @PathVariable("requestId") String id, HttpServletRequest request) {
        var requestId = parseId(id);
        var body = readJson(request, DECISION_FIELDS);
        Decision decision;
        try {
            decision = Decision.valueOf(body.get("decision").asString());
        } catch (IllegalArgumentException invalid) {
            throw new InvalidRequest();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(RequestDetails.from(requests.decide(session, requestId, decision)));
    }

    @ExceptionHandler(InvalidRequest.class)
    ResponseEntity<Map<String, Object>> invalid() {
        return problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED");
    }

    @ExceptionHandler(RoleRequestService.Rejected.class)
    ResponseEntity<Map<String, Object>> rejected(RoleRequestService.Rejected rejected) {
        var status = rejected.failure() == RoleRequestService.Failure.ROLE_REQUEST_NOT_FOUND
                ? HttpStatus.NOT_FOUND : HttpStatus.CONFLICT;
        return problem(status, rejected.failure().name());
    }

    @ExceptionHandler(RoleManagementService.Rejected.class)
    ResponseEntity<Map<String, Object>> roleChangeRejected(RoleManagementService.Rejected rejected) {
        return roleChangeProblem(rejected);
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, ConflictingChangeException.class})
    ResponseEntity<Map<String, Object>> unavailable() {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "ROLE_REQUEST_UNAVAILABLE");
    }
}
