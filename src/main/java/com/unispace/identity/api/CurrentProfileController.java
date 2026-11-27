package com.unispace.identity.api;

import com.unispace.administration.api.AdministrationHttp.InvalidRequest;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.identity.application.AuthenticationStateService.DisabledAccountException;
import com.unispace.identity.application.CurrentProfileService;
import com.unispace.identity.application.CurrentProfileService.LinkedProviders;
import com.unispace.identity.application.CurrentProfileService.Profile;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.unispace.administration.api.AdministrationHttp.problem;

@RestController
@RequestMapping("/api/v1/me")
public class CurrentProfileController {
    private final CurrentProfileService profiles;

    public CurrentProfileController(CurrentProfileService profiles) {
        this.profiles = profiles;
    }

    @GetMapping("/profile")
    ResponseEntity<Profile> profile(@AuthenticationPrincipal AccessSession session, HttpServletRequest request) {
        requireNoQuery(request);
        return ok(profiles.get(session));
    }

    @GetMapping("/linked-providers")
    ResponseEntity<LinkedProviders> linkedProviders(@AuthenticationPrincipal AccessSession session,
                                                    HttpServletRequest request) {
        requireNoQuery(request);
        return ok(profiles.linkedProviders(session));
    }

    @ExceptionHandler(InvalidRequest.class)
    ResponseEntity<Map<String, Object>> invalid() {
        return problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED");
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<Map<String, Object>> denied() {
        return problem(HttpStatus.FORBIDDEN, "ACCESS_DENIED");
    }

    @ExceptionHandler(DisabledAccountException.class)
    ResponseEntity<Map<String, Object>> disabled() {
        return problem(HttpStatus.FORBIDDEN, "ACCOUNT_DISABLED");
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, CurrentProfileService.ProfileUnavailable.class})
    ResponseEntity<Map<String, Object>> unavailable() {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "PROFILE_UNAVAILABLE");
    }

    private static <T> ResponseEntity<T> ok(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    private static void requireNoQuery(HttpServletRequest request) {
        if (request.getQueryString() != null || !request.getParameterMap().isEmpty()) throw new InvalidRequest();
    }
}
