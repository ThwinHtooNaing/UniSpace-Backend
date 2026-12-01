package com.unispace.infrastructure.outbox;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@Profile("!test")
@ConditionalOnProperty(prefix = "unispace.operator", name = "enabled", havingValue = "false", matchIfMissing = true)
class OutboxPolling {
    private static final int MAX_EVENTS_PER_POLL = 20;
    private final OutboxWorker worker;
    private final PushOutboxWorker pushes;

    OutboxPolling(OutboxWorker worker, PushOutboxWorker pushes) {
        this.worker = worker;
        this.pushes = pushes;
    }

    @Scheduled(fixedDelay = 5_000, initialDelay = 5_000)
    void poll() {
        for (int processed = 0; processed < MAX_EVENTS_PER_POLL; processed++) {
            if (!worker.processNext()) return;
        }
    }

    @Scheduled(fixedDelay = 5_000, initialDelay = 5_000)
    void pollPush() {
        // Bound external calls per tick so inbox processing and retention continue to get scheduled.
        pushes.processNext();
    }
}
