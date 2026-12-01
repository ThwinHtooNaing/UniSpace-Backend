CREATE TABLE public_challenge_buckets (
    minute_start BIGINT UNSIGNED NOT NULL,
    source_key VARBINARY(32) NOT NULL,
    issued SMALLINT UNSIGNED NOT NULL,
    PRIMARY KEY (minute_start, source_key)
) ENGINE=InnoDB;

CREATE TABLE operator_receipts (
    kind VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    operation_id VARCHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    target_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    operator_issuer VARBINARY(1020) NOT NULL,
    operator_subject VARBINARY(1020) NOT NULL,
    change_reference VARBINARY(128) NOT NULL,
    effect_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (kind),
    UNIQUE KEY uq_operator_receipt_operation (operation_id)
) ENGINE=InnoDB;

INSERT INTO operator_receipts
    (kind,operation_id,target_id,operator_issuer,operator_subject,change_reference,effect_digest)
SELECT a.action,a.correlation_id,a.target_id,a.details->>'$.operatorIssuer',a.details->>'$.operatorSubject',
       a.details->>'$.changeReference',a.details->>'$.policyDigest'
FROM audit_events a JOIN administration_guard g ON g.id=1
    AND a.correlation_id=LOWER(BIN_TO_UUID(g.policy_seed_operation_id))
WHERE a.action='INITIAL_POLICY_SEEDED' AND a.actor_user_id IS NULL AND a.target_type='INSTITUTIONAL_POLICY';

INSERT INTO operator_receipts
    (kind,operation_id,target_id,operator_issuer,operator_subject,change_reference,effect_digest)
SELECT a.action,a.correlation_id,a.target_id,a.details->>'$.operatorIssuer',a.details->>'$.operatorSubject',
       a.details->>'$.changeReference',a.details->>'$.nominationDigest'
FROM audit_events a JOIN administration_guard g ON g.id=1
    AND a.correlation_id=LOWER(BIN_TO_UUID(g.first_admin_operation_id))
    AND a.target_id=CAST(g.first_admin_user_id AS CHAR)
WHERE a.action='FIRST_ADMIN_PROVISIONED' AND a.actor_user_id IS NULL AND a.target_type='USER';

CREATE TABLE device_push_endpoints (
    device_id BIGINT UNSIGNED NOT NULL,
    token_digest BINARY(32) NOT NULL,
    token_ciphertext VARBINARY(2048) NOT NULL,
    revision BINARY(16) NOT NULL,
    revoked_at DATETIME(6) NULL,
    PRIMARY KEY (device_id),
    UNIQUE KEY uq_push_token (token_digest),
    CONSTRAINT fk_push_endpoint_device FOREIGN KEY (device_id) REFERENCES trusted_devices (id) ON DELETE RESTRICT
) ENGINE=InnoDB;

CREATE TABLE push_token_owners (
    token_digest BINARY(32) NOT NULL,
    user_id BIGINT UNSIGNED NOT NULL,
    PRIMARY KEY (token_digest),
    CONSTRAINT fk_push_token_owner FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE RESTRICT
) ENGINE=InnoDB;

CREATE TABLE push_endpoint_challenges (
    session_id BIGINT UNSIGNED NOT NULL,
    challenge_id BINARY(16) NOT NULL,
    token_digest BINARY(32) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    PRIMARY KEY (session_id),
    KEY ix_push_challenge_expiry (expires_at),
    CONSTRAINT fk_push_challenge_session FOREIGN KEY (session_id) REFERENCES auth_sessions (id) ON DELETE CASCADE
) ENGINE=InnoDB;

ALTER TABLE notifications ADD COLUMN push_reference BINARY(16) NULL,
    ADD UNIQUE KEY uq_notifications_push_reference (push_reference);

ALTER TABLE audit_events ADD COLUMN auth_dedup_key VARCHAR(96) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD UNIQUE KEY uq_audit_auth_dedup (auth_dedup_key);
