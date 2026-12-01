package com.unispace.filemanagement.persistence;

import static com.unispace.uploads.application.UploadRules.normalized;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class FileStore {
    // A V5 managed receipt committed with publication is the evidence that B6 completed verification.
    private static final String PUBLISHED = """
            f.published_at BETWEEN f.created_at AND UTC_TIMESTAMP(6) AND f.storage_key IS NOT NULL
            AND f.size_bytes BETWEEN 1 AND 1000000000
            AND EXISTS (SELECT 1 FROM upload_sessions u WHERE u.managed_file_id=f.id
                AND u.user_id=f.uploader_user_id AND CAST(u.state AS BINARY)='COMPLETED'
                AND u.completed_at BETWEEN f.published_at AND UTC_TIMESTAMP(6))
            """;
    private static final String FILES = """
            SELECT f.id,f.channel_id,f.restore_channel_id,f.uploader_user_id,f.filename,f.filename_normalized,
                   f.file_category,f.mime_type,f.size_bytes,f.storage_key,f.duration_ms,
                   f.status,f.created_at,f.updated_at,f.trashed_at,f.published_at
            FROM files f WHERE
            """ + PUBLISHED + " AND ";
    private static final String CLEANUP_EVENT = "FILE_STORAGE_DELETION";

    public enum Sort {
        NEWEST("f.created_at", "DESC", "<"), NAME("f.filename_normalized", "ASC", ">"),
        SIZE("f.size_bytes", "DESC", "<"), TRASHED("f.trashed_at", "DESC", "<");

        private final String column;
        private final String direction;
        private final String after;

        Sort(String column, String direction, String after) {
            this.column = column;
            this.direction = direction;
            this.after = after;
        }
    }

    public record File(BigInteger id, BigInteger channel, BigInteger restoreChannel, BigInteger uploader,
                       String filename, String normalizedName, String category, String mimeType, long size,
                       String key, BigInteger durationMs, String state, LocalDateTime createdAt,
                       LocalDateTime updatedAt, LocalDateTime trashedAt, LocalDateTime publishedAt) {
        @Override
        public String toString() {
            return "File " + id + " (" + state + ")";
        }

        public LocalDateTime trashDeadline() {
            return trashedAt == null ? null : trashedAt.plusDays(30);
        }

        private Object sortKey(Sort sort) {
            return switch (sort) {
                case NEWEST -> createdAt;
                case NAME -> normalizedName;
                case SIZE -> size;
                case TRASHED -> trashedAt;
            };
        }
    }

    public record Page(List<File> items, boolean validCursor) {}
    public record Progress(long positionMs, boolean completed) {}

    private final JdbcTemplate jdbc;

    public FileStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public LocalDateTime now() {
        return jdbc.queryForObject("SELECT UTC_TIMESTAMP(6)", LocalDateTime.class);
    }

    public Optional<File> find(BigInteger id) {
        return one("f.id=?", id);
    }

    public Optional<File> lock(BigInteger id, boolean exclusive) {
        return one("f.id=?" + (exclusive ? " FOR UPDATE OF f" : " FOR SHARE OF f"), id);
    }

    private Optional<File> one(String condition, BigInteger id) {
        return jdbc.query(FILES + condition, FileStore::file, number(id)).stream().findFirst();
    }

    public Page page(BigInteger channel, BigInteger onlyUploader, String query, String category, Sort sort,
                     BigInteger afterId, int limit) {
        boolean trash = sort == Sort.TRASHED;
        var sql = new StringBuilder(FILES).append("f.channel_id=? AND f.status=?")
                .append(" AND CAST(f.status AS BINARY) IN ('ACTIVE','TRASHED')");
        var args = new ArrayList<Object>(List.of(number(channel), trash ? "TRASHED" : "ACTIVE"));
        if (trash) {
            sql.append(" AND f.restore_channel_id=f.channel_id AND f.trashed_at<=UTC_TIMESTAMP(6)")
                    .append(" AND f.trashed_at>UTC_TIMESTAMP(6)-INTERVAL 30 DAY");
        }
        if (onlyUploader != null) {
            sql.append(" AND f.uploader_user_id=?");
            args.add(number(onlyUploader));
        }
        if (query != null) {
            sql.append(" AND f.filename_normalized LIKE ? ESCAPE '!'");
            args.add("%" + normalized(query).replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%");
        }
        if (category != null) {
            sql.append(" AND f.file_category=?");
            args.add(category);
        }
        if (afterId.signum() != 0) {
            var pivotArgs = new ArrayList<>(args);
            pivotArgs.add(number(afterId));
            var pivot = jdbc.query(sql + " AND f.id=?", FileStore::file, pivotArgs.toArray());
            if (pivot.isEmpty()) return new Page(List.of(), false);
            Object value = pivot.getFirst().sortKey(sort);
            sql.append(" AND (").append(sort.column).append(sort.after).append("? OR (")
                    .append(sort.column).append("=? AND f.id").append(sort.after).append("?))");
            args.add(value);
            args.add(value);
            args.add(number(afterId));
        }
        sql.append(" ORDER BY ").append(sort.column).append(' ').append(sort.direction)
                .append(",f.id ").append(sort.direction).append(" LIMIT ?");
        args.add(limit + 1);
        return new Page(jdbc.query(sql.toString(), FileStore::file, args.toArray()), true);
    }

    public Map<BigInteger, String> uploaderDisplayNames(List<BigInteger> uploaderIds) {
        if (uploaderIds.isEmpty()) return Map.of();
        String placeholders = String.join(",", Collections.nCopies(uploaderIds.size(), "?"));
        var ids = uploaderIds.stream().map(FileStore::number).toArray();
        return jdbc.query("SELECT id,first_name,last_name FROM users WHERE id IN (" + placeholders + ")", rows -> {
            var names = new HashMap<BigInteger, String>();
            while (rows.next()) {
                var firstName = rows.getString("first_name");
                var lastName = rows.getString("last_name");
                if (firstName != null && !firstName.isBlank() && lastName != null && !lastName.isBlank()) {
                    names.put(id(rows, "id"), firstName.strip() + " " + lastName.strip());
                }
            }
            return names;
        }, ids);
    }

    public boolean nameUsed(BigInteger channel, BigInteger except, String filename) {
        return Boolean.TRUE.equals(jdbc.query("""
                SELECT id FROM files WHERE channel_id=? AND active_filename=? AND id<>?
                """, ResultSet::next, number(channel), normalized(filename), number(except)));
    }

    public void activate(File file, BigInteger channel, String filename) {
        expectOne(jdbc.update("""
                UPDATE files SET channel_id=?,filename=?,filename_normalized=?,status='ACTIVE',
                    restore_channel_id=NULL,trashed_at=NULL,
                    updated_at=GREATEST(updated_at+INTERVAL 1 MICROSECOND,UTC_TIMESTAMP(6)) WHERE id=?
                """, number(channel), filename, normalized(filename), number(file.id())));
    }

    public void trash(File file) {
        expectOne(jdbc.update("""
                UPDATE files SET status='TRASHED',restore_channel_id=channel_id,
                    trashed_at=UTC_TIMESTAMP(6),updated_at=GREATEST(updated_at+INTERVAL 1 MICROSECOND,UTC_TIMESTAMP(6))
                WHERE id=? AND status='ACTIVE'
                """, number(file.id())));
    }

    public Progress progress(BigInteger actor, BigInteger file) {
        return jdbc.query("""
                SELECT position_ms,completed_at IS NOT NULL FROM video_progress WHERE user_id=? AND file_id=?
                """, rows -> rows.next() ? new Progress(rows.getLong(1), rows.getBoolean(2)) : new Progress(0, false),
                number(actor), number(file));
    }

    public void saveProgress(BigInteger actor, BigInteger file, long position, boolean completed) {
        jdbc.update("""
                INSERT INTO video_progress (user_id,file_id,position_ms,completed_at,updated_at)
                VALUES (?,?,?,IF(?,UTC_TIMESTAMP(6),NULL),UTC_TIMESTAMP(6)) AS incoming
                ON DUPLICATE KEY UPDATE position_ms=incoming.position_ms,completed_at=incoming.completed_at,
                    updated_at=incoming.updated_at
                """, number(actor), number(file), position, completed);
    }

    public void requestDeletion(File file, UUID change) {
        expectOne(jdbc.update("""
                UPDATE files SET status='DELETION_PENDING',
                                 updated_at=GREATEST(updated_at+INTERVAL 1 MICROSECOND,UTC_TIMESTAMP(6))
                 WHERE id=? AND status IN ('ACTIVE','TRASHED')
                """, number(file.id())));
        expectOne(jdbc.update("""
                INSERT INTO outbox_events (event_type,aggregate_type,aggregate_id,event_version,payload,status,
                    attempt_count,next_attempt_at,deduplication_key,created_at)
                VALUES (?,'FILE',?,1,JSON_OBJECT('changeId',?),'PENDING',0,UTC_TIMESTAMP(6),?,UTC_TIMESTAMP(6))
                """, CLEANUP_EVENT, file.id().toString(), change.toString(), cleanupKey(file.id())));
    }

    public List<BigInteger> expiredTrash(int limit) {
        return jdbc.query("""
                SELECT f.id FROM files f WHERE f.status='TRASHED' AND f.restore_channel_id=f.channel_id
                  AND f.trashed_at<=UTC_TIMESTAMP(6)-INTERVAL 30 DAY AND
                """ + PUBLISHED + " ORDER BY f.trashed_at,f.id LIMIT ?",
                (row, index) -> id(row, "id"), limit);
    }

    public List<BigInteger> dueDeletions(int limit) {
        return jdbc.query("""
                SELECT aggregate_id FROM outbox_events WHERE status='PENDING' AND event_type=? AND event_version=1
                  AND next_attempt_at<=UTC_TIMESTAMP(6) ORDER BY next_attempt_at,id LIMIT ?
                """, (row, index) -> new BigInteger(row.getString(1)), CLEANUP_EVENT, limit);
    }

    public Optional<UUID> dueDeletion(BigInteger file) {
        return jdbc.query("""
                SELECT JSON_UNQUOTE(JSON_EXTRACT(payload,'$.changeId')) FROM outbox_events
                WHERE deduplication_key=? AND event_type=? AND event_version=1
                  AND status='PENDING' AND next_attempt_at<=UTC_TIMESTAMP(6)
                """, (row, index) -> UUID.fromString(row.getString(1)), cleanupKey(file), CLEANUP_EVENT)
                .stream().findFirst();
    }

    public void deferDeletion(BigInteger file) {
        jdbc.update("""
                UPDATE outbox_events SET
                    next_attempt_at=TIMESTAMPADD(SECOND,5 << LEAST(attempt_count,10),UTC_TIMESTAMP(6)),
                    attempt_count=LEAST(attempt_count+1,20)
                WHERE deduplication_key=? AND event_type=? AND status='PENDING'
                """, cleanupKey(file), CLEANUP_EVENT);
    }

    public void finishDeletion(File file) {
        jdbc.update("DELETE FROM video_progress WHERE file_id=?", number(file.id()));
        expectOne(jdbc.update("""
                UPDATE files SET status='DELETED',storage_key=NULL,channel_id=NULL,restore_channel_id=NULL,
                    deleted_at=UTC_TIMESTAMP(6),updated_at=GREATEST(updated_at+INTERVAL 1 MICROSECOND,UTC_TIMESTAMP(6))
                WHERE id=? AND status='DELETION_PENDING'
                """, number(file.id())));
        expectOne(jdbc.update("""
                UPDATE outbox_events SET status='DONE',processed_at=UTC_TIMESTAMP(6)
                 WHERE deduplication_key=? AND event_type=? AND status='PENDING'
                """, cleanupKey(file.id()), CLEANUP_EVENT));
    }

    private static String cleanupKey(BigInteger file) {
        return "file-storage-deletion:" + file;
    }

    private static File file(ResultSet row, int index) throws SQLException {
        return new File(id(row, "id"), id(row, "channel_id"), id(row, "restore_channel_id"),
                id(row, "uploader_user_id"), row.getString("filename"), row.getString("filename_normalized"),
                row.getString("file_category"), row.getString("mime_type"), row.getLong("size_bytes"),
                row.getString("storage_key"), id(row, "duration_ms"), row.getString("status"),
                row.getObject("created_at", LocalDateTime.class), row.getObject("updated_at", LocalDateTime.class),
                row.getObject("trashed_at", LocalDateTime.class), row.getObject("published_at", LocalDateTime.class));
    }

    private static BigInteger id(ResultSet row, String name) throws SQLException {
        var value = row.getBigDecimal(name);
        return value == null ? null : value.toBigIntegerExact();
    }

    private static BigDecimal number(BigInteger value) {
        return new BigDecimal(value);
    }

    private static void expectOne(int affected) {
        if (affected != 1) throw new IllegalStateException("File state changed unexpectedly");
    }
}
