package com.unispace.infrastructure.security;

import com.unispace.uploads.application.MultipartUploadId;
import com.unispace.uploads.application.UploadStorage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** Test-only storage boundary for the single approved live run. */
final class B10R2ScopedStorage implements UploadStorage {
    static final String BUCKET = "unispace-dev";
    static final String RUN_ID = "run-002";
    static final String PREFIX = "uploads/b10-r2-acceptance/" + RUN_ID + "/";
    static final String UUID_KEY = "[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}";
    static final String LOCK_PREFIX = "b10-r2/";
    static final String RESUME = "b10-resume.pdf";
    static final String SCAN = "b10-scan-retry.pdf";
    static final String CANCEL = "b10-cancel.pdf";

    record Multipart(String key, String id) {}
    record Inventory(Set<String> objects, Set<Multipart> multipart) {}
    private record Attempt(Multipart upload, int part) {}

    private final UploadStorage delegate;
    private final Supplier<Inventory> inventory;
    private final Path manifest;
    private final boolean writesAllowed;
    private final Map<String, String> reserved = new HashMap<>();
    private final Set<String> initiated = new HashSet<>();
    private final Set<Multipart> recorded = new HashSet<>();
    private final Set<Multipart> active = new HashSet<>();
    private final Set<Attempt> attempts = new HashSet<>();
    private final Set<Attempt> successes = new HashSet<>();
    private final Set<String> completed = new HashSet<>();
    private final Map<String, String> completedEtags = new HashMap<>();
    private boolean armed;
    private boolean stopped;
    private boolean unexpected;
    private boolean extraStarted;
    private int initiationAttempts;
    private int completionAttempts;

    B10R2ScopedStorage(UploadStorage delegate, Supplier<Inventory> inventory, Path manifest, boolean writesAllowed) {
        this.delegate = delegate;
        this.inventory = inventory;
        this.manifest = manifest;
        this.writesAllowed = writesAllowed;
    }

    void preflight() throws IOException {
        require(writesAllowed && !armed && !stopped);
        verifyEmptyPrefix();
        Files.writeString(manifest, "B10 R2 " + RUN_ID + ": empty-prefix preflight passed\n",
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, StandardOpenOption.SYNC);
        armed = true;
    }

    void verifyEmptyPrefix() {
        require(!armed && !stopped);
        var found = inspectInventory();
        require(found.objects().isEmpty() && found.multipart().isEmpty());
    }

    void reserve(String key, String fixture) {
        require(armed && !stopped && key.matches(PREFIX + UUID_KEY)
                && Set.of(RESUME, SCAN, CANCEL).contains(fixture)
                && !reserved.containsKey(key) && !reserved.containsValue(fixture));
        checkInventory();
        record("KEY", key, fixture);
        reserved.put(key, fixture);
    }

    @Override
    public String initiate(String key, String mimeType) {
        check(key);
        require("application/pdf".equals(mimeType) && initiated.add(key));
        return createMultipart(key, mimeType);
    }

    String initiateEmptyOrphan(String key) {
        check(key);
        require(CANCEL.equals(reserved.get(key)) && !extraStarted
                && active.stream().anyMatch(upload -> upload.key().equals(key)));
        extraStarted = true;
        return createMultipart(key, "application/pdf");
    }

    private String createMultipart(String key, String mimeType) {
        require(initiationAttempts < 4);
        initiationAttempts++;
        record("INITIATE", key, "");
        var id = mutation(() -> delegate.initiate(key, mimeType));
        // Encode the complete UTF-16 value before validation so delimiters or malformed IDs cannot corrupt the journal.
        record(id == null ? "MULTIPART_NULL" : "MULTIPART_UTF16BE", key, id == null ? "" : encodedId(id));
        require(MultipartUploadId.isValid(id));
        var multipart = new Multipart(key, id);
        require(recorded.add(multipart));
        active.add(multipart);
        return id;
    }

    private static String encodedId(String id) {
        var bytes = ByteBuffer.allocate(id.length() * Character.BYTES);
        bytes.asCharBuffer().put(id);
        return Base64.getEncoder().encodeToString(bytes.array());
    }

    void confirmJournaledMultipart(String key, String id) throws IOException {
        require(active.contains(new Multipart(key, id)));
        String entry = "MULTIPART_UTF16BE\t" + key + "\t" + encodedId(id);
        try (var lines = Files.lines(manifest)) {
            require(lines.anyMatch(entry::equals));
        }
    }

    @Override
    public List<String> multipartUploads(String key) {
        return check(key).multipart().stream().filter(upload -> upload.key().equals(key))
                .map(Multipart::id).toList();
    }

    @Override
    public boolean multipartExists(String key, String id) {
        var verified = check(key);
        var target = new Multipart(key, id);
        require(recorded.contains(target));
        return verified.multipart().contains(target);
    }

    @Override
    public Authorization authorize(String key, String id, int part, long size, Duration lifetime) {
        checkUpload(key, id);
        require(lifetime.compareTo(Duration.ofMinutes(2)) <= 0 && size == allowedPartSize(key, part));
        return delegate.authorize(key, id, part, size, lifetime);
    }

    void recordPartAttempt(String key, String id, int part, int size) {
        checkUpload(key, id);
        require(attempts.size() < 4 && size == allowedPartSize(key, part)
                && attempts.add(new Attempt(new Multipart(key, id), part)));
        record("PART_ATTEMPT", key, id + " " + part);
    }

    void recordPartSuccess(String key, String id, int part) {
        var attempt = new Attempt(new Multipart(key, id), part);
        require(armed && !stopped && attempts.contains(attempt) && successes.add(attempt));
        record("PART_OK", key, id + " " + part);
    }

    private int allowedPartSize(String key, int part) {
        return switch (reserved.get(key)) {
            case RESUME -> part == 1 ? 8 * 1024 * 1024 : part == 2 ? 512 * 1024 : -1;
            case SCAN -> part == 1 ? 4096 : -1;
            case CANCEL -> part == 1 ? 8 * 1024 * 1024 : -1;
            default -> -1;
        };
    }

    @Override
    public List<Part> parts(String key, String id) {
        checkUpload(key, id);
        return delegate.parts(key, id);
    }

    @Override
    public void complete(String key, String id, List<Part> parts) {
        checkUpload(key, id);
        int requiredParts = RESUME.equals(reserved.get(key)) ? 2 : 1;
        require(!CANCEL.equals(reserved.get(key)) && completionAttempts < 2
                && !completed.contains(key) && parts.size() == requiredParts);
        for (int part = 1; part <= requiredParts; part++) {
            require(parts.get(part - 1).number() == part && parts.get(part - 1).sizeBytes() == allowedPartSize(key, part)
                    && successes.contains(new Attempt(new Multipart(key, id), part)));
        }
        completionAttempts++;
        record("COMPLETE_ATTEMPT", key, id);
        mutation(() -> { delegate.complete(key, id, parts); return null; });
        record("COMPLETED", key, id);
        active.remove(new Multipart(key, id));
        completed.add(key);
        var metadata = inspectRecorded(key).orElseThrow(() -> new IllegalStateException("Completed R2 object is absent"));
        require(metadata.etag() != null && !metadata.etag().isBlank());
        record("OBJECT_ETAG_UTF16BE", key, encodedId(metadata.etag()));
        completedEtags.put(key, metadata.etag());
    }

    @Override
    public void abort(String key, String id) {
        checkUpload(key, id);
        abortRecorded(new Multipart(key, id));
    }

    @Override
    public Optional<Metadata> inspect(String key) {
        check(key);
        return inspectRecorded(key);
    }

    @Override
    public boolean confirmAbsent(String key) {
        check(key);
        return delegate.confirmAbsent(key);
    }

    @Override
    public InputStream read(String key, String etag) {
        check(key);
        require(completed.contains(key));
        return delegate.read(key, etag);
    }

    @Override
    public Authorization authorizeRead(String key, String etag, String name, boolean download, Duration lifetime) {
        check(key);
        require(completed.contains(key) && lifetime.compareTo(Duration.ofMinutes(2)) <= 0);
        return delegate.authorizeRead(key, etag, name, download, lifetime);
    }

    @Override
    public void delete(String key) {
        check(key);
        deleteRecorded(key);
    }

    void verifyEmpty() {
        var found = checkInventory();
        require(found.objects().isEmpty() && found.multipart().isEmpty());
        record("EMPTY", "", "");
    }

    boolean stopAndCleanRecorded() {
        stopped = true;
        if (!armed || unexpected) return false;
        var found = checkInventory();
        for (var upload : found.multipart()) {
            if (checkInventory().multipart().contains(upload)) abortRecorded(upload);
        }
        for (var key : found.objects()) {
            checkInventory();
            deleteRecorded(key);
        }
        verifyEmpty();
        return true;
    }

    boolean mustStop() {
        return stopped;
    }

    private void abortRecorded(Multipart upload) {
        require(active.contains(upload));
        mutation(() -> { delegate.abort(upload.key(), upload.id()); return null; });
        record("ABORTED", upload.key(), upload.id());
        active.remove(upload);
    }

    private void deleteRecorded(String key) {
        require(completed.contains(key));
        var object = inspectRecorded(key);
        if (object.isPresent()) {
            require(object.get().etag().equals(completedEtags.get(key)));
            mutation(() -> { delegate.delete(key); return null; });
        }
        require(delegate.confirmAbsent(key));
        record("DELETED", key, "");
        completed.remove(key);
        completedEtags.remove(key);
    }

    private Optional<Metadata> inspectRecorded(String key) {
        var result = delegate.inspect(key);
        if (result.isPresent() && (!completed.contains(key) || !key.equals(result.get().uploadMarker()))) {
            foundUnexpected();
        }
        return result;
    }

    private Inventory check(String key) {
        require(armed && !stopped && key.matches(PREFIX + UUID_KEY) && reserved.containsKey(key));
        return checkInventory();
    }

    private void checkUpload(String key, String id) {
        require(multipartExists(key, id));
    }

    private Inventory inspectInventory() {
        try {
            return inventory.get();
        } catch (RuntimeException unavailable) {
            stopped = true;
            throw new IllegalStateException("R2 inventory could not be verified");
        }
    }

    private Inventory checkInventory() {
        var found = inspectInventory();
        if (!completed.containsAll(found.objects())) foundUnexpected();
        Set<Multipart> verified = active.stream().filter(this::exactMultipartExists).collect(Collectors.toSet());
        // Every listed slot must be explained by an independently verified, recorded creation on the same key.
        if (!multipartCounts(found.multipart()).equals(multipartCounts(verified))) foundUnexpected();
        return new Inventory(found.objects(), verified);
    }

    private boolean exactMultipartExists(Multipart upload) {
        try {
            return delegate.multipartExists(upload.key(), upload.id());
        } catch (RuntimeException unavailable) {
            stopped = true;
            throw new IllegalStateException("Recorded R2 multipart could not be verified");
        }
    }

    private static Map<String, Long> multipartCounts(Set<Multipart> uploads) {
        return uploads.stream().collect(Collectors.groupingBy(Multipart::key, Collectors.counting()));
    }

    private void foundUnexpected() {
        unexpected = true;
        stopped = true;
        throw new IllegalStateException("Unexpected resource under approved R2 prefix");
    }

    private <T> T mutation(Supplier<T> call) {
        try {
            return call.get();
        } catch (RuntimeException failure) {
            stopped = true;
            throw new IllegalStateException("Scoped R2 mutation failed");
        }
    }

    private void require(boolean condition) {
        if (condition) return;
        stopped = true;
        throw new IllegalStateException("R2 acceptance scope or execution limit was violated");
    }

    private void record(String operation, String key, String detail) {
        try {
            Files.writeString(manifest, operation + "\t" + key + "\t" + detail + "\n",
                    StandardOpenOption.APPEND, StandardOpenOption.SYNC);
        } catch (IOException failure) {
            stopped = true;
            throw new IllegalStateException("R2 resource manifest could not be synchronized");
        }
    }
}
