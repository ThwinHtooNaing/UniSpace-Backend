package com.unispace.administration.application;

import com.unispace.administration.application.PolicySeedApprovalAuthority.Operator;
import java.math.BigInteger;
import java.util.Optional;
import java.util.UUID;

/**
 * Trusted deployment integration for the first-Admin action. Authenticate the invoking operator
 * and verify the change approval for this environment, UUID, user and session. The designated
 * university address comes from protected deployment configuration, never from command arguments.
 */
public interface FirstAdminApprovalAuthority {
    record Nomination(UUID operationId, String changeReference, BigInteger userId, BigInteger sessionId) {}

    record ApprovedGrant(Operator operator, String designatedUniversityEmail) {}

    Optional<ApprovedGrant> authorizeFirstAdmin(Nomination nomination);
}
