package com.unispace.uploads.application;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class MultipartUploadIdTests {
    @Test
    void acceptsOpaqueIdsThroughTheColumnLimit() {
        assertThat(MultipartUploadId.isValid("A+z/0_=-".repeat(42) + "MiX%2F?")).isTrue();
        assertThat(MultipartUploadId.isValid("A/+=".repeat(256))).isTrue();
        assertThat(MultipartUploadId.isValid("🔑".repeat(1024))).isTrue();
        assertThat(MultipartUploadId.isValid("A".repeat(1025))).isFalse();
        assertThat(MultipartUploadId.isValid("🔑".repeat(1025))).isFalse();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "a b", "a\tb", "a\nb", "a\rb", "a\000b", "a\u007fb", "a\u00a0b", "\ud800"})
    void rejectsMissingAndMalformedIds(String id) {
        assertThat(MultipartUploadId.isValid(id)).isFalse();
    }
}
