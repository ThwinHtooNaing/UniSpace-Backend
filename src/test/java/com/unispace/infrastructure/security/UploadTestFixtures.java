package com.unispace.infrastructure.security;

import com.unispace.uploads.application.UploadScanner;
import com.unispace.uploads.application.UploadStorage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

final class UploadTestFixtures {
    private UploadTestFixtures() {}

    static final class Storage implements UploadStorage {
        private final Map<String, Multipart> pending = new ConcurrentHashMap<>();
        private final Map<String, Stored> objects = new ConcurrentHashMap<>();
        final AtomicInteger initiations = new AtomicInteger();
        final AtomicInteger listings = new AtomicInteger();
        final AtomicInteger signatures = new AtomicInteger();
        final AtomicInteger completions = new AtomicInteger();
        final AtomicInteger aborts = new AtomicInteger();
        final AtomicInteger deletions = new AtomicInteger();
        final AtomicInteger multipartListings = new AtomicInteger();
        final AtomicBoolean failList = new AtomicBoolean();
        final AtomicBoolean failSignature = new AtomicBoolean();
        final AtomicBoolean failAbort = new AtomicBoolean();
        final AtomicBoolean failComplete = new AtomicBoolean();
        final AtomicBoolean loseCompletionResponse = new AtomicBoolean();
        final AtomicBoolean wrongFinalSize = new AtomicBoolean();
        final AtomicBoolean failDelete = new AtomicBoolean();
        volatile Gate inspectGate;
        volatile Gate deleteGate;
        volatile Gate abortGate;
        volatile String nextMultipartId;
        volatile boolean changingMultipartHandles;

        private record Body(Part metadata, byte[] bytes) {}
        private record Multipart(String id, String mime, Map<Integer, Body> parts) {}
        private record Stored(Metadata metadata, byte[] bytes) {}

        void reset() {
            pending.clear();
            objects.clear();
            for (var counter : List.of(initiations, listings, signatures, completions, aborts, deletions, multipartListings)) {
                counter.set(0);
            }
            for (var flag : List.of(failList, failSignature, failAbort, failComplete,
                    loseCompletionResponse, wrongFinalSize, failDelete)) flag.set(false);
            abortGate = null;
            inspectGate = null;
            deleteGate = null;
            nextMultipartId = null;
            changingMultipartHandles = false;
        }

        @Override
        public synchronized String initiate(String key, String mimeType) {
            int number = initiations.incrementAndGet();
            String id = nextMultipartId;
            nextMultipartId = null;
            var result = new Multipart(id == null ? "fixture-upload-" + number : id, mimeType, new TreeMap<>());
            if (pending.putIfAbsent(key, result) != null) throw new Rejected(Failure.PRECONDITION);
            return result.id();
        }

        @Override
        public List<String> multipartUploads(String key) {
            var upload = pending.get(key);
            return upload == null ? List.of()
                    : List.of(changingMultipartHandles ? "fixture-listing-" + multipartListings.incrementAndGet() : upload.id());
        }

        @Override
        public boolean multipartExists(String key, String multipartId) {
            var upload = pending.get(key);
            return upload != null && upload.id().equals(multipartId);
        }

        @Override
        public Authorization authorize(String key, String multipartId, int part, long size, Duration lifetime) {
            signatures.incrementAndGet();
            if (failSignature.getAndSet(false)) throw new Rejected(Failure.UNAVAILABLE);
            require(key, multipartId);
            return new Authorization(URI.create("https://uploads.fixture.invalid/" + part),
                    Map.of("Content-Length", List.of(Long.toString(size))), Instant.now().plus(lifetime));
        }

        @Override
        public synchronized List<Part> parts(String key, String multipartId) {
            listings.incrementAndGet();
            if (failList.getAndSet(false)) throw new Rejected(Failure.UNAVAILABLE);
            var upload = require(key, multipartId);
            return upload.parts().values().stream().map(Body::metadata).toList();
        }

        synchronized void put(String key, int part, byte[] bytes) {
            var upload = pending.get(key);
            if (upload == null) throw new Rejected(Failure.MISSING_UPLOAD);
            var metadata = new Part(part, bytes.length, "fixture-etag-" + part + "-" + Arrays.hashCode(bytes),
                    Instant.now());
            upload.parts().put(part, new Body(metadata, bytes.clone()));
        }

        @Override
        public synchronized void complete(String key, String multipartId, List<Part> parts) {
            if (failComplete.getAndSet(false)) throw new Rejected(Failure.UNAVAILABLE);
            var upload = require(key, multipartId);
            if (!parts.equals(upload.parts().values().stream().map(Body::metadata).toList())) {
                throw new Rejected(Failure.INVALID_PARTS);
            }
            var bytes = new ByteArrayOutputStream();
            upload.parts().values().forEach(part -> bytes.writeBytes(part.bytes()));
            long length = bytes.size() + (wrongFinalSize.getAndSet(false) ? 1 : 0);
            var metadata = new Metadata(length, upload.mime(), "fixture-object-etag", key);
            if (objects.putIfAbsent(key, new Stored(metadata, bytes.toByteArray())) != null) {
                throw new Rejected(Failure.PRECONDITION);
            }
            pending.remove(key);
            completions.incrementAndGet();
            if (loseCompletionResponse.getAndSet(false)) throw new Rejected(Failure.UNAVAILABLE);
        }

        @Override
        public void abort(String key, String multipartId) {
            aborts.incrementAndGet();
            var gate = abortGate;
            if (gate != null) gate.block();
            if (failAbort.getAndSet(false)) throw new Rejected(Failure.UNAVAILABLE);
            pending.computeIfPresent(key, (ignored, upload) -> upload.id().equals(multipartId) ? null : upload);
        }

        @Override
        public Optional<Metadata> inspect(String key) {
            var gate = inspectGate;
            if (gate != null) gate.block();
            return Optional.ofNullable(objects.get(key)).map(Stored::metadata);
        }

        @Override
        public Authorization authorizeRead(String key, String etag, String filename, boolean download, Duration lifetime) {
            var object = objects.get(key);
            if (object == null || !object.metadata().etag().equals(etag)) throw new Rejected(Failure.PRECONDITION);
            return new Authorization(URI.create("https://reads.fixture.invalid/" + (download ? "attachment" : "inline")),
                    Map.of("If-Match", List.of(etag)), Instant.now().plus(lifetime));
        }

        @Override
        public InputStream read(String key, String etag) {
            var object = objects.get(key);
            if (object == null || !object.metadata().etag().equals(etag)) throw new Rejected(Failure.PRECONDITION);
            return new ByteArrayInputStream(object.bytes());
        }

        @Override
        public void delete(String key) {
            var gate = deleteGate;
            if (gate != null) gate.block();
            if (failDelete.getAndSet(false)) throw new Rejected(Failure.UNAVAILABLE);
            deletions.incrementAndGet();
            objects.remove(key);
        }

        void replaceMarker(String key, String marker) {
            objects.computeIfPresent(key, (ignored, stored) -> {
                var metadata = stored.metadata();
                return new Stored(new Metadata(metadata.sizeBytes(), metadata.mimeType(), metadata.etag(), marker),
                        stored.bytes());
            });
        }

        private Multipart require(String key, String multipartId) {
            var upload = pending.get(key);
            if (upload == null || !upload.id().equals(multipartId)) throw new Rejected(Failure.MISSING_UPLOAD);
            return upload;
        }
    }

    static final class Scanner implements UploadScanner {
        enum Mode { CLEAN, REJECTED, UNAVAILABLE, INCOMPLETE }
        volatile Mode mode = Mode.CLEAN;
        volatile Gate gate;

        @Override
        public Verdict scan(InputStream bytes, long sizeBytes) throws IOException {
            var paused = gate;
            if (paused != null) paused.block();
            if (mode == Mode.UNAVAILABLE) throw new IOException("Fixture scanner offline");
            if (mode == Mode.REJECTED) return Verdict.REJECTED;
            if (mode == Mode.INCOMPLETE) return Verdict.CLEAN;
            if (bytes.transferTo(OutputStream.nullOutputStream()) != sizeBytes) {
                throw new IOException("Fixture content truncated");
            }
            return Verdict.CLEAN;
        }
    }

    static final class Gate implements AutoCloseable {
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);

        void block() {
            entered.countDown();
            await(released);
        }

        void awaitEntry() {
            await(entered);
        }

        @Override
        public void close() {
            released.countDown();
        }

        private static void await(CountDownLatch signal) {
            try {
                if (!signal.await(15, TimeUnit.SECONDS)) throw new AssertionError("Fixture gate timed out");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError(interrupted);
            }
        }
    }
}
