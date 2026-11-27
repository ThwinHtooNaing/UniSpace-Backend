package com.unispace.audit.application;

import java.math.BigInteger;
import java.util.UUID;

public interface AuditWriter {
    record OperatorAttribution(String issuer, String subject, String changeReference) {}

    enum Action {
        ROLE_CHANGED("USER"),
        ROLE_REQUEST_DECIDED("ROLE_REQUEST"),
        CHANNEL_CREATED("CHANNEL"),
        MEMBERSHIP_REQUEST_SUBMITTED("MEMBERSHIP_REQUEST"),
        MEMBERSHIP_REQUEST_DECIDED("MEMBERSHIP_REQUEST"),
        MEMBERSHIP_REQUEST_CANCELLED("MEMBERSHIP_REQUEST"),
        CHANNEL_MEMBER_ADMITTED("CHANNEL"),
        CHANNEL_MEMBER_LEFT("CHANNEL"),
        CHANNEL_MEMBER_REMOVED("CHANNEL"),
        CHANNEL_RENAMED("CHANNEL"),
        CHANNEL_DELETED("CHANNEL"),
        CHANNEL_OWNER_REMOVED("CHANNEL"),
        UPLOAD_INITIATED("UPLOAD"),
        UPLOAD_COMPLETED("UPLOAD"),
        UPLOAD_CANCELLED("UPLOAD"),
        FILE_PUBLISHED("FILE"),
        INSTITUTIONAL_POLICY_CHANGED("INSTITUTIONAL_POLICY");

        private final String targetType;

        Action(String targetType) {
            this.targetType = targetType;
        }

        public String targetType() {
            return targetType;
        }
    }

    enum UploadWorkflowAction { UPLOAD_FAILED, UPLOAD_CLEANUP_CONFIRMED }

    enum FileAction {
        FILE_RENAMED, FILE_MOVED, FILE_TRASHED, FILE_RESTORED,
        FILE_DELETION_REQUESTED, FILE_TRASH_EXPIRED, FILE_DELETION_CONFIRMED
    }

    /** Record an authenticated actor's action in the caller's transaction. */
    void record(BigInteger actorUserId, Action action, BigInteger targetId, UUID correlationId);

    /** Record an automated outcome with the uploader as the subject and the system as the actor. */
    void recordUploadWorkflow(UploadWorkflowAction action, BigInteger uploadId, BigInteger uploaderId,
                              UUID correlationId);

    /** Expiry and confirmed deletion are attributed to the system. */
    void recordFileChange(BigInteger actor, FileAction action, BigInteger file, BigInteger channel,
                          BigInteger destination, UUID correlationId);

    void recordRoleChanged(BigInteger actorUserId, BigInteger targetUserId, String previousRole, String role,
                           BigInteger roleVersion, UUID correlationId);

    void recordRoleRequestDecision(BigInteger actorUserId, BigInteger requestId, boolean approved, UUID correlationId);

    void recordMembershipRequestDecision(BigInteger actorUserId, BigInteger requestId, boolean approved,
                                         UUID correlationId);

    void recordChannelMembershipChange(BigInteger actorUserId, Action action, BigInteger channelId,
                                       BigInteger memberId, BigInteger newOwnerId, UUID correlationId);

    void recordInstitutionalPolicyChange(BigInteger actorUserId, BigInteger policyId, BigInteger previousRevision,
                                         BigInteger revision, UUID correlationId);

    void recordInitialPolicySeed(OperatorAttribution operator, BigInteger policyId, UUID operationId, String policyDigest);

    boolean matchesInitialPolicySeed(OperatorAttribution operator, UUID operationId, String policyDigest);

    void recordFirstAdminProvisioned(OperatorAttribution operator, BigInteger userId, UUID operationId,
                                     BigInteger roleVersion, String nominationDigest);

    boolean matchesFirstAdminProvisioned(OperatorAttribution operator, BigInteger userId, UUID operationId,
                                         String nominationDigest);
}
