package com.unispace.audit.persistence;

import com.unispace.audit.application.AuditWriter;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcAuditWriter implements AuditWriter {
    private final JdbcTemplate jdbc;

    public JdbcAuditWriter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(BigInteger actorUserId, Action action, BigInteger targetId, UUID correlationId) {
        Objects.requireNonNull(actorUserId);
        Objects.requireNonNull(targetId);
        requireId(targetId);
        requireId(actorUserId);
        jdbc.update("""
                INSERT INTO audit_events (actor_user_id,action,target_type,target_id,details,correlation_id,
                                          occurred_at,retention_until)
                VALUES (?,?,?,?,JSON_OBJECT(),?,UTC_TIMESTAMP(6),DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 365 DAY))
                """, new BigDecimal(actorUserId), action.name(), action.targetType(),
                targetId.toString(), correlationId.toString());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordUploadWorkflow(UploadWorkflowAction action, BigInteger uploadId, BigInteger uploaderId,
                                     UUID correlationId) {
        requireId(uploadId);
        requireId(uploaderId);
        jdbc.update("""
                INSERT INTO audit_events (actor_user_id,action,target_type,target_id,details,correlation_id,
                                          occurred_at,retention_until)
                VALUES (NULL,?,'UPLOAD',?,JSON_OBJECT('source','UPLOAD_WORKFLOW','uploaderId',?),?,
                        UTC_TIMESTAMP(6),DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 365 DAY))
                """, action.name(), uploadId.toString(), uploaderId.toString(), correlationId.toString());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordFileChange(BigInteger actor, FileAction action, BigInteger file, BigInteger channel,
                                 BigInteger destination, UUID correlationId) {
        requireId(file);
        requireId(channel);
        boolean system = action == FileAction.FILE_TRASH_EXPIRED || action == FileAction.FILE_DELETION_CONFIRMED;
        if (!system) requireId(actor);
        if (system && actor != null) throw new IllegalArgumentException("Expected a system file action");
        if (destination != null) requireId(destination);
        jdbc.update("""
                INSERT INTO audit_events (actor_user_id,action,target_type,target_id,details,correlation_id,
                                          occurred_at,retention_until)
                VALUES (?,?,'FILE',?,JSON_OBJECT('channelId',?,'destinationChannelId',?,'source',?),?,
                        UTC_TIMESTAMP(6),DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 365 DAY))
                """, system ? null : new BigDecimal(actor), action.name(), file.toString(), channel.toString(),
                destination == null ? null : destination.toString(), system ? "SYSTEM" : "USER",
                correlationId.toString());
    }

    private static void requireId(BigInteger id) {
        if (id == null || id.signum() <= 0 || id.bitLength() > Long.SIZE) {
            throw new IllegalArgumentException("Expected an unsigned resource identifier");
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordRoleChanged(BigInteger actorUserId, BigInteger targetUserId, String previousRole, String role,
                                  BigInteger roleVersion, UUID correlationId) {
        jdbc.update("""
                INSERT INTO audit_events (actor_user_id,action,target_type,target_id,details,correlation_id,
                                          occurred_at,retention_until)
                VALUES (?,'ROLE_CHANGED','USER',?,JSON_OBJECT('previousRole',?,'role',?,'roleVersion',?),?,
                        UTC_TIMESTAMP(6),DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 365 DAY))
                """, new BigDecimal(actorUserId), targetUserId.toString(), previousRole, role,
                roleVersion.toString(), correlationId.toString());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordRoleRequestDecision(BigInteger actorUserId, BigInteger requestId, boolean approved,
                                          UUID correlationId) {
        jdbc.update("""
                INSERT INTO audit_events (actor_user_id,action,target_type,target_id,details,correlation_id,
                                          occurred_at,retention_until)
                VALUES (?,'ROLE_REQUEST_DECIDED','ROLE_REQUEST',?,JSON_OBJECT('status',?),?,
                        UTC_TIMESTAMP(6),DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 365 DAY))
                """, new BigDecimal(actorUserId), requestId.toString(), approved ? "APPROVED" : "REJECTED",
                correlationId.toString());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordMembershipRequestDecision(BigInteger actorUserId, BigInteger requestId, boolean approved,
                                                UUID correlationId) {
        jdbc.update("""
                INSERT INTO audit_events (actor_user_id,action,target_type,target_id,details,correlation_id,
                                          occurred_at,retention_until)
                VALUES (?,'MEMBERSHIP_REQUEST_DECIDED','MEMBERSHIP_REQUEST',?,JSON_OBJECT('status',?),?,
                        UTC_TIMESTAMP(6),DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 365 DAY))
                """, new BigDecimal(actorUserId), requestId.toString(), approved ? "APPROVED" : "REJECTED",
                correlationId.toString());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordChannelMembershipChange(BigInteger actorUserId, Action action, BigInteger channelId,
                                              BigInteger memberId, BigInteger newOwnerId, UUID correlationId) {
        jdbc.update("""
                INSERT INTO audit_events (actor_user_id,action,target_type,target_id,details,correlation_id,
                                          occurred_at,retention_until)
                VALUES (?,?,'CHANNEL',?,JSON_OBJECT('memberId',?,'newOwnerId',?),?,
                        UTC_TIMESTAMP(6),DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 365 DAY))
                """, new BigDecimal(actorUserId), action.name(), channelId.toString(), memberId.toString(),
                newOwnerId == null ? null : newOwnerId.toString(), correlationId.toString());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordInstitutionalPolicyChange(BigInteger actorUserId, BigInteger policyId, BigInteger previousRevision,
                                                BigInteger revision, UUID correlationId) {
        jdbc.update("""
                INSERT INTO audit_events (actor_user_id,action,target_type,target_id,details,correlation_id,
                                          occurred_at,retention_until)
                VALUES (?,'INSTITUTIONAL_POLICY_CHANGED','INSTITUTIONAL_POLICY',?,
                        JSON_OBJECT('previousRevision',?,'revision',?),?,
                        UTC_TIMESTAMP(6),DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 365 DAY))
                """, new BigDecimal(actorUserId), policyId.toString(), previousRevision.toString(), revision.toString(),
                correlationId.toString());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordInitialPolicySeed(OperatorAttribution operator, BigInteger policyId, UUID operationId,
                                        String policyDigest) {
        saveReceipt("INITIAL_POLICY_SEEDED", operator, operationId, policyId, policyDigest);
        jdbc.update("""
                INSERT INTO audit_events (actor_user_id,action,target_type,target_id,details,correlation_id,
                                          occurred_at,retention_until)
                VALUES (NULL,'INITIAL_POLICY_SEEDED','INSTITUTIONAL_POLICY',?,
                        JSON_OBJECT('operatorIssuer',?,'operatorSubject',?,'changeReference',?,
                                    'revision',1,'policyDigest',?),?,
                        UTC_TIMESTAMP(6),DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 365 DAY))
                """, policyId.toString(), operator.issuer(), operator.subject(), operator.changeReference(),
                policyDigest, operationId.toString());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean matchesInitialPolicySeed(OperatorAttribution operator, UUID operationId, String policyDigest) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM operator_receipts
                    WHERE kind='INITIAL_POLICY_SEEDED' AND operation_id=? AND operator_issuer=CAST(? AS BINARY)
                      AND operator_subject=CAST(? AS BINARY) AND change_reference=CAST(? AS BINARY)
                      AND effect_digest=?
                )
                """, Boolean.class, operationId.toString(), operator.issuer(), operator.subject(),
                operator.changeReference(), policyDigest));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordFirstAdminProvisioned(OperatorAttribution operator, BigInteger userId, UUID operationId,
                                            BigInteger roleVersion, String nominationDigest) {
        saveReceipt("FIRST_ADMIN_PROVISIONED", operator, operationId, userId, nominationDigest);
        jdbc.update("""
                INSERT INTO audit_events (actor_user_id,action,target_type,target_id,details,correlation_id,
                                          occurred_at,retention_until)
                VALUES (NULL,'FIRST_ADMIN_PROVISIONED','USER',?,
                        JSON_OBJECT('operatorIssuer',?,'operatorSubject',?,'changeReference',?,
                                    'previousRole','STUDENT','role','ADMIN','roleVersion',?,'nominationDigest',?),?,
                        UTC_TIMESTAMP(6),DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 365 DAY))
                """, userId.toString(), operator.issuer(), operator.subject(), operator.changeReference(),
                roleVersion.toString(), nominationDigest, operationId.toString());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean matchesFirstAdminProvisioned(OperatorAttribution operator, BigInteger userId, UUID operationId,
                                                String nominationDigest) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM operator_receipts WHERE kind='FIRST_ADMIN_PROVISIONED'
                      AND target_id=? AND operation_id=? AND operator_issuer=CAST(? AS BINARY)
                      AND operator_subject=CAST(? AS BINARY) AND change_reference=CAST(? AS BINARY)
                      AND effect_digest=?
                )
                """, Boolean.class, userId.toString(), operationId.toString(), operator.issuer(), operator.subject(),
                operator.changeReference(), nominationDigest));
    }

    private void saveReceipt(String kind, OperatorAttribution operator, UUID operationId, BigInteger target,
                             String digest) {
        jdbc.update("""
                INSERT INTO operator_receipts (kind,operation_id,target_id,operator_issuer,operator_subject,
                                               change_reference,effect_digest) VALUES (?,?,?,?,?,?,?)
                """, kind, operationId.toString(), target.toString(), operator.issuer(), operator.subject(),
                operator.changeReference(), digest);
    }
}
