package com.unispace.infrastructure.security;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
@ActiveProfiles("lan-dev")
@Testcontainers
@EnabledIfSystemProperty(named = "unispace.mysql.tests", matches = "true")
class LanDevProfileTests {
    private static final String TEST_STORE_PASSWORD = "lan-dev-fixture";
    @Container static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4")
            .withDatabaseName("unispace_b10").withUsername("unispace_b10_app").withUrlParam("sslMode", "REQUIRED");
    @TempDir static Path keyDir;
    @LocalServerPort int port;
    @Autowired HealthEndpoint health;
    @Autowired JdbcTemplate database;
    @Autowired Flyway flyway;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) throws Exception {
        // Testcontainers supplies a disposable endpoint and overrides the profile's persistent target.
        properties.add("spring.datasource.url", MYSQL::getJdbcUrl);
        properties.add("B10_MYSQL_APP_PASSWORD", MYSQL::getPassword);
        properties.add("B10_FLYWAY_ENABLED", () -> "true");
        properties.add("B10_API_BIND_ADDRESS", () -> "127.0.0.1");
        properties.add("B10_API_PORT", () -> "0");
        properties.add("B10_UPLOADS_ENABLED", () -> "false");

        var key = JwtKeyConfigurationTests.key("lan-dev-test", 3072);
        var jwt = JwtKeyConfigurationTests.writeKeys(keyDir, key, key.toPublicJWK());
        properties.add("unispace.jwt.issuer", jwt::issuer);
        properties.add("unispace.jwt.keys.kid", jwt.keys()::kid);
        properties.add("unispace.jwt.keys.signing", jwt.keys()::signing);
        properties.add("unispace.jwt.keys.verification", jwt.keys()::verification);

        Path keytool = Path.of(System.getProperty("java.home"), "bin", "keytool");
        Path store = keyDir.resolve("https.p12");
        var process = new ProcessBuilder(keytool.toString(), "-genkeypair", "-alias", "ssl", "-keyalg", "RSA",
                "-dname", "CN=UniSpace Test", "-ext", "SAN=IP:127.0.0.1", "-validity", "2",
                "-storetype", "PKCS12", "-keystore", store.toString(), "-storepass", TEST_STORE_PASSWORD)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        if (!process.waitFor(20, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IllegalStateException("Test TLS key generation timed out");
        }
        assertThat(process.exitValue()).isZero();
        properties.add("B10_TLS_KEYSTORE", store::toUri);
        properties.add("B10_TLS_KEYSTORE_PASSWORD", () -> TEST_STORE_PASSWORD);
    }

    @Test
    void startsOnHttpsWithValidatedDatabaseAndProtectedRoutes() throws Exception {
        assertThat(health.health().getStatus().getCode()).isEqualTo("UP");
        assertThat(database.queryForObject("SELECT DATABASE()", String.class)).isEqualTo("unispace_b10");
        flyway.validate();
        assertThat(database.queryForList("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank",
                String.class)).containsExactly("1", "2", "3", "4", "5", "6", "7");
        assertThat(database.queryForList("""
                SELECT constraint_name FROM information_schema.table_constraints WHERE constraint_schema = DATABASE()
                """, String.class)).contains("fk_channels_owner_membership", "uq_consumed_refresh_digest",
                "ck_administration_guard_singleton", "fk_membership_requests_successor", "uq_upload_sessions_managed_file",
                "ck_upload_sessions_managed_intent", "fk_push_endpoint_device", "uq_notifications_push_reference");

        try (var client = HttpClient.newBuilder().sslContext(testTrust()).connectTimeout(Duration.ofSeconds(5)).build()) {
            var profile = get(client, "/api/v1/me/profile");
            assertThat(profile.statusCode()).isEqualTo(401);
            assertThat(profile.body()).contains("AUTHENTICATION_REQUIRED");
            assertThat(get(client, "/actuator/health").statusCode()).isEqualTo(401);
        }
    }

    private HttpResponse<String> get(HttpClient client, String route) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("https://127.0.0.1:" + port + route))
                .timeout(Duration.ofSeconds(5)).GET().build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static SSLContext testTrust() throws Exception {
        var store = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(keyDir.resolve("https.p12"))) {
            store.load(input, TEST_STORE_PASSWORD.toCharArray());
        }
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(store);
        var context = SSLContext.getInstance("TLS");
        context.init(null, trust.getTrustManagers(), null);
        return context;
    }
}
