package com.unispace.uploads.infrastructure;

import com.unispace.uploads.application.UploadStorage;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ContentDisposition;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CompletedMultipartUpload;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.ListPartsResponse;
import software.amazon.awssdk.services.s3.model.NoSuchUploadException;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

final class R2UploadStorage implements UploadStorage, AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(R2UploadStorage.class);
    private static final String MARKER = "unispace-upload";
    private final S3Client client;
    private final S3Presigner presigner;
    private final String bucket;

    R2UploadStorage(S3Client client, S3Presigner presigner, String bucket) {
        this.client = client;
        this.presigner = presigner;
        this.bucket = bucket;
    }

    @Override
    public String initiate(String key, String mimeType) {
        return request(() -> client.createMultipartUpload(r -> r.bucket(bucket).key(key)
                .contentType(mimeType).contentDisposition("attachment").cacheControl("private, no-store")
                .metadata(Map.of(MARKER, key))).uploadId());
    }

    @Override
    public List<String> multipartUploads(String key) {
        // The listing is for inventory only. R2 can return a different handle from the creation response.
        return request(() -> client.listMultipartUploadsPaginator(r -> r.bucket(bucket).prefix(key))
                .uploads().stream().filter(upload -> key.equals(upload.key())).map(upload -> upload.uploadId()).toList());
    }

    @Override
    public Authorization authorize(String key, String multipartId, int part, long size, Duration lifetime) {
        var signed = request(() -> presigner.presignUploadPart(r -> r.signatureDuration(lifetime)
                .uploadPartRequest(p -> p.bucket(bucket).key(key).uploadId(multipartId).partNumber(part)
                        .contentLength(size)
                        .overrideConfiguration(c -> c.putHeader("Content-Length", Long.toString(size))))));
        var headers = new TreeMap<String, List<String>>(String.CASE_INSENSITIVE_ORDER);
        headers.putAll(signed.signedHeaders());
        var length = headers.remove("Content-Length");
        if (!List.of(Long.toString(size)).equals(length)) {
            throw new Rejected(Failure.CONFIGURATION);
        }
        headers.put("Content-Length", length);
        headers.remove("Host"); // The HTTP client derives the signed Host from the URL.
        return new Authorization(java.net.URI.create(signed.url().toExternalForm()), Map.copyOf(headers),
                signed.expiration());
    }

    @Override
    public List<Part> parts(String key, String multipartId) {
        return request(() -> client.listPartsPaginator(r -> r.bucket(bucket).key(key).uploadId(multipartId))
                .stream().flatMap(page -> {
                    verifyMultipartResponse(page, key, multipartId);
                    return page.parts().stream();
                }).map(part -> new Part(part.partNumber(), part.size(), part.eTag(), part.lastModified()))
                .toList());
    }

    @Override
    public boolean multipartExists(String key, String multipartId) {
        try {
            var response = request(() -> client.listParts(r -> r.bucket(bucket).key(key).uploadId(multipartId).maxParts(1)));
            verifyMultipartResponse(response, key, multipartId);
            return true;
        } catch (Rejected failure) {
            if (failure.failure() == Failure.MISSING_UPLOAD) return false;
            throw failure;
        }
    }

    private static void verifyMultipartResponse(ListPartsResponse response, String key, String multipartId) {
        if (!key.equals(response.key()) || !multipartId.equals(response.uploadId())) {
            throw new Rejected(Failure.PRECONDITION);
        }
    }

    @Override
    public void complete(String key, String multipartId, List<Part> parts) {
        var completed = parts.stream().map(part -> CompletedPart.builder()
                .partNumber(part.number()).eTag(part.etag()).build()).toList();
        request(() -> client.completeMultipartUpload(r -> r.bucket(bucket).key(key).uploadId(multipartId)
                .ifNoneMatch("*").multipartUpload(CompletedMultipartUpload.builder().parts(completed).build())));
    }

    @Override
    public void abort(String key, String multipartId) {
        try {
            request(() -> client.abortMultipartUpload(r -> r.bucket(bucket).key(key).uploadId(multipartId)));
        } catch (Rejected rejected) {
            if (rejected.failure() != Failure.MISSING_UPLOAD) throw rejected;
        }
    }

    @Override
    public Optional<Metadata> inspect(String key) {
        return request(() -> {
            try {
                var object = client.headObject(r -> r.bucket(bucket).key(key));
                return Optional.of(new Metadata(object.contentLength(), object.contentType(), object.eTag(),
                        object.metadata().get(MARKER)));
            } catch (S3Exception failure) {
                if (failure.statusCode() == 404) return Optional.empty();
                throw failure;
            }
        });
    }

    @Override
    public boolean confirmAbsent(String key) {
        if (inspect(key).isPresent()) return false;
        // A missing or inaccessible bucket must never be accepted as confirmed object removal.
        request(() -> client.headBucket(r -> r.bucket(bucket)));
        return true;
    }

    @Override
    public InputStream read(String key, String etag) {
        return request(() -> client.getObject(r -> r.bucket(bucket).key(key).ifMatch(etag)));
    }

    @Override
    public Authorization authorizeRead(String key, String etag, String filename, boolean download, Duration lifetime) {
        var disposition = (download ? ContentDisposition.attachment() : ContentDisposition.inline())
                .filename(filename, StandardCharsets.UTF_8).build();
        var signed = request(() -> presigner.presignGetObject(r -> r.signatureDuration(lifetime)
                .getObjectRequest(g -> g.bucket(bucket).key(key).ifMatch(etag)
                        .responseContentDisposition(disposition.toString()).responseCacheControl("private, no-store"))));
        var headers = new TreeMap<String, List<String>>(String.CASE_INSENSITIVE_ORDER);
        headers.putAll(signed.signedHeaders());
        headers.remove("Host");
        if (headers.size() != 1 || !List.of(etag).equals(headers.get("If-Match"))) {
            throw new Rejected(Failure.CONFIGURATION);
        }
        // Range is unsigned so the client can seek using the same object-scoped grant.
        return new Authorization(URI.create(signed.url().toExternalForm()), Map.of("If-Match", List.of(etag)),
                signed.expiration());
    }

    @Override
    public void delete(String key) {
        request(() -> client.deleteObject(r -> r.bucket(bucket).key(key)));
    }

    private static <T> T request(Supplier<T> call) {
        try {
            return call.get();
        } catch (S3Exception failure) {
            String code = failure.awsErrorDetails() == null ? "" : failure.awsErrorDetails().errorCode();
            Failure type;
            if (failure instanceof NoSuchUploadException || "NoSuchUpload".equals(code)) {
                type = Failure.MISSING_UPLOAD;
            } else if ("InvalidPart".equals(code) || "InvalidPartOrder".equals(code) || "EntityTooSmall".equals(code)) {
                type = Failure.INVALID_PARTS;
            } else if (failure.statusCode() == 412) {
                type = Failure.PRECONDITION;
            } else if (failure.statusCode() >= 500 || failure.statusCode() == 429 || failure.statusCode() == 408
                    || "SlowDown".equals(code) || "ClientDisconnect".equals(code) || failure.statusCode() == 409) {
                type = Failure.UNAVAILABLE;
            } else {
                type = Failure.CONFIGURATION;
            }
            log.warn("R2 operation rejected with HTTP {} ({})", failure.statusCode(), type);
            throw new Rejected(type);
        } catch (SdkClientException failure) {
            log.warn("R2 transport or request preparation failed");
            throw new Rejected(Failure.UNAVAILABLE);
        }
    }

    @Override
    public void close() {
        try {
            presigner.close();
        } finally {
            client.close();
        }
    }

}
