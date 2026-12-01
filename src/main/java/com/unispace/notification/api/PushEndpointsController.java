package com.unispace.notification.api;

import com.unispace.administration.api.AdministrationHttp.InvalidRequest;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.identity.application.AuthenticationStateService.DisabledAccountException;
import com.unispace.notification.application.PushEndpointService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import static com.unispace.administration.api.AdministrationHttp.problem;
import static com.unispace.administration.api.AdministrationHttp.readJsonObject;

@RestController
@RequestMapping("/api/v1/me/push-endpoint")
public class PushEndpointsController {
    private final PushEndpointService endpoints;

    public PushEndpointsController(PushEndpointService endpoints) { this.endpoints = endpoints; }

    @PostMapping(path = "/challenge", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PushEndpointService.Challenge> challenge(@AuthenticationPrincipal AccessSession session,
                                                           HttpServletRequest request) {
        var body = readJsonObject(request, Set.of("token", "permissionGranted"));
        requirePermission(body);
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(endpoints.challenge(session, text(body, "token")));
    }

    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Void> register(@AuthenticationPrincipal AccessSession session, HttpServletRequest request) {
        var body = readJsonObject(request, Set.of("token", "permissionGranted", "challengeId", "signature"));
        requirePermission(body);
        String id = text(body, "challengeId");
        UUID challenge = UUID.fromString(id);
        if (!id.equals(challenge.toString())) throw new InvalidRequest();
        endpoints.register(session, text(body, "token"), challenge, text(body, "signature"));
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @DeleteMapping
    ResponseEntity<Void> revoke(@AuthenticationPrincipal AccessSession session, HttpServletRequest request) {
        if (request.getQueryString() != null) throw new InvalidRequest();
        endpoints.revoke(session);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private static void requirePermission(JsonNode body) {
        var permission = body.get("permissionGranted");
        if (!permission.isBoolean() || !permission.asBoolean()) throw new InvalidRequest();
    }

    private static String text(JsonNode body, String field) {
        var value = body.get(field);
        if (!value.isString() || value.asString().isBlank()) throw new InvalidRequest();
        return value.asString();
    }

    @ExceptionHandler({InvalidRequest.class, IllegalArgumentException.class})
    ResponseEntity<Map<String,Object>> invalid() { return problem(HttpStatus.BAD_REQUEST, "INVALID_REQUEST"); }

    @ExceptionHandler({AccessDeniedException.class, DisabledAccountException.class})
    ResponseEntity<Map<String,Object>> denied() { return problem(HttpStatus.FORBIDDEN, "ACCESS_DENIED"); }

    @ExceptionHandler(PushEndpointService.Conflict.class)
    ResponseEntity<Map<String,Object>> conflict() { return problem(HttpStatus.CONFLICT, "PUSH_ENDPOINT_CONFLICT"); }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, IllegalStateException.class})
    ResponseEntity<Map<String,Object>> unavailable() {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "PUSH_ENDPOINT_UNAVAILABLE");
    }
}
