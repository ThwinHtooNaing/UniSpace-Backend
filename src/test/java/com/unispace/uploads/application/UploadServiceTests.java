package com.unispace.uploads.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.unispace.audit.application.AuditWriter;
import com.unispace.channel.persistence.ChannelStore;
import com.unispace.identity.application.AuthenticationStateService;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.identity.application.AuthenticationStateService.Role;
import com.unispace.notification.application.NotificationOutbox;
import com.unispace.uploads.application.UploadView.Reason;
import com.unispace.uploads.application.UploadView.State;
import com.unispace.uploads.persistence.UploadOperationLock;
import com.unispace.uploads.persistence.UploadStore;
import com.unispace.uploads.persistence.UploadStore.Upload;
import java.io.ByteArrayInputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class UploadServiceTests {
    private static final Instant NOW = Instant.parse("2026-11-27T02:00:00Z");
    private static final BigInteger UPLOAD = BigInteger.valueOf(12);
    private static final BigInteger FILE = BigInteger.valueOf(20);
    private static final BigInteger CHANNEL = BigInteger.valueOf(52);
    private static final AccessSession OWNER = new AccessSession(BigInteger.ONE, BigInteger.TEN);
    private static final AccessSession OTHER = new AccessSession(BigInteger.TWO, BigInteger.TWO);
    private static final String KEY = "uploads/ba03345c-519d-438f-a8bb-b54ea0623236";
    private static final String MULTIPART = "fixture-multipart";
    private static final byte[] CONTENT = "%PDF-1.7\nfixture".getBytes(StandardCharsets.US_ASCII);
    private static final UploadRules.Request INTENT =
            UploadRules.validate("lecture.pdf", "PDF", "application/pdf", CONTENT.length, "request-a");
    private final UploadStore store = mock(UploadStore.class);
    private final ChannelStore channels = mock(ChannelStore.class);
    private final AuthenticationStateService authentication = mock(AuthenticationStateService.class);
    private final AuditWriter audit = mock(AuditWriter.class);
    private final NotificationOutbox notices = mock(NotificationOutbox.class);
    private final UploadOperationLock operations = mock(UploadOperationLock.class);
    private final UploadStorage storage = mock(UploadStorage.class);
    private final PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
    private final UploadScanner scanner = (input, size) -> {
        input.transferTo(OutputStream.nullOutputStream());
        return UploadScanner.Verdict.CLEAN;
    };
    private UploadService service;

    @BeforeEach
    void setup() {
        var beans = new StaticListableBeanFactory(Map.of("storage", storage, "scanner", scanner));
        when(tx.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        when(store.now()).thenReturn(NOW);
        when(store.confirmed(UPLOAD)).thenReturn(List.of());
        when(authentication.lockAccessRole(OWNER.userId(), OWNER.sessionId())).thenReturn(Optional.of(Role.STUDENT));
        when(authentication.lockAccessRole(OTHER.userId(), OTHER.sessionId())).thenReturn(Optional.of(Role.ADMIN));
        when(channels.lockChannel(eq(CHANNEL), anyBoolean())).thenReturn(true);
        when(channels.membership(OWNER.userId())).thenReturn(
                Optional.of(new ChannelStore.Membership(CHANNEL, LocalDateTime.MIN)));
        when(operations.tryRun(eq(KEY), any())).thenAnswer(call -> Optional.of(call.<Supplier<?>>getArgument(1).get()));
        service = new UploadService(store, channels, authentication, audit, notices, operations,
                beans.getBeanProvider(UploadStorage.class), beans.getBeanProvider(UploadScanner.class), tx);
    }

    @Test
    void identicalIntentReusesTheSessionAndIncompatibleIntentConflicts() {
        var state = fixture(State.INITIATED, NOW, NOW.plusSeconds(1000));
        when(store.byKey(OWNER.userId(), INTENT.idempotencyKey())).thenReturn(Optional.of(state));
        assertThat(service.create(OWNER, CHANNEL, INTENT).created()).isFalse();
        assertThatThrownBy(() -> service.create(OWNER, CHANNEL.add(BigInteger.ONE), INTENT))
                .isInstanceOfSatisfying(UploadService.Rejected.class, failure ->
                        assertThat(failure.failure()).isEqualTo(UploadService.Failure.IDEMPOTENCY_CONFLICT));
        verify(store, never()).insert(any(), any(), any(), anyString(), any(), any());
        verifyNoInteractions(storage, audit);
    }

    @Test
    void rejectsCreationInAnotherChannelAndFailsWhenAChannelHasBeenDeleted() {
        when(channels.membership(OWNER.userId())).thenReturn(Optional.empty());
        assertFailure(() -> service.create(OWNER, CHANNEL, INTENT), UploadService.Failure.UPLOAD_PERMISSION_REQUIRED);
        when(channels.lockChannel(CHANNEL, false)).thenReturn(false);
        assertFailure(() -> service.create(OWNER, CHANNEL, INTENT), UploadService.Failure.CHANNEL_NOT_FOUND);
        verifyNoInteractions(storage, audit);
    }

    @Test
    void partAuthorizationEnforcesOwnerChannelStatePartNumberAndExpiry() {
        select(fixture(State.UPLOADING, null, NOW.plusSeconds(90)));
        assertFailure(() -> service.authorize(OTHER, UPLOAD, 1), UploadService.Failure.UPLOAD_NOT_FOUND);
        assertFailure(() -> service.authorize(OWNER, UPLOAD, 2), UploadService.Failure.INVALID_PART_NUMBER);
        var authorization = new UploadStorage.Authorization(URI.create("https://fixture.invalid"), Map.of(), NOW.plusSeconds(89));
        when(storage.authorize(KEY, MULTIPART, 1, CONTENT.length, Duration.ofSeconds(89))).thenReturn(authorization);
        assertThat(service.authorize(OWNER, UPLOAD, 1)).isSameAs(authorization);
        select(fixture(State.UPLOADING, null, NOW));
        assertFailure(() -> service.authorize(OWNER, UPLOAD, 1), UploadService.Failure.UPLOAD_EXPIRED);
        select(fixture(State.CANCELLED, NOW, NOW.plusSeconds(300)));
        assertFailure(() -> service.authorize(OWNER, UPLOAD, 1), UploadService.Failure.INVALID_UPLOAD_STATE);
        verify(storage, times(1)).authorize(anyString(), anyString(), anyInt(), anyLong(), any());
    }

    @Test
    void resumptionPersistsProviderPartsAndRemoteLossSchedulesCleanup() {
        var upload = fixture(State.UPLOADING, null, NOW.plusSeconds(1200));
        select(upload);
        var part = new UploadStorage.Part(1, CONTENT.length, "first", NOW);
        when(storage.parts(KEY, MULTIPART)).thenReturn(List.of(part))
                .thenThrow(new UploadStorage.Rejected(UploadStorage.Failure.MISSING_UPLOAD));
        service.get(OWNER, UPLOAD);
        verify(store).snapshot(upload, List.of(part));
        service.retry(OWNER, UPLOAD);
        verify(store).terminal(upload, State.FAILED, Reason.REMOTE_UPLOAD_LOST);
        verify(notices).enqueue(any(), eq(new NotificationOutbox.Notice(
                NotificationOutbox.Kind.UPLOAD_FAILED, OWNER.userId(), UPLOAD)));
    }

    @Test
    void recoveryAfterAnUnknownCompleteOutcomeVerifiesTheRemoteObjectAndPublishesOncePerPass() {
        var upload = fixture(State.VERIFYING, NOW, NOW.plusSeconds(1200));
        ready(upload);
        when(store.nameUsed(CHANNEL, "lecture.pdf")).thenReturn(true);
        service.reconcile();
        verify(storage, never()).complete(anyString(), anyString(), anyList());
        verify(store).publish(upload, "lecture (1).pdf");
        verify(notices).enqueue(any(), eq(new NotificationOutbox.Notice(
                NotificationOutbox.Kind.UPLOAD_COMPLETED, OWNER.userId(), FILE)));
    }

    @Test
    void finalPublicationRechecksMembershipAndAnApprovedStaffPromotionCanSupplyCurrentPermission() {
        var upload = fixture(State.VERIFYING, NOW, NOW.plusSeconds(1200));
        ready(upload);
        when(channels.membership(OWNER.userId())).thenReturn(
                Optional.of(new ChannelStore.Membership(CHANNEL, LocalDateTime.MIN)), Optional.empty());
        service.reconcile();
        verify(store).terminal(upload, State.FAILED, Reason.UPLOAD_PERMISSION_LOST);
        verify(store, never()).publish(any(), anyString());
        when(authentication.lockAccessRole(OWNER.userId(), OWNER.sessionId())).thenReturn(Optional.of(Role.MANAGEMENT));
        service.reconcile();
        verify(store).publish(upload, "lecture.pdf");
    }

    @Test
    void wrongFinalSizeAndMissingPartsNeverPublishAFile() {
        var upload = fixture(State.VERIFYING, NOW, NOW.plusSeconds(1200));
        ready(upload);
        when(storage.inspect(KEY)).thenReturn(Optional.empty());
        when(storage.parts(KEY, MULTIPART)).thenReturn(List.of(new UploadStorage.Part(1, 2, "wrong", NOW)));
        service.reconcile();
        verify(store).awaitingParts(upload);
        verify(storage, never()).complete(anyString(), anyString(), anyList());
        when(storage.inspect(KEY)).thenReturn(Optional.of(new UploadStorage.Metadata(2, "application/pdf", "etag", KEY)));
        service.reconcile();
        verify(store).terminal(upload, State.FAILED, Reason.OBJECT_MISMATCH);
        verify(store, never()).publish(any(), anyString());
    }

    @Test
    void failedPublicationTransactionDefersAndKeepsTheRemoteObjectForReconciliation() {
        var upload = fixture(State.VERIFYING, NOW, NOW.plusSeconds(1200));
        ready(upload);
        doThrow(new DataAccessResourceFailureException("test rollback")).when(notices).enqueue(any(), any());
        service.reconcile();
        verify(tx).rollback(any());
        verify(store).defer(upload, Reason.VERIFICATION_UNAVAILABLE, NOW.plusSeconds(5));
        verify(storage, never()).delete(anyString());
        verify(store, never()).detach(any());
    }

    @Test
    void completionAndCancellationCanOnlyUseTheirEligibleStates() {
        var upload = fixture(State.CANCELLED, NOW, NOW.plusSeconds(1200));
        select(upload);
        assertThat(service.cancel(OWNER, UPLOAD).session().state()).isEqualTo(State.CANCELLED);
        assertFailure(() -> service.complete(OWNER, UPLOAD), UploadService.Failure.INVALID_UPLOAD_STATE);
        select(fixture(State.VERIFYING, NOW, NOW.plusSeconds(1200)));
        assertFailure(() -> service.cancel(OWNER, UPLOAD), UploadService.Failure.INVALID_UPLOAD_STATE);
        select(fixture(State.COMPLETED, null, NOW.plusSeconds(1200)));
        assertThat(service.complete(OWNER, UPLOAD).session().fileId()).isEqualTo(FILE.toString());
        verifyNoInteractions(storage, audit, notices);
    }

    @Test
    void cleanupRetriesProviderFailureAndNeverDeletesAnObjectWithTheWrongMarker() {
        var upload = fixture(State.CANCELLED, NOW, NOW.plusSeconds(1200));
        select(upload);
        when(store.due(10)).thenReturn(List.of(UPLOAD));
        when(storage.multipartUploads(KEY)).thenThrow(new UploadStorage.Rejected(UploadStorage.Failure.UNAVAILABLE))
                .thenReturn(List.of());
        when(storage.multipartExists(KEY, MULTIPART)).thenReturn(true, false, false);
        service.reconcile();
        verify(store).defer(upload, null, NOW.plusSeconds(5));
        when(storage.inspect(KEY)).thenReturn(Optional.of(new UploadStorage.Metadata(
                CONTENT.length, "application/pdf", "etag", "unrelated-marker")));
        service.reconcile();
        verify(storage, never()).delete(anyString());
        verify(store, never()).detach(any());
        when(storage.inspect(KEY)).thenReturn(Optional.empty());
        service.reconcile();
        verify(storage, atLeastOnce()).abort(KEY, MULTIPART);
        verify(store).detach(upload);
        verify(audit).recordUploadWorkflow(eq(AuditWriter.UploadWorkflowAction.UPLOAD_CLEANUP_CONFIRMED),
                eq(UPLOAD), eq(OWNER.userId()), any());
    }

    @Test
    void cancellationAbortsOnlyTheRecordedIdAndLeavesUnconfirmedInventoryPending() {
        var upload = fixture(State.CANCELLED, NOW, NOW.plusSeconds(1200));
        select(upload);
        when(store.due(10)).thenReturn(List.of(UPLOAD));
        when(storage.multipartExists(KEY, MULTIPART)).thenReturn(true);
        when(storage.multipartUploads(KEY)).thenReturn(List.of("unconfirmed-handle"));

        service.reconcile();

        var order = inOrder(storage);
        order.verify(storage).multipartExists(KEY, MULTIPART);
        order.verify(storage).abort(KEY, MULTIPART);
        order.verify(storage).multipartUploads(KEY);
        order.verifyNoMoreInteractions();
        verify(store, never()).detach(any());
        verify(store).defer(upload, null, NOW.plusSeconds(5));
    }

    @Test
    void initializationDoesNotAdoptOrAbortSessionsFromAListingAfterAnAmbiguousCreate() {
        var upload = fixture(State.INITIATED, NOW, NOW.plusSeconds(1200));
        select(upload);
        when(store.due(10)).thenReturn(List.of(UPLOAD));
        when(storage.multipartUploads(KEY)).thenReturn(List.of("only-listed-handle"));

        service.reconcile();

        verify(storage).multipartUploads(KEY);
        verifyNoMoreInteractions(storage);
        verify(store, never()).uploading(any(), anyString());
        verify(store).defer(upload, Reason.STORAGE_UNAVAILABLE, NOW.plusSeconds(5));
    }

    @Test
    void recordsTheFullNewIdForCleanupWhenCancellationCommitsWhileCreationIsInFlight() {
        var initiated = fixture(State.INITIATED, NOW, NOW.plusSeconds(1200), null);
        var cancelled = fixture(State.CANCELLED, NOW, NOW.plusSeconds(1200), null);
        String id = "A+z/0_=-".repeat(42) + "MiX%2F?";
        when(store.find(UPLOAD)).thenReturn(Optional.of(initiated));
        when(store.lock(UPLOAD)).thenReturn(Optional.of(initiated), Optional.of(cancelled));
        when(store.due(10)).thenReturn(List.of(UPLOAD));
        when(storage.initiate(KEY, "application/pdf")).thenReturn(id);

        service.reconcile();

        verify(store).recordMultipartForCleanup(cancelled, id);
        verify(store, never()).uploading(any(), anyString());
        verify(storage, never()).abort(anyString(), anyString());
    }

    private void ready(Upload upload) {
        select(upload);
        when(store.due(10)).thenReturn(List.of(UPLOAD));
        when(storage.inspect(KEY)).thenReturn(Optional.of(new UploadStorage.Metadata(
                CONTENT.length, "application/pdf", "object-etag", KEY)));
        when(storage.read(KEY, "object-etag")).thenAnswer(call -> new ByteArrayInputStream(CONTENT));
    }

    private void select(Upload upload) {
        when(store.find(UPLOAD)).thenReturn(Optional.of(upload));
        when(store.lock(UPLOAD)).thenReturn(Optional.of(upload));
    }

    private static Upload fixture(State state, Instant due, Instant expiry) {
        return fixture(state, due, expiry, MULTIPART);
    }

    private static Upload fixture(State state, Instant due, Instant expiry, String multipartId) {
        return new Upload(UPLOAD, FILE, OWNER.userId(), CHANNEL, CHANNEL, INTENT.fingerprint(CHANNEL),
                new UploadRules.Plan(CONTENT.length, UploadRules.PART_SIZE), state, KEY, multipartId, expiry,
                state == State.COMPLETED ? NOW : null, due, 0, OWNER.sessionId(), null, NOW.minusSeconds(10),
                "lecture.pdf", "PDF", "application/pdf", "PROCESSING", null);
    }

    private static void assertFailure(Runnable call, UploadService.Failure code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(UploadService.Rejected.class,
                failure -> assertThat(failure.failure()).isEqualTo(code));
    }
}
