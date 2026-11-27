package com.unispace.administration.application;

import java.util.Optional;
import java.util.UUID;

/**
 * Trusted deployment integration. Authenticate the invoking operator and verify an approval for
 * the initial policy seed in this environment, bound to the reference, operation and policy digest.
 * Implementations must derive identity from authenticated deployment context.
 */
public interface PolicySeedApprovalAuthority {
    record Operator(String issuer, String subject) {}

    Optional<Operator> authorizeInitialPolicySeed(UUID operationId, String changeReference, String policyDigest);
}
