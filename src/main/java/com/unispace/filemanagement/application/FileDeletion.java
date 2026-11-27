package com.unispace.filemanagement.application;

import static com.unispace.audit.application.AuditWriter.FileAction.FILE_DELETION_CONFIRMED;
import static com.unispace.audit.application.AuditWriter.FileAction.FILE_TRASH_EXPIRED;

import com.unispace.audit.application.AuditWriter;
import com.unispace.channel.persistence.ChannelStore;
import com.unispace.filemanagement.persistence.FileStore;
import com.unispace.filemanagement.persistence.FileStore.File;
import com.unispace.notification.application.NotificationOutbox;
import com.unispace.notification.application.NotificationOutbox.Kind;
import com.unispace.notification.application.NotificationOutbox.Notice;
import com.unispace.uploads.application.UploadStorage;
import com.unispace.uploads.persistence.UploadOperationLock;
import java.math.BigInteger;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@ConditionalOnProperty(name = "unispace.uploads.enabled", havingValue = "true")
public class FileDeletion {
    private static final Logger LOG = LoggerFactory.getLogger(FileDeletion.class);
    private static final int BATCH_SIZE = 20;

    private final FileStore files;
    private final ChannelStore channels;
    private final AuditWriter audit;
    private final NotificationOutbox notices;
    private final ObjectProvider<UploadStorage> storageProvider;
    private final UploadOperationLock operations;
    private final TransactionTemplate transaction;

    public FileDeletion(FileStore files, ChannelStore channels, AuditWriter audit, NotificationOutbox notices,
                        ObjectProvider<UploadStorage> storageProvider, UploadOperationLock operations,
                        PlatformTransactionManager manager) {
        this.files = files;
        this.channels = channels;
        this.audit = audit;
        this.notices = notices;
        this.storageProvider = storageProvider;
        this.operations = operations;
        transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public void reconcile() {
        for (var id : files.expiredTrash(BATCH_SIZE)) {
            try {
                expire(id);
            } catch (RuntimeException failure) {
                LOG.warn("Trash expiry deferred for file {}", id);
            }
        }
        var storage = storageProvider.getIfAvailable();
        if (storage == null) return;
        for (var id : files.dueDeletions(BATCH_SIZE)) {
            try {
                files.find(id).filter(file -> file.state().equals("DELETION_PENDING")).ifPresent(file ->
                        operations.tryRun(file.key(), () -> {
                            try {
                                remove(file, storage);
                            } catch (RuntimeException failure) {
                                LOG.warn("Storage deletion deferred for file {}", id);
                                files.deferDeletion(id);
                            }
                            return true;
                        }));
            } catch (RuntimeException failure) {
                LOG.warn("Deletion coordination unavailable for file {}", id);
            }
        }
    }

    private void expire(BigInteger id) {
        tx(() -> {
            var candidate = files.find(id).orElse(null);
            if (candidate == null) return null;
            var file = lockFile(candidate);
            if (file == null || !file.state().equals("TRASHED") || file.trashDeadline() == null
                    || !file.channel().equals(file.restoreChannel()) || files.now().isBefore(file.trashDeadline())) {
                return null;
            }
            var change = UUID.randomUUID();
            files.requestDeletion(file, change);
            audit.recordFileChange(null, FILE_TRASH_EXPIRED, id, file.channel(), null, change);
            return null;
        });
    }

    private void remove(File candidate, UploadStorage storage) {
        var work = tx(() -> {
            var file = lockFile(candidate);
            return validPending(file, candidate) ? files.dueDeletion(file.id()).orElse(null) : null;
        });
        if (work == null) return;

        // The key is unique in MySQL, minted by B6 and never reassigned. Hold B6's exact-key
        // advisory lock during remote work, with all row locks released.
        var object = storage.inspect(candidate.key());
        if (object.isPresent()) {
            if (!FileService.objectMatches(candidate, object.get())) {
                throw new UploadStorage.Rejected(UploadStorage.Failure.PRECONDITION);
            }
            storage.delete(candidate.key());
        }
        if (!storage.confirmAbsent(candidate.key())) throw new UploadStorage.Rejected(UploadStorage.Failure.UNAVAILABLE);

        tx(() -> {
            var file = lockFile(candidate);
            if (validPending(file, candidate) && files.dueDeletion(file.id()).filter(work::equals).isPresent()) {
                files.finishDeletion(file);
                audit.recordFileChange(null, FILE_DELETION_CONFIRMED, file.id(), file.channel(), null, work);
                notices.enqueue(work, new Notice(Kind.FILE_DELETION_CONFIRMED, file.uploader(), file.id()));
            }
            return null;
        });
    }

    private File lockFile(File candidate) {
        if (candidate.channel() == null || !channels.lockChannel(candidate.channel(), true)) return null;
        return files.lock(candidate.id(), true)
                .filter(current -> candidate.channel().equals(current.channel())).orElse(null);
    }

    private static boolean validPending(File file, File candidate) {
        return file != null && file.state().equals("DELETION_PENDING") && candidate.key().equals(file.key())
                && Objects.equals(file.restoreChannel(), candidate.restoreChannel())
                && (file.restoreChannel() == null || file.restoreChannel().equals(file.channel()));
    }

    private <T> T tx(Supplier<T> work) {
        return transaction.execute(status -> work.get());
    }
}
