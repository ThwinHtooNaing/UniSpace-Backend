package com.unispace.infrastructure.security;

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.unispace.filemanagement.application.FileDeletion;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.uploads.application.UploadRules;
import com.unispace.uploads.application.UploadScanner;
import com.unispace.uploads.application.UploadService;
import com.unispace.uploads.application.UploadStorage;
import com.unispace.uploads.infrastructure.B10ClamdRoute;
import com.unispace.uploads.persistence.UploadOperationLock;
import com.unispace.uploads.persistence.UploadStore;
import java.math.BigInteger;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static com.unispace.infrastructure.security.B10R2ScopedStorage.BUCKET;
import static com.unispace.infrastructure.security.B10R2ScopedStorage.LOCK_PREFIX;
import static com.unispace.infrastructure.security.B10R2ScopedStorage.PREFIX;
import static com.unispace.infrastructure.security.B10R2ScopedStorage.RUN_ID;
import static com.unispace.infrastructure.security.B10R2ScopedStorage.UUID_KEY;

// Run explicitly. A normal test run never selects this acceptance harness.
@SpringBootTest(properties = {
        "unispace.uploads.enabled=true",
        "unispace.uploads.r2.account-id=false",
        "unispace.uploads.clamd.host=127.0.0.1",
        "unispace.uploads.clamd.port=3311"
})
@ActiveProfiles("test")
@Testcontainers
@DirtiesContext
@EnabledIfSystemProperty(named = "unispace.mysql.tests", matches = "true")
@Import(B10R2AcceptanceEnvironment.RunFixtures.class)
class B10R2AcceptanceEnvironment {
    private static final String MODE = System.getProperty("b10.r2.mode", "offline");
    static final Path RUN = Path.of("target", "b10-r2-acceptance", RUN_ID);
    private static final String SCHEMA = "b10_r2_acceptance";
    static final String CREATE = "/api/v1/channels/1/uploads";
    private static final byte[] PDF = "%PDF-1.4\nSynthetic B10 environment check\n".getBytes(StandardCharsets.US_ASCII);
    private static final ExposedPort MYSQL_PORT = ExposedPort.tcp(3306);
    private static final int LOOPBACK_PORT = disposablePort();
    @Container static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4").withDatabaseName(SCHEMA)
            .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig()
                    .withPortBindings(new PortBinding(Ports.Binding.bindIpAndPort("127.0.0.1", LOOPBACK_PORT), MYSQL_PORT)));
    @TempDir static Path keys;

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate db;
    @Autowired UniSpaceJwtService tokens;
    @Autowired UploadService uploads;
    @Autowired UploadOperationLock operations;
    @Autowired UploadStore store;
    @Autowired(required = false) UploadTestFixtures.Storage storage;
    @Autowired(required = false) B10R2ScopedStorage scopedStorage;
    @Autowired(required = false) B10ClamdRoute scannerRoute;
    @Autowired FileDeletion deletion;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) throws Exception {
        int port = MYSQL.getMappedPort(3306);
        var bindings = MYSQL.getContainerInfo().getNetworkSettings().getPorts().getBindings().get(MYSQL_PORT);
        if (!("localhost".equals(MYSQL.getHost()) || "127.0.0.1".equals(MYSQL.getHost()))
                || port != LOOPBACK_PORT
                || bindings == null || bindings.length != 1 || !"127.0.0.1".equals(bindings[0].getHostIp())) {
            throw new IllegalStateException("Acceptance fixture requires a disposable loopback MySQL endpoint");
        }
        properties.add("spring.datasource.url", MYSQL::getJdbcUrl);
        properties.add("spring.datasource.username", MYSQL::getUsername);
        properties.add("spring.datasource.password", MYSQL::getPassword);
        properties.add("spring.flyway.url", MYSQL::getJdbcUrl);
        properties.add("spring.flyway.user", MYSQL::getUsername);
        properties.add("spring.flyway.password", MYSQL::getPassword);
        var key = JwtKeyConfigurationTests.key("b10-r2-acceptance", 3072);
        var jwt = JwtKeyConfigurationTests.writeKeys(keys, key, key.toPublicJWK());
        properties.add("unispace.jwt.issuer", jwt::issuer);
        properties.add("unispace.jwt.keys.kid", jwt.keys()::kid);
        properties.add("unispace.jwt.keys.signing", jwt.keys()::signing);
        properties.add("unispace.jwt.keys.verification", jwt.keys()::verification);
        if (!"offline".equals(MODE)) {
            if (!("probe".equals(MODE) || RUN_ID.equals(MODE))) {
                throw new IllegalStateException("Invalid B10 R2 acceptance mode");
            }
            properties.add("b10.r2.connected", () -> "true");
            properties.add("unispace.uploads.r2.account-id", () -> credential("ACCOUNT_ID", "[0-9a-f]{32}"));
            properties.add("unispace.uploads.r2.bucket", () -> BUCKET);
            properties.add("unispace.uploads.r2.access-key-id", () -> credential("ACCESS_KEY_ID", "[A-Za-z0-9_+./=-]+"));
            properties.add("unispace.uploads.r2.secret-access-key",
                    () -> credential("SECRET_ACCESS_KEY", "[A-Za-z0-9_+./=-]+"));
        }
    }

    private static int disposablePort() {
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            int selected = socket.getLocalPort();
            if (selected == 3308 || selected == 3309) {
                throw new IllegalStateException("Acceptance MySQL cannot bind a persistent port");
            }
            return selected;
        } catch (IOException unavailable) {
            throw new IllegalStateException("Cannot select a disposable loopback port");
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class RunFixtures {
        @Bean
        @ConditionalOnProperty(name = "b10.r2.connected", havingValue = "false", matchIfMissing = true)
        UploadTestFixtures.Storage storage() {
            return new UploadTestFixtures.Storage();
        }

        @Bean(destroyMethod = "close")
        @ConditionalOnProperty(name = "b10.r2.connected", havingValue = "true")
        S3Client acceptanceInventoryClient() {
            return S3Client.builder().endpointOverride(endpoint()).region(Region.of("auto"))
                    .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(
                            credential("ACCESS_KEY_ID", "[A-Za-z0-9_+./=-]+"),
                            credential("SECRET_ACCESS_KEY", "[A-Za-z0-9_+./=-]+"))))
                    .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                    .httpClientBuilder(UrlConnectionHttpClient.builder().connectionTimeout(Duration.ofSeconds(5))
                            .socketTimeout(Duration.ofSeconds(20)))
                    .overrideConfiguration(c -> c.apiCallTimeout(Duration.ofSeconds(30))
                            .retryStrategy(retry -> retry.maxAttempts(1)))
                    .build();
        }

        @Bean
        @Primary
        @ConditionalOnProperty(name = "b10.r2.connected", havingValue = "true")
        B10R2ScopedStorage scopedStorage(@Qualifier("r2UploadStorage") UploadStorage delegate, S3Client inventory) {
            return new B10R2ScopedStorage(delegate, () -> {
                var objects = inventory.listObjectsV2(r -> r.bucket(BUCKET).prefix(PREFIX).maxKeys(4));
                var uploads = inventory.listMultipartUploads(r -> r.bucket(BUCKET).prefix(PREFIX).maxUploads(5));
                if (Boolean.TRUE.equals(objects.isTruncated()) || Boolean.TRUE.equals(uploads.isTruncated())
                        || !PREFIX.equals(objects.prefix()) || !PREFIX.equals(uploads.prefix())) {
                    throw new IllegalStateException("R2 inventory response exceeded the approved bounds");
                }
                var keys = objects.contents().stream().map(object -> object.key()).collect(Collectors.toSet());
                var multipart = uploads.uploads().stream()
                        .map(upload -> new B10R2ScopedStorage.Multipart(upload.key(), upload.uploadId()))
                        .collect(Collectors.toSet());
                if (keys.size() != objects.contents().size() || multipart.size() != uploads.uploads().size()) {
                    throw new IllegalStateException("R2 inventory response contained duplicate entries");
                }
                return new B10R2ScopedStorage.Inventory(keys, multipart);
            }, RUN.resolve("live-resources.log"), RUN_ID.equals(MODE));
        }

        @Bean
        @Primary
        @ConditionalOnProperty(name = "b10.r2.connected", havingValue = "true")
        B10ClamdRoute scannerRoute(@Qualifier("clamdUploadScanner") UploadScanner scanner) {
            return new B10ClamdRoute(scanner);
        }

        @Bean
        @Primary
        UploadStore acceptanceUploadStore(JdbcTemplate db) {
            return new UploadStore(db) {
                @Override
                public BigInteger insert(AccessSession session, BigInteger channel, UploadRules.Request request,
                                         String key, byte[] fingerprint, Instant expires) {
                    if (!key.matches("uploads/" + UUID_KEY)) {
                        throw new IllegalStateException("Unexpected generated upload key");
                    }
                    return super.insert(session, channel, request, PREFIX + key.substring("uploads/".length()),
                            fingerprint, expires);
                }
            };
        }

        @Bean
        @Primary
        UploadOperationLock acceptanceUploadLock(DataSource dataSource) {
            return new UploadOperationLock(dataSource) {
                @Override
                public <T> Optional<T> tryRun(String key, Supplier<T> action) {
                    if (!key.matches(PREFIX + UUID_KEY)) {
                        throw new IllegalArgumentException("Upload operation is outside the acceptance prefix");
                    }
                    // Keep the real MySQL advisory lock under its 64-character name limit.
                    return super.tryRun(LOCK_PREFIX + key.substring(PREFIX.length()), action);
                }
            };
        }
    }

    @Test
    @DisabledIfSystemProperty(named = "b10.r2.mode", matches = "probe|" + RUN_ID)
    void verifiesScopedStorageAndSyntheticAccountsThroughNormalAuthorization() throws Exception {
        seed();
        var http = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        http.perform(create()).andExpect(status().isUnauthorized());
        http.perform(create().header("Authorization", bearer(2)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("UPLOAD_PERMISSION_REQUIRED"));

        var response = http.perform(create().header("Authorization", bearer(1)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsByteArray();
        var uploadId = new BigInteger(JsonMapper.builder().build().readTree(response).get("session")
                .get("uploadId").asString());
        var item = store.find(uploadId).orElseThrow();
        assertThat(item.objectKey()).matches(PREFIX + UUID_KEY);
        String upload = "/api/v1/uploads/" + uploadId;
        String file = "/api/v1/files/" + item.fileId();
        http.perform(get(upload).header("Authorization", bearer(2))).andExpect(status().isNotFound());
        http.perform(post(file + "/download-grants").header("Authorization", bearer(1)))
                .andExpect(status().isNotFound());

        uploads.reconcile();
        assertThat(storage.multipartUploads(item.objectKey())).hasSize(1);
        storage.put(item.objectKey(), 1, PDF);
        http.perform(post(upload + "/complete").header("Authorization", bearer(1))).andExpect(status().isAccepted());
        uploads.reconcile();
        http.perform(get(upload).header("Authorization", bearer(1)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.session.state").value("COMPLETED"));
        http.perform(post(file + "/download-grants").header("Authorization", bearer(2)))
                .andExpect(status().isNotFound());
        http.perform(post(file + "/download-grants").header("Authorization", bearer(1))).andExpect(status().isOk());
        http.perform(post(file + "/trash").header("Authorization", bearer(1))).andExpect(status().isOk());
        http.perform(delete(file).header("Authorization", bearer(1))).andExpect(status().isAccepted());
        deletion.reconcile();
        assertThat(storage.inspect(item.objectKey())).isEmpty();
        assertThat(storage.multipartUploads(item.objectKey())).isEmpty();
    }

    @Test
    @EnabledIfSystemProperty(named = "b10.r2.mode", matches = "probe")
    void verifiesConnectedWiringWithWritesDisabled() throws Exception {
        seed();
        verifyConnectedWiring();
        scopedStorage.verifyEmptyPrefix();
        assertThatThrownBy(scopedStorage::preflight).isInstanceOf(IllegalStateException.class);
        System.out.println("R2 probe passed: primary guarded adapter, real advisory lock (52 characters), empty prefix, writes disabled.");
    }

    @Test
    @EnabledIfSystemProperty(named = "b10.r2.mode", matches = RUN_ID)
    void executesApprovedLiveJourneys() throws Exception {
        seed();
        verifyConnectedWiring();
        new B10R2LiveJourneys(this).run();
    }

    private void verifyConnectedWiring() {
        assertThat(context.getBean(UploadStorage.class)).isSameAs(scopedStorage);
        assertThat(context.getBean("r2UploadStorage", UploadStorage.class).getClass().getSimpleName())
                .isEqualTo("R2UploadStorage");
        assertThat(storage).isNull();
        String suffix = "00000000-0000-0000-0000-000000000000";
        String lock = "unispace:" + LOCK_PREFIX + suffix;
        assertThat(lock).hasSize(52);
        assertThat(operations.tryRun(PREFIX + suffix, () ->
                db.queryForObject("SELECT IS_USED_LOCK(?) IS NOT NULL", Boolean.class, lock))).contains(true);
    }

    private void seed() throws Exception {
        assertThat(db.queryForObject("SELECT DATABASE()", String.class)).isEqualTo(SCHEMA);
        assertThat(db.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank", String.class))
                .containsExactly("1", "2", "3", "4", "5", "6");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM users", Integer.class)).isZero();
        assertThatThrownBy(() -> operations.tryRun("uploads/outside-acceptance", () -> true))
                .isInstanceOf(IllegalArgumentException.class);
        createStudent(1, "Uploader");
        createStudent(2, "Nonmember");
        db.update("""
                INSERT INTO channels (id,name,name_normalized,creator_user_id,version,created_at,updated_at)
                VALUES (1,'B10 R2 acceptance','b10 r2 acceptance',1,0,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """);
        db.update("INSERT INTO channel_memberships (user_id,channel_id,joined_at) VALUES (1,1,UTC_TIMESTAMP(6))");
        db.update("UPDATE channels SET owner_user_id=1 WHERE id=1");

    }

    private void createStudent(int id, String name) throws Exception {
        var device = new ECKeyGenerator(Curve.P_256).generate().toPublicJWK();
        db.update("""
                INSERT INTO users (id,role,status,first_name,last_name,email_verified_at,created_at,updated_at)
                VALUES (?,'STUDENT','ACTIVE',?,'Synthetic',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """, id, name);
        db.update("""
                INSERT INTO provider_identities (user_id,provider,provider_subject,linked_at)
                VALUES (?,'GOOGLE',?,UTC_TIMESTAMP(6))
                """, id, "b10-r2-synthetic-" + id);
        db.update("""
                INSERT INTO trusted_devices (id,user_id,device_key_hash,public_key_jwk,verified_at)
                VALUES (?,?,?,?,UTC_TIMESTAMP(6))
                """, id, id, HexFormat.of().formatHex(device.computeThumbprint().decode()), device.toJSONString());
        db.update("""
                INSERT INTO auth_sessions (id,user_id,device_id,refresh_token_hash,created_at,expires_at)
                VALUES (?,?,?,SHA2(?,256),UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)+INTERVAL 1 DAY)
                """, id, id, id, "b10-r2-synthetic-session-" + id);
    }

    private static MockHttpServletRequestBuilder create() {
        return post(CREATE).header("Idempotency-Key", "b10-r2-readiness")
                .contentType("application/json").content("""
                        {"filename":"readiness.pdf","category":"PDF","mimeType":"application/pdf","sizeBytes":%d}
                        """.formatted(PDF.length));
    }

    String bearer(int user) {
        var id = BigInteger.valueOf(user);
        return "Bearer " + tokens.issueAccess(id, id);
    }

    static URI endpoint() {
        return URI.create("https://" + credential("ACCOUNT_ID", "[0-9a-f]{32}") + ".r2.cloudflarestorage.com");
    }

    private static String credential(String name, String pattern) {
        var value = System.getenv("B10_R2_TEST_" + name);
        if (value == null || !value.matches(pattern)) throw new IllegalStateException("Invalid B10 R2 " + name);
        return value;
    }
}
