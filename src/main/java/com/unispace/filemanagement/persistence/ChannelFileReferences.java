package com.unispace.filemanagement.persistence;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** File-state prerequisite for an explicit channel deletion. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class ChannelFileReferences {
    public record Counts(long active, long trashed, long other) {}

    private final JdbcTemplate jdbc;

    public ChannelFileReferences(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Counts inspect(BigInteger channelId) {
        var id = new BigDecimal(channelId);
        return jdbc.queryForObject("""
                SELECT COUNT(CASE WHEN CAST(status AS BINARY)='ACTIVE' THEN 1 END) AS active,
                       COUNT(CASE WHEN CAST(status AS BINARY)='TRASHED' THEN 1 END) AS trashed,
                       COUNT(CASE WHEN CAST(status AS BINARY) NOT IN ('ACTIVE','TRASHED') THEN 1 END) AS other
                FROM files WHERE channel_id=? OR restore_channel_id=?
                """, (row, index) -> new Counts(row.getLong("active"), row.getLong("trashed"), row.getLong("other")),
                id, id);
    }

    public Map<BigInteger, Counts> inspectPage(List<BigInteger> channelIds) {
        if (channelIds.isEmpty()) return Map.of();
        var placeholders = String.join(",", Collections.nCopies(channelIds.size(), "?"));
        var arguments = channelIds.stream().map(BigDecimal::new).toList();
        var parameters = new java.util.ArrayList<>(arguments);
        parameters.addAll(arguments);
        return jdbc.query("""
                SELECT channel_id,
                       COUNT(CASE WHEN CAST(status AS BINARY)='ACTIVE' THEN 1 END) AS active,
                       COUNT(CASE WHEN CAST(status AS BINARY)='TRASHED' THEN 1 END) AS trashed,
                       COUNT(CASE WHEN CAST(status AS BINARY) NOT IN ('ACTIVE','TRASHED') THEN 1 END) AS other
                FROM (
                    SELECT channel_id,status FROM files WHERE channel_id IN (%s)
                    UNION ALL
                    SELECT restore_channel_id,status FROM files WHERE restore_channel_id IN (%s)
                      AND NOT (restore_channel_id <=> channel_id)
                ) file_references GROUP BY channel_id
                """.formatted(placeholders, placeholders), rows -> {
            Map<BigInteger, Counts> result = new HashMap<>();
            while (rows.next()) {
                result.put(rows.getBigDecimal(1).toBigIntegerExact(),
                        new Counts(rows.getLong("active"), rows.getLong("trashed"), rows.getLong("other")));
            }
            return result;
        }, parameters.toArray());
    }

    /** Requires the exclusive channel lock before locking file rows. */
    public boolean lockAndCheckReferences(BigInteger channelId) {
        var id = new BigDecimal(channelId);
        // Existing references include in-flight uploads and tombstones. New references require the channel FK lock.
        return !jdbc.queryForList("SELECT id FROM files WHERE channel_id=? LIMIT 1 FOR UPDATE", BigDecimal.class, id)
                .isEmpty() || !jdbc.queryForList("SELECT id FROM files WHERE restore_channel_id=? LIMIT 1 FOR UPDATE",
                BigDecimal.class, id).isEmpty();
    }
}
