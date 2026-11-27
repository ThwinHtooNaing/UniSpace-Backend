package com.unispace.identity.persistence;

import com.unispace.administration.application.FirstAdminCandidateCheck;
import com.unispace.identity.application.AuthenticationStateService;
import com.unispace.identity.application.AuthenticationStateService.DisabledAccountException;
import com.unispace.identity.application.AuthenticationStateService.Role;
import java.math.BigDecimal;
import java.math.BigInteger;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class FirstAdminEnrollmentRepository implements FirstAdminCandidateCheck {
    private final JdbcTemplate jdbc;
    private final AuthenticationStateService authentication;

    public FirstAdminEnrollmentRepository(JdbcTemplate jdbc, AuthenticationStateService authentication) {
        this.jdbc = jdbc;
        this.authentication = authentication;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean eligible(BigInteger userId, BigInteger sessionId, String normalizedUniversityEmail) {
        try {
            if (authentication.lockAccessRole(userId, sessionId).orElse(null) != Role.STUDENT) return false;
        } catch (DisabledAccountException disabled) {
            return false;
        }
        // B3 owns the provider challenge and enrollment writes. Read completed evidence without acquiring
        // a provider-challenge lock after the user lock. The source FK binds it to this exact session.
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    FROM auth_sessions s
                    JOIN users u ON u.id=s.user_id
                    JOIN trusted_devices d ON d.user_id=s.user_id AND d.id=s.device_id
                    JOIN auth_flows f ON f.user_id=s.user_id AND f.id=s.source_auth_flow_id
                    JOIN provider_auth_challenges c ON c.id=f.source_challenge_id
                    JOIN provider_identities g ON g.user_id=u.id AND CAST(g.provider AS BINARY)='GOOGLE'
                    JOIN device_enrollments n ON n.auth_flow_id=f.id
                    JOIN device_signature_challenges p ON p.user_id=u.id AND p.auth_flow_id=f.id
                        AND p.device_enrollment_id=n.id
                    JOIN email_challenges e ON e.user_id=u.id AND e.auth_flow_id=f.id
                    WHERE s.id=? AND u.id=? AND u.email_normalized=?
                      AND CAST(LOWER(u.university_email) AS BINARY)=CAST(u.email_normalized AS BINARY)
                      AND s.created_at>UTC_TIMESTAMP(6)-INTERVAL 5 MINUTE AND s.expires_at>UTC_TIMESTAMP(6)
                      AND f.created_at<=s.created_at AND f.completed_at BETWEEN s.created_at AND UTC_TIMESTAMP(6)
                      AND f.completed_at<f.expires_at AND f.invalidated_at IS NULL
                      AND CAST(c.provider AS BINARY)='GOOGLE' AND CAST(c.purpose AS BINARY)='SIGN_IN'
                      AND c.consumed_at>UTC_TIMESTAMP(6)-INTERVAL 15 MINUTE
                      AND c.consumed_at BETWEEN c.created_at AND f.created_at
                      AND c.consumed_at<c.expires_at AND c.consumed_at<c.created_at+INTERVAL 5 MINUTE
                      AND g.provider_subject<>'' AND g.linked_at<=s.created_at
                      AND n.invalidated_at IS NULL AND n.completed_at=s.created_at AND n.completed_at<n.expires_at
                      AND n.created_at<=n.authorization_verified_at
                      AND n.public_key_jwk IS NOT NULL AND LOWER(HEX(n.public_key_thumbprint))=d.device_key_hash
                      AND d.verified_at=n.completed_at
                      AND p.trusted_device_id IS NULL AND p.created_at>=n.authorization_verified_at
                      AND p.consumed_at BETWEEN p.created_at AND n.completed_at
                      AND p.consumed_at<p.expires_at AND p.consumed_at<p.created_at+INTERVAL 2 MINUTE
                      AND CAST(LOWER(e.destination_email) AS BINARY)=CAST(u.email_normalized AS BINARY)
                      AND e.invalidated_at IS NULL AND e.attempt_count<5 AND OCTET_LENGTH(e.code_digest)=32
                      AND e.created_at>=f.created_at
                      AND e.consumed_at BETWEEN e.created_at AND n.authorization_verified_at
                      AND e.consumed_at<e.expires_at AND e.consumed_at<e.created_at+INTERVAL 10 MINUTE
                      AND ((CAST(e.purpose AS BINARY)='REGISTRATION' AND e.consumed_at=u.email_verified_at)
                        OR (CAST(e.purpose AS BINARY)='NEW_DEVICE' AND e.consumed_at=n.authorization_verified_at
                            AND u.email_verified_at<=e.consumed_at))
                )
                """, Boolean.class, new BigDecimal(sessionId), new BigDecimal(userId), normalizedUniversityEmail));
    }
}
