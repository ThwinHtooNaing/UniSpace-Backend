package com.unispace.administration.api;

import com.unispace.administration.api.AdministrationHttp.InvalidRequest;
import com.unispace.administration.application.RoleManagementService;
import com.unispace.administration.application.RoleManagementService.Rejected;
import com.unispace.administration.application.RoleManagementService.Result;
import com.unispace.administration.application.UserDirectory;
import com.unispace.administration.application.UserDirectory.Page;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.identity.application.AuthenticationStateService.Role;
import com.unispace.notification.application.NotificationOutbox.ConflictingChangeException;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigInteger;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static com.unispace.administration.api.AdministrationHttp.pageBounds;
import static com.unispace.administration.api.AdministrationHttp.parseId;
import static com.unispace.administration.api.AdministrationHttp.parseVersion;
import static com.unispace.administration.api.AdministrationHttp.problem;
import static com.unispace.administration.api.AdministrationHttp.readJson;
import static com.unispace.administration.api.AdministrationHttp.roleChangeProblem;

@RestController
@RequestMapping("/api/v1/admin/users")
public class AdminUsersController {
    private static final Set<String> ROLE_FIELDS = Set.of("targetRole", "expectedRoleVersion");

    private final UserDirectory directory;
    private final RoleManagementService roles;

    public AdminUsersController(UserDirectory directory, RoleManagementService roles) {
        this.directory = directory;
        this.roles = roles;
    }

    @GetMapping
    ResponseEntity<Page> list(@RequestParam MultiValueMap<String, String> parameters) {
        var page = pageBounds(parameters);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(directory.list(page.afterId(), page.limit()));
    }

    @GetMapping("/{userId}")
    ResponseEntity<?> detail(@PathVariable("userId") String userId) {
        var entry = directory.find(parseId(userId));
        if (entry.isEmpty()) return problem(HttpStatus.NOT_FOUND, "USER_NOT_FOUND");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(entry.get());
    }

    @PutMapping("/{userId}/role")
    ResponseEntity<Result> changeRole(@PathVariable("userId") String userId,
                                      @AuthenticationPrincipal AccessSession session, HttpServletRequest request) {
        var targetId = parseId(userId);
        var assignment = parseAssignment(request);
        try {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(roles.change(session, targetId, assignment.role(), assignment.version()));
        } catch (DataAccessException | TransactionException | ConflictingChangeException unavailable) {
            throw new Rejected(RoleManagementService.Failure.ROLE_CHANGE_UNAVAILABLE);
        }
    }

    private record Assignment(Role role, BigInteger version) {}

    private static Assignment parseAssignment(HttpServletRequest request) {
        var node = readJson(request, ROLE_FIELDS);
        try {
            return new Assignment(Role.valueOf(node.get("targetRole").asString()),
                    parseVersion(node.get("expectedRoleVersion").asString()));
        } catch (IllegalArgumentException invalid) {
            throw new InvalidRequest();
        }
    }

    @ExceptionHandler(InvalidRequest.class)
    ResponseEntity<Map<String, Object>> invalidRequest() {
        return problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED");
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<Map<String, Object>> unavailable() {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "DIRECTORY_UNAVAILABLE");
    }

    @ExceptionHandler(Rejected.class)
    ResponseEntity<Map<String, Object>> rejected(Rejected rejected) {
        return roleChangeProblem(rejected);
    }
}
