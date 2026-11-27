-- Historical proposal. The approved runtime copy is src/main/resources/db/migration/V5__upload_workflow.sql.
ALTER TABLE upload_sessions
    ADD COLUMN channel_id_snapshot BIGINT UNSIGNED NULL,
    ADD COLUMN request_fingerprint BINARY(32) NULL,
    ADD COLUMN part_size_bytes INT UNSIGNED NULL,
    ADD COLUMN completion_session_id BIGINT UNSIGNED NULL,
    ADD COLUMN next_attempt_at DATETIME(6) NULL,
    ADD COLUMN attempt_count TINYINT UNSIGNED NOT NULL DEFAULT 0,
    ADD COLUMN failure_code VARCHAR(40) NULL,
    ADD COLUMN managed_file_id BIGINT UNSIGNED GENERATED ALWAYS AS (
        CASE WHEN request_fingerprint IS NOT NULL THEN file_id END
    ) STORED,
    ADD UNIQUE KEY uq_upload_sessions_managed_file (managed_file_id),
    ADD KEY ix_upload_sessions_due (next_attempt_at, id),
    ADD KEY ix_upload_sessions_owner_history (user_id, id),
    ADD CONSTRAINT ck_upload_sessions_managed_intent CHECK (
        request_fingerprint IS NULL OR (
            channel_id_snapshot IS NOT NULL AND channel_id_snapshot > 0
            AND part_size_bytes IS NOT NULL AND part_size_bytes BETWEEN 5242880 AND 134217728
            AND expires_at IS NOT NULL
            AND state IN ('INITIATED', 'UPLOADING', 'VERIFYING', 'COMPLETED', 'FAILED', 'CANCELLED')
            AND (state <> 'VERIFYING' OR completion_session_id IS NOT NULL)
            AND (state <> 'COMPLETED' OR completed_at IS NOT NULL)
        )
    );
