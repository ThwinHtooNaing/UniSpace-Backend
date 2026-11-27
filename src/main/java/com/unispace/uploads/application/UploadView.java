package com.unispace.uploads.application;

import java.time.Instant;
import java.util.List;

public record UploadView(Summary session, List<ConfirmedPart> confirmedParts) {
    public enum State {
        INITIATED, UPLOADING, VERIFYING, COMPLETED, CANCELLED, FAILED;

        public boolean terminal() {
            return this == COMPLETED || this == CANCELLED || this == FAILED;
        }
    }

    public enum Reason {
        PARTS_INCOMPLETE, REMOTE_UPLOAD_LOST, EXPIRED, CONTENT_REJECTED, OBJECT_MISMATCH,
        UPLOAD_PERMISSION_LOST, AUTHORIZATION_REQUIRED, VERIFICATION_UNAVAILABLE, STORAGE_UNAVAILABLE
    }

    public record Summary(String uploadId, String channelId, String filename, String category, String mimeType,
                          long sizeBytes, int partSizeBytes, int partCount, State state, Instant expiresAt,
                          Instant completedAt, String fileId, Reason failureCode, boolean cleanupPending,
                          boolean newSessionRequired) {}

    public record ConfirmedPart(int partNumber, long sizeBytes) {}

    public record Page(List<Summary> items, String nextCursor) {}
}
