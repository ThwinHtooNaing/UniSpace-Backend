package com.unispace.notification.persistence;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class PushEndpointStore {
    public record Device(BigInteger id, String key) {}
    public record Delivery(BigInteger userId, BigInteger sessionId, String reference, byte[] ciphertext) {}
    private final JdbcTemplate jdbc;

    public PushEndpointStore(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public boolean lockUser(BigInteger user) {
        return !jdbc.queryForList("SELECT id FROM users WHERE id=? FOR UPDATE", BigDecimal.class, number(user)).isEmpty();
    }

    public Device device(BigInteger session) {
        return jdbc.queryForObject("""
                SELECT d.id,d.public_key_jwk FROM auth_sessions s JOIN trusted_devices d ON d.id=s.device_id
                WHERE s.id=? FOR UPDATE OF d
                """, (row, index) -> new Device(row.getBigDecimal(1).toBigIntegerExact(), row.getString(2)), number(session));
    }

    public void createChallenge(BigInteger session, UUID id, byte[] digest) {
        jdbc.update("""
                INSERT INTO push_endpoint_challenges (session_id,challenge_id,token_digest,expires_at)
                VALUES (?,UUID_TO_BIN(?),?,UTC_TIMESTAMP(6)+INTERVAL 2 MINUTE) AS proposed
                ON DUPLICATE KEY UPDATE challenge_id=proposed.challenge_id,token_digest=proposed.token_digest,
                  expires_at=proposed.expires_at
                """, number(session), id.toString(), digest);
    }

    public boolean consumeChallenge(BigInteger session, UUID id, byte[] digest) {
        return jdbc.update("""
                DELETE FROM push_endpoint_challenges WHERE session_id=? AND challenge_id=UUID_TO_BIN(?)
                  AND token_digest=? AND expires_at>UTC_TIMESTAMP(6)
                """, number(session), id.toString(), digest) == 1;
    }

    public boolean replace(BigInteger user, BigInteger device, byte[] digest, byte[] ciphertext) {
        jdbc.update("""
                INSERT INTO push_token_owners (token_digest,user_id) VALUES (?,?)
                ON DUPLICATE KEY UPDATE token_digest=token_digest
                """, digest, number(user));
        var owner = jdbc.queryForObject("SELECT user_id FROM push_token_owners WHERE token_digest=?",
                BigDecimal.class, digest);
        if (!number(user).equals(owner)) return false;
        var id = number(device);
        if (jdbc.queryForList("""
                SELECT device_id FROM device_push_endpoints
                WHERE device_id=? AND token_digest=? AND revoked_at IS NULL
                """, BigDecimal.class, id, digest).isEmpty()) {
            String revision = UUID.randomUUID().toString();
            if (jdbc.update("""
                    UPDATE device_push_endpoints SET token_digest=?,token_ciphertext=?,revision=UUID_TO_BIN(?),revoked_at=NULL
                    WHERE device_id=?
                    """, digest, ciphertext, revision, id) == 0) {
                jdbc.update("""
                        INSERT INTO device_push_endpoints (device_id,token_digest,token_ciphertext,revision)
                        VALUES (?,?,?,UUID_TO_BIN(?))
                        """, id, digest, ciphertext, revision);
            }
        }
        return true;
    }

    public void revoke(BigInteger device, BigInteger session) {
        jdbc.update("DELETE FROM push_endpoint_challenges WHERE session_id=?", number(session));
        jdbc.update("""
                UPDATE device_push_endpoints SET revoked_at=UTC_TIMESTAMP(6),token_ciphertext=X''
                WHERE device_id=? AND revoked_at IS NULL
                """, number(device));
    }

    public void revokeRevision(BigInteger device, String revision) {
        jdbc.update("""
                UPDATE device_push_endpoints SET revoked_at=UTC_TIMESTAMP(6),token_ciphertext=X''
                WHERE device_id=? AND revision=UUID_TO_BIN(?) AND revoked_at IS NULL
                """, number(device), revision);
    }

    public Optional<Delivery> delivery(BigInteger notification, BigInteger device, String revision) {
        return jdbc.query("""
                SELECT n.user_id,s.id,BIN_TO_UUID(n.push_reference),e.token_ciphertext
                FROM notifications n
                JOIN users u ON u.id=n.user_id AND u.status='ACTIVE'
                JOIN trusted_devices d ON d.user_id=u.id AND d.id=? AND d.revoked_at IS NULL
                JOIN device_push_endpoints e ON e.device_id=d.id AND e.revision=UUID_TO_BIN(?) AND e.revoked_at IS NULL
                JOIN auth_sessions s ON s.user_id=u.id AND s.device_id=d.id AND s.revoked_at IS NULL
                    AND s.created_at<=UTC_TIMESTAMP(6) AND s.expires_at>UTC_TIMESTAMP(6)
                JOIN notification_preferences p ON p.user_id=n.user_id AND p.push_enabled=1
                    AND p.category=IF(n.category='UPLOAD_UPDATES','FILE_ACTIVITIES',n.category)
                WHERE n.id=? AND n.deleted_at IS NULL AND n.expires_at>UTC_TIMESTAMP(6)
                    AND n.created_at>UTC_TIMESTAMP(6)-INTERVAL 1 DAY
                ORDER BY s.id DESC LIMIT 1
                """, rows -> rows.next() ? Optional.of(new Delivery(rows.getBigDecimal(1).toBigIntegerExact(),
                rows.getBigDecimal(2).toBigIntegerExact(), rows.getString(3), rows.getBytes(4))) : Optional.empty(),
                number(device), revision, number(notification));
    }

    public void purgeChallenges() {
        jdbc.update("DELETE FROM push_endpoint_challenges WHERE expires_at<=UTC_TIMESTAMP(6) LIMIT 1000");
    }

    private static BigDecimal number(BigInteger id) { return new BigDecimal(id); }
}
