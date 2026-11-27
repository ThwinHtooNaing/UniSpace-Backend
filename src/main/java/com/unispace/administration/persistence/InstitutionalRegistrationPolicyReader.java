package com.unispace.administration.persistence;

import com.unispace.administration.application.InstitutionalRegistrationPolicy;
import com.unispace.administration.application.UniversityEmailDomain;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@Repository
public class InstitutionalRegistrationPolicyReader implements InstitutionalRegistrationPolicy {
    private static final String EFFECTIVE_POLICY = """
            SELECT id,student_id_pattern,allowed_email_domains,revision,updated_at
            FROM institutional_policies ORDER BY id LIMIT 2
            """;
    private static final JsonMapper JSON = new JsonMapper();
    private final JdbcTemplate jdbc;

    public record EffectivePolicy(BigInteger id, BigInteger revision, Rules rules, LocalDateTime updatedAt) {}

    public InstitutionalRegistrationPolicyReader(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Rules> current() {
        return snapshot().map(EffectivePolicy::rules);
    }

    public Optional<EffectivePolicy> snapshot() {
        return effectivePolicy(" FOR SHARE");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<EffectivePolicy> lockEffectivePolicy() {
        return effectivePolicy(" FOR UPDATE");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean replace(EffectivePolicy current, Rules rules, BigInteger actorId) {
        String domains = JSON.writeValueAsString(rules.emailDomains().stream().sorted().toList());
        return jdbc.update("""
                UPDATE institutional_policies
                SET student_id_pattern=?,allowed_email_domains=CAST(? AS JSON),revision=revision+1,
                    updated_by_user_id=?,updated_at=UTC_TIMESTAMP(6)
                WHERE id=? AND revision=? AND revision<18446744073709551615
                """, rules.studentIdPattern().pattern(), domains, new BigDecimal(actorId),
                new BigDecimal(current.id()), new BigDecimal(current.revision())) == 1;
    }

    private Optional<EffectivePolicy> effectivePolicy(String lockClause) {
        var rows = jdbc.query(EFFECTIVE_POLICY + lockClause, (row, index) -> {
            var rules = parse(row.getString("student_id_pattern"), row.getString("allowed_email_domains"));
            if (rules.isEmpty()) return Optional.<EffectivePolicy>empty();
            return Optional.of(new EffectivePolicy(row.getBigDecimal("id").toBigIntegerExact(),
                    row.getBigDecimal("revision").toBigIntegerExact(), rules.get(),
                    row.getObject("updated_at", LocalDateTime.class)));
        });
        return rows.size() == 1 ? rows.getFirst() : Optional.empty();
    }

    private Optional<Rules> parse(String studentIdPattern, String domains) {
        try {
            var values = JSON.readTree(domains);
            if (!values.isArray() || values.isEmpty() || studentIdPattern.isBlank()) return Optional.empty();
            var allowed = new HashSet<String>();
            for (var value : values) {
                if (!value.isString()) return Optional.empty();
                String domain = UniversityEmailDomain.normalize(value.asString());
                if (domain.isEmpty()) return Optional.empty();
                allowed.add(domain);
            }
            return Optional.of(new Rules(Pattern.compile(studentIdPattern), Set.copyOf(allowed)));
        } catch (JacksonException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
