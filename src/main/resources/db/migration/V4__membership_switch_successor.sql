ALTER TABLE membership_requests
    ADD COLUMN successor_user_id BIGINT UNSIGNED NULL,
    ADD CONSTRAINT fk_membership_requests_successor FOREIGN KEY (successor_user_id)
        REFERENCES users (id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_membership_requests_successor CHECK (
        successor_user_id IS NULL OR (
            CAST(request_type AS BINARY) = 'SWITCH'
            AND source_channel_id_snapshot IS NOT NULL
            AND successor_user_id <> requester_user_id
        )
    );
