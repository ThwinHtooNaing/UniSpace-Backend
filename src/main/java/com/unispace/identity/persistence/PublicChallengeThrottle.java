package com.unispace.identity.persistence;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class PublicChallengeThrottle {
    public static final class Limited extends RuntimeException {
        private final int retryAfter;

        Limited(int retryAfter) { this.retryAfter = retryAfter; }

        public int retryAfter() { return retryAfter; }
    }

    private static final byte[] GLOBAL = new byte[0];
    private final JdbcTemplate jdbc;

    public PublicChallengeThrottle(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void acquire(String address) {
        long now = jdbc.queryForObject("SELECT UNIX_TIMESTAMP()", Long.class);
        long minute = now / 60;
        // Take locks in the same order on every node. A rejection rolls back both counters.
        int retry = 60 - (int) (now % 60);
        increment(minute, GLOBAL, 300, retry);
        increment(minute, digest(address), 20, retry);
    }

    private void increment(long minute, byte[] source, int limit, int retry) {
        jdbc.update("""
                INSERT INTO public_challenge_buckets (minute_start,source_key,issued) VALUES (?,?,0)
                ON DUPLICATE KEY UPDATE issued=issued
                """, minute, source);
        if (jdbc.update("""
                UPDATE public_challenge_buckets SET issued=issued+1
                WHERE minute_start=? AND source_key=? AND issued<?
                """, minute, source, limit) == 0) throw new Limited(retry);
    }

    public int purgeBatch() {
        return jdbc.update("""
                DELETE FROM public_challenge_buckets WHERE minute_start < FLOOR(UNIX_TIMESTAMP()/60)-2
                ORDER BY minute_start LIMIT 1000
                """);
    }

    private static byte[] digest(String address) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(address.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("Challenge throttle unavailable");
        }
    }
}
