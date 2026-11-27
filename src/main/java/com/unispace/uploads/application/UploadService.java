package com.unispace.uploads.application;

import com.unispace.audit.application.AuditWriter;
import com.unispace.audit.application.AuditWriter.Action;
import com.unispace.audit.application.AuditWriter.UploadWorkflowAction;
import com.unispace.channel.persistence.ChannelStore;
import com.unispace.identity.application.AuthenticationStateService;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.identity.application.AuthenticationStateService.DisabledAccountException;
import com.unispace.identity.application.AuthenticationStateService.Role;
import com.unispace.notification.application.NotificationOutbox;
import com.unispace.notification.application.NotificationOutbox.Kind;
import com.unispace.notification.application.NotificationOutbox.Notice;
import com.unispace.uploads.application.UploadView.Reason;
import com.unispace.uploads.application.UploadView.State;
import com.unispace.uploads.persistence.UploadOperationLock;
import com.unispace.uploads.persistence.UploadStore;
import com.unispace.uploads.persistence.UploadStore.Upload;
import java.io.IOException;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@ConditionalOnProperty(name = "unispace.uploads.enabled", havingValue = "true")
public class UploadService {
    private static final Logger log = LoggerFactory.getLogger(UploadService.class);
    private static final Duration SESSION_LIFETIME = Duration.ofHours(24);
    private static final int URL_SECONDS = 120;
    private static final int PART_REFRESH_COOLDOWN_SECONDS = 2;
    private static final int MAX_ATTEMPTS = 8;
    private static final int MAX_FILENAME_ATTEMPTS = 10_000;

    public enum Failure {
        ACCESS_DENIED, UPLOAD_NOT_FOUND, CHANNEL_NOT_FOUND, UPLOAD_PERMISSION_REQUIRED, IDEMPOTENCY_CONFLICT,
        INVALID_PART_NUMBER, UPLOAD_EXPIRED, INVALID_UPLOAD_STATE, UPLOAD_SERVICE_UNAVAILABLE
    }

    public static final class Rejected extends RuntimeException {
        private final Failure failure;

        private Rejected(Failure failure) { this.failure = failure; }

        public Failure failure() { return failure; }
    }

    public record Created(UploadView view, boolean created) {}

    private final UploadStore store;
    private final ChannelStore channels;
    private final AuthenticationStateService authentication;
    private final AuditWriter audit;
    private final NotificationOutbox notices;
    private final UploadOperationLock operations;
    private final ObjectProvider<UploadStorage> storageProvider;
    private final ObjectProvider<UploadScanner> scannerProvider;
    private final TransactionTemplate transaction;

    public UploadService(UploadStore store, ChannelStore channels, AuthenticationStateService authentication,
                         AuditWriter audit, NotificationOutbox notices, UploadOperationLock operations,
                         ObjectProvider<UploadStorage> storage, ObjectProvider<UploadScanner> scanner,
                         PlatformTransactionManager transactionManager) {
        this.store = store;
        this.channels = channels;
        this.authentication = authentication;
        this.audit = audit;
        this.notices = notices;
        this.operations = operations;
        storageProvider = storage;
        scannerProvider = scanner;
        transaction = new TransactionTemplate(transactionManager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public Created create(AccessSession session, BigInteger channelId, UploadRules.Request request) {
        return inTransaction(() -> {
            var actor = actor(session);
            store.lockUser(actor);
            var role = requireSession(session);
            byte[] fingerprint = request.fingerprint(channelId);
            var existing = store.byKey(actor, request.idempotencyKey());
            if (existing.isPresent()) {
                var previous = existing.get();
                if (!MessageDigest.isEqual(fingerprint, previous.fingerprint())) throw reject(Failure.IDEMPOTENCY_CONFLICT);
                return new Created(view(previous), false);
            }
            channelLock(channelId, false);
            requirePermission(actor, role, channelId);
            storage();
            if (scannerProvider.getIfAvailable() == null) throw reject(Failure.UPLOAD_SERVICE_UNAVAILABLE);
            BigInteger id;
            try {
                id = store.insert(session, channelId, request, "uploads/" + UUID.randomUUID(), fingerprint,
                        store.now().plus(SESSION_LIFETIME));
            } catch (DuplicateKeyException conflict) {
                if (store.legacyKeyExists(actor, request.idempotencyKey())) {
                    throw reject(Failure.IDEMPOTENCY_CONFLICT);
                }
                throw conflict;
            }
            audit.record(actor, Action.UPLOAD_INITIATED, id, UUID.randomUUID());
            return new Created(view(find(id)), true);
        });
    }

    public UploadView get(AccessSession session, BigInteger id) {
        var candidate = inTransaction(() -> {
            var role = requireSession(session);
            var upload = owned(id, session);
            boolean refresh = upload.state() == State.UPLOADING && !upload.expired(store.now())
                    && !upload.updatedAt().plusSeconds(PART_REFRESH_COOLDOWN_SECONDS).isAfter(store.now())
                    && permitted(session.userId(), role, upload.channelId());
            return refresh ? upload : null;
        });
        if (candidate != null && storageProvider.getIfAvailable() != null) {
            operations.tryRun(candidate.objectKey(), () -> {
                refresh(candidate);
                return true;
            });
        }
        return inTransaction(() -> {
            requireSession(session);
            return view(owned(id, session));
        });
    }

    public UploadView.Page list(AccessSession session, BigInteger after, int limit) {
        return inTransaction(() -> {
            requireSession(session);
            var rows = store.ownerPage(session.userId(), after, limit + 1);
            var items = rows.stream().limit(limit).map(Upload::summary).toList();
            return new UploadView.Page(items, rows.size() > limit ? items.getLast().uploadId() : null);
        });
    }

    public UploadStorage.Authorization authorize(AccessSession session, BigInteger id, int part) {
        // The signature is local. Authorize under the same fences used by completion and cancellation.
        var authorization = inTransaction(() -> {
            var role = requireSession(session);
            var upload = owned(id, session);
            channelLock(upload.channelId(), false);
            requirePermission(session.userId(), role, upload.channelId());
            var current = locked(id);
            var now = store.now();
            long lifetime = Math.min(URL_SECONDS, Duration.between(now, current.expiresAt()).toSeconds() - 1);
            if (lifetime < 1) throw reject(Failure.UPLOAD_EXPIRED);
            if (current.state() != State.UPLOADING) throw reject(Failure.INVALID_UPLOAD_STATE);
            if (part < 1 || part > current.plan().partCount()) throw reject(Failure.INVALID_PART_NUMBER);
            if (current.dueAt() != null && current.dueAt().isAfter(now)) {
                throw reject(Failure.UPLOAD_SERVICE_UNAVAILABLE);
            }
            try {
                var signed = storage().authorize(current.objectKey(), current.multipartId(), part,
                        current.plan().sizeOf(part), Duration.ofSeconds(lifetime));
                if (current.dueAt() != null) store.partAuthorizationRetry(current, null);
                return signed;
            } catch (UploadStorage.Rejected | UploadService.Rejected unavailable) {
                store.partAuthorizationRetry(current, now.plusSeconds(PART_REFRESH_COOLDOWN_SECONDS));
                return null;
            }
        });
        // Persist the cooldown before returning the temporary HTTP error.
        if (authorization == null) throw reject(Failure.UPLOAD_SERVICE_UNAVAILABLE);
        return authorization;
    }

    public UploadView complete(AccessSession session, BigInteger id) {
        return inTransaction(() -> {
            var role = requireSession(session);
            var upload = owned(id, session);
            if (upload.state() == State.COMPLETED) return view(upload);
            if (upload.state().terminal()) throw reject(Failure.INVALID_UPLOAD_STATE);
            channelLock(upload.channelId(), false);
            requirePermission(session.userId(), role, upload.channelId());
            return requestCompletion(session, locked(id));
        });
    }

    public UploadView cancel(AccessSession session, BigInteger id) {
        return inTransaction(() -> {
            requireSession(session);
            owned(id, session);
            var upload = locked(id);
            if (upload.state() == State.CANCELLED) return view(upload);
            if (upload.state() != State.UPLOADING && upload.state() != State.INITIATED) {
                throw reject(Failure.INVALID_UPLOAD_STATE);
            }
            store.terminal(upload, State.CANCELLED, null);
            audit.record(session.userId(), Action.UPLOAD_CANCELLED, id, UUID.randomUUID());
            return view(find(id));
        });
    }

    public UploadView retry(AccessSession session, BigInteger id) {
        boolean refresh = inTransaction(() -> {
            var role = requireSession(session);
            var upload = owned(id, session);
            if (upload.state().terminal()) return false;
            channelLock(upload.channelId(), false);
            requirePermission(session.userId(), role, upload.channelId());
            upload = locked(id);
            if (upload.state().terminal()) return false;
            checkExpiry(upload);
            if (upload.state() == State.VERIFYING) requestCompletion(session, upload);
            return upload.state() == State.UPLOADING;
        });
        if (refresh) return get(session, id);
        return inTransaction(() -> {
            requireSession(session);
            return view(owned(id, session));
        });
    }

    private UploadView requestCompletion(AccessSession session, Upload upload) {
        if (upload.state() == State.COMPLETED) return view(upload);
        checkExpiry(upload);
        if (upload.state() != State.UPLOADING && upload.state() != State.VERIFYING) {
            throw reject(Failure.INVALID_UPLOAD_STATE);
        }
        if (upload.state() == State.UPLOADING || !session.sessionId().equals(upload.completionSessionId())
                || upload.reason() == Reason.AUTHORIZATION_REQUIRED) {
            store.requestCompletion(upload, session);
            return view(find(upload.id()));
        }
        return view(upload);
    }

    /** Processes one bounded batch. Durable deadlines remain in MySQL across restarts. */
    public void reconcile() {
        if (storageProvider.getIfAvailable() == null) return;
        for (var id : store.due(10)) {
            try {
                var upload = store.find(id).orElse(null);
                if (upload != null && upload.objectKey() != null) {
                    operations.tryRun(upload.objectKey(), () -> {
                        reconcile(id);
                        return true;
                    });
                }
            } catch (RuntimeException failure) {
                log.warn("Upload {} reconciliation deferred ({})", id, failure.getClass().getSimpleName());
            }
        }
    }

    private void reconcile(BigInteger id) {
        var upload = inTransaction(() -> {
            var current = locked(id);
            var now = store.now();
            if (!current.state().terminal() && current.expired(now)) {
                fail(current, Reason.EXPIRED);
                return find(id);
            }
            return current.dueAt() != null && !current.dueAt().isAfter(now) ? current : null;
        });
        if (upload == null) return;
        try {
            if (upload.cleanupPending()) {
                cleanup(upload);
            } else if (upload.state() == State.INITIATED) {
                initialize(upload);
            } else if (upload.state() == State.VERIFYING) {
                verifyAndPublish(upload);
            }
        } catch (UploadStorage.Rejected failure) {
            if (upload.state() == State.VERIFYING && failure.failure() == UploadStorage.Failure.MISSING_UPLOAD) {
                transitionFailed(upload, Reason.REMOTE_UPLOAD_LOST);
                return;
            }
            if (!upload.cleanupPending() && failure.failure() == UploadStorage.Failure.CONFIGURATION) {
                transitionFailed(upload, Reason.STORAGE_UNAVAILABLE);
                return;
            }
            defer(upload, Reason.STORAGE_UNAVAILABLE);
        } catch (IOException verificationFailure) {
            defer(upload, Reason.VERIFICATION_UNAVAILABLE);
        } catch (DataAccessException databaseUnavailable) {
            defer(upload, Reason.VERIFICATION_UNAVAILABLE);
        }
    }

    private void initialize(Upload upload) {
        var storage = storage();
        // A listing alone cannot establish ownership after an ambiguous creation response.
        if (!storage.multipartUploads(upload.objectKey()).isEmpty()) {
            throw new UploadStorage.Rejected(UploadStorage.Failure.PRECONDITION);
        }
        String multipartId = storage.initiate(upload.objectKey(), upload.mimeType());
        if (!MultipartUploadId.isValid(multipartId)) {
            throw new UploadStorage.Rejected(UploadStorage.Failure.CONFIGURATION);
        }
        inTransaction(() -> {
            var current = locked(upload.id());
            if (current.state() == State.INITIATED) {
                store.uploading(current, multipartId);
                if (current.expired(store.now())) fail(current, Reason.EXPIRED);
            } else if (current.cleanupPending() && current.multipartId() == null) {
                // Cancellation can commit while the provider is still creating the session.
                store.recordMultipartForCleanup(current, multipartId);
            }
            return true;
        });
    }

    private void refresh(Upload upload) {
        var latest = inTransaction(() -> {
            var current = locked(upload.id());
            var now = store.now();
            if (current.state() != State.UPLOADING || current.expired(now)
                    || current.updatedAt().plusSeconds(PART_REFRESH_COOLDOWN_SECONDS).isAfter(now)) return null;
            store.touch(current);
            return current;
        });
        if (latest == null) return;
        try {
            var confirmed = latest.plan().confirmed(storage().parts(latest.objectKey(), latest.multipartId()));
            inTransaction(() -> {
                var current = locked(latest.id());
                if (current.state() == State.UPLOADING) store.snapshot(current, confirmed);
                return true;
            });
        } catch (UploadStorage.Rejected failure) {
            if (failure.failure() == UploadStorage.Failure.MISSING_UPLOAD) {
                transitionFailed(latest, Reason.REMOTE_UPLOAD_LOST);
            } else {
                throw reject(Failure.UPLOAD_SERVICE_UNAVAILABLE);
            }
        }
    }

    private void verifyAndPublish(Upload upload) throws IOException {
        if (!inTransaction(() -> verificationAllowed(upload))) return;
        var storage = storage();
        var metadata = storage.inspect(upload.objectKey());
        if (metadata.isEmpty()) {
            try {
                var parts = upload.plan().confirmed(storage.parts(upload.objectKey(), upload.multipartId()));
                if (!inTransaction(() -> prepareVerifiedParts(upload, parts))) return;
                storage.complete(upload.objectKey(), upload.multipartId(), parts);
            } catch (UploadStorage.Rejected failed) {
                if (failed.failure() != UploadStorage.Failure.INVALID_PARTS
                        && failed.failure() != UploadStorage.Failure.MISSING_UPLOAD
                        && failed.failure() != UploadStorage.Failure.PRECONDITION) throw failed;
                metadata = storage.inspect(upload.objectKey());
                if (metadata.isEmpty()) {
                    if (failed.failure() == UploadStorage.Failure.INVALID_PARTS) {
                        inTransaction(() -> {
                            var current = locked(upload.id());
                            if (current.state() == State.VERIFYING) store.awaitingParts(current);
                            return true;
                        });
                        return;
                    }
                    throw failed;
                }
            }
            if (metadata.isEmpty()) metadata = storage.inspect(upload.objectKey());
        }
        if (metadata.isEmpty()) throw new UploadStorage.Rejected(UploadStorage.Failure.UNAVAILABLE);
        var object = metadata.get();
        if (!upload.objectKey().equals(object.uploadMarker()) || object.sizeBytes() != upload.plan().sizeBytes()
                || !upload.mimeType().equals(object.mimeType()) || object.etag() == null || object.etag().isBlank()) {
            transitionFailed(upload, Reason.OBJECT_MISMATCH);
            return;
        }
        var scanner = scannerProvider.getIfAvailable();
        if (scanner == null) throw new IOException("Scanner unavailable");
        var extension = upload.filename().substring(upload.filename().lastIndexOf('.') + 1);
        var format = UploadRules.Format.valueOf(extension.toUpperCase(java.util.Locale.ROOT));
        try (var bytes = storage.read(upload.objectKey(), object.etag())) {
            if (!UploadContent.verify(format, bytes, upload.plan().sizeBytes(), scanner)) {
                transitionFailed(upload, Reason.CONTENT_REJECTED);
                return;
            }
        }
        if (!metadata.equals(storage.inspect(upload.objectKey()))) {
            transitionFailed(upload, Reason.OBJECT_MISMATCH);
            return;
        }
        publish(upload);
    }

    private boolean prepareVerifiedParts(Upload upload, List<UploadStorage.Part> parts) {
        var current = locked(upload.id());
        if (current.state() != State.VERIFYING) return false;
        store.snapshot(current, parts);
        if (parts.size() == current.plan().partCount()) return true;
        store.awaitingParts(current);
        return false;
    }

    private boolean verificationAllowed(Upload upload) {
        var session = completionSession(upload);
        var role = currentRole(session);
        boolean channelExists = channels.lockChannel(upload.channelId(), false);
        var current = locked(upload.id());
        return recheckVerification(upload, current, role, channelExists);
    }

    private boolean recheckVerification(Upload checked, Upload current, Optional<Role> role, boolean channelExists) {
        if (current.state() != State.VERIFYING || !checked.completionSessionId().equals(current.completionSessionId())) {
            return false;
        }
        if (current.expired(store.now())) {
            fail(current, Reason.EXPIRED);
        } else if (role.isEmpty()) {
            store.awaitingSession(current);
        } else if (!channelExists || !permitted(current.userId(), role.get(), current.channelId())) {
            fail(current, Reason.UPLOAD_PERMISSION_LOST);
        } else {
            return true;
        }
        return false;
    }

    private void publish(Upload upload) {
        inTransaction(() -> {
            var role = currentRole(completionSession(upload));
            boolean channelExists = channels.lockChannel(upload.channelId(), true);
            var current = locked(upload.id());
            if (!recheckVerification(upload, current, role, channelExists)) return false;
            for (int suffix = 0; suffix < MAX_FILENAME_ATTEMPTS; suffix++) {
                var filename = UploadRules.withSuffix(current.filename(), suffix);
                if (store.nameUsed(current.channelId(), filename)) continue;
                try {
                    store.publish(current, filename);
                } catch (DuplicateKeyException alreadyAllocated) {
                    if (store.nameUsed(current.channelId(), filename)) continue;
                    throw alreadyAllocated;
                }
                var change = UUID.randomUUID();
                audit.record(current.userId(), Action.UPLOAD_COMPLETED, current.id(), change);
                audit.record(current.userId(), Action.FILE_PUBLISHED, current.fileId(), change);
                notices.enqueue(change, new Notice(Kind.UPLOAD_COMPLETED, current.userId(), current.fileId()));
                return true;
            }
            throw new IllegalStateException("Unable to allocate a unique upload filename");
        });
    }

    private void cleanup(Upload upload) {
        var candidate = inTransaction(() -> {
            var current = locked(upload.id());
            if (!current.cleanupPending()) return null;
            if (current.publishedAt() != null || !current.channelId().equals(current.liveChannelId())
                    || !(current.fileStatus().equals("PROCESSING") || current.fileStatus().equals("PENDING"))) {
                throw new IllegalStateException("Upload cleanup ownership could not be verified");
            }
            return current;
        });
        if (candidate == null) return;
        String key = candidate.objectKey();
        var storage = storage();
        String recordedId = candidate.multipartId();
        if (recordedId != null && storage.multipartExists(key, recordedId)) storage.abort(key, recordedId);
        if (!storage.multipartUploads(key).isEmpty()) throw new UploadStorage.Rejected(UploadStorage.Failure.UNAVAILABLE);
        var object = storage.inspect(key);
        if (object.isPresent()) {
            if (!key.equals(object.get().uploadMarker())) throw new UploadStorage.Rejected(UploadStorage.Failure.PRECONDITION);
            storage.delete(key);
            if (storage.inspect(key).isPresent()) throw new UploadStorage.Rejected(UploadStorage.Failure.UNAVAILABLE);
        }
        inTransaction(() -> {
            channelLock(candidate.channelId(), true);
            var current = locked(candidate.id());
            if (current.cleanupPending() && key.equals(current.objectKey())) {
                store.detach(current);
                audit.recordUploadWorkflow(UploadWorkflowAction.UPLOAD_CLEANUP_CONFIRMED,
                        current.id(), current.userId(), UUID.randomUUID());
            }
            return true;
        });
    }

    private void defer(Upload attempted, Reason reason) {
        log.warn("Upload {} storage work deferred ({})", attempted.id(), reason);
        inTransaction(() -> {
            var current = locked(attempted.id());
            if (current.state() != attempted.state() || !java.util.Objects.equals(current.dueAt(), attempted.dueAt())) {
                return false;
            }
            int attempts = current.attempts();
            if (!current.cleanupPending() && attempts + 1 >= MAX_ATTEMPTS) {
                fail(current, reason);
            } else {
                // After the bounded fast retry series, unresolved cleanup is checked once a day.
                long seconds = attempts >= MAX_ATTEMPTS ? 86_400 : 5L << attempts;
                store.defer(current, current.cleanupPending() ? null : reason, store.now().plusSeconds(seconds));
            }
            return true;
        });
    }

    private void transitionFailed(Upload attempted, Reason reason) {
        inTransaction(() -> {
            var current = locked(attempted.id());
            if (!current.state().terminal() && current.state() == attempted.state()) fail(current, reason);
            return true;
        });
    }

    private void fail(Upload upload, Reason reason) {
        store.terminal(upload, State.FAILED, reason);
        var change = UUID.randomUUID();
        audit.recordUploadWorkflow(UploadWorkflowAction.UPLOAD_FAILED, upload.id(), upload.userId(), change);
        notices.enqueue(change, new Notice(Kind.UPLOAD_FAILED, upload.userId(), upload.id()));
    }

    private static AccessSession completionSession(Upload upload) {
        return new AccessSession(upload.userId(), upload.completionSessionId());
    }

    private UploadView view(Upload upload) {
        return new UploadView(upload.summary(), store.confirmed(upload.id()));
    }

    private Role requireSession(AccessSession session) {
        return currentRole(session).orElseThrow(() -> reject(Failure.ACCESS_DENIED));
    }

    private Optional<Role> currentRole(AccessSession session) {
        var user = actor(session);
        try {
            return authentication.lockAccessRole(user, session.sessionId());
        } catch (DisabledAccountException disabled) {
            return Optional.empty();
        }
    }

    private static BigInteger actor(AccessSession session) {
        if (session == null) throw reject(Failure.ACCESS_DENIED);
        return session.userId();
    }

    private boolean permitted(BigInteger user, Role role, BigInteger channel) {
        return switch (role) {
            case STUDENT -> channels.membership(user).filter(m -> channel.equals(m.channelId())).isPresent();
            case SUB_MANAGEMENT, MANAGEMENT, ADMIN -> true; // FR-101 through FR-103.
        };
    }

    private void requirePermission(BigInteger user, Role role, BigInteger channel) {
        if (!permitted(user, role, channel)) throw reject(Failure.UPLOAD_PERMISSION_REQUIRED);
    }

    private void channelLock(BigInteger channel, boolean exclusive) {
        if (!channels.lockChannel(channel, exclusive)) throw reject(Failure.CHANNEL_NOT_FOUND);
    }

    private void checkExpiry(Upload upload) {
        if (upload.expired(store.now())) throw reject(Failure.UPLOAD_EXPIRED);
    }

    private Upload owned(BigInteger id, AccessSession session) {
        return store.find(id).filter(upload -> session.userId().equals(upload.userId()))
                .orElseThrow(() -> reject(Failure.UPLOAD_NOT_FOUND));
    }

    private Upload find(BigInteger id) {
        return store.find(id).orElseThrow(() -> reject(Failure.UPLOAD_NOT_FOUND));
    }

    private Upload locked(BigInteger id) {
        return store.lock(id).orElseThrow(() -> reject(Failure.UPLOAD_NOT_FOUND));
    }

    private UploadStorage storage() {
        var storage = storageProvider.getIfAvailable();
        if (storage == null) throw reject(Failure.UPLOAD_SERVICE_UNAVAILABLE);
        return storage;
    }

    private <T> T inTransaction(Supplier<T> operation) {
        return transaction.execute(status -> operation.get());
    }

    private static Rejected reject(Failure failure) { return new Rejected(failure); }
}
