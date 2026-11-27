package com.unispace.administration.persistence;

import com.unispace.identity.application.AuthenticationStateService.Role;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class RoleRequestStore {
    private static final String REVIEW = """
            SELECT r.id,r.requester_user_id,r.requested_role,r.status,r.created_at,r.decided_at,
                   u.role,u.role_version
            FROM role_requests r JOIN users u ON u.id=r.requester_user_id
            """;

    public record Review(BigInteger id, BigInteger requesterId, String currentRole, BigInteger roleVersion,
                         String requestedRole, String status, LocalDateTime createdAt, LocalDateTime decidedAt) {}

    public record Pending(String requestedRole) {}

    private final JdbcTemplate jdbc;

    public RoleRequestStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Review> pendingReviews(BigInteger afterId, int limit) {
        return List.copyOf(jdbc.query(REVIEW + """
                WHERE r.status='PENDING' AND CAST(r.status AS BINARY)='PENDING' AND r.id>?
                ORDER BY r.id LIMIT ?
                """, (rows, index) -> review(rows), new BigDecimal(afterId), limit));
    }

    public Optional<Review> find(BigInteger requestId) {
        return jdbc.query(REVIEW + " WHERE r.id=?", rows -> rows.next() ? Optional.of(review(rows)) : Optional.empty(),
                new BigDecimal(requestId));
    }

    public List<Review> ownedReviews(BigInteger requesterId, BigInteger afterId, int limit) {
        return List.copyOf(jdbc.query(REVIEW + """
                WHERE r.requester_user_id=? AND r.id>? ORDER BY r.id LIMIT ?
                """, (rows, index) -> review(rows), new BigDecimal(requesterId), new BigDecimal(afterId), limit));
    }

    public List<Review> pendingForRequester(BigInteger requesterId) {
        return jdbc.query(REVIEW + """
                WHERE r.requester_user_id=? AND r.status='PENDING' ORDER BY r.id LIMIT 2
                """, (rows, index) -> review(rows), new BigDecimal(requesterId));
    }

    public BigInteger insert(BigInteger requesterId, Role role) {
        var key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("""
                    INSERT INTO role_requests (requester_user_id,requested_role,status,created_at)
                    VALUES (?,?,'PENDING',UTC_TIMESTAMP(6))
                    """, Statement.RETURN_GENERATED_KEYS);
            statement.setBigDecimal(1, new BigDecimal(requesterId));
            statement.setString(2, role.name());
            return statement;
        }, key);
        return new BigInteger(key.getKey().toString());
    }

    public Optional<BigInteger> requesterId(BigInteger requestId) {
        return jdbc.query("SELECT requester_user_id FROM role_requests WHERE id=?",
                rows -> rows.next() ? Optional.of(unsigned(rows, "requester_user_id")) : Optional.empty(),
                new BigDecimal(requestId));
    }

    public Optional<Pending> lockPending(BigInteger requestId, BigInteger requesterId) {
        return jdbc.query("""
                SELECT requested_role FROM role_requests
                WHERE id=? AND requester_user_id=? AND CAST(status AS BINARY)='PENDING'
                  AND decided_at IS NULL AND decided_by_user_id IS NULL
                FOR UPDATE
                """, rows -> rows.next() ? Optional.of(new Pending(rows.getString("requested_role"))) : Optional.empty(),
                new BigDecimal(requestId), new BigDecimal(requesterId));
    }

    public boolean resolve(BigInteger requestId, BigInteger requesterId, BigInteger actorId, String status) {
        return jdbc.update("""
                UPDATE role_requests SET status=?,decided_by_user_id=?,decided_at=UTC_TIMESTAMP(6)
                WHERE id=? AND requester_user_id=? AND CAST(status AS BINARY)='PENDING'
                  AND decided_at IS NULL AND decided_by_user_id IS NULL
                """, status, new BigDecimal(actorId), new BigDecimal(requestId), new BigDecimal(requesterId)) == 1;
    }

    private static Review review(ResultSet rows) throws SQLException {
        return new Review(unsigned(rows, "id"), unsigned(rows, "requester_user_id"),
                rows.getString("role"), unsigned(rows, "role_version"), rows.getString("requested_role"),
                rows.getString("status"), rows.getObject("created_at", LocalDateTime.class),
                rows.getObject("decided_at", LocalDateTime.class));
    }

    private static BigInteger unsigned(ResultSet rows, String column) throws SQLException {
        return rows.getBigDecimal(column).toBigIntegerExact();
    }
}
