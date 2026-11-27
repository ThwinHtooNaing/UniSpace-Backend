package com.unispace.administration.application;

import com.unispace.administration.application.InstitutionalRegistrationPolicy.Rules;
import com.unispace.administration.persistence.InstitutionalRegistrationPolicyReader;
import com.unispace.administration.persistence.InstitutionalRegistrationPolicyReader.EffectivePolicy;
import com.unispace.administration.persistence.RoleAssignmentStore;
import com.unispace.audit.application.AuditWriter;
import com.unispace.infrastructure.security.AdminAuthorization;
import java.math.BigInteger;
import java.security.Principal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class InstitutionalPolicyService {
    public enum Failure {
        INVALID_EMAIL_DOMAINS, INVALID_STUDENT_ID_PATTERN, VALIDATION_FAILED, STALE_POLICY_REVISION,
        AUTH_STATE_UNAVAILABLE, INSTITUTIONAL_POLICY_UNAVAILABLE
    }

    public static final class Rejected extends RuntimeException {
        private final Failure failure;

        private Rejected(Failure failure) {
            super(failure.name());
            this.failure = failure;
        }

        public Failure failure() {
            return failure;
        }
    }

    public record Policy(BigInteger revision, String studentIdPattern, List<String> allowedEmailDomains, Instant updatedAt) {}

    private final InstitutionalRegistrationPolicyReader policy;
    private final RoleAssignmentStore administration;
    private final AdminAuthorization admins;
    private final AuditWriter audit;
    private final TransactionTemplate transaction;

    public InstitutionalPolicyService(InstitutionalRegistrationPolicyReader policy, RoleAssignmentStore administration,
                                      AdminAuthorization admins, AuditWriter audit, PlatformTransactionManager manager) {
        this.policy = policy;
        this.administration = administration;
        this.admins = admins;
        this.audit = audit;
        transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Transactional
    public Policy read(Principal principal) {
        requireAdmin(principal);
        return view(policy.snapshot().orElseThrow(InstitutionalPolicyService::unavailable));
    }

    @Transactional(propagation = Propagation.NEVER)
    public Policy replace(Principal principal, BigInteger expectedRevision, String studentIdPattern,
                          List<String> allowedEmailDomains) {
        return transaction.execute(status -> {
            // Bootstrap also takes the guard before touching the policy. B3 obtains its user lock before policy reads.
            administration.lockGuard();
            BigInteger actor = requireAdmin(principal);
            var current = policy.lockEffectivePolicy().orElseThrow(InstitutionalPolicyService::unavailable);
            if (expectedRevision == null || expectedRevision.signum() < 0 || expectedRevision.bitLength() > Long.SIZE) {
                throw new Rejected(Failure.VALIDATION_FAILED);
            }
            if (!current.revision().equals(expectedRevision)) throw new Rejected(Failure.STALE_POLICY_REVISION);

            var proposed = validate(studentIdPattern, allowedEmailDomains);
            if (current.rules().studentIdPattern().pattern().equals(proposed.studentIdPattern().pattern())
                    && current.rules().emailDomains().equals(proposed.emailDomains())) {
                return view(current);
            }
            BigInteger nextRevision = current.revision().add(BigInteger.ONE);
            if (nextRevision.bitLength() > Long.SIZE) throw unavailable();
            if (!policy.replace(current, proposed, actor)) throw new Rejected(Failure.STALE_POLICY_REVISION);
            audit.recordInstitutionalPolicyChange(actor, current.id(), current.revision(), nextRevision, UUID.randomUUID());
            return view(policy.snapshot().orElseThrow(InstitutionalPolicyService::unavailable));
        });
    }

    private BigInteger requireAdmin(Principal principal) {
        try {
            return admins.requireForMutation(principal);
        } catch (DataAccessException unavailable) {
            throw new Rejected(Failure.AUTH_STATE_UNAVAILABLE);
        }
    }

    private static Rules validate(String studentIdPattern, List<String> domains) {
        Pattern pattern;
        try {
            pattern = StudentIdPattern.compile(studentIdPattern);
        } catch (IllegalArgumentException invalid) {
            throw new Rejected(Failure.INVALID_STUDENT_ID_PATTERN);
        }

        if (domains == null || domains.isEmpty()) throw new Rejected(Failure.INVALID_EMAIL_DOMAINS);
        var normalized = new HashSet<String>();
        try {
            for (String domain : domains) {
                if (!normalized.add(UniversityEmailDomain.validate(domain))) {
                    throw new Rejected(Failure.INVALID_EMAIL_DOMAINS);
                }
            }
        } catch (IllegalArgumentException invalid) {
            throw new Rejected(Failure.INVALID_EMAIL_DOMAINS);
        }
        return new Rules(pattern, Set.copyOf(normalized));
    }

    private static Policy view(EffectivePolicy policy) {
        return new Policy(policy.revision(), policy.rules().studentIdPattern().pattern(),
                policy.rules().emailDomains().stream().sorted().toList(), policy.updatedAt().toInstant(ZoneOffset.UTC));
    }

    private static Rejected unavailable() {
        return new Rejected(Failure.INSTITUTIONAL_POLICY_UNAVAILABLE);
    }
}
