package com.unispace.uploads.persistence;

import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.uploads.application.UploadRules;
import com.unispace.uploads.application.UploadStorage.Part;
import com.unispace.uploads.application.UploadView;
import com.unispace.uploads.application.UploadView.Reason;
import com.unispace.uploads.application.UploadView.State;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
@ConditionalOnProperty(name = "unispace.uploads.enabled", havingValue = "true")
public class UploadStore {
    // A receipt can outlive channel access. Current names belong to the authorized file API.
    private static final String UPLOADS = """
            SELECT u.id,u.file_id,u.user_id,u.channel_id_snapshot,u.request_fingerprint,u.part_size_bytes,
                   u.state,u.storage_upload_id,u.expires_at,u.completed_at,u.next_attempt_at,u.attempt_count,
                   u.completion_session_id,u.failure_code,u.updated_at,f.storage_key,
                   CASE WHEN u.state='COMPLETED' AND NOT (f.updated_at <=> f.published_at)
                        THEN NULL ELSE f.filename END AS filename,
                   f.file_category,f.mime_type,f.size_bytes,f.status AS file_status,f.channel_id,f.published_at
              FROM upload_sessions u JOIN files f ON f.id=u.file_id AND f.uploader_user_id=u.user_id
             WHERE u.request_fingerprint IS NOT NULL AND
            """;

    public record Upload(BigInteger id, BigInteger fileId, BigInteger userId, BigInteger channelId,
                         BigInteger liveChannelId, byte[] fingerprint, UploadRules.Plan plan, State state,
                         String objectKey, String multipartId, Instant expiresAt, Instant completedAt,
                         Instant dueAt, int attempts, BigInteger completionSessionId, Reason reason,
                         Instant updatedAt, String filename, String category, String mimeType, String fileStatus,
                         Instant publishedAt) {
        public boolean expired(Instant now) { return !expiresAt.isAfter(now); }

        public boolean cleanupPending() {
            return (state == State.FAILED || state == State.CANCELLED) && objectKey != null;
        }

        public UploadView.Summary summary() {
            return new UploadView.Summary(id.toString(), channelId.toString(), filename, category, mimeType,
                    plan.sizeBytes(), plan.partSizeBytes(), plan.partCount(), state, expiresAt, completedAt,
                    state == State.COMPLETED ? fileId.toString() : null, reason, cleanupPending(),
                    state == State.FAILED || state == State.CANCELLED);
        }
    }

    private final JdbcTemplate jdbc;

    public UploadStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Instant now() {
        return jdbc.queryForObject("SELECT UTC_TIMESTAMP(6)", LocalDateTime.class).toInstant(ZoneOffset.UTC);
    }

    public Optional<Upload> find(BigInteger id) {
        return findOne("u.id=?", decimal(id));
    }

    public Optional<Upload> byKey(BigInteger user, String key) {
        return findOne("u.user_id=? AND u.idempotency_key=?", decimal(user), key);
    }

    public boolean legacyKeyExists(BigInteger user, String key) {
        return Boolean.TRUE.equals(jdbc.query("""
                SELECT id FROM upload_sessions WHERE user_id=? AND idempotency_key=?
                AND request_fingerprint IS NULL
                """, ResultSet::next, decimal(user), key));
    }

    public Optional<Upload> lock(BigInteger id) {
        return findOne("u.id=? FOR UPDATE OF u", decimal(id));
    }

    private Optional<Upload> findOne(String filter, Object... values) {
        return jdbc.query(UPLOADS + filter, UploadStore::map, values).stream().findFirst();
    }

    public List<Upload> ownerPage(BigInteger user, BigInteger afterId, int limit) {
        return jdbc.query(UPLOADS + "u.user_id=? AND u.id>? ORDER BY u.id LIMIT ?",
                UploadStore::map, decimal(user), decimal(afterId), limit);
    }

    public List<BigInteger> due(int limit) {
        return jdbc.query("""
                SELECT id FROM upload_sessions
                 WHERE request_fingerprint IS NOT NULL AND state IN ('INITIATED','UPLOADING','VERIFYING')
                   AND expires_at<=UTC_TIMESTAMP(6)
                UNION DISTINCT
                SELECT id FROM upload_sessions
                 WHERE request_fingerprint IS NOT NULL AND state IN ('INITIATED','VERIFYING','FAILED','CANCELLED')
                   AND next_attempt_at<=UTC_TIMESTAMP(6)
                ORDER BY id LIMIT ?
                """, (row, index) -> number(row, "id"), limit);
    }

    public BigInteger insert(AccessSession session, BigInteger channel, UploadRules.Request request,
                             String key, byte[] fingerprint, Instant expires) {
        BigInteger file = insert("""
                INSERT INTO files (channel_id,uploader_user_id,filename,filename_normalized,file_category,mime_type,
                                   size_bytes,storage_key,status,created_at,updated_at)
                VALUES (?,?,?,?,?,?,?,?,'PENDING',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """, decimal(channel), decimal(session.userId()), request.filename(),
                UploadRules.normalized(request.filename()), request.format().category().name(),
                request.format().mimeType(), request.sizeBytes(), key);
        return insert("""
                INSERT INTO upload_sessions (file_id,user_id,device_id,idempotency_key,state,created_at,updated_at,
                                             expires_at,channel_id_snapshot,request_fingerprint,part_size_bytes,next_attempt_at)
                SELECT ?,s.user_id,s.device_id,?,'INITIATED',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6),?,?,?,?,
                       UTC_TIMESTAMP(6)
                  FROM auth_sessions s WHERE s.id=? AND s.user_id=?
                """, decimal(file), request.idempotencyKey(), utc(expires), decimal(channel), fingerprint,
                UploadRules.PART_SIZE, decimal(session.sessionId()), decimal(session.userId()));
    }

    public void uploading(Upload upload, String multipartId) {
        expectOne(jdbc.update("""
                UPDATE upload_sessions SET state='UPLOADING',storage_upload_id=?,next_attempt_at=NULL,
                                           attempt_count=0,failure_code=NULL,updated_at=UTC_TIMESTAMP(6)
                 WHERE id=? AND state='INITIATED'
                """, multipartId, decimal(upload.id())));
    }

    public void recordMultipartForCleanup(Upload upload, String multipartId) {
        expectOne(jdbc.update("""
                UPDATE upload_sessions SET storage_upload_id=? WHERE id=? AND storage_upload_id IS NULL
                AND state IN ('CANCELLED','FAILED')
                """, multipartId, decimal(upload.id())));
    }

    public void requestCompletion(Upload upload, AccessSession session) {
        expectOne(jdbc.update("""
                UPDATE upload_sessions SET completion_session_id=?,
                       next_attempt_at=CASE WHEN state='UPLOADING' OR next_attempt_at IS NULL
                                            THEN UTC_TIMESTAMP(6) ELSE next_attempt_at END,
                       attempt_count=CASE WHEN failure_code='AUTHORIZATION_REQUIRED' THEN 0 ELSE attempt_count END,
                       failure_code=CASE WHEN failure_code IN ('AUTHORIZATION_REQUIRED','PARTS_INCOMPLETE') THEN NULL
                                         ELSE failure_code END,
                       state='VERIFYING',updated_at=UTC_TIMESTAMP(6)
                 WHERE id=?
                """,
                decimal(session.sessionId()), decimal(upload.id())));
        if (upload.state() == State.UPLOADING) {
            expectOne(jdbc.update("UPDATE files SET status='PROCESSING',updated_at=UTC_TIMESTAMP(6)"
                    + " WHERE id=? AND status='PENDING'", decimal(upload.fileId())));
        }
    }

    public void awaitingParts(Upload upload) {
        expectOne(jdbc.update("""
                UPDATE upload_sessions SET state='UPLOADING',completion_session_id=NULL,next_attempt_at=NULL,
                   failure_code='PARTS_INCOMPLETE',attempt_count=0,updated_at=UTC_TIMESTAMP(6)
                 WHERE id=? AND state='VERIFYING'
                """, decimal(upload.id())));
        expectOne(jdbc.update("UPDATE files SET status='PENDING',updated_at=UTC_TIMESTAMP(6)"
                + " WHERE id=? AND status='PROCESSING'", decimal(upload.fileId())));
    }

    public void awaitingSession(Upload upload) {
        expectOne(jdbc.update("""
                UPDATE upload_sessions SET next_attempt_at=NULL,failure_code='AUTHORIZATION_REQUIRED',
                                           updated_at=UTC_TIMESTAMP(6) WHERE id=? AND state='VERIFYING'
                """, decimal(upload.id())));
    }

    public void defer(Upload upload, Reason reason, Instant next) {
        expectOne(jdbc.update("""
                UPDATE upload_sessions SET next_attempt_at=?,attempt_count=LEAST(attempt_count+1,20),
                      failure_code=COALESCE(?,failure_code),updated_at=UTC_TIMESTAMP(6) WHERE id=?
                """, utc(next), reason == null ? null : reason.name(), decimal(upload.id())));
    }

    public void terminal(Upload upload, State outcome, Reason reason) {
        expectOne(jdbc.update("""
                UPDATE upload_sessions SET state=?,failure_code=?,next_attempt_at=UTC_TIMESTAMP(6),attempt_count=0,
                                           completion_session_id=NULL,updated_at=UTC_TIMESTAMP(6) WHERE id=?
                """, outcome.name(), reason == null ? null : reason.name(), decimal(upload.id())));
    }

    public void snapshot(Upload upload, List<Part> parts) {
        jdbc.update("DELETE FROM upload_parts WHERE upload_session_id=?", decimal(upload.id()));
        jdbc.batchUpdate("""
                INSERT INTO upload_parts (upload_session_id,part_number,etag,size_bytes,uploaded_at)
                VALUES (?,?,?,?,?)
                """, parts.stream().map(part -> new Object[]{decimal(upload.id()), part.number(), part.etag(),
                part.sizeBytes(), utc(part.uploadedAt())}).toList());
        touch(upload);
    }

    public void touch(Upload upload) {
        expectOne(jdbc.update("UPDATE upload_sessions SET updated_at=UTC_TIMESTAMP(6) WHERE id=?", decimal(upload.id())));
    }

    public void partAuthorizationRetry(Upload upload, Instant next) {
        expectOne(jdbc.update("""
                UPDATE upload_sessions SET next_attempt_at=? WHERE id=? AND state='UPLOADING'
                """, next == null ? null : utc(next), decimal(upload.id())));
    }

    public List<UploadView.ConfirmedPart> confirmed(BigInteger id) {
        return jdbc.query("""
                SELECT part_number,size_bytes FROM upload_parts WHERE upload_session_id=? ORDER BY part_number
                """, (row, index) -> new UploadView.ConfirmedPart(row.getInt(1), row.getLong(2)), decimal(id));
    }

    public boolean nameUsed(BigInteger channelId, String name) {
        return Boolean.TRUE.equals(jdbc.query("SELECT id FROM files WHERE channel_id=? AND active_filename=?",
                ResultSet::next, decimal(channelId), UploadRules.normalized(name)));
    }

    public void publish(Upload upload, String filename) {
        expectOne(jdbc.update("""
                UPDATE files SET filename=?,filename_normalized=?,status='ACTIVE',
                                 published_at=UTC_TIMESTAMP(6),updated_at=UTC_TIMESTAMP(6)
                 WHERE id=? AND storage_key=? AND channel_id=? AND status='PROCESSING' AND published_at IS NULL
                """, filename, UploadRules.normalized(filename), decimal(upload.fileId()), upload.objectKey(),
                decimal(upload.channelId())));
        expectOne(jdbc.update("""
                UPDATE upload_sessions SET state='COMPLETED',completed_at=UTC_TIMESTAMP(6),completion_session_id=NULL,
                                           next_attempt_at=NULL,failure_code=NULL,updated_at=UTC_TIMESTAMP(6)
                 WHERE id=? AND state='VERIFYING'
                """, decimal(upload.id())));
    }

    public void detach(Upload upload) {
        expectOne(jdbc.update("""
                UPDATE files SET status='DELETED',storage_key=NULL,channel_id=NULL,deleted_at=UTC_TIMESTAMP(6),
                                 updated_at=UTC_TIMESTAMP(6) WHERE id=? AND storage_key=? AND
                                 channel_id=? AND restore_channel_id IS NULL AND published_at IS NULL
                                 AND status IN ('PENDING','PROCESSING')
                """, decimal(upload.fileId()), upload.objectKey(), decimal(upload.channelId())));
        expectOne(jdbc.update("""
                UPDATE upload_sessions SET next_attempt_at=NULL,updated_at=UTC_TIMESTAMP(6)
                 WHERE id=? AND state IN ('FAILED','CANCELLED')
                """, decimal(upload.id())));
    }

    public void lockUser(BigInteger userId) {
        jdbc.queryForList("SELECT id FROM users WHERE id=? FOR UPDATE", BigDecimal.class, decimal(userId));
    }

    private BigInteger insert(String sql, Object... values) {
        var key = new GeneratedKeyHolder();
        expectOne(jdbc.update(connection -> {
            var statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int index = 0; index < values.length; index++) statement.setObject(index + 1, values[index]);
            return statement;
        }, key));
        return new BigInteger(key.getKey().toString());
    }

    private static void expectOne(int changed) {
        if (changed != 1) throw new IllegalStateException("Upload state changed during a locked transaction");
    }

    private static BigDecimal decimal(BigInteger value) {
        return new BigDecimal(value);
    }

    private static LocalDateTime utc(Instant value) {
        return LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }

    private static BigInteger number(ResultSet row, String name) throws SQLException {
        BigDecimal value = row.getBigDecimal(name);
        return value == null ? null : value.toBigIntegerExact();
    }

    private static Instant instant(ResultSet row, String name) throws SQLException {
        var value = row.getObject(name, LocalDateTime.class);
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    private static Upload map(ResultSet row, int index) throws SQLException {
        String reason = row.getString("failure_code");
        return new Upload(number(row, "id"), number(row, "file_id"), number(row, "user_id"),
                number(row, "channel_id_snapshot"), number(row, "channel_id"), row.getBytes("request_fingerprint"),
                new UploadRules.Plan(row.getLong("size_bytes"), row.getInt("part_size_bytes")),
                State.valueOf(row.getString("state")), row.getString("storage_key"), row.getString("storage_upload_id"),
                instant(row, "expires_at"), instant(row, "completed_at"), instant(row, "next_attempt_at"),
                row.getInt("attempt_count"), number(row, "completion_session_id"),
                reason == null ? null : Reason.valueOf(reason), instant(row, "updated_at"),
                row.getString("filename"), row.getString("file_category"), row.getString("mime_type"),
                row.getString("file_status"), instant(row, "published_at"));
    }
}
