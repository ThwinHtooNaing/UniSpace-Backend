package com.unispace.uploads.application;

import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface UploadStorage {
    enum Failure { UNAVAILABLE, MISSING_UPLOAD, INVALID_PARTS, PRECONDITION, CONFIGURATION }

    final class Rejected extends RuntimeException {
        private final Failure failure;

        public Rejected(Failure failure) {
            super(failure.name());
            this.failure = failure;
        }

        public Failure failure() {
            return failure;
        }
    }

    record Part(int number, long sizeBytes, String etag, Instant uploadedAt) {}

    record Metadata(long sizeBytes, String mimeType, String etag, String uploadMarker) {}

    record Authorization(URI url, Map<String, List<String>> headers, Instant expiresAt) {
        @Override
        public String toString() {
            return "Storage authorization expiring at " + expiresAt;
        }
    }

    String initiate(String key, String mimeType);

    List<String> multipartUploads(String key);

    Authorization authorize(String key, String multipartId, int part, long size, Duration lifetime);

    List<Part> parts(String key, String multipartId);

    /** Probe a recorded key and opaque ID together. A listing is not an ownership check. */
    boolean multipartExists(String key, String multipartId);

    void complete(String key, String multipartId, List<Part> parts);

    void abort(String key, String multipartId);

    Optional<Metadata> inspect(String key);

    default boolean confirmAbsent(String key) {
        return inspect(key).isEmpty();
    }

    InputStream read(String key, String etag);

    default Authorization authorizeRead(String key, String etag, String filename, boolean download, Duration lifetime) {
        throw new Rejected(Failure.CONFIGURATION);
    }

    void delete(String key);
}
