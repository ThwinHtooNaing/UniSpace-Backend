package com.unispace.channel.persistence;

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
public class ChannelStore {
    private static final String CHANNEL_VIEW = """
            SELECT c.id,c.name,c.owner_user_id,c.version,
                   (SELECT COUNT(*) FROM channel_memberships m WHERE m.channel_id=c.id) AS member_count
            FROM channels c
            """;
    private static final String REQUEST_VIEW = """
            SELECT r.id,r.requester_user_id,r.source_channel_id_snapshot,r.target_channel_id_snapshot,
                   r.request_type,r.status,r.requested_at,r.decided_at,r.successor_user_id,
                   u.first_name,u.last_name,c.name AS channel_name,
                   CASE WHEN c.id IS NOT NULL THEN
                       (SELECT COUNT(*) FROM channel_memberships m WHERE m.channel_id=c.id)
                   END AS member_count
            FROM membership_requests r JOIN users u ON u.id=r.requester_user_id
            LEFT JOIN channels c ON c.id=r.target_channel_id
            """;

    public record Channel(BigInteger id, String name, BigInteger ownerId, BigInteger version, int memberCount) {}
    public record AdminChannel(Channel channel, int pendingRequests) {}
    public record Member(BigInteger userId, String firstName, String lastName) {}
    public record Membership(BigInteger channelId, LocalDateTime joinedAt) {}
    public record CurrentMembership(BigInteger channelId, String channelName, boolean owner) {}
    public record Request(BigInteger id, BigInteger requesterId, BigInteger sourceId, BigInteger targetId,
                          String type, String status, LocalDateTime requestedAt, LocalDateTime decidedAt,
                          String requesterFirstName, String requesterLastName, String targetName,
                          Integer targetMemberCount, BigInteger successorId) {}

    private final JdbcTemplate jdbc;

    public ChannelStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public BigInteger create(String name, String normalized, BigInteger creator) {
        var key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("""
                    INSERT INTO channels (name,name_normalized,creator_user_id,version,created_at,updated_at)
                    VALUES (?,?,?,0,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                    """, Statement.RETURN_GENERATED_KEYS);
            statement.setString(1, name);
            statement.setString(2, normalized);
            statement.setBigDecimal(3, number(creator));
            return statement;
        }, key);
        return new BigInteger(key.getKey().toString());
    }

    public List<Channel> discover(String prefix, BigInteger after, int limit) {
        return jdbc.query(CHANNEL_VIEW + """
                WHERE c.id>? AND c.name_normalized LIKE ? ESCAPE '!'
                ORDER BY c.id LIMIT ?
                """, (row, index) -> channel(row), number(after), escapeLike(prefix) + "%", limit);
    }

    public List<AdminChannel> adminChannels(String prefix, BigInteger after, int limit) {
        return jdbc.query("""
                SELECT c.id,c.name,c.owner_user_id,c.version,
                       (SELECT COUNT(*) FROM channel_memberships m WHERE m.channel_id=c.id) AS member_count,
                       (SELECT COUNT(*) FROM membership_requests r WHERE r.status='PENDING'
                            AND (r.target_channel_id=c.id OR r.source_channel_id=c.id)) AS pending_count
                FROM channels c WHERE c.id>? AND c.name_normalized LIKE ? ESCAPE '!'
                ORDER BY c.id LIMIT ?
                """, (row, index) -> new AdminChannel(channel(row), row.getInt("pending_count")),
                number(after), escapeLike(prefix) + "%", limit);
    }

    public Optional<Channel> channel(BigInteger id) {
        return jdbc.query(CHANNEL_VIEW + " WHERE c.id=?", row -> row.next() ? Optional.of(channel(row))
                : Optional.empty(), number(id));
    }

    public boolean lockChannel(BigInteger id, boolean exclusive) {
        String lock = exclusive ? " FOR UPDATE" : " FOR SHARE";
        return Boolean.TRUE.equals(jdbc.query("SELECT id FROM channels WHERE id=?" + lock, ResultSet::next,
                number(id)));
    }

    public Optional<Membership> membership(BigInteger user) {
        return jdbc.query("SELECT channel_id,joined_at FROM channel_memberships WHERE user_id=?",
                row -> row.next() ? Optional.of(new Membership(id(row, "channel_id"),
                        row.getObject("joined_at", LocalDateTime.class))) : Optional.empty(), number(user));
    }

    public Optional<CurrentMembership> currentMembership(BigInteger user) {
        return jdbc.query("""
                SELECT c.id,c.name,(c.owner_user_id=m.user_id) AS is_owner
                FROM channel_memberships m JOIN channels c ON c.id=m.channel_id
                WHERE m.user_id=?
                """, row -> row.next() ? Optional.of(new CurrentMembership(
                id(row, "id"), row.getString("name"), row.getBoolean("is_owner"))) : Optional.empty(), number(user));
    }

    public List<Member> roster(BigInteger channel) {
        return jdbc.query("""
                SELECT m.user_id,u.first_name,u.last_name
                FROM channel_memberships m JOIN users u ON u.id=m.user_id
                WHERE m.channel_id=? ORDER BY m.user_id
                """, (row, index) -> new Member(id(row, "user_id"), row.getString("first_name"),
                row.getString("last_name")), number(channel));
    }

    public void join(BigInteger channel, BigInteger user) {
        jdbc.update("INSERT INTO channel_memberships (user_id,channel_id,joined_at) VALUES (?,?,UTC_TIMESTAMP(6))",
                number(user), number(channel));
    }

    public void leave(BigInteger channel, BigInteger user) {
        jdbc.update("DELETE FROM channel_memberships WHERE user_id=? AND channel_id=?", number(user), number(channel));
    }

    public void updateOwnerAndVersion(BigInteger channel, BigInteger owner) {
        jdbc.update("""
                UPDATE channels SET owner_user_id=?,version=version+1,updated_at=UTC_TIMESTAMP(6) WHERE id=?
                """, number(owner), number(channel));
    }

    public void advanceVersion(BigInteger channel) {
        jdbc.update("""
                UPDATE channels SET version=version+1,updated_at=UTC_TIMESTAMP(6) WHERE id=?
                """, number(channel));
    }

    public void rename(BigInteger channel, String name, String normalized) {
        jdbc.update("""
                UPDATE channels SET name=?,name_normalized=?,version=version+1,updated_at=UTC_TIMESTAMP(6) WHERE id=?
                """, name, normalized, number(channel));
    }

    public List<BigInteger> activeAdmins() {
        return jdbc.query("""
                SELECT id FROM users WHERE role='ADMIN' AND status='ACTIVE'
                  AND CAST(role AS BINARY)='ADMIN' AND CAST(status AS BINARY)='ACTIVE'
                ORDER BY id
                """, (row, index) -> id(row, "id"));
    }

    public BigInteger submit(BigInteger user, BigInteger target, BigInteger source, BigInteger successor) {
        var key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("""
                    INSERT INTO membership_requests
                        (requester_user_id,target_channel_id,target_channel_id_snapshot,source_channel_id,
                         source_channel_id_snapshot,request_type,successor_user_id,status,requested_at)
                    VALUES (?,?,?,?,?,?,?,'PENDING',UTC_TIMESTAMP(6))
                    """, Statement.RETURN_GENERATED_KEYS);
            statement.setBigDecimal(1, number(user));
            statement.setBigDecimal(2, number(target));
            statement.setBigDecimal(3, number(target));
            statement.setBigDecimal(4, number(source));
            statement.setBigDecimal(5, number(source));
            statement.setString(6, source == null ? "JOIN" : "SWITCH");
            statement.setBigDecimal(7, number(successor));
            return statement;
        }, key);
        return new BigInteger(key.getKey().toString());
    }

    public Optional<Request> request(BigInteger id) {
        return jdbc.query(REQUEST_VIEW + " WHERE r.id=?", row -> row.next() ? Optional.of(request(row))
                : Optional.empty(), number(id));
    }

    public List<Request> ownRequests(BigInteger user, BigInteger after, int limit) {
        return requests("WHERE r.requester_user_id=? AND r.id>? ORDER BY r.id LIMIT ?",
                number(user), number(after), limit);
    }

    public boolean hasPendingRequest(BigInteger user) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM membership_requests WHERE requester_user_id=? AND status='PENDING')
                """, Boolean.class, number(user)));
    }

    public Optional<Request> pendingRequest(BigInteger user, BigInteger target) {
        return jdbc.query(REQUEST_VIEW + " WHERE r.requester_user_id=? AND r.pending_target_channel_id=?",
                row -> row.next() ? Optional.of(request(row)) : Optional.empty(), number(user), number(target));
    }

    public List<Request> channelQueue(BigInteger channel, BigInteger after, int limit) {
        return requests("WHERE r.target_channel_id=? AND r.status='PENDING' AND r.id>? ORDER BY r.id LIMIT ?",
                number(channel), number(after), limit);
    }

    public List<Request> adminQueue(BigInteger after, int limit) {
        return requests("""
                WHERE r.status='PENDING' AND c.id IS NOT NULL AND c.owner_user_id IS NULL
                  AND NOT EXISTS (SELECT 1 FROM channel_memberships m WHERE m.channel_id=c.id)
                  AND r.id>? ORDER BY r.id LIMIT ?
                """, number(after), limit);
    }

    public boolean resolve(BigInteger request, BigInteger actor, String status) {
        // Conditional write locks the request and fences a second terminal decision.
        return jdbc.update("""
                UPDATE membership_requests SET status=?,decided_by_user_id=?,decided_at=UTC_TIMESTAMP(6)
                WHERE id=? AND CAST(status AS BINARY)='PENDING'
                    AND decided_at IS NULL AND decided_by_user_id IS NULL
                """, status, number(actor), number(request)) == 1;
    }

    public List<Request> pendingReferences(BigInteger channel) {
        return requests("""
                WHERE r.status='PENDING' AND (r.target_channel_id=? OR r.source_channel_id=?) ORDER BY r.id
                """, number(channel), number(channel));
    }

    public void delete(BigInteger channel) {
        var id = number(channel);
        jdbc.update("UPDATE membership_requests SET target_channel_id=NULL WHERE target_channel_id=?", id);
        jdbc.update("UPDATE membership_requests SET source_channel_id=NULL WHERE source_channel_id=?", id);
        jdbc.update("DELETE FROM channels WHERE id=?", id);
    }

    private List<Request> requests(String condition, Object... arguments) {
        return jdbc.query(REQUEST_VIEW + condition, (row, index) -> request(row), arguments);
    }

    private static Channel channel(ResultSet row) throws SQLException {
        return new Channel(id(row, "id"), row.getString("name"), id(row, "owner_user_id"), id(row, "version"),
                row.getInt("member_count"));
    }

    private static Request request(ResultSet row) throws SQLException {
        return new Request(id(row, "id"), id(row, "requester_user_id"), id(row, "source_channel_id_snapshot"),
                id(row, "target_channel_id_snapshot"), row.getString("request_type"), row.getString("status"),
                row.getObject("requested_at", LocalDateTime.class), row.getObject("decided_at", LocalDateTime.class),
                row.getString("first_name"), row.getString("last_name"), row.getString("channel_name"),
                row.getObject("member_count", Integer.class), id(row, "successor_user_id"));
    }

    private static BigInteger id(ResultSet row, String column) throws SQLException {
        var value = row.getBigDecimal(column);
        return value == null ? null : value.toBigIntegerExact();
    }

    private static BigDecimal number(BigInteger id) {
        return id == null ? null : new BigDecimal(id);
    }

    private static String escapeLike(String value) {
        return value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }
}
