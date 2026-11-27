package com.unispace.uploads.api;

import static com.unispace.administration.api.AdministrationHttp.parseId;
import static com.unispace.administration.api.AdministrationHttp.problem;

import com.unispace.administration.api.AdministrationHttp;
import com.unispace.administration.api.AdministrationHttp.InvalidRequest;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.uploads.application.UploadRules;
import com.unispace.uploads.application.UploadService;
import com.unispace.uploads.application.UploadStorage;
import com.unispace.uploads.application.UploadView;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class UploadsController {
    private static final Set<String> CREATE_FIELDS = Set.of("filename", "category", "mimeType", "sizeBytes");
    private final ObjectProvider<UploadService> provider;

    public UploadsController(ObjectProvider<UploadService> provider) { this.provider = provider; }

    @PostMapping("/api/v1/channels/{channelId}/uploads")
    public ResponseEntity<UploadView> create(@AuthenticationPrincipal AccessSession session,
            @PathVariable String channelId, HttpServletRequest request) {
        var keys = request.getHeaders("Idempotency-Key");
        if (!keys.hasMoreElements()) throw new InvalidRequest();
        String key = keys.nextElement();
        if (keys.hasMoreElements()) throw new InvalidRequest();
        var body = AdministrationHttp.readJsonObject(request, CREATE_FIELDS);
        if (!body.get("filename").isString() || !body.get("category").isString() || !body.get("mimeType").isString()
                || !body.get("sizeBytes").isIntegralNumber() || !body.get("sizeBytes").canConvertToLong()) {
            throw new InvalidRequest();
        }
        var candidate = UploadRules.validate(body.get("filename").asString(), body.get("category").asString(),
                body.get("mimeType").asString(), body.get("sizeBytes").asLong(), key);
        var result = service().create(session, parseId(channelId), candidate);
        if (result.created()) {
            return ResponseEntity.created(location(result.view())).cacheControl(CacheControl.noStore()).body(result.view());
        }
        return success(result.view());
    }

    @GetMapping("/api/v1/uploads/{uploadId}")
    public ResponseEntity<UploadView> get(@AuthenticationPrincipal AccessSession session, @PathVariable String uploadId,
            @RequestParam MultiValueMap<String, String> parameters) {
        AdministrationHttp.requireParameters(parameters, Set.of());
        return success(service().get(session, parseId(uploadId)));
    }

    @PostMapping("/api/v1/uploads/{uploadId}/parts/{partNumber}/authorization")
    public ResponseEntity<UploadStorage.Authorization> authorize(@AuthenticationPrincipal AccessSession session,
            @PathVariable String uploadId, @PathVariable String partNumber, HttpServletRequest request) {
        requireEmpty(request);
        if (!partNumber.matches("[1-9][0-9]{0,4}")) throw new InvalidRequest();
        return success(service().authorize(session, parseId(uploadId), Integer.parseInt(partNumber)));
    }

    @PostMapping("/api/v1/uploads/{uploadId}/complete")
    public ResponseEntity<UploadView> complete(@AuthenticationPrincipal AccessSession session,
            @PathVariable String uploadId, HttpServletRequest request) {
        requireEmpty(request);
        var result = service().complete(session, parseId(uploadId));
        if (result.session().state() == UploadView.State.VERIFYING) {
            return ResponseEntity.accepted().location(location(result)).cacheControl(CacheControl.noStore()).body(result);
        }
        return success(result);
    }

    @PostMapping("/api/v1/uploads/{uploadId}/cancel")
    public ResponseEntity<UploadView> cancel(@AuthenticationPrincipal AccessSession session,
            @PathVariable String uploadId, HttpServletRequest request) {
        requireEmpty(request);
        return success(service().cancel(session, parseId(uploadId)));
    }

    @PostMapping("/api/v1/uploads/{uploadId}/retry")
    public ResponseEntity<UploadView> retry(@AuthenticationPrincipal AccessSession session,
            @PathVariable String uploadId, HttpServletRequest request) {
        requireEmpty(request);
        return success(service().retry(session, parseId(uploadId)));
    }

    @GetMapping("/api/v1/me/uploads")
    public ResponseEntity<UploadView.Page> list(@AuthenticationPrincipal AccessSession session,
            @RequestParam MultiValueMap<String, String> parameters) {
        var page = AdministrationHttp.pageBounds(parameters);
        return success(service().list(session, page.afterId(), page.limit()));
    }

    @ExceptionHandler(InvalidRequest.class)
    ResponseEntity<Map<String, Object>> invalid() {
        return problem(HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
    }

    @ExceptionHandler(UploadRules.Invalid.class)
    ResponseEntity<Map<String, Object>> invalidMetadata(UploadRules.Invalid error) {
        var status = switch (error.failure()) {
            case UNSUPPORTED_TYPE -> HttpStatus.UNSUPPORTED_MEDIA_TYPE;
            case FILE_TOO_LARGE -> HttpStatus.CONTENT_TOO_LARGE;
            default -> HttpStatus.BAD_REQUEST;
        };
        return problem(status, error.failure().name());
    }

    @ExceptionHandler(UploadService.Rejected.class)
    ResponseEntity<Map<String, Object>> rejected(UploadService.Rejected error) {
        var status = switch (error.failure()) {
            case ACCESS_DENIED, UPLOAD_PERMISSION_REQUIRED -> HttpStatus.FORBIDDEN;
            case UPLOAD_NOT_FOUND, CHANNEL_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case IDEMPOTENCY_CONFLICT, INVALID_UPLOAD_STATE, UPLOAD_EXPIRED -> HttpStatus.CONFLICT;
            case INVALID_PART_NUMBER -> HttpStatus.BAD_REQUEST;
            case UPLOAD_SERVICE_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
        };
        return problem(status, error.failure().name());
    }

    @ExceptionHandler({DataAccessException.class, UploadStorage.Rejected.class, UploadUnavailable.class})
    ResponseEntity<Map<String, Object>> unavailable() {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "UPLOAD_SERVICE_UNAVAILABLE");
    }

    private UploadService service() {
        var service = provider.getIfAvailable();
        if (service == null) throw new UploadUnavailable();
        return service;
    }

    private static <T> ResponseEntity<T> success(T response) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
    }

    private static URI location(UploadView response) {
        return URI.create("/api/v1/uploads/" + response.session().uploadId());
    }

    private static void requireEmpty(HttpServletRequest request) {
        try {
            if (request.getQueryString() != null || request.getInputStream().read() != -1) throw new InvalidRequest();
        } catch (IOException invalid) {
            throw new InvalidRequest();
        }
    }

    private static final class UploadUnavailable extends RuntimeException {}
}
