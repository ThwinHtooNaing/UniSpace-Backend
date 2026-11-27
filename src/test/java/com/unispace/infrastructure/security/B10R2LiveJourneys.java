package com.unispace.infrastructure.security;

import java.math.BigInteger;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static com.unispace.infrastructure.security.B10R2AcceptanceEnvironment.CREATE;
import static com.unispace.infrastructure.security.B10R2AcceptanceEnvironment.RUN;
import static com.unispace.infrastructure.security.B10R2ScopedStorage.BUCKET;
import static com.unispace.infrastructure.security.B10R2ScopedStorage.CANCEL;
import static com.unispace.infrastructure.security.B10R2ScopedStorage.RESUME;
import static com.unispace.infrastructure.security.B10R2ScopedStorage.SCAN;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Drives the approved journeys. Credentials and signed requests stay in memory. */
final class B10R2LiveJourneys {
    private static final int PART_SIZE = 8 * 1024 * 1024;
    private static final int MULTIPART_SIZE = PART_SIZE + 512 * 1024;

    private record Fixture(String name, byte[] bytes) {}
    private record Transfer(BigInteger id, BigInteger fileId, String key, Fixture fixture) {
        String uploadPath() { return "/api/v1/uploads/" + id; }
        String filePath() { return "/api/v1/files/" + fileId; }
    }
    private record Grant(URI uri, String etag, Instant expires) {}

    private final B10R2AcceptanceEnvironment app;
    private final B10R2ScopedStorage storage;
    private final JsonMapper json = JsonMapper.builder().build();
    private MockMvc api;
    private HttpClient network;
    private String step = "local preflight";

    B10R2LiveJourneys(B10R2AcceptanceEnvironment app) {
        this.app = app;
        storage = app.scopedStorage;
        api = newClient();
    }

    void run() {
        try (var http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(8)).build()) {
            network = http;
            Fixture resume = fixture(RESUME, MULTIPART_SIZE, "099c29eaad2a1cee7538acb767821a8ad0760df5256477b0921bef8e90eb2661");
            Fixture scan = fixture(SCAN, 4096, "1a4d9113653fce133f9a6a49220d069786fe6d7ea1fcbba177089392235a7396");
            Fixture cancel = fixture(CANCEL, MULTIPART_SIZE, "dc4330b4bd86d817867fc75c69bf6e1cd1c0b63788fb8ac1952dcb6834d572f9");
            request(create(resume), 0, 401);
            request(create(resume), 2, 403);
            System.out.println("Authorization preflight: anonymous HTTP 401, nonmember upload HTTP 403.");

            step = "empty-prefix preflight";
            storage.preflight();
            System.out.println("Live preflight: exact prefix empty, writes armed for the isolated process.");

            step = "multipart and resume";
            Transfer multipart = resume(resume);
            evidence(multipart, "multipart and resume passed");

            step = "private downloads and range";
            Grant expiry = privateDownloads(multipart);
            evidence(multipart, "private grants, SHA-256 and HTTP 206 passed");

            step = "scanner outage and recovery";
            Transfer recovered = scannerRecovery(scan);
            evidence(recovered, "scanner outage blocked publication; real ClamAV recovery passed");

            step = "cancellation and orphan cleanup";
            Transfer cancelled = cancel(cancel);
            evidence(cancelled, "cancellation and both recorded multipart aborts passed");

            step = "grant expiration";
            long waitMillis = Duration.between(Instant.now(), expiry.expires().plusSeconds(2)).toMillis();
            require(waitMillis <= 125_000, "download grant expiry exceeds the approved lifetime");
            if (waitMillis > 0) Thread.sleep(waitMillis);
            denied(download(expiry.uri(), expiry.etag(), null).statusCode());
            System.out.println("Expired signed GET was denied.");

            step = "permanent deletion and empty-prefix verification";
            remove(multipart);
            remove(recovered);
            storage.verifyEmpty();
            System.out.println("Live cleanup passed: zero objects and zero incomplete multipart sessions in the approved prefix.");
        } catch (Exception | AssertionError failure) {
            boolean cleanupVerified = false;
            try {
                cleanupVerified = storage.stopAndCleanRecorded();
            } catch (RuntimeException ignored) {
                // Stop on unexpected inventory or an unconfirmed mutation. Keep the manifest for reconciliation.
            }
            throw new AssertionError("Live R2 run stopped at " + step + " (" + safeReason(failure)
                    + "). Recorded-resource cleanup verified: " + cleanupVerified + ".");
        } finally {
            app.scannerRoute.close();
        }
    }

    private Transfer resume(Fixture fixture) throws Exception {
        Transfer transfer = initialize(fixture, MULTIPART_SIZE, 2);
        var replay = request(create(fixture), 1, 200).path("session");
        require(transfer.id().toString().equals(replay.path("uploadId").asString()), "idempotent creation changed the upload");
        put(transfer, 1, Arrays.copyOfRange(fixture.bytes(), 0, PART_SIZE));
        api = newClient();
        Thread.sleep(2100);
        var status = request(get(transfer.uploadPath()), 1, 200);
        var confirmed = status.path("confirmedParts");
        require(confirmed.size() == 1 && confirmed.get(0).path("partNumber").asInt() == 1
                && confirmed.get(0).path("sizeBytes").asLong() == PART_SIZE, "R2 part 1 was not recovered on resume");
        put(transfer, 2, Arrays.copyOfRange(fixture.bytes(), PART_SIZE, fixture.bytes().length));
        request(post(transfer.uploadPath() + "/complete"), 1, 202);
        reconcile();
        expectState(transfer, "COMPLETED");
        verifyMetadata(transfer);
        return transfer;
    }

    private Grant privateDownloads(Transfer transfer) throws Exception {
        request(post(transfer.filePath() + "/download-grants"), 2, 404);
        Grant view = grant(transfer, "view");
        Grant download = grant(transfer, "download");
        var range = download(view.uri(), view.etag(), "bytes=0-1023");
        require(range.statusCode() == 206 && ("bytes 0-1023/" + transfer.fixture().bytes().length)
                .equals(range.headers().firstValue("Content-Range").orElse(""))
                && Arrays.equals(Arrays.copyOf(transfer.fixture().bytes(), 1024), range.body()), "R2 Range response differed");
        var full = download(download.uri(), download.etag(), null);
        require(full.statusCode() == 200 && hash(transfer.fixture().bytes()).equals(hash(full.body())),
                "private download content differed");
        denied(download(uriWithoutQuery(download.uri()), null, null).statusCode());
        return download;
    }

    private Transfer scannerRecovery(Fixture fixture) throws Exception {
        Transfer transfer = initialize(fixture, 4096, 1);
        put(transfer, 1, fixture.bytes());
        int unusedPort;
        try (var reservation = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            unusedPort = reservation.getLocalPort();
        }
        app.scannerRoute.disconnect(unusedPort);
        request(post(transfer.uploadPath() + "/complete"), 1, 202);
        reconcile();
        var waiting = expectState(transfer, "VERIFYING");
        require("VERIFICATION_UNAVAILABLE".equals(waiting.path("failureCode").asString()),
                "scanner outage did not defer publication");
        request(post(transfer.filePath() + "/download-grants"), 1, 404);
        app.scannerRoute.close();
        Thread.sleep(5300);
        reconcile();
        expectState(transfer, "COMPLETED");
        verifyMetadata(transfer);
        return transfer;
    }

    private Transfer cancel(Fixture fixture) throws Exception {
        Transfer transfer = initialize(fixture, MULTIPART_SIZE, 2);
        put(transfer, 1, Arrays.copyOf(fixture.bytes(), PART_SIZE));
        var orphan = app.operations.tryRun(transfer.key(), () -> storage.initiateEmptyOrphan(transfer.key()));
        require(orphan.isPresent() && storage.multipartUploads(transfer.key()).size() == 2,
                "the additional multipart session could not be confirmed");
        storage.confirmJournaledMultipart(transfer.key(), orphan.orElseThrow());
        request(post(transfer.uploadPath() + "/cancel"), 1, 200);
        reconcile();
        require(expectState(transfer, "CANCELLED").path("cleanupPending").asBoolean()
                        && storage.multipartUploads(transfer.key()).equals(java.util.List.of(orphan.orElseThrow())),
                "backend cleanup did not leave the extra multipart for recorded recovery");
        require(app.operations.tryRun(transfer.key(), () -> {
            storage.abort(transfer.key(), orphan.orElseThrow());
            return true;
        }).isPresent(), "could not lock the recorded orphan for recovery");
        Thread.sleep(5300);
        reconcile();
        require(!expectState(transfer, "CANCELLED").path("cleanupPending").asBoolean(), "cancellation cleanup is pending");
        request(post(transfer.uploadPath() + "/parts/1/authorization"), 1, 409);
        require(storage.multipartUploads(transfer.key()).isEmpty() && storage.confirmAbsent(transfer.key()),
                "cancelled R2 resources remain");
        return transfer;
    }

    private Transfer initialize(Fixture fixture, int size, int count) throws Exception {
        var session = request(create(fixture), 1, 201).path("session");
        require(session.path("sizeBytes").asLong() == size && session.path("partSizeBytes").asInt() == PART_SIZE
                && session.path("partCount").asInt() == count, "unexpected multipart transfer plan");
        BigInteger id = new BigInteger(session.path("uploadId").asString());
        var row = app.store.find(id).orElseThrow();
        Transfer transfer = new Transfer(id, row.fileId(), row.objectKey(), fixture);
        storage.reserve(transfer.key(), fixture.name());
        reconcile();
        expectState(transfer, "UPLOADING");
        var recorded = app.store.find(id).orElseThrow().multipartId();
        require(recorded != null, "backend did not retain the multipart ID");
        storage.confirmJournaledMultipart(transfer.key(), recorded);
        System.out.println(fixture.name() + " full multipart ID verified in database and journal ("
                + recorded.length() + " characters).");
        return transfer;
    }

    private void put(Transfer transfer, int part, byte[] bytes) throws Exception {
        var authorization = request(post(transfer.uploadPath() + "/parts/" + part + "/authorization"), 1, 200);
        var uri = protectedUri(authorization, transfer);
        var row = app.store.find(transfer.id()).orElseThrow();
        require(row.multipartId().equals(query(uri, "uploadId")) && Integer.toString(part).equals(query(uri, "partNumber"))
                && Integer.toString(bytes.length).equals(authorization.path("headers").path("Content-Length").path(0).asString()),
                "signed part does not match the recorded transfer");
        storage.recordPartAttempt(transfer.key(), row.multipartId(), part, bytes.length);
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(25))
                .PUT(HttpRequest.BodyPublishers.ofByteArray(bytes)).build();
        int status = network.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        require(status == 200, "R2 part PUT HTTP " + status);
        storage.recordPartSuccess(transfer.key(), row.multipartId(), part);
    }

    private Grant grant(Transfer transfer, String purpose) throws Exception {
        var grant = request(post(transfer.filePath() + "/" + purpose + "-grants"), 1, 200);
        URI uri = protectedUri(grant, transfer);
        String etag = grant.path("headers").path("If-Match").path(0).asString();
        Instant expires = Instant.parse(grant.path("expiresAt").asString());
        require(!etag.isBlank() && expires.isAfter(Instant.now()) && expires.isBefore(Instant.now().plusSeconds(121)),
                "invalid signed GET preconditions");
        return new Grant(uri, etag, expires);
    }

    private URI protectedUri(JsonNode grant, Transfer transfer) {
        var uri = URI.create(grant.path("url").asString());
        require("https".equals(uri.getScheme()) && B10R2AcceptanceEnvironment.endpoint().getHost().equals(uri.getHost())
                && uri.getPort() == -1 && uri.getRawUserInfo() == null && uri.getRawFragment() == null
                && ("/" + BUCKET + "/" + transfer.key()).equals(uri.getRawPath())
                && uri.getRawQuery() != null, "signed URL escaped the approved fixture path");
        return uri;
    }

    private static String query(URI uri, String name) {
        return Arrays.stream(uri.getRawQuery().split("&")).filter(pair -> pair.startsWith(name + "="))
                .map(pair -> URLDecoder.decode(pair.substring(name.length() + 1), StandardCharsets.UTF_8))
                .findFirst().orElse("");
    }

    private static URI uriWithoutQuery(URI uri) {
        return URI.create("https://" + uri.getHost() + uri.getRawPath());
    }

    private HttpResponse<byte[]> download(URI uri, String etag, String range) throws Exception {
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(25)).GET();
        if (etag != null) request.header("If-Match", etag);
        if (range != null) request.header("Range", range);
        return network.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private static void denied(int status) {
        require(status == 400 || status == 401 || status == 403 || status == 404,
                "private R2 negative check HTTP " + status);
    }

    private void remove(Transfer transfer) throws Exception {
        request(post(transfer.filePath() + "/trash"), 1, 200);
        request(delete(transfer.filePath()), 1, 202);
        app.deletion.reconcile();
        require(storage.confirmAbsent(transfer.key()), "published fixture remained after deletion");
        require("DELETED".equals(app.db.queryForObject("SELECT status FROM files WHERE id=?", String.class,
                transfer.fileId())), "backend deletion was not confirmed");
    }

    private void verifyMetadata(Transfer transfer) {
        var metadata = storage.inspect(transfer.key()).orElseThrow();
        require(metadata.sizeBytes() == transfer.fixture().bytes().length && "application/pdf".equals(metadata.mimeType())
                && transfer.key().equals(metadata.uploadMarker()) && !metadata.etag().isBlank(), "R2 object metadata differed");
    }

    private void reconcile() {
        app.uploads.reconcile();
        require(!storage.mustStop(), "scoped reconciliation stopped");
    }

    private JsonNode expectState(Transfer transfer, String expected) throws Exception {
        var session = request(get(transfer.uploadPath()), 1, 200).path("session");
        require(expected.equals(session.path("state").asString()), "upload did not reach " + expected);
        return session;
    }

    private MockMvc newClient() {
        return MockMvcBuilders.webAppContextSetup(app.context).apply(springSecurity()).build();
    }

    private JsonNode request(MockHttpServletRequestBuilder request, int user, int expected) throws Exception {
        if (user != 0) request.header("Authorization", app.bearer(user));
        var response = api.perform(request).andReturn().getResponse();
        require(response.getStatus() == expected, "backend HTTP " + response.getStatus() + " expected " + expected);
        return json.readTree(response.getContentAsByteArray());
    }

    private static MockHttpServletRequestBuilder create(Fixture fixture) {
        return post(CREATE).header("Idempotency-Key", fixture.name()).contentType("application/json")
                .content("""
                        {"filename":"%s","category":"PDF","mimeType":"application/pdf","sizeBytes":%d}
                        """.formatted(fixture.name(), fixture.bytes().length));
    }

    private static Fixture fixture(String name, int size, String digest) throws Exception {
        byte[] bytes = Files.readAllBytes(RUN.resolve(name));
        require(bytes.length == size && digest.equals(hash(bytes)), "fixture size or SHA-256 differed");
        return new Fixture(name, bytes);
    }

    private static String hash(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static void evidence(Transfer transfer, String event) {
        System.out.println(transfer.fixture().name() + " upload " + transfer.id() + ", file " + transfer.fileId() + ": " + event);
    }

    private static void require(boolean passed, String message) {
        if (!passed) throw new CheckFailed(message);
    }

    private static String safeReason(Throwable failure) {
        return failure instanceof CheckFailed ? failure.getMessage() : failure.getClass().getSimpleName();
    }

    private static final class CheckFailed extends RuntimeException {
        CheckFailed(String message) { super(message); }
    }
}
