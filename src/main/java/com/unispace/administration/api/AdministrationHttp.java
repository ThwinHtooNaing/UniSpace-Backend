package com.unispace.administration.api;

import com.unispace.administration.application.RoleManagementService;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.math.BigInteger;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Shared HTTP validation and problem responses for UniSpace controllers. */
public final class AdministrationHttp {
    private static final Set<String> PAGE_PARAMETERS = Set.of("cursor", "limit");
    private static final Pattern ID = Pattern.compile("[1-9][0-9]{0,19}");
    private static final Pattern VERSION = Pattern.compile("0|[1-9][0-9]{0,19}");
    private static final Pattern LIMIT = Pattern.compile("[1-9][0-9]?|100");
    private static final int DEFAULT_LIMIT = 25;
    private static final int MAX_REQUEST_BYTES = 4096;
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    public record PageBounds(BigInteger afterId, int limit) {}

    public static final class InvalidRequest extends RuntimeException {}

    private AdministrationHttp() {}

    public static PageBounds pageBounds(MultiValueMap<String, String> parameters) {
        requireParameters(parameters, PAGE_PARAMETERS);
        return parsePageBounds(parameters);
    }

    public static PageBounds searchPageBounds(MultiValueMap<String, String> parameters) {
        requireParameters(parameters, Set.of("cursor", "limit", "q"));
        return parsePageBounds(parameters);
    }

    public static void requireParameters(MultiValueMap<String, String> parameters, Set<String> allowed) {
        if (!allowed.containsAll(parameters.keySet())
                || parameters.values().stream().anyMatch(values -> values.size() != 1)) throw new InvalidRequest();
    }

    private static PageBounds parsePageBounds(MultiValueMap<String, String> parameters) {
        String cursor = parameters.getFirst("cursor");
        String size = parameters.getFirst("limit");
        BigInteger afterId = cursor == null ? BigInteger.ZERO : parseId(cursor);
        if (size != null && !LIMIT.matcher(size).matches()) throw new InvalidRequest();
        return new PageBounds(afterId, size == null ? DEFAULT_LIMIT : Integer.parseInt(size));
    }

    public static JsonNode readJson(HttpServletRequest request, Set<String> fields) {
        var node = readJsonObject(request, fields);
        if (fields.stream().anyMatch(field -> !node.get(field).isString())) throw new InvalidRequest();
        return node;
    }

    public static JsonNode readJsonObject(HttpServletRequest request, Set<String> fields) {
        return readJsonObject(request, fields, Set.of());
    }

    public static JsonNode readJsonObject(HttpServletRequest request, Set<String> required, Set<String> optional) {
        try {
            if (request.getQueryString() != null || request.getContentType() == null
                    || !MediaType.APPLICATION_JSON.includes(MediaType.parseMediaType(request.getContentType()))) {
                throw new InvalidRequest();
            }
            byte[] body = request.getInputStream().readNBytes(MAX_REQUEST_BYTES + 1);
            if (body.length > MAX_REQUEST_BYTES) throw new InvalidRequest();
            var node = JSON.readTree(body);
            if (node == null || !node.isObject() || !node.propertyNames().containsAll(required)
                    || node.propertyNames().stream().anyMatch(field -> !required.contains(field) && !optional.contains(field))) {
                throw new InvalidRequest();
            }
            return node;
        } catch (IOException | JacksonException | IllegalArgumentException invalid) {
            throw new InvalidRequest();
        }
    }

    public static BigInteger parseId(String value) {
        return parseUnsigned(value, ID);
    }

    public static BigInteger parseVersion(String value) {
        return parseUnsigned(value, VERSION);
    }

    private static BigInteger parseUnsigned(String value, Pattern format) {
        if (value == null || !format.matcher(value).matches()) throw new InvalidRequest();
        var id = new BigInteger(value);
        if (id.bitLength() > Long.SIZE) throw new InvalidRequest();
        return id;
    }

    static ResponseEntity<Map<String, Object>> roleChangeProblem(RoleManagementService.Rejected rejected) {
        var status = switch (rejected.failure()) {
            case SELF_ROLE_CHANGE_FORBIDDEN -> HttpStatus.FORBIDDEN;
            case USER_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case AUTH_STATE_UNAVAILABLE, ROLE_CHANGE_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
            case STALE_ROLE_VERSION, TARGET_NOT_ELIGIBLE, MEMBERSHIP_EXIT_REQUIRED,
                    PENDING_REQUESTS_REQUIRE_RESOLUTION, LAST_ACTIVE_ADMIN -> HttpStatus.CONFLICT;
        };
        return problem(status, rejected.failure().name());
    }

    public static ResponseEntity<Map<String, Object>> problem(HttpStatus status, String code) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(Map.of("type", "about:blank", "title", status.getReasonPhrase(), "status", status.value(),
                        "code", code, "traceId", UUID.randomUUID().toString()));
    }
}
