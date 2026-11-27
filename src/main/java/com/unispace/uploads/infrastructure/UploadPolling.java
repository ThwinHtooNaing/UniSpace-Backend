package com.unispace.uploads.infrastructure;

import com.unispace.filemanagement.application.FileDeletion;
import com.unispace.uploads.application.UploadService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
@Profile("!test")
@ConditionalOnProperty(name = "unispace.uploads.enabled", havingValue = "true")
class UploadPolling {
    private final UploadService uploads;
    private final FileDeletion deletion;

    UploadPolling(UploadService uploads, FileDeletion deletion) {
        this.uploads = uploads;
        this.deletion = deletion;
    }

    @Bean(defaultCandidate = false)
    static ThreadPoolTaskScheduler uploadTaskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(2);
        scheduler.setThreadNamePrefix("storage-reconciliation-");
        return scheduler;
    }

    @Scheduled(scheduler = "uploadTaskScheduler", fixedDelay = 5_000, initialDelay = 5_000)
    void reconcile() {
        uploads.reconcile();
    }

    @Scheduled(scheduler = "uploadTaskScheduler", fixedDelay = 5_000, initialDelay = 5_000)
    void reconcileFileDeletion() {
        deletion.reconcile();
    }
}
