package com.unispace.uploads.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

@Testcontainers
@EnabledIfSystemProperty(named = "unispace.mysql.tests", matches = "true")
class UploadOperationLockTests {
    @Container static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");
    private static final String KEY = "uploads/d1a597cd-e3c5-4c1d-b3dd-33d923a14dbf";

    @Test
    void competingWorkersUseOneCrossConnectionLockAndCanRetryAfterRelease() throws Exception {
        var db = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        var first = new UploadOperationLock(db);
        var second = new UploadOperationLock(db);
        var running = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var worker = executor.submit(() -> first.tryRun(KEY, () -> {
                running.countDown();
                try {
                    return release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
            }));
            try {
                assertThat(running.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(second.tryRun(KEY, () -> false)).isEmpty();
                assertThat(second.tryRun(KEY + "x", () -> true)).contains(true);
            } finally {
                release.countDown();
            }
            assertThat(worker.get(10, TimeUnit.SECONDS)).contains(true);
            assertThat(second.tryRun(KEY, () -> true)).contains(true);
        }
    }
}
