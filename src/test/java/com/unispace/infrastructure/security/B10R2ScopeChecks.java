package com.unispace.infrastructure.security;

import com.unispace.uploads.application.UploadStorage;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static com.unispace.infrastructure.security.B10R2ScopedStorage.PREFIX;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class B10R2ScopeChecks {
    private static final String KEY = PREFIX + "10000000-0000-0000-0000-000000000000";
    private static final B10R2ScopedStorage.Inventory EMPTY = new B10R2ScopedStorage.Inventory(Set.of(), Set.of());
    @TempDir Path directory;

    @Test
    void rejectsOutOfScopeKeysAndOccupiedPrefixesBeforeForwardingAnyMutation() throws Exception {
        var delegate = mock(UploadStorage.class);
        var inventory = new AtomicReference<>(new B10R2ScopedStorage.Inventory(Set.of(KEY), Set.of()));
        var file = directory.resolve("manifest");
        var occupied = new B10R2ScopedStorage(delegate, inventory::get, file, true);
        assertThatThrownBy(occupied::preflight).isInstanceOf(IllegalStateException.class);
        assertThat(Files.exists(file)).isFalse();

        inventory.set(EMPTY);
        var scope = new B10R2ScopedStorage(delegate, inventory::get, file, true);
        scope.preflight();
        assertThatThrownBy(() -> scope.reserve("uploads/outside", B10R2ScopedStorage.RESUME))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(delegate);
    }

    @Test
    void recordsKeyAndMultipartIdBeforeReturningAndRejectsUnrecordedMultipartIds() throws Exception {
        var delegate = mock(UploadStorage.class);
        when(delegate.initiate(KEY, "application/pdf")).thenReturn("owned-id");
        var file = directory.resolve("manifest");
        var scope = new B10R2ScopedStorage(delegate, () -> EMPTY, file, true);
        scope.preflight();
        scope.reserve(KEY, B10R2ScopedStorage.RESUME);
        assertThat(scope.initiate(KEY, "application/pdf")).isEqualTo("owned-id");
        assertThat(Files.readString(file)).contains("KEY\t" + KEY);
        assertThat(journaledId(file)).isEqualTo("owned-id");
        scope.confirmJournaledMultipart(KEY, "owned-id");
        assertThatThrownBy(() -> scope.abort(KEY, "unexpected-id")).isInstanceOf(IllegalStateException.class);
        verify(delegate, never()).abort(anyString(), anyString());
    }

    @Test
    void haltsWhenUnexpectedMultipartAppearsAndSkipsCleanupOfUnknownResources() throws Exception {
        var delegate = mock(UploadStorage.class);
        var inventory = new AtomicReference<>(EMPTY);
        var scope = new B10R2ScopedStorage(delegate, inventory::get, directory.resolve("manifest"), true);
        scope.preflight();
        scope.reserve(KEY, B10R2ScopedStorage.CANCEL);
        inventory.set(new B10R2ScopedStorage.Inventory(Set.of(),
                Set.of(new B10R2ScopedStorage.Multipart(KEY, "foreign-id"))));
        assertThatThrownBy(() -> scope.initiate(KEY, "application/pdf")).isInstanceOf(IllegalStateException.class);
        assertThat(scope.stopAndCleanRecorded()).isFalse();
        verifyNoInteractions(delegate);
    }

    @Test
    void readOnlyModeCannotArmAndCancelFixtureCannotAuthorizePartTwo() throws Exception {
        var delegate = mock(UploadStorage.class);
        var file = directory.resolve("manifest");
        var probe = new B10R2ScopedStorage(delegate, () -> EMPTY, file, false);
        probe.verifyEmptyPrefix();
        assertThatThrownBy(probe::preflight).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(delegate);
        assertThat(Files.exists(file)).isFalse();

        when(delegate.initiate(KEY, "application/pdf")).thenReturn("owned-id");
        var scope = new B10R2ScopedStorage(delegate, () -> EMPTY, file, true);
        scope.preflight();
        scope.reserve(KEY, B10R2ScopedStorage.CANCEL);
        scope.initiate(KEY, "application/pdf");
        assertThatThrownBy(() -> scope.authorize(KEY, "owned-id", 2, 512 * 1024, Duration.ofMinutes(2)))
                .isInstanceOf(IllegalStateException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"whitespace\n\t", "\ud800", "over the storage limit"})
    void durablyRecordsRejectedIdsInFullWithoutTreatingThemAsAbortable(String fixture) throws Exception {
        var delegate = mock(UploadStorage.class);
        String id = fixture.equals("over the storage limit") ? "Aa+/".repeat(256) + "z" : fixture;
        when(delegate.initiate(KEY, "application/pdf")).thenReturn(id);
        var file = directory.resolve("manifest");
        var inventory = new AtomicReference<>(EMPTY);
        var scope = new B10R2ScopedStorage(delegate, inventory::get, file, true);
        scope.preflight();
        scope.reserve(KEY, B10R2ScopedStorage.RESUME);
        assertThatThrownBy(() -> scope.initiate(KEY, "application/pdf")).isInstanceOf(IllegalStateException.class);
        assertThat(journaledId(file)).isEqualTo(id);
        inventory.set(new B10R2ScopedStorage.Inventory(Set.of(), Set.of(new B10R2ScopedStorage.Multipart(KEY, "unconfirmed"))));
        assertThatThrownBy(scope::stopAndCleanRecorded).isInstanceOf(IllegalStateException.class);
        verify(delegate, never()).abort(anyString(), anyString());
    }

    @Test
    void reconcilesChangingHandlesWithExactRecordedIdAndRejectsAnAdditionalUnknownSession() throws Exception {
        var delegate = mock(UploadStorage.class);
        String id = "A+z/0_=-".repeat(42) + "MiX%2F?";
        when(delegate.initiate(KEY, "application/pdf")).thenReturn(id);
        when(delegate.multipartExists(KEY, id)).thenReturn(true);
        var inventory = new AtomicReference<>(EMPTY);
        var file = directory.resolve("manifest");
        var scope = new B10R2ScopedStorage(delegate, inventory::get, file, true);
        scope.preflight();
        scope.reserve(KEY, B10R2ScopedStorage.CANCEL);
        assertThat(scope.initiate(KEY, "application/pdf")).isEqualTo(id);
        assertThat(journaledId(file)).isEqualTo(id).hasSize(343);
        for (String alias : new String[]{"listed-first", "listed-second"}) {
            inventory.set(new B10R2ScopedStorage.Inventory(Set.of(),
                    Set.of(new B10R2ScopedStorage.Multipart(KEY, alias))));
            assertThat(scope.multipartUploads(KEY)).containsExactly(id);
            assertThat(scope.multipartExists(KEY, id)).isTrue();
        }
        inventory.set(new B10R2ScopedStorage.Inventory(Set.of(), Set.of(
                new B10R2ScopedStorage.Multipart(KEY, "listed-third"),
                new B10R2ScopedStorage.Multipart(KEY, "unknown-upload"))));
        assertThatThrownBy(() -> scope.abort(KEY, id)).isInstanceOf(IllegalStateException.class);
        assertThat(scope.stopAndCleanRecorded()).isFalse();
        verify(delegate, never()).abort(anyString(), anyString());
    }

    @Test
    void recoveryAbortsTheExactRecordedIdWhileListingReturnsADifferentHandle() throws Exception {
        var delegate = mock(UploadStorage.class);
        when(delegate.initiate(KEY, "application/pdf")).thenReturn("owned-id");
        when(delegate.multipartExists(KEY, "owned-id")).thenReturn(true);
        var inventory = new AtomicReference<>(EMPTY);
        var scope = new B10R2ScopedStorage(delegate, inventory::get, directory.resolve("manifest"), true);
        scope.preflight();
        scope.reserve(KEY, B10R2ScopedStorage.CANCEL);
        scope.initiate(KEY, "application/pdf");
        inventory.set(new B10R2ScopedStorage.Inventory(Set.of(), Set.of(new B10R2ScopedStorage.Multipart(KEY, "alias"))));
        org.mockito.Mockito.doAnswer(call -> {
            inventory.set(EMPTY);
            return null;
        }).when(delegate).abort(KEY, "owned-id");

        assertThat(scope.stopAndCleanRecorded()).isTrue();
        verify(delegate).abort(KEY, "owned-id");
        verify(delegate, never()).abort(KEY, "alias");
    }

    @Test
    void journalsTheVerifiedEtagAndRefusesToDeleteAChangedObject() throws Exception {
        var delegate = mock(UploadStorage.class);
        var inventory = new AtomicReference<>(EMPTY);
        var file = directory.resolve("manifest");
        when(delegate.initiate(KEY, "application/pdf")).thenReturn("owned-id");
        when(delegate.multipartExists(KEY, "owned-id")).thenReturn(true);
        var scope = new B10R2ScopedStorage(delegate, inventory::get, file, true);
        scope.preflight();
        scope.reserve(KEY, B10R2ScopedStorage.SCAN);
        scope.initiate(KEY, "application/pdf");
        inventory.set(new B10R2ScopedStorage.Inventory(Set.of(), Set.of(new B10R2ScopedStorage.Multipart(KEY, "alias"))));
        scope.recordPartAttempt(KEY, "owned-id", 1, 4096);
        scope.recordPartSuccess(KEY, "owned-id", 1);
        when(delegate.inspect(KEY)).thenReturn(Optional.of(new UploadStorage.Metadata(4096, "application/pdf", "first-etag", KEY)));
        scope.complete(KEY, "owned-id", List.of(new UploadStorage.Part(1, 4096, "part-etag", java.time.Instant.now())));
        assertThat(Files.readString(file)).contains("OBJECT_ETAG_UTF16BE\t" + KEY);
        inventory.set(new B10R2ScopedStorage.Inventory(Set.of(KEY), Set.of()));
        when(delegate.inspect(KEY)).thenReturn(Optional.of(new UploadStorage.Metadata(4096, "application/pdf", "changed-etag", KEY)));
        assertThatThrownBy(() -> scope.delete(KEY)).isInstanceOf(IllegalStateException.class);
        verify(delegate, never()).delete(anyString());
    }

    private static String journaledId(Path file) throws Exception {
        var row = Files.readAllLines(file).stream().filter(line -> line.startsWith("MULTIPART_UTF16BE\t"))
                .findFirst().orElseThrow();
        assertThat(row.split("\t", -1)[1]).isEqualTo(KEY);
        return ByteBuffer.wrap(Base64.getDecoder().decode(row.split("\t", -1)[2])).asCharBuffer().toString();
    }
}
