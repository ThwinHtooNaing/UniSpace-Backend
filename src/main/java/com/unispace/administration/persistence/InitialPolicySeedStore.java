package com.unispace.administration.persistence;

import java.math.BigInteger;
import java.sql.Statement;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class InitialPolicySeedStore {
    private final JdbcTemplate jdbc;

    public InitialPolicySeedStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public String lockSeedReceipt() {
        return jdbc.queryForObject("""
                SELECT BIN_TO_UUID(policy_seed_operation_id) FROM administration_guard WHERE id=1 FOR UPDATE
                """, String.class);
    }

    public List<Boolean> lockExistingPolicies(String pattern, String domain) {
        return jdbc.query("""
                SELECT CAST(student_id_pattern AS BINARY)=CAST(? AS BINARY)
                   AND JSON_TYPE(allowed_email_domains)='ARRAY' AND JSON_LENGTH(allowed_email_domains)=1
                   AND JSON_TYPE(JSON_EXTRACT(allowed_email_domains,'$[0]'))='STRING'
                   AND CAST(allowed_email_domains->>'$[0]' AS BINARY)=CAST(? AS BINARY)
                FROM institutional_policies ORDER BY id LIMIT 2 FOR UPDATE
                """, (row, index) -> row.getBoolean(1), pattern, domain);
    }

    public BigInteger insert(String pattern, String domain) {
        var key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("""
                    INSERT INTO institutional_policies (student_id_pattern,allowed_email_domains,revision,
                                                        updated_by_user_id,updated_at)
                    VALUES (?,JSON_ARRAY(?),1,NULL,UTC_TIMESTAMP(6))
                    """, Statement.RETURN_GENERATED_KEYS);
            statement.setString(1, pattern);
            statement.setString(2, domain);
            return statement;
        }, key);
        return new BigInteger(key.getKey().toString());
    }

    public void recordReceipt(String operationId) {
        if (jdbc.update("""
                UPDATE administration_guard SET policy_seed_operation_id=UUID_TO_BIN(?),policy_seeded_at=UTC_TIMESTAMP(6)
                WHERE id=1 AND policy_seed_operation_id IS NULL
                """, operationId) != 1) {
            throw new IllegalStateException("Initial policy seed receipt could not be recorded");
        }
    }
}
