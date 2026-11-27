package com.unispace.uploads.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.time.Instant;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class UploadRulesTests {
    @ParameterizedTest
    @CsvSource({
            "book.pdf, PDF, application/pdf, 100000000",
            "slides.ppt, PRESENTATION, application/vnd.ms-powerpoint, 200000000",
            "slides.pptx, PRESENTATION, application/vnd.openxmlformats-officedocument.presentationml.presentation, 200000000",
            "recording.mp4, VIDEO, video/mp4, 1000000000",
            "recording.mov, VIDEO, video/quicktime, 1000000000"
    })
    void acceptsExactDecimalLimitAndRejectsTheNextByte(String name, String category, String mime, long limit) {
        assertThat(UploadRules.validate(name, category, mime, limit, "retry-id").sizeBytes()).isEqualTo(limit);
        assertThatThrownBy(() -> UploadRules.validate(name, category, mime, limit + 1, "retry-id"))
                .isInstanceOfSatisfying(UploadRules.Invalid.class,
                        error -> assertThat(error.failure()).isEqualTo(UploadRules.Failure.FILE_TOO_LARGE));
    }

    @ParameterizedTest
    @CsvSource(value = {"../book.pdf", "a\\book.pdf", "x:evil.pdf", ".book.pdf", "name\u202E.pdf"})
    void rejectsPathTraversalAndControlCharacters(String filename) {
        assertThatThrownBy(() -> UploadRules.validate(filename, "PDF", "application/pdf", 20, "retry-id"))
                .isInstanceOfSatisfying(UploadRules.Invalid.class,
                        error -> assertThat(error.failure()).isEqualTo(UploadRules.Failure.INVALID_FILENAME));
    }

    @Test
    void rejectsUnsupportedTypesDisguisedDeclarationsAndInvalidSizes() {
        assertThatThrownBy(() -> UploadRules.validate("sample.exe", "PDF", "application/pdf", 20, "retry-id"))
                .isInstanceOf(UploadRules.Invalid.class);
        assertThatThrownBy(() -> UploadRules.validate("sample.pdf", "VIDEO", "video/mp4", 20, "retry-id"))
                .isInstanceOf(UploadRules.Invalid.class);
        assertThatThrownBy(() -> UploadRules.validate("sample.pdf", "PDF", "application/pdf", 0, "retry-id"))
                .isInstanceOf(UploadRules.Invalid.class);
    }

    @Test
    void stableIntentIgnoresMimeCaseAndKeepsDestinationAndOriginalFilename() {
        var first = UploadRules.validate(" lecture.pdf ", "PDF", "application/pdf", 20, "retry-id");
        var retry = UploadRules.validate("lecture.pdf", "PDF", "APPLICATION/PDF", 20, "retry-id");
        assertThat(first.fingerprint(BigInteger.ONE)).isEqualTo(retry.fingerprint(BigInteger.ONE));
        assertThat(first.fingerprint(BigInteger.ONE)).isNotEqualTo(retry.fingerprint(BigInteger.TWO));
        assertThat(UploadRules.withSuffix(first.filename(), 2)).isEqualTo("lecture (2).pdf");
    }

    @Test
    void clampsTheFinalPartAndIgnoresPartsWithUnexpectedSizes() {
        var plan = new UploadRules.Plan(16_777_221, UploadRules.PART_SIZE);
        assertThat(plan.partCount()).isEqualTo(3);
        assertThat(plan.sizeOf(1)).isEqualTo(8_388_608);
        assertThat(plan.sizeOf(2)).isEqualTo(8_388_608);
        assertThat(plan.sizeOf(3)).isEqualTo(5);
        var valid = new UploadStorage.Part(3, 5, "\"final\"", Instant.EPOCH);
        var wrong = new UploadStorage.Part(2, 10, "\"wrong\"", Instant.EPOCH);
        assertThat(plan.confirmed(List.of(valid, wrong))).containsExactly(valid);
        assertThatThrownBy(() -> plan.confirmed(List.of(valid, valid))).isInstanceOf(UploadStorage.Rejected.class);
        assertThat(new UploadRules.Plan(8, UploadRules.PART_SIZE).sizeOf(1)).isEqualTo(8);
    }

    @Test
    void detectsPdfSignatureAndRequiresAFullScannerResult() throws Exception {
        byte[] pdf = "%PDF-1.7\nbody".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        assertThat(UploadContent.verify(UploadRules.Format.PDF, stream(pdf), pdf.length, UploadRulesTests::clean)).isTrue();
        assertThat(UploadContent.verify(UploadRules.Format.PDF, stream(pdf), pdf.length,
                (input, size) -> UploadScanner.Verdict.REJECTED)).isFalse();
        assertThatThrownBy(() -> UploadContent.verify(UploadRules.Format.PDF, stream(pdf), pdf.length,
                (input, size) -> UploadScanner.Verdict.CLEAN)).isInstanceOf(java.io.IOException.class);
        byte[] executable = "MZ123456789".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        assertThat(UploadContent.verify(UploadRules.Format.PDF, stream(executable), executable.length,
                UploadRulesTests::clean)).isFalse();
    }

    @Test
    void powerpointRequiresAnOfficePresentationContainer() throws Exception {
        byte[] valid = zip("[Content_Types].xml", "ppt/presentation.xml");
        byte[] genericArchive = zip("[Content_Types].xml", "word/document.xml");
        assertThat(UploadContent.verify(UploadRules.Format.PPTX, stream(valid), valid.length,
                UploadRulesTests::clean)).isTrue();
        assertThat(UploadContent.verify(UploadRules.Format.PPTX, stream(genericArchive), genericArchive.length,
                UploadRulesTests::clean)).isFalse();
    }

    private static UploadScanner.Verdict clean(java.io.InputStream input, long size) throws java.io.IOException {
        assertThat(input.transferTo(OutputStream.nullOutputStream())).isEqualTo(size);
        return UploadScanner.Verdict.CLEAN;
    }

    private static ByteArrayInputStream stream(byte[] bytes) {
        return new ByteArrayInputStream(bytes);
    }

    private static byte[] zip(String... entries) throws java.io.IOException {
        var bytes = new ByteArrayOutputStream();
        try (var file = new ZipOutputStream(bytes)) {
            for (var entry : entries) {
                file.putNextEntry(new ZipEntry(entry));
                file.write('x');
                file.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
}
