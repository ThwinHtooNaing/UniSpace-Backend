package com.unispace.uploads.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.unispace.uploads.application.UploadStorage;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

class R2UploadStorageTests {
    private static final String LONG_ID = "A+z/0_=-".repeat(42) + "MiX%2F?";

    @Test
    void signsExactLengthAndScopesCredentialToOneMultipartPartWithoutNetworkUse() {
        var api = mock(S3Client.class);
        var presigner = S3Presigner.builder().region(Region.of("auto"))
                .endpointOverride(URI.create("https://r2.example.invalid"))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("fixture", "fixture")))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build()).build();
        try (var storage = new R2UploadStorage(api, presigner, "private-bucket")) {
            var authorization = storage.authorize("uploads/opaque", LONG_ID, 3, 863, Duration.ofSeconds(60));
            assertThat(authorization.url().getPath()).isEqualTo("/private-bucket/uploads/opaque");
            var query = URLDecoder.decode(authorization.url().getRawQuery(), StandardCharsets.UTF_8);
            assertThat(List.of(query.split("&"))).contains("uploadId=" + LONG_ID, "partNumber=3", "X-Amz-Expires=60",
                    "X-Amz-SignedHeaders=content-length;host");
            assertThat(query).doesNotContain("checksum");
            assertThat(authorization.headers()).containsEntry("Content-Length", List.of("863"));
            assertThat(authorization.expiresAt()).isBetween(Instant.now().plusSeconds(50), Instant.now().plusSeconds(60));
            assertThat(authorization.toString()).doesNotContain(LONG_ID, "Signature");
        }
    }

    @Test
    void sdkExchangesImplementTheMultipartLifecycleAgainstAnIsolatedEndpoint() throws Exception {
        var server = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        var script = new java.util.concurrent.LinkedBlockingQueue<Reply>();
        var seen = new java.util.concurrent.LinkedBlockingQueue<Call>();
        var providerTime = new AtomicReference<>(Instant.now());
        server.createContext("/", exchange -> {
            try (exchange) {
                if ("GET".equals(exchange.getRequestMethod())
                        && exchange.getRequestHeaders().getFirst("Authorization") == null
                        && !fixtureAcceptsGrant(exchange.getRequestURI(), providerTime.get())) {
                    exchange.sendResponseHeaders(403, -1);
                    return;
                }
                seen.add(new Call(exchange.getRequestMethod(), exchange.getRequestURI(), exchange.getRequestHeaders(),
                        new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
                Reply reply = script.remove();
                reply.headers().forEach((name, value) -> exchange.getResponseHeaders().add(name, value));
                byte[] payload = reply.body().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(reply.status(), payload.length == 0 ? -1 : payload.length);
                exchange.getResponseBody().write(payload);
            }
        });
        server.start();
        var endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        var credentials = StaticCredentialsProvider.create(AwsBasicCredentials.create("fixture", "fixture"));
        var configuration = S3Configuration.builder().pathStyleAccessEnabled(true).build();
        try (var storage = new R2UploadStorage(S3Client.builder().region(Region.of("auto")).endpointOverride(endpoint)
                .credentialsProvider(credentials).serviceConfiguration(configuration)
                .httpClientBuilder(software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient.builder()
                        .socketTimeout(Duration.ofSeconds(5)))
                .overrideConfiguration(c -> c.retryStrategy(r -> r.maxAttempts(1))).build(),
                S3Presigner.builder().region(Region.of("auto")).endpointOverride(endpoint)
                        .credentialsProvider(credentials).serviceConfiguration(configuration).build(), "private-bucket")) {
            String key = "uploads/opaque";
            script.add(ok("""
                    <InitiateMultipartUploadResult><UploadId>%s</UploadId></InitiateMultipartUploadResult>
                    """.formatted(LONG_ID)));
            assertThat(storage.initiate(key, "application/pdf")).isEqualTo(LONG_ID).hasSize(343);
            var create = seen.remove();
            assertThat(create.method()).isEqualTo("POST");
            assertThat(create.uri().getRawQuery()).startsWith("uploads");
            assertThat(create.headers().getFirst("x-amz-meta-unispace-upload")).isEqualTo(key);
            assertThat(create.headers().getFirst("Content-Disposition")).isEqualTo("attachment");

            script.add(ok("""
                    <ListMultipartUploadsResult><IsTruncated>false</IsTruncated>
                    <Upload><Key>uploads/opaque</Key><UploadId>listing-handle-a</UploadId></Upload>
                    <Upload><Key>uploads/opaque-neighbor</Key><UploadId>other-id</UploadId></Upload>
                    </ListMultipartUploadsResult>
                    """));
            assertThat(storage.multipartUploads(key)).containsExactly("listing-handle-a");
            assertThat(seen.remove().uri().getQuery()).contains("prefix=uploads/opaque");

            script.add(ok("""
                    <ListMultipartUploadsResult><IsTruncated>false</IsTruncated>
                    <Upload><Key>uploads/opaque</Key><UploadId>listing-handle-b</UploadId></Upload>
                    </ListMultipartUploadsResult>
                    """));
            assertThat(storage.multipartUploads(key)).containsExactly("listing-handle-b");
            assertThat(seen.remove().uri().getQuery()).contains("prefix=uploads/opaque");

            script.add(ok("""
                    <ListPartsResult><Key>uploads/opaque</Key><UploadId>%s</UploadId>
                    <IsTruncated>false</IsTruncated></ListPartsResult>
                    """.formatted(LONG_ID)));
            assertThat(storage.multipartExists(key, LONG_ID)).isTrue();
            assertThat(seen.remove().uri().getQuery()).contains("uploadId=" + LONG_ID, "max-parts=1");

            script.add(ok("""
                    <ListPartsResult><Key>uploads/opaque</Key><UploadId>%s</UploadId><IsTruncated>false</IsTruncated>
                    <Part><PartNumber>1</PartNumber><LastModified>2026-11-27T00:00:00Z</LastModified>
                    <ETag>&quot;first&quot;</ETag><Size>8388608</Size></Part>
                    <Part><PartNumber>2</PartNumber><LastModified>2026-11-27T00:00:00Z</LastModified>
                    <ETag>&quot;second&quot;</ETag><Size>45</Size></Part></ListPartsResult>
                    """.formatted(LONG_ID)));
            var parts = storage.parts(key, LONG_ID);
            assertThat(parts).extracting(com.unispace.uploads.application.UploadStorage.Part::etag)
                    .containsExactly("\"first\"", "\"second\"");
            assertThat(seen.remove().uri().getQuery()).contains("uploadId=" + LONG_ID);

            script.add(ok("<CompleteMultipartUploadResult><ETag>object-etag</ETag></CompleteMultipartUploadResult>"));
            storage.complete(key, LONG_ID, parts);
            var complete = seen.remove();
            assertThat(complete.uri().getQuery()).contains("uploadId=" + LONG_ID);
            assertThat(complete.headers().getFirst("If-None-Match")).isEqualTo("*");
            assertThat(complete.body()).contains("<Part><ETag>&quot;first&quot;</ETag><PartNumber>1</PartNumber></Part>"
                    + "<Part><ETag>&quot;second&quot;</ETag><PartNumber>2</PartNumber></Part>");

            script.add(new Reply(200, java.util.Map.of("Content-Length", "3", "ETag", "\"object-etag\"",
                    "Content-Type", "application/pdf", "x-amz-meta-unispace-upload", key), ""));
            var head = storage.inspect(key).orElseThrow();
            assertThat(head.sizeBytes()).isEqualTo(3);
            assertThat(head.uploadMarker()).isEqualTo(key);
            assertThat(seen.remove().method()).isEqualTo("HEAD");

            script.add(new Reply(200, java.util.Map.of("ETag", head.etag()), "abc"));
            try (var bytes = storage.read(key, head.etag())) {
                assertThat(new String(bytes.readAllBytes(), StandardCharsets.US_ASCII)).isEqualTo("abc");
            }
            assertThat(seen.remove().headers().getFirst("If-Match")).isEqualTo(head.etag());

            var viewer = storage.authorizeRead(key, head.etag(), "notes.pdf", false, Duration.ofMinutes(2));
            var query = URLDecoder.decode(viewer.url().getRawQuery(), StandardCharsets.UTF_8);
            assertThat(viewer.url().getPath()).isEqualTo("/private-bucket/uploads/opaque");
            assertThat(query).contains("X-Amz-Expires=120", "X-Amz-SignedHeaders=host;if-match",
                    "response-content-disposition=inline", "response-cache-control=private, no-store");
            assertThat(viewer.expiresAt()).isBetween(Instant.now().plusSeconds(110), Instant.now().plusSeconds(120));
            assertThat(viewer.headers()).containsOnlyKeys("If-Match");
            assertThat(viewer.toString()).doesNotContain("Signature", key);
            try (var http = HttpClient.newHttpClient()) {
                script.add(new Reply(206, java.util.Map.of("Content-Range", "bytes 1-2/3"), "bc"));
                var request = HttpRequest.newBuilder(viewer.url()).header("Range", "bytes=1-2")
                        .header("If-Match", viewer.headers().get("If-Match").getFirst()).GET().build();
                var reply = http.send(request, HttpResponse.BodyHandlers.ofString());
                assertThat(reply.statusCode()).isEqualTo(206);
                assertThat(reply.body()).isEqualTo("bc");
                var range = seen.remove();
                assertThat(range.method()).isEqualTo("GET");
                assertThat(range.headers().getFirst("Range")).isEqualTo("bytes=1-2");
                assertThat(range.headers().getFirst("If-Match")).isEqualTo(head.etag());
                var anonymous = HttpRequest.newBuilder(endpoint.resolve(viewer.url().getPath())).GET().build();
                assertThat(http.send(anonymous, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(403);
                providerTime.set(viewer.expiresAt().plusSeconds(1));
                assertThat(http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(403);
            }
            var download = storage.authorizeRead(key, head.etag(), "notes.pdf", true, Duration.ofMinutes(2));
            assertThat(URLDecoder.decode(download.url().getRawQuery(), StandardCharsets.UTF_8))
                    .contains("response-content-disposition=attachment", "notes.pdf");

            script.add(ok("""
                    <ListPartsResult><Key>uploads/opaque-neighbor</Key><UploadId>%s</UploadId>
                    <IsTruncated>false</IsTruncated></ListPartsResult>
                    """.formatted(LONG_ID)));
            assertThatThrownBy(() -> storage.multipartExists(key, LONG_ID)).isInstanceOfSatisfying(
                    UploadStorage.Rejected.class, error -> assertThat(error.failure()).isEqualTo(UploadStorage.Failure.PRECONDITION));
            seen.remove();
            script.add(ok("""
                    <ListPartsResult><Key>uploads/opaque</Key><UploadId>listing-handle-b</UploadId>
                    <IsTruncated>false</IsTruncated></ListPartsResult>
                    """));
            assertThatThrownBy(() -> storage.parts(key, LONG_ID)).isInstanceOfSatisfying(
                    UploadStorage.Rejected.class, error -> assertThat(error.failure()).isEqualTo(UploadStorage.Failure.PRECONDITION));
            seen.remove();
            script.add(new Reply(404, java.util.Map.of(), "<Error><Code>NoSuchUpload</Code></Error>"));
            assertThat(storage.multipartExists(key, LONG_ID)).isFalse();
            assertThat(seen.remove().uri().getQuery()).contains("uploadId=" + LONG_ID);
            script.add(new Reply(404, java.util.Map.of(), "<Error><Code>NoSuchUpload</Code></Error>"));
            storage.abort(key, LONG_ID);
            assertThat(seen.remove().uri().getQuery()).contains("uploadId=" + LONG_ID);
            script.add(new Reply(204, java.util.Map.of(), ""));
            storage.delete(key);
            assertThat(seen.remove().method()).isEqualTo("DELETE");
            script.add(new Reply(404, java.util.Map.of(), ""));
            assertThat(storage.inspect(key)).isEmpty();
            seen.remove();
            script.add(new Reply(404, java.util.Map.of(), ""));
            script.add(new Reply(200, java.util.Map.of(), ""));
            assertThat(storage.confirmAbsent(key)).isTrue();
            assertThat(seen.remove().uri().getPath()).isEqualTo("/private-bucket/" + key);
            assertThat(seen.remove().uri().getPath()).isEqualTo("/private-bucket");
            script.add(new Reply(404, java.util.Map.of(), ""));
            script.add(new Reply(404, java.util.Map.of(), ""));
            assertThatThrownBy(() -> storage.confirmAbsent(key)).isInstanceOf(UploadStorage.Rejected.class);
        } finally {
            server.stop(0);
        }
    }

    private static boolean fixtureAcceptsGrant(URI uri, Instant now) {
        if (uri.getRawQuery() == null) return false;
        var fields = java.util.Arrays.stream(uri.getRawQuery().split("&"))
                .map(part -> part.split("=", 2))
                .collect(java.util.stream.Collectors.toMap(pair -> pair[0], pair -> pair.length == 2 ? pair[1] : ""));
        if (!fields.keySet().containsAll(List.of("X-Amz-Signature", "X-Amz-Date", "X-Amz-Expires"))) return false;
        var date = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmssX");
        var signedAt = Instant.from(date.parse(fields.get("X-Amz-Date")));
        return now.isBefore(signedAt.plusSeconds(Long.parseLong(fields.get("X-Amz-Expires"))));
    }

    private static Reply ok(String body) {
        return new Reply(200, java.util.Map.of("Content-Type", "application/xml"), body);
    }

    private record Reply(int status, java.util.Map<String, String> headers, String body) {}

    private record Call(String method, URI uri, com.sun.net.httpserver.Headers headers, String body) {}
}
