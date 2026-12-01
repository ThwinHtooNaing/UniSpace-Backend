package com.unispace.notification.infrastructure;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.messaging.AndroidConfig;
import com.google.firebase.messaging.AndroidNotification;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.Notification;
import com.unispace.notification.application.PushGateway;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "unispace.push", name = "enabled", havingValue = "true")
class FirebasePushGateway implements PushGateway {
    private final FirebaseApp app;

    FirebasePushGateway() {
        try {
            app = FirebaseApp.initializeApp(FirebaseOptions.builder().setCredentials(GoogleCredentials.getApplicationDefault())
                    .setProjectId("unispace-515722").setConnectTimeout(3_000).setReadTimeout(3_000).build(), "unispace-push");
        } catch (IOException | RuntimeException failure) {
            throw new IllegalStateException("Firebase push credentials unavailable");
        }
    }

    @Override
    public Result send(String token, String inboxReference) {
        var message = Message.builder().setToken(token).putData("notificationId", inboxReference)
                .setNotification(Notification.builder().setTitle("UniSpace").setBody("You have a new notification.").build())
                .setAndroidConfig(AndroidConfig.builder().setTtl(Duration.ofHours(1).toMillis()).setRestrictedPackageName("dev.unispace.unispace")
                        .setNotification(AndroidNotification.builder().setTag(inboxReference).build()).build()).build();
        try {
            FirebaseMessaging.getInstance(app).send(message);
            return new Result(Outcome.ACCEPTED);
        } catch (FirebaseMessagingException failure) {
            var messaging = failure.getMessagingErrorCode();
            if (messaging != null) {
                return switch (messaging) {
                    case UNREGISTERED, SENDER_ID_MISMATCH -> new Result(Outcome.INVALID_TOKEN);
                    case INTERNAL, UNAVAILABLE, QUOTA_EXCEEDED -> new Result(Outcome.RETRY, retryAfter(failure));
                    default -> new Result(Outcome.FAILED);
                };
            }
            return switch (failure.getErrorCode()) {
                case UNAVAILABLE, INTERNAL, RESOURCE_EXHAUSTED, DEADLINE_EXCEEDED, UNKNOWN ->
                        new Result(Outcome.RETRY, retryAfter(failure));
                default -> new Result(Outcome.FAILED);
            };
        }
    }

    private static int retryAfter(FirebaseMessagingException failure) {
        if (failure.getHttpResponse() == null) return 0;
        Object value = failure.getHttpResponse().getHeaders().entrySet().stream()
                .filter(entry -> "Retry-After".equalsIgnoreCase(entry.getKey())).findFirst()
                .map(java.util.Map.Entry::getValue).orElse(null);
        if (value instanceof List<?> values && !values.isEmpty()) value = values.getFirst();
        if (!(value instanceof String header)) return 0;
        try {
            return (int) Math.clamp(Long.parseLong(header), 0, 86_400);
        } catch (NumberFormatException notAnInteger) {
            try {
                return (int) Math.clamp(Duration.between(Instant.now(),
                        ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()).toSeconds(), 0, 86_400);
            } catch (java.time.DateTimeException invalid) {
                return 0;
            }
        }
    }

    @PreDestroy
    void close() { app.delete(); }
}
