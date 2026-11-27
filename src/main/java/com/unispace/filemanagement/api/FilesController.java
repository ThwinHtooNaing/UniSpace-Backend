package com.unispace.filemanagement.api;

import static com.unispace.administration.api.AdministrationHttp.parseId;
import static com.unispace.administration.api.AdministrationHttp.problem;

import com.unispace.administration.api.AdministrationHttp;
import com.unispace.administration.api.AdministrationHttp.InvalidRequest;
import com.unispace.filemanagement.application.FileService;
import com.unispace.filemanagement.application.FileService.Failure;
import com.unispace.filemanagement.persistence.FileStore.Sort;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.uploads.application.UploadRules;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

@RestController
public class FilesController {
    private final ObjectProvider<FileService> provider;

    public FilesController(ObjectProvider<FileService> provider) {
        this.provider = provider;
    }

    @GetMapping("/api/v1/channels/{channelId}/files")
    public ResponseEntity<?> list(@AuthenticationPrincipal AccessSession session, @PathVariable String channelId,
                                  @RequestParam MultiValueMap<String, String> params) {
        AdministrationHttp.requireParameters(params, Set.of("cursor", "limit", "q", "category", "sort"));
        String category = params.getFirst("category");
        if (category != null && !Set.of("PDF", "PRESENTATION", "VIDEO").contains(category)) throw new InvalidRequest();
        String query = params.getFirst("q");
        if (query != null && (query.isBlank() || query.length() > 240 || query.codePoints().anyMatch(Character::isISOControl))) {
            throw new InvalidRequest();
        }
        var sort = switch (params.getFirst("sort")) {
            case null -> Sort.NEWEST;
            case "NEWEST" -> Sort.NEWEST;
            case "NAME" -> Sort.NAME;
            case "SIZE" -> Sort.SIZE;
            default -> throw new InvalidRequest();
        };
        var paging = AdministrationHttp.pageBounds(onlyPaging(params));
        return ok(files().list(session, parseId(channelId), query, category, sort, paging.afterId(), paging.limit()));
    }

    @GetMapping("/api/v1/files/{fileId}")
    public ResponseEntity<?> metadata(@AuthenticationPrincipal AccessSession session, @PathVariable String fileId) {
        return ok(files().metadata(session, parseId(fileId)));
    }

    @PostMapping("/api/v1/files/{fileId}/view-grants")
    public ResponseEntity<?> view(@AuthenticationPrincipal AccessSession session, @PathVariable String fileId,
                                  HttpServletRequest request) {
        requireEmpty(request);
        return ok(files().grant(session, parseId(fileId), false));
    }

    @PostMapping("/api/v1/files/{fileId}/download-grants")
    public ResponseEntity<?> download(@AuthenticationPrincipal AccessSession session, @PathVariable String fileId,
                                      HttpServletRequest request) {
        requireEmpty(request);
        return ok(files().grant(session, parseId(fileId), true));
    }

    @GetMapping("/api/v1/files/{fileId}/preview")
    public ResponseEntity<?> preview(@AuthenticationPrincipal AccessSession session, @PathVariable String fileId) {
        return ok(files().preview(session, parseId(fileId)));
    }

    @GetMapping("/api/v1/files/{fileId}/video-progress")
    public ResponseEntity<?> progress(@AuthenticationPrincipal AccessSession session, @PathVariable String fileId) {
        return ok(files().progress(session, parseId(fileId)));
    }

    @PutMapping("/api/v1/files/{fileId}/video-progress")
    public ResponseEntity<?> saveProgress(@AuthenticationPrincipal AccessSession session, @PathVariable String fileId,
                                          HttpServletRequest request) {
        var json = AdministrationHttp.readJsonObject(request, Set.of("positionMs", "completed"));
        var position = json.get("positionMs");
        var completed = json.get("completed");
        if (!position.isIntegralNumber() || !position.canConvertToLong() || !completed.isBoolean()) {
            throw new InvalidRequest();
        }
        return ok(files().saveProgress(session, parseId(fileId), position.longValue(), completed.booleanValue()));
    }

    @PatchMapping("/api/v1/files/{fileId}/name")
    public ResponseEntity<?> rename(@AuthenticationPrincipal AccessSession session, @PathVariable String fileId,
                                    HttpServletRequest request) {
        var json = AdministrationHttp.readJson(request, Set.of("filename"));
        return ok(files().rename(session, parseId(fileId), json.get("filename").stringValue()));
    }

    @PostMapping("/api/v1/files/{fileId}/move")
    public ResponseEntity<?> move(@AuthenticationPrincipal AccessSession session, @PathVariable String fileId,
                                  HttpServletRequest request) {
        var json = AdministrationHttp.readJson(request, Set.of("destinationChannelId"));
        return ok(files().move(session, parseId(fileId), parseId(json.get("destinationChannelId").stringValue())));
    }

    @PostMapping("/api/v1/files/{fileId}/trash")
    public ResponseEntity<?> trash(@AuthenticationPrincipal AccessSession session, @PathVariable String fileId,
                                   HttpServletRequest request) {
        requireEmpty(request);
        return ok(files().trash(session, parseId(fileId)));
    }

    @GetMapping("/api/v1/channels/{channelId}/trash")
    public ResponseEntity<?> listTrash(@AuthenticationPrincipal AccessSession session, @PathVariable String channelId,
                                       @RequestParam MultiValueMap<String, String> params) {
        var paging = AdministrationHttp.pageBounds(params);
        return ok(files().list(session, parseId(channelId), null, null, Sort.TRASHED, paging.afterId(), paging.limit()));
    }

    @PostMapping("/api/v1/files/{fileId}/restore")
    public ResponseEntity<?> restore(@AuthenticationPrincipal AccessSession session, @PathVariable String fileId,
                                     HttpServletRequest request) {
        requireEmpty(request);
        return ok(files().restore(session, parseId(fileId)));
    }

    @DeleteMapping("/api/v1/files/{fileId}")
    public ResponseEntity<?> delete(@AuthenticationPrincipal AccessSession session, @PathVariable String fileId,
                                    HttpServletRequest request) {
        requireEmpty(request);
        var state = files().delete(session, parseId(fileId));
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).body(Map.of("state", state.name()));
    }

    @ExceptionHandler(InvalidRequest.class)
    ResponseEntity<?> invalid() {
        return problem(HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
    }

    @ExceptionHandler(UploadRules.Invalid.class)
    ResponseEntity<?> invalidFilename() {
        return problem(HttpStatus.BAD_REQUEST, "INVALID_FILENAME");
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<?> unavailable() {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, Failure.FILE_SERVICE_UNAVAILABLE.name());
    }

    @ExceptionHandler(FileService.Rejected.class)
    ResponseEntity<?> rejected(FileService.Rejected error) {
        var status = switch (error.failure()) {
            case FILE_ACCESS_DENIED -> HttpStatus.FORBIDDEN;
            case FILE_NOT_FOUND, CHANNEL_NOT_FOUND, OBJECT_UNAVAILABLE -> HttpStatus.NOT_FOUND;
            case FILE_STATE_CONFLICT, FILE_CHANGED, FILE_CURSOR_STALE, NAME_CONFLICT -> HttpStatus.CONFLICT;
            case INVALID_FILENAME, INVALID_VIDEO_POSITION, UNSUPPORTED_MEDIA -> HttpStatus.BAD_REQUEST;
            case FILE_SERVICE_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
        };
        return problem(status, error.failure().name());
    }

    private FileService files() {
        var service = provider.getIfAvailable();
        if (service == null) throw new FileService.Rejected(Failure.FILE_SERVICE_UNAVAILABLE);
        return service;
    }

    private static ResponseEntity<?> ok(Object payload) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(payload);
    }

    private static void requireEmpty(HttpServletRequest request) {
        try {
            if (request.getQueryString() != null || request.getContentLengthLong() > 0
                    || request.getInputStream().read() != -1) throw new InvalidRequest();
        } catch (IOException invalid) {
            throw new InvalidRequest();
        }
    }

    private static MultiValueMap<String, String> onlyPaging(MultiValueMap<String, String> params) {
        var result = new LinkedMultiValueMap<String, String>();
        for (var key : Set.of("cursor", "limit")) {
            if (params.containsKey(key)) result.put(key, params.get(key));
        }
        return result;
    }
}
