ALTER TABLE upload_sessions
    MODIFY COLUMN storage_upload_id VARCHAR(1024) COLLATE utf8mb4_0900_bin NULL;
