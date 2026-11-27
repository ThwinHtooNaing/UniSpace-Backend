package com.unispace.uploads.infrastructure;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "unispace.uploads.enabled", havingValue = "true")
class UploadInfrastructure {
    @Bean
    @ConditionalOnProperty("unispace.uploads.r2.account-id")
    R2UploadStorage r2UploadStorage(Environment env) {
        String account = env.getRequiredProperty("unispace.uploads.r2.account-id");
        String bucket = env.getRequiredProperty("unispace.uploads.r2.bucket");
        if (!account.matches("[0-9a-f]{32}") || !bucket.matches("[a-z0-9][a-z0-9-]{1,61}[a-z0-9]")) {
            throw new IllegalArgumentException("Invalid R2 account or bucket identifier");
        }
        var endpoint = URI.create("https://" + account + ".r2.cloudflarestorage.com");
        var credentials = StaticCredentialsProvider.create(AwsBasicCredentials.create(
                env.getRequiredProperty("unispace.uploads.r2.access-key-id"),
                env.getRequiredProperty("unispace.uploads.r2.secret-access-key")));
        var configuration = S3Configuration.builder().pathStyleAccessEnabled(true).build();
        var client = S3Client.builder().endpointOverride(endpoint).region(Region.of("auto"))
                .credentialsProvider(credentials).serviceConfiguration(configuration)
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
                .httpClientBuilder(UrlConnectionHttpClient.builder().connectionTimeout(Duration.ofSeconds(5))
                        .socketTimeout(Duration.ofSeconds(20)))
                .overrideConfiguration(c -> c.apiCallTimeout(Duration.ofSeconds(30))
                        .retryStrategy(retry -> retry.maxAttempts(1)))
                .build();
        try {
            var presigner = S3Presigner.builder().endpointOverride(endpoint).region(Region.of("auto"))
                    .credentialsProvider(credentials).serviceConfiguration(configuration).build();
            return new R2UploadStorage(client, presigner, bucket);
        } catch (RuntimeException invalid) {
            client.close();
            throw invalid;
        }
    }

    @Bean
    @ConditionalOnProperty("unispace.uploads.clamd.host")
    ClamdUploadScanner clamdUploadScanner(Environment env) {
        return new ClamdUploadScanner(env.getRequiredProperty("unispace.uploads.clamd.host"),
                env.getProperty("unispace.uploads.clamd.port", Integer.class, 3310));
    }
}
