package com.unispace.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import com.unispace.identity.application.RegistrationEmailSender;
import com.unispace.identity.application.RegistrationEmailSender.DeliveryFailed;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import java.io.Console;
import java.io.IOException;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.json.JsonMapper;

// Explicit selection only. The default mode uses an in-memory mailbox.
@SpringBootTest(properties = {
        "unispace.uploads.enabled=false", "unispace.uploads.r2.account-id=false",
        "unispace.auth.google.audience=false", "spring.flyway.enabled=true", "spring.flyway.target=6",
        "spring.mail.test-connection=false", "spring.jpa.show-sql=false",
        "logging.level.org.springframework.test.web.servlet=INFO", "logging.level.org.springframework.web=INFO",
        "logging.level.org.hibernate.orm.jdbc.bind=OFF", "logging.level.org.eclipse.angus.mail=OFF"
})
@ActiveProfiles("test")
@Testcontainers
@DirtiesContext
@EnabledIfSystemProperty(named = "unispace.mysql.tests", matches = "true")
@Import(B10SmtpAcceptance.MailFixture.class)
class B10SmtpAcceptance {
    private static final String MODE = System.getProperty("b10.smtp.mode", "offline");
    private static final boolean LIVE = "gmail-live".equals(MODE);
    private static final String SMTP = "unispace.auth.otp.smtp.";
    private static final String ROOT = "/api/v1/me";
    private static final String SCHEMA = "b10_smtp_acceptance";
    private static final String LOOPBACK = "127.0.0.1";
    private static final ExposedPort MYSQL_PORT = ExposedPort.tcp(3306);
    private static final int LOOPBACK_PORT = disposablePort();
    private static final JsonMapper JSON = new JsonMapper();

    @Container static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4").withDatabaseName(SCHEMA)
            .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig()
                    .withPortBindings(new PortBinding(Ports.Binding.bindIpAndPort(LOOPBACK, LOOPBACK_PORT), MYSQL_PORT)));
    @TempDir static Path keys;
    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate db;
    @Autowired UniSpaceJwtService tokens;
    @Autowired ScopedSender mail;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) throws Exception {
        if (LIVE) record("mysql-container", MYSQL.getContainerId());
        var bindings = MYSQL.getContainerInfo().getNetworkSettings().getPorts().getBindings().get(MYSQL_PORT);
        if (!("localhost".equals(MYSQL.getHost()) || LOOPBACK.equals(MYSQL.getHost()))
                || MYSQL.getMappedPort(3306) != LOOPBACK_PORT
                || bindings == null || bindings.length != 1 || !LOOPBACK.equals(bindings[0].getHostIp())) {
            throw new IllegalStateException("SMTP acceptance requires disposable loopback MySQL");
        }
        String jdbc = "jdbc:mysql://" + LOOPBACK + ":" + LOOPBACK_PORT + "/" + SCHEMA
                + "?sslMode=REQUIRED&connectionTimeZone=%2B00:00&forceConnectionTimeZoneToSession=true";
        for (String prefix : new String[]{"spring.datasource.", "spring.flyway."}) {
            properties.add(prefix + "url", () -> jdbc);
            properties.add(prefix + "password", MYSQL::getPassword);
        }
        properties.add("spring.datasource.username", MYSQL::getUsername);
        properties.add("spring.flyway.user", MYSQL::getUsername);
        var key = JwtKeyConfigurationTests.key("b10-smtp-acceptance", 3072);
        var jwt = JwtKeyConfigurationTests.writeKeys(keys, key, key.toPublicJWK());
        properties.add("unispace.jwt.issuer", jwt::issuer);
        properties.add("unispace.jwt.keys.kid", jwt.keys()::kid);
        properties.add("unispace.jwt.keys.signing", jwt.keys()::signing);
        properties.add("unispace.jwt.keys.verification", jwt.keys()::verification);
        byte[] secret = new byte[32];
        new SecureRandom().nextBytes(secret);
        String otpKey = Base64.getEncoder().encodeToString(secret);
        properties.add("unispace.auth.otp.hmac.key", () -> otpKey);

        if (LIVE) {
            String from = approvedAddress("B10_SMTP_APPROVED_SENDER");
            String password = System.getenv("UNISPACE_AUTH_OTP_SMTP_PASSWORD");
            if (System.console() == null || !from.equals(System.getenv("UNISPACE_AUTH_OTP_SMTP_USERNAME"))
                    || password == null || password.isBlank()) {
                throw new IllegalStateException("Live SMTP requires an interactive console and the approved Gmail account");
            }
            approvedAddress("B10_SMTP_APPROVED_RECIPIENT");
            properties.add(SMTP + "host", () -> "smtp.gmail.com");
            properties.add(SMTP + "port", () -> "587");
            properties.add(SMTP + "username", () -> from);
            properties.add(SMTP + "from", () -> from);
            properties.add(SMTP + "password", () -> password);
        } else {
            if (!"offline".equals(MODE)) throw new IllegalStateException("Unrecognized SMTP acceptance mode");
            properties.add(SMTP + "host", () -> "false");
        }
    }

    @Test
    void issuesOneRegistrationOtpAndVerifiesTheInboxCode() throws Exception {
        assertThat(db.queryForObject("SELECT DATABASE()", String.class)).isEqualTo(SCHEMA);
        assertThat(db.queryForList("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank",
                String.class)).containsExactly("1", "2", "3", "4", "5", "6");
        var http = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String token = registrationFixture(mail.destination);
        if (!LIVE) {
            assertThatThrownBy(() -> mail.send("different@university.example", "123456"))
                    .isInstanceOf(RegistrationEmailSender.DeliveryFailed.class);
            verifyRejectedProfileLeavesOnboardingUnchanged(http, token);
        }

        form(http, token, put(ROOT + "/onboarding/profile"),
                Map.of("firstName", "B10", "lastName", LIVE ? "Fixture" : "Acceptance", "studentId", "ST1001"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.nextAction").value("EMAIL_REQUIRED"));
        if (!LIVE) {
            http.perform(get(ROOT + "/onboarding").header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.nextAction").value("EMAIL_REQUIRED"))
                    .andExpect(jsonPath("$.profile.firstName").value("B10"))
                    .andExpect(jsonPath("$.profile.lastName").value("Acceptance"))
                    .andExpect(jsonPath("$.profile.studentId").value("ST1001"));
            assertThat(mail.attempted.get()).isFalse();
        }
        var issued = form(http, token, post(ROOT + "/university-email/challenges"), Map.of("email", mail.destination))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.expiresInSeconds").value(600))
                .andExpect(jsonPath("$.resendAfterSeconds").value(60)).andExpect(jsonPath("$.code").doesNotExist())
                .andReturn().getResponse();
        String challenge = JSON.readTree(issued.getContentAsByteArray()).get("challengeId").asString();
        assertThat(db.queryForObject("SELECT status FROM users WHERE id=1", String.class))
                .isEqualTo("PENDING_EMAIL_VERIFICATION");

        if (LIVE) record("otp-prompt-ready", "");
        String code = LIVE ? readInboxCode(System.console()) : mail.offlineCode;
        form(http, token, post(ROOT + "/university-email/verify"), Map.of("challengeId", challenge, "code", code))
                .andExpect(status().isOk()).andExpect(jsonPath("$.accountStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.emailVerified").value(true))
                .andExpect(jsonPath("$.nextAction").value("DEVICE_KEY_REGISTRATION_REQUIRED"))
                .andExpect(jsonPath("$.accessToken").doesNotExist()).andExpect(jsonPath("$.refreshToken").doesNotExist());
        assertThat(db.queryForObject("SELECT COUNT(*) FROM auth_sessions", Integer.class)).isZero();
        if (LIVE) record("otp-verified", "");
        if (!LIVE) {
            assertThat(mail.attempted.get()).isTrue();
            assertThat(db.queryForObject("SELECT COUNT(*) FROM email_challenges", Integer.class)).isOne();
            assertThatThrownBy(() -> mail.send(mail.destination, "123456"))
                    .isInstanceOf(RegistrationEmailSender.DeliveryFailed.class);
        }
    }

    private void verifyRejectedProfileLeavesOnboardingUnchanged(MockMvc http, String token) throws Exception {
        assertThat(db.queryForObject("SELECT student_id_pattern FROM institutional_policies", String.class))
                .isEqualTo("^ST1001$");
        for (String studentId : new String[]{"ST100I", "st1001"}) {
            form(http, token, put(ROOT + "/onboarding/profile"),
                    Map.of("firstName", "B10", "lastName", "Acceptance", "studentId", studentId))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("STUDENT_ID_INVALID"));
        }
        db.update("UPDATE institutional_policies SET student_id_pattern=?", "^ST1002$");
        try {
            form(http, token, put(ROOT + "/onboarding/profile"),
                    Map.of("firstName", "B10", "lastName", "Acceptance", "studentId", "ST1001"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("STUDENT_ID_INVALID"));
        } finally {
            db.update("UPDATE institutional_policies SET student_id_pattern=?", "^ST1001$");
        }
        http.perform(get(ROOT + "/onboarding").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.nextAction").value("PROFILE_REQUIRED"));
        form(http, token, post(ROOT + "/university-email/challenges"), Map.of("email", mail.destination))
                .andExpect(status().isForbidden());
        assertThat(db.queryForObject("SELECT COUNT(*) FROM email_challenges", Integer.class)).isZero();
        assertThat(mail.attempted.get()).isFalse();
    }

    private String registrationFixture(String destination) {
        db.update("""
                INSERT INTO users (id,role,status,created_at,updated_at)
                VALUES (1,'STUDENT','PENDING_PROFILE',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """);
        String domain = destination.substring(destination.lastIndexOf('@') + 1).toLowerCase(Locale.ROOT);
        db.update("""
                INSERT INTO institutional_policies (student_id_pattern,allowed_email_domains,revision,updated_by_user_id,updated_at)
                VALUES (?,JSON_ARRAY(?),1,1,UTC_TIMESTAMP(6))
                """, LIVE ? "ST[0-9]{4}" : "^ST1001$", domain);
        db.update("""
                INSERT INTO provider_auth_challenges (id,challenge_id_digest,provider,purpose,nonce_digest,created_at,expires_at,consumed_at)
                VALUES (1,UNHEX(SHA2('b10-smtp-challenge',256)),'GOOGLE','SIGN_IN',UNHEX(SHA2('b10-smtp-nonce',256)),
                    UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)+INTERVAL 5 MINUTE,UTC_TIMESTAMP(6))
                """);
        var flow = tokens.prepareFlow();
        db.update("""
                INSERT INTO auth_flows (id,user_id,source_challenge_id,flow_jti_digest,created_at,expires_at)
                VALUES (1,1,1,?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)+INTERVAL 15 MINUTE)
                """, flow.jtiDigest());
        return flow.sign().apply(BigInteger.ONE, BigInteger.ONE);
    }

    private static ResultActions form(MockMvc http, String token, MockHttpServletRequestBuilder request,
                                      Map<String, String> content) throws Exception {
        return http.perform(request.header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(content)));
    }

    private static String readInboxCode(Console console) {
        char[] input = console.readPassword("Enter the six-digit code from the approved inbox: ");
        if (input == null) throw new IllegalStateException("No inbox code was entered");
        try {
            String code = new String(input);
            if (!code.matches("[0-9]{6}")) throw new IllegalStateException("The inbox code must contain six digits");
            return code;
        } finally {
            Arrays.fill(input, '\0');
        }
    }

    private static String approvedAddress(String variable) {
        String value = System.getenv(variable);
        if (value != null) {
            try {
                var address = new InternetAddress(value, true);
                address.validate();
                if (value.equals(address.getAddress()) && address.getPersonal() == null) return value;
            } catch (AddressException invalid) {
                // The validation exception can include the address.
            }
        }
        throw new IllegalStateException("Expected one approved mailbox in " + variable);
    }

    private static int disposablePort() {
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName(LOOPBACK))) {
            int port = socket.getLocalPort();
            if (port == 3308 || port == 3309) throw new IllegalStateException("Protected MySQL port selected");
            return port;
        } catch (IOException unavailable) {
            throw new IllegalStateException("Cannot select a disposable MySQL port");
        }
    }

    private static void record(String event, String value) {
        String directory = System.getenv("B10_SMTP_EVIDENCE_DIRECTORY");
        if (directory == null) return;
        try {
            Files.writeString(Path.of(directory, event), value, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (IOException unavailable) {
            throw new IllegalStateException("Could not record SMTP acceptance milestone " + event);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class MailFixture {
        @Bean @Primary ScopedSender scopedSender(
                @Qualifier("smtpRegistrationEmailSender") ObjectProvider<RegistrationEmailSender> smtp) {
            if (!LIVE) return new ScopedSender("fixture@university.example", null);
            var delegate = smtp.getObject();
            return new ScopedSender(approvedAddress("B10_SMTP_APPROVED_RECIPIENT"), (destination, code) -> {
                record("send-attempted", "");
                try {
                    delegate.send(destination, code);
                } catch (DeliveryFailed failure) {
                    record("smtp-failed", "");
                    throw failure;
                }
                record("smtp-accepted", "");
            });
        }
    }

    static final class ScopedSender implements RegistrationEmailSender {
        private final String destination;
        private final RegistrationEmailSender smtp;
        private final AtomicBoolean attempted = new AtomicBoolean();
        private String offlineCode;

        ScopedSender(String destination, RegistrationEmailSender smtp) {
            this.destination = destination;
            this.smtp = smtp;
        }

        @Override
        public void send(String destination, String code) {
            if (!this.destination.equals(destination) || !attempted.compareAndSet(false, true)) {
                throw new DeliveryFailed();
            }
            if (smtp == null) offlineCode = code;
            else smtp.send(destination, code);
        }
    }
}
