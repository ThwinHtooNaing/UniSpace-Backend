package com.unispace.administration.api;

import com.unispace.administration.api.AdministrationHttp.InvalidRequest;
import com.unispace.administration.application.InstitutionalPolicyService;
import com.unispace.administration.application.InstitutionalPolicyService.Policy;
import com.unispace.administration.application.InstitutionalPolicyService.Rejected;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.unispace.administration.api.AdministrationHttp.parseVersion;
import static com.unispace.administration.api.AdministrationHttp.problem;
import static com.unispace.administration.api.AdministrationHttp.readJsonObject;

@RestController
@RequestMapping("/api/v1/admin/institutional-policy")
public class InstitutionalPolicyController {
    private static final Set<String> REPLACEMENT_FIELDS =
            Set.of("expectedRevision", "studentIdPattern", "allowedEmailDomains");

    private final InstitutionalPolicyService policy;

    public InstitutionalPolicyController(InstitutionalPolicyService policy) {
        this.policy = policy;
    }

    record PolicyResponse(String revision, String studentIdPattern, List<String> allowedEmailDomains,
                          String updatedAt) {
        static PolicyResponse from(Policy policy) {
            return new PolicyResponse(policy.revision().toString(), policy.studentIdPattern(),
                    policy.allowedEmailDomains(), policy.updatedAt().toString());
        }
    }

    @GetMapping
    ResponseEntity<PolicyResponse> current(@AuthenticationPrincipal AccessSession session) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(PolicyResponse.from(policy.read(session)));
    }

    @PutMapping
    ResponseEntity<PolicyResponse> replace(@AuthenticationPrincipal AccessSession session, HttpServletRequest request) {
        var body = readJsonObject(request, REPLACEMENT_FIELDS);
        var version = body.get("expectedRevision");
        var pattern = body.get("studentIdPattern");
        var allowlist = body.get("allowedEmailDomains");
        if (!version.isString() || !pattern.isString() || !allowlist.isArray()) throw new InvalidRequest();
        var domains = new ArrayList<String>(allowlist.size());
        for (var domain : allowlist) {
            if (!domain.isString()) throw new InvalidRequest();
            domains.add(domain.asString());
        }
        var updated = policy.replace(session, parseVersion(version.asString()), pattern.asString(), domains);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(PolicyResponse.from(updated));
    }

    @ExceptionHandler(InvalidRequest.class)
    ResponseEntity<Map<String, Object>> invalid() {
        return problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED");
    }

    @ExceptionHandler(Rejected.class)
    ResponseEntity<Map<String, Object>> rejected(Rejected rejected) {
        var status = switch (rejected.failure()) {
            case INVALID_EMAIL_DOMAINS, INVALID_STUDENT_ID_PATTERN, VALIDATION_FAILED -> HttpStatus.BAD_REQUEST;
            case STALE_POLICY_REVISION -> HttpStatus.CONFLICT;
            case AUTH_STATE_UNAVAILABLE, INSTITUTIONAL_POLICY_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
        };
        return problem(status, rejected.failure().name());
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<Map<String, Object>> unavailable() {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "INSTITUTIONAL_POLICY_UNAVAILABLE");
    }
}
