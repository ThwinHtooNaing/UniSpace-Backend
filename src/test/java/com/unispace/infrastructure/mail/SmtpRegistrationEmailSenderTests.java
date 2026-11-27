package com.unispace.infrastructure.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.unispace.identity.application.RegistrationEmailSender;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.test.util.ReflectionTestUtils;

class SmtpRegistrationEmailSenderTests {
    private static final String PREFIX = "UNISPACE_AUTH_OTP_SMTP_";
    private static final String LOOPBACK = "127.0.0.1";

    @Test
    void leavesDeliveryDisabledWhenTheHostIsUnset() {
        var settings = settings();
        settings.remove(PREFIX + "HOST");
        try (var context = contextWith(settings)) {
            context.refresh();
            assertThat(context.getBeansOfType(RegistrationEmailSender.class)).isEmpty();
        }
    }

    @Test
    void readsProcessEnvironmentAndDefaultsToAuthenticatedStartTlsOnPort587() {
        try (var context = contextWith(settings())) {
            context.refresh();
            var sender = context.getBean(RegistrationEmailSender.class);
            var mail = (JavaMailSenderImpl) ReflectionTestUtils.getField(sender, "mail");
            assertThat(mail.getHost()).isEqualTo(LOOPBACK);
            assertThat(mail.getPort()).isEqualTo(587);
            assertThat(mail.getUsername()).isEqualTo("fixture-login");
            assertThat(mail.getPassword()).isEqualTo("fixture-password");
            assertThat(ReflectionTestUtils.getField(sender, "from")).isEqualTo("sender@example.invalid");
            assertThat(mail.getJavaMailProperties())
                    .containsEntry("mail.smtp.auth", "true")
                    .containsEntry("mail.smtp.starttls.enable", "true")
                    .containsEntry("mail.smtp.starttls.required", "true")
                    .containsEntry("mail.smtp.ssl.checkserveridentity", "true")
                    .containsEntry("mail.debug", "false");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"FROM", "USERNAME", "PASSWORD"})
    void rejectsAnEnabledSenderWithMissingConfiguration(String missingSetting) {
        var settings = settings();
        settings.remove(PREFIX + missingSetting);
        try (var context = contextWith(settings)) {
            assertThatThrownBy(context::refresh).hasRootCauseInstanceOf(IllegalStateException.class);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void withholdsCredentialsAndMessageWhenStartTlsIsUnavailable(boolean advertisesStartTls) throws Exception {
        try (var server = new ServerSocket(0, 1, InetAddress.getByName(LOOPBACK));
             var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            server.setSoTimeout(5_000);
            var remote = executor.submit(() -> {
                try (var connection = server.accept()) {
                    connection.setSoTimeout(5_000);
                    var input = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.US_ASCII));
                    var output = new BufferedWriter(new OutputStreamWriter(connection.getOutputStream(), StandardCharsets.US_ASCII));
                    reply(output, "220 fixture ESMTP ready");
                    assertThat(input.readLine()).startsWith("EHLO ");
                    reply(output, "250-fixture");
                    if (advertisesStartTls) reply(output, "250-STARTTLS");
                    reply(output, "250 AUTH LOGIN PLAIN");
                    if (advertisesStartTls) {
                        assertThat(input.readLine()).isEqualTo("STARTTLS");
                        reply(output, "454 4.7.0 fixture TLS temporarily unavailable");
                    }
                    String command = input.readLine();
                    assertThat(command).isIn(null, "QUIT");
                    if (command != null) reply(output, "221 closing connection");
                }
                return null;
            });

            var settings = settings();
            settings.put(PREFIX + "PORT", String.valueOf(server.getLocalPort()));
            try (var context = contextWith(settings)) {
                context.refresh();
                var sender = context.getBean(RegistrationEmailSender.class);
                assertThatThrownBy(() -> sender.send("recipient@example.invalid", "123456"))
                        .isExactlyInstanceOf(RegistrationEmailSender.DeliveryFailed.class)
                        .hasNoCause()
                        .hasMessage(null);
            }
            remote.get(6, TimeUnit.SECONDS);
        }
    }

    private static Map<String, Object> settings() {
        return new HashMap<>(Map.of(PREFIX + "HOST", LOOPBACK, PREFIX + "USERNAME", "fixture-login",
                PREFIX + "PASSWORD", "fixture-password", PREFIX + "FROM", "sender@example.invalid"));
    }

    private static AnnotationConfigApplicationContext contextWith(Map<String, Object> settings) {
        var context = new AnnotationConfigApplicationContext();
        var sources = context.getEnvironment().getPropertySources();
        sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        String environment = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
        sources.replace(environment, new SystemEnvironmentPropertySource(environment, settings));
        context.register(SmtpRegistrationEmailSender.class);
        return context;
    }

    private static void reply(BufferedWriter output, String line) throws IOException {
        output.write(line);
        output.write("\r\n");
        output.flush();
    }
}
