package com.unispace.administration.application;

import com.unispace.administration.persistence.InitialPolicySeedStore;
import com.unispace.audit.application.AuditWriter;
import com.unispace.audit.application.AuditWriter.OperatorAttribution;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnNotWebApplication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Entry point for a deployment operator command. There is no HTTP binding. */
@Service
@ConditionalOnNotWebApplication
public class InitialPolicySeedService {
    public enum Result { SEEDED, ALREADY_RECORDED, EXISTING_APPROVED_POLICY }

    private static final String DOMAIN = "rsu.ac.th";
    private final ObjectProvider<PolicySeedApprovalAuthority> authorities;
    private final InitialPolicySeedStore store;
    private final AuditWriter audit;
    private final TransactionTemplate transaction;

    public InitialPolicySeedService(ObjectProvider<PolicySeedApprovalAuthority> authorities, InitialPolicySeedStore store,
                                    AuditWriter audit, PlatformTransactionManager manager) {
        this.authorities = authorities;
        this.store = store;
        this.audit = audit;
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Transactional(propagation = Propagation.NEVER)
    public Result seed(UUID operationId, String changeReference, String approvedStudentIdPattern) {
        var authority = authorities.getIfUnique();
        if (authority == null) throw new SecurityException("Trusted policy seed approval authority is unavailable");
        if (operationId == null || operationId.getMostSignificantBits() == 0 && operationId.getLeastSignificantBits() == 0
                || changeReference == null || !changeReference.matches("[A-Za-z0-9][A-Za-z0-9./:_-]{0,127}")) {
            throw new IllegalArgumentException("Invalid policy seed operation or change reference");
        }
        StudentIdPattern.compile(approvedStudentIdPattern);
        String digest = digest(approvedStudentIdPattern);
        var operator = authority.authorizeInitialPolicySeed(operationId, changeReference, digest)
                .orElseThrow(() -> new SecurityException("Initial policy seed is not authorized"));
        if (!validIdentity(operator.issuer()) || !validIdentity(operator.subject())) {
            throw new SecurityException("Authenticated operator attribution is required");
        }
        var attribution = new OperatorAttribution(operator.issuer(), operator.subject(), changeReference);
        return transaction.execute(status -> {
            String recorded = store.lockSeedReceipt();
            if (recorded != null) {
                if (recorded.equals(operationId.toString()) && audit.matchesInitialPolicySeed(attribution, operationId, digest)) {
                    return Result.ALREADY_RECORDED;
                }
                throw new IllegalStateException("Initial policy seed receipt requires operator review");
            }
            var existing = store.lockExistingPolicies(approvedStudentIdPattern, DOMAIN);
            if (existing.equals(List.of(true))) return Result.EXISTING_APPROVED_POLICY;
            if (!existing.isEmpty()) throw new IllegalStateException("Existing institutional policy requires operator review");
            var policyId = store.insert(approvedStudentIdPattern, DOMAIN);
            audit.recordInitialPolicySeed(attribution, policyId, operationId, digest);
            store.recordReceipt(operationId.toString());
            return Result.SEEDED;
        });
    }

    private static boolean validIdentity(String value) {
        return value != null && value.length() <= 255 && !value.isBlank()
                && value.codePoints().noneMatch(Character::isISOControl);
    }

    private static String digest(String pattern) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest((DOMAIN + "\n" + pattern).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 unavailable", unavailable);
        }
    }
}
