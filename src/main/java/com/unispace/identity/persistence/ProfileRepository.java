package com.unispace.identity.persistence;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class ProfileRepository {
    public record Details(String firstName, String lastName, String studentId, String universityEmail) {}

    private final JdbcTemplate jdbc;

    public ProfileRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Details> details(BigInteger userId) {
        return jdbc.query("""
                SELECT first_name,last_name,student_id,university_email FROM users WHERE id=?
                """, row -> row.next() ? Optional.of(new Details(row.getString(1), row.getString(2),
                row.getString(3), row.getString(4))) : Optional.empty(), new BigDecimal(userId));
    }

    public List<String> linkedProviders(BigInteger userId) {
        return jdbc.queryForList("""
                SELECT provider FROM provider_identities WHERE user_id=?
                  AND CAST(provider AS BINARY) IN ('GOOGLE','APPLE')
                  AND provider_subject<>'' AND linked_at<=UTC_TIMESTAMP(6)
                """, String.class, new BigDecimal(userId));
    }
}
