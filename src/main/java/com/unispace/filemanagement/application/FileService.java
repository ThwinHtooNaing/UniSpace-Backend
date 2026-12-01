package com.unispace.filemanagement.application;

import static com.unispace.audit.application.AuditWriter.FileAction.*;
import static com.unispace.filemanagement.application.FileService.Failure.*;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.unispace.audit.application.AuditWriter;
import com.unispace.audit.application.AuditWriter.FileAction;
import com.unispace.channel.persistence.ChannelStore;
import com.unispace.filemanagement.persistence.FileStore;
import com.unispace.filemanagement.persistence.FileStore.File;
import com.unispace.filemanagement.persistence.FileStore.Progress;
import com.unispace.filemanagement.persistence.FileStore.Sort;
import com.unispace.identity.application.AuthenticationStateService;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.identity.application.AuthenticationStateService.DisabledAccountException;
import com.unispace.identity.application.AuthenticationStateService.Role;
import com.unispace.notification.application.NotificationOutbox;
import com.unispace.notification.application.NotificationOutbox.Kind;
import com.unispace.notification.application.NotificationOutbox.Notice;
import com.unispace.uploads.application.UploadRules;
import com.unispace.uploads.application.UploadStorage;
import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@ConditionalOnProperty(name = "unispace.uploads.enabled", havingValue = "true")
public class FileService {
    private static final Duration GRANT_LIFETIME = Duration.ofMinutes(2);
    private static final int NAME_ATTEMPTS = 10_000;

    public enum Failure {
        FILE_ACCESS_DENIED, FILE_NOT_FOUND, CHANNEL_NOT_FOUND, FILE_STATE_CONFLICT, FILE_CHANGED,
        FILE_CURSOR_STALE, INVALID_FILENAME, NAME_CONFLICT, INVALID_VIDEO_POSITION, UNSUPPORTED_MEDIA,
        OBJECT_UNAVAILABLE, FILE_SERVICE_UNAVAILABLE
    }

    public static final class Rejected extends RuntimeException {
        private final Failure failure;

        public Rejected(Failure failure) {
            super(failure.name());
            this.failure = failure;
        }

        public Failure failure() { return failure; }
    }

    public enum Preview { PDF_ORIGINAL, PRESENTATION_FALLBACK, UNSUPPORTED }

    public record Metadata(String fileId, String channelId, String uploaderId, String filename, String category,
                           String mimeType, long sizeBytes, BigInteger durationMs, String state, Instant createdAt,
                           Instant updatedAt, Instant publishedAt, Instant trashedAt, Instant trashExpiresAt,
                           @JsonInclude(JsonInclude.Include.NON_NULL) String uploaderDisplayName) {
        private static Metadata from(File file, String uploaderDisplayName) {
            return new Metadata(file.id().toString(), file.channel().toString(), file.uploader().toString(),
                    file.filename(), file.category(), file.mimeType(), file.size(), file.durationMs(), file.state(),
                    utc(file.createdAt()), utc(file.updatedAt()), utc(file.publishedAt()), utc(file.trashedAt()),
                    utc(file.trashDeadline()), uploaderDisplayName);
        }

        private static Instant utc(LocalDateTime time) {
            return time == null ? null : time.toInstant(ZoneOffset.UTC);
        }
    }

    public record Page(List<Metadata> items, String nextCursor) {}
    public record PreviewInfo(Preview availability) {}
    public enum Deletion { DELETION_PENDING }

    private final FileStore files;
    private final ChannelStore channels;
    private final AuthenticationStateService authentication;
    private final ObjectProvider<UploadStorage> storageProvider;
    private final AuditWriter audit;
    private final NotificationOutbox notices;
    private final TransactionTemplate transaction;

    public FileService(FileStore files, ChannelStore channels, AuthenticationStateService authentication,
                       ObjectProvider<UploadStorage> storageProvider, AuditWriter audit, NotificationOutbox notices,
                       PlatformTransactionManager manager) {
        this.files = files;
        this.channels = channels;
        this.authentication = authentication;
        this.storageProvider = storageProvider;
        this.audit = audit;
        this.notices = notices;
        transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public Page list(AccessSession access, BigInteger channel, String query, String category, Sort sort,
                     BigInteger after, int limit) {
        return tx(() -> {
            var role = requireRole(access);
            lockChannel(channel, false);
            if (!canRead(access, role, channel)) throw new Rejected(FILE_ACCESS_DENIED);
            var uploader = sort == Sort.TRASHED && !managesAll(role) ? access.userId() : null;
            var page = files.page(channel, uploader, query, category, sort, after, limit);
            if (!page.validCursor()) throw new Rejected(FILE_CURSOR_STALE);
            var visibleFiles = page.items().subList(0, Math.min(limit, page.items().size()));
            var uploaderIds = visibleFiles.stream().map(File::uploader).distinct().toList();
            var names = files.uploaderDisplayNames(uploaderIds);
            var items = visibleFiles.stream().map(file -> Metadata.from(file, names.get(file.uploader()))).toList();
            return new Page(items, page.items().size() > limit ? items.getLast().fileId() : null);
        });
    }

    public Metadata metadata(AccessSession access, BigInteger id) {
        return tx(() -> metadata(active(access, id)));
    }

    private Metadata metadata(File file) {
        var uploader = file.uploader();
        return Metadata.from(file, files.uploaderDisplayNames(List.of(uploader)).get(uploader));
    }

    public UploadStorage.Authorization grant(AccessSession access, BigInteger id, boolean download) {
        var snapshot = tx(() -> active(access, id));
        var storage = storage();
        var object = inspect(storage, snapshot);
        // Remote inspection runs outside the transaction. Reauthorize immediately before issuing the grant.
        return tx(() -> {
            var current = active(access, id);
            requireSameFile(snapshot, current);
            try {
                return storage.authorizeRead(current.key(), object.etag(), current.filename(), download, GRANT_LIFETIME);
            } catch (UploadStorage.Rejected unavailable) {
                throw new Rejected(FILE_SERVICE_UNAVAILABLE);
            }
        });
    }

    public PreviewInfo preview(AccessSession access, BigInteger id) {
        return tx(() -> new PreviewInfo(switch (active(access, id).category()) {
            case "PDF" -> Preview.PDF_ORIGINAL;
            case "PRESENTATION" -> Preview.PRESENTATION_FALLBACK;
            default -> Preview.UNSUPPORTED;
        }));
    }

    public Progress progress(AccessSession access, BigInteger id) {
        return tx(() -> {
            var file = active(access, id);
            requireVideo(file);
            return files.progress(access.userId(), id);
        });
    }

    public Progress saveProgress(AccessSession access, BigInteger id, long position, boolean completed) {
        return tx(() -> {
            var file = active(access, id);
            requireVideo(file);
            if (position < 0 || file.durationMs() != null && BigInteger.valueOf(position).compareTo(file.durationMs()) > 0) {
                throw new Rejected(INVALID_VIDEO_POSITION);
            }
            long resume = completed ? 0 : position;
            files.saveProgress(access.userId(), id, resume, completed);
            return new Progress(resume, completed);
        });
    }

    public Metadata rename(AccessSession access, BigInteger id, String filename) {
        return tx(() -> {
            var file = manageable(access, id, null);
            requireState(file, "ACTIVE");
            String name = UploadRules.validateFilename(filename);
            if (!extension(file.filename()).equalsIgnoreCase(extension(name))) throw new Rejected(INVALID_FILENAME);
            String selected = availableName(file, file.channel(), name);
            if (selected.equals(file.filename())) return metadata(file);
            files.activate(file, file.channel(), selected);
            changed(access, file, FILE_RENAMED, null, Kind.FILE_RENAMED);
            return metadata(find(id));
        });
    }

    public Metadata move(AccessSession access, BigInteger id, BigInteger destination) {
        return tx(() -> {
            var file = manageable(access, id, destination);
            requireState(file, "ACTIVE");
            if (destination.equals(file.channel())) return metadata(file);
            files.activate(file, destination, availableName(file, destination, file.filename()));
            changed(access, file, FILE_MOVED, destination, Kind.FILE_MOVED);
            return metadata(find(id));
        });
    }

    public Metadata trash(AccessSession access, BigInteger id) {
        return tx(() -> {
            var file = manageable(access, id, null);
            if (file.state().equals("TRASHED")) {
                requireRestorable(file);
                return metadata(file);
            }
            requireState(file, "ACTIVE");
            files.trash(file);
            changed(access, file, FILE_TRASHED, null, Kind.FILE_TRASHED);
            return metadata(find(id));
        });
    }

    public Metadata restore(AccessSession access, BigInteger id) {
        var snapshot = tx(() -> {
            var file = manageable(access, id, null);
            requireRestorable(file);
            return file;
        });
        inspect(storage(), snapshot);
        return tx(() -> {
            var file = manageable(access, id, null);
            requireRestorable(file);
            requireSameFile(snapshot, file);
            files.activate(file, file.restoreChannel(), availableName(file, file.restoreChannel(), file.filename()));
            changed(access, file, FILE_RESTORED, file.restoreChannel(), Kind.FILE_RESTORED);
            return metadata(find(id));
        });
    }

    public Deletion delete(AccessSession access, BigInteger id) {
        return tx(() -> {
            var file = manageable(access, id, null);
            if (!file.state().equals("DELETION_PENDING")) {
                if (!file.state().equals("ACTIVE")) requireState(file, "TRASHED");
                var change = UUID.randomUUID();
                files.requestDeletion(file, change);
                audit.recordFileChange(access.userId(), FILE_DELETION_REQUESTED, id, file.channel(), null, change);
            }
            return Deletion.DELETION_PENDING;
        });
    }

    private File active(AccessSession access, BigInteger id) {
        var role = requireRole(access);
        var candidate = find(id);
        if (!channels.lockChannel(candidate.channel(), false) || !canRead(access, role, candidate.channel())) {
            throw new Rejected(FILE_NOT_FOUND);
        }
        var file = locked(candidate, false);
        if (!file.state().equals("ACTIVE")) throw new Rejected(FILE_NOT_FOUND);
        return file;
    }

    private File manageable(AccessSession access, BigInteger id, BigInteger destination) {
        var role = requireRole(access);
        if (destination != null && !managesAll(role)) throw new Rejected(FILE_ACCESS_DENIED);
        var candidate = find(id);
        var source = candidate.channel();
        if (destination != null && destination.compareTo(source) < 0) {
            lockChannel(destination, true);
            lockChannel(source, true);
        } else {
            lockChannel(source, true);
            if (destination != null && !destination.equals(source)) lockChannel(destination, true);
        }
        if (!canRead(access, role, source)) throw new Rejected(FILE_NOT_FOUND);
        var file = locked(candidate, true);
        if (!managesAll(role) && !access.userId().equals(file.uploader())) throw new Rejected(FILE_ACCESS_DENIED);
        if (destination != null && !canRead(access, role, destination)) throw new Rejected(FILE_ACCESS_DENIED);
        return file;
    }

    private Role requireRole(AccessSession access) {
        if (access == null) throw new Rejected(FILE_ACCESS_DENIED);
        try {
            return authentication.lockAccessRole(access.userId(), access.sessionId())
                    .orElseThrow(() -> new Rejected(FILE_ACCESS_DENIED));
        } catch (DisabledAccountException disabled) {
            throw new Rejected(FILE_ACCESS_DENIED);
        }
    }

    private boolean canRead(AccessSession access, Role role, BigInteger channel) {
        // FR-101 through FR-103 explicitly grant cross-channel viewing to these staff roles.
        return role != Role.STUDENT || channels.membership(access.userId())
                .filter(membership -> channel.equals(membership.channelId())).isPresent();
    }

    private static boolean managesAll(Role role) {
        return role == Role.MANAGEMENT || role == Role.ADMIN;
    }

    private void lockChannel(BigInteger channel, boolean exclusive) {
        if (!channels.lockChannel(channel, exclusive)) throw new Rejected(CHANNEL_NOT_FOUND);
    }

    private File find(BigInteger id) {
        return files.find(id).orElseThrow(() -> new Rejected(FILE_NOT_FOUND));
    }

    private File locked(File candidate, boolean exclusive) {
        var file = files.lock(candidate.id(), exclusive).orElseThrow(() -> new Rejected(FILE_NOT_FOUND));
        if (!Objects.equals(candidate.channel(), file.channel())) {
            throw new Rejected(exclusive ? FILE_CHANGED : FILE_NOT_FOUND);
        }
        return file;
    }

    private void requireRestorable(File file) {
        requireState(file, "TRASHED");
        var now = files.now();
        if (!file.channel().equals(file.restoreChannel()) || file.trashDeadline() == null
                || file.trashedAt().isAfter(now) || !now.isBefore(file.trashDeadline())) {
            throw new Rejected(FILE_STATE_CONFLICT);
        }
    }

    private static void requireState(File file, String state) {
        if (!file.state().equals(state)) throw new Rejected(FILE_STATE_CONFLICT);
    }

    private static void requireSameFile(File snapshot, File current) {
        if (!snapshot.equals(current)) throw new Rejected(FILE_CHANGED);
    }

    private static void requireVideo(File file) {
        if (!file.category().equals("VIDEO")) throw new Rejected(UNSUPPORTED_MEDIA);
    }

    private UploadStorage storage() {
        var storage = storageProvider.getIfAvailable();
        if (storage == null) throw new Rejected(FILE_SERVICE_UNAVAILABLE);
        return storage;
    }

    private static UploadStorage.Metadata inspect(UploadStorage storage, File file) {
        try {
            return storage.inspect(file.key()).filter(object -> objectMatches(file, object))
                    .orElseThrow(() -> new Rejected(OBJECT_UNAVAILABLE));
        } catch (UploadStorage.Rejected unavailable) {
            throw new Rejected(FILE_SERVICE_UNAVAILABLE);
        }
    }

    static boolean objectMatches(File file, UploadStorage.Metadata object) {
        return file.key().equals(object.uploadMarker()) && file.size() == object.sizeBytes()
                && file.mimeType().equalsIgnoreCase(object.mimeType())
                && object.etag() != null && !object.etag().isBlank();
    }

    private String availableName(File file, BigInteger destination, String name) {
        if (!files.nameUsed(destination, file.id(), name)) return name;
        String extension = extension(name);
        String stem = name.substring(0, name.length() - extension.length());
        for (int suffix = 1; suffix < NAME_ATTEMPTS; suffix++) {
            String marker = " (" + suffix + ")";
            int maxStem = 255 - extension.length() - marker.length();
            String bounded = stem.substring(0, stem.offsetByCodePoints(0,
                    Math.min(stem.codePointCount(0, stem.length()), maxStem)));
            String candidate = UploadRules.withSuffix(bounded + extension, suffix);
            if (!files.nameUsed(destination, file.id(), candidate)) return candidate;
        }
        throw new Rejected(NAME_CONFLICT);
    }

    private static String extension(String name) {
        return name.substring(name.lastIndexOf('.'));
    }

    private void changed(AccessSession access, File file, FileAction action, BigInteger destination, Kind kind) {
        var change = UUID.randomUUID();
        audit.recordFileChange(access.userId(), action, file.id(), file.channel(), destination, change);
        notices.enqueue(change, new Notice(kind, file.uploader(), file.id()));
    }

    private <T> T tx(Supplier<T> work) {
        return transaction.execute(status -> work.get());
    }
}
