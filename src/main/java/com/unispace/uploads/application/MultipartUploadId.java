package com.unispace.uploads.application;

/** Validation for opaque provider IDs. Accepted values are used unchanged. */
public final class MultipartUploadId {
    public static final int MAX_LENGTH = 1024;

    private MultipartUploadId() {}

    public static boolean isValid(String id) {
        return id != null && !id.isEmpty() && id.codePointCount(0, id.length()) <= MAX_LENGTH
                && id.codePoints().noneMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c)
                || Character.isISOControl(c) || Character.getType(c) == Character.SURROGATE);
    }
}
