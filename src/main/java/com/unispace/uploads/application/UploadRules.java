package com.unispace.uploads.application;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

public final class UploadRules {
    public static final int PART_SIZE = 8 * 1024 * 1024;
    public static final int MAX_FILENAME = 240;
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[A-Za-z0-9._~-]{1,100}");

    public enum Category {
        PDF(100_000_000),
        PRESENTATION(200_000_000),
        VIDEO(1_000_000_000);

        private final long maxSize;

        Category(long maxSize) {
            this.maxSize = maxSize;
        }
    }

    public enum Format {
        PDF(Category.PDF, "application/pdf"),
        PPT(Category.PRESENTATION, "application/vnd.ms-powerpoint"),
        PPTX(Category.PRESENTATION, "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
        MP4(Category.VIDEO, "video/mp4"),
        MOV(Category.VIDEO, "video/quicktime");

        private final Category category;
        private final String mimeType;

        Format(Category category, String mimeType) {
            this.category = category;
            this.mimeType = mimeType;
        }

        public Category category() { return category; }

        public String mimeType() { return mimeType; }
    }

    public enum Failure { INVALID_FILENAME, UNSUPPORTED_TYPE, INVALID_SIZE, FILE_TOO_LARGE, INVALID_IDEMPOTENCY_KEY }

    public static final class Invalid extends RuntimeException {
        private final Failure failure;

        private Invalid(Failure failure) {
            this.failure = failure;
        }

        public Failure failure() { return failure; }
    }

    public record Request(String filename, Format format, long sizeBytes, String idempotencyKey) {
        public byte[] fingerprint(BigInteger channel) {
            try {
                String material = channel + "\n" + sizeBytes + "\n" + format.name() + "\n" + filename;
                return MessageDigest.getInstance("SHA-256").digest(material.getBytes(UTF_8));
            } catch (NoSuchAlgorithmException impossible) {
                throw new IllegalStateException(impossible);
            }
        }
    }

    public record Plan(long sizeBytes, int partSizeBytes) {
        public Plan {
            if (sizeBytes <= 0 || partSizeBytes < 5 * 1024 * 1024 || partSizeBytes > 128 * 1024 * 1024
                    || sizeBytes > 1_000_000_000 || (sizeBytes - 1) / partSizeBytes >= 10_000) {
                throw new IllegalArgumentException("Invalid multipart plan");
            }
        }

        public int partCount() {
            return (int) ((sizeBytes - 1) / partSizeBytes) + 1;
        }

        public long sizeOf(int number) {
            if (number < 1 || number > partCount()) throw new IllegalArgumentException("Invalid part number");
            return Math.min(partSizeBytes, sizeBytes - (long) (number - 1) * partSizeBytes);
        }

        public List<UploadStorage.Part> confirmed(List<UploadStorage.Part> remote) {
            Map<Integer, UploadStorage.Part> accepted = new TreeMap<>();
            for (var part : remote) {
                int number = part.number();
                if (number < 1 || number > partCount() || accepted.putIfAbsent(number, part) != null) {
                    throw new UploadStorage.Rejected(UploadStorage.Failure.INVALID_PARTS);
                }
            }
            return accepted.values().stream()
                    .filter(part -> part.sizeBytes() == sizeOf(part.number()) && part.uploadedAt() != null
                            && part.etag() != null && !part.etag().isBlank() && part.etag().length() <= 255)
                    .toList();
        }
    }

    private UploadRules() {}

    public static Request validate(String filename, String category, String mimeType, long size, String idempotencyKey) {
        String name = validateFilename(filename);
        Format format;
        try {
            format = Format.valueOf(name.substring(name.lastIndexOf('.') + 1).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException invalid) {
            throw new Invalid(Failure.UNSUPPORTED_TYPE);
        }
        if (!format.category().name().equals(category) || !format.mimeType().equalsIgnoreCase(mimeType)) {
            throw new Invalid(Failure.UNSUPPORTED_TYPE);
        }
        if (size <= 0) throw new Invalid(Failure.INVALID_SIZE);
        if (size > format.category().maxSize) throw new Invalid(Failure.FILE_TOO_LARGE);
        if (idempotencyKey == null || !IDEMPOTENCY_KEY.matcher(idempotencyKey).matches()) {
            throw new Invalid(Failure.INVALID_IDEMPOTENCY_KEY);
        }
        return new Request(name, format, size, idempotencyKey);
    }

    public static String validateFilename(String filename) {
        if (filename == null || filename.length() > MAX_FILENAME * 2) throw new Invalid(Failure.INVALID_FILENAME);
        String name = Normalizer.normalize(filename.strip(), Normalizer.Form.NFC);
        int dot = name.lastIndexOf('.');
        if (name.codePointCount(0, name.length()) > MAX_FILENAME || dot < 1 || name.startsWith(".")
                || name.substring(0, dot).isBlank() || name.codePoints().anyMatch(UploadRules::unsafeFilenameCharacter)) {
            throw new Invalid(Failure.INVALID_FILENAME);
        }
        return name;
    }

    public static String normalized(String filename) {
        // MySQL's active filename collation performs the case-insensitive lookup and uniqueness check.
        return Normalizer.normalize(filename, Normalizer.Form.NFC);
    }

    public static String withSuffix(String filename, int number) {
        if (number == 0) return filename;
        int dot = filename.lastIndexOf('.');
        return filename.substring(0, dot) + " (" + number + ")" + filename.substring(dot);
    }

    private static boolean unsafeFilenameCharacter(int codePoint) {
        int type = Character.getType(codePoint);
        return Character.isISOControl(codePoint) || type == Character.FORMAT || type == Character.SURROGATE
                || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR
                || "/\\:<>|\"?*".indexOf(codePoint) >= 0;
    }
}
