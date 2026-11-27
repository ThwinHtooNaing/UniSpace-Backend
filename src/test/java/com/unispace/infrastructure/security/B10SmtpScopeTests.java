package com.unispace.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.unispace.identity.application.RegistrationEmailSender.DeliveryFailed;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class B10SmtpScopeTests {
    private static final String APPROVED = "fixture@university.example";
    private static final String CODE = "123456";

    @Test
    void rejectsOtherRecipientsAndAllowsOneAttemptToTheApprovedMailbox() {
        var attempts = new AtomicInteger();
        var sender = new B10SmtpAcceptance.ScopedSender(APPROVED, (recipient, code) -> {
            assertThat(recipient).isEqualTo(APPROVED);
            assertThat(code).isEqualTo(CODE);
            attempts.incrementAndGet();
        });
        assertThatThrownBy(() -> sender.send("different@university.example", CODE)).isInstanceOf(DeliveryFailed.class);
        assertThat(attempts).hasValue(0);
        sender.send(APPROVED, CODE);
        assertThatThrownBy(() -> sender.send(APPROVED, CODE)).isInstanceOf(DeliveryFailed.class);
        assertThat(attempts).hasValue(1);
    }

    @Test
    void consumesTheAttemptEvenIfDeliveryFails() {
        var attempts = new AtomicInteger();
        var sender = new B10SmtpAcceptance.ScopedSender(APPROVED, (recipient, code) -> {
            attempts.incrementAndGet();
            throw new DeliveryFailed();
        });
        assertThatThrownBy(() -> sender.send(APPROVED, CODE)).isInstanceOf(DeliveryFailed.class);
        assertThatThrownBy(() -> sender.send(APPROVED, CODE)).isInstanceOf(DeliveryFailed.class);
        assertThat(attempts).hasValue(1);
    }
}
