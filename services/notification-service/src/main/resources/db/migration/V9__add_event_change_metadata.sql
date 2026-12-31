ALTER TABLE event_change_notice
    ADD COLUMN notice_type VARCHAR(16)
        NOT NULL DEFAULT 'LEGACY';

ALTER TABLE event_change_notice
    ADD COLUMN event_version BIGINT;

ALTER TABLE event_change_notice
    ADD CONSTRAINT event_change_notice_type_check
        CHECK (
            CASE notice_type
                WHEN 'LEGACY' THEN TRUE
                WHEN 'UPDATED' THEN TRUE
                WHEN 'CANCELLED' THEN TRUE
                ELSE FALSE
            END
        );

ALTER TABLE event_change_notice
    ADD CONSTRAINT event_change_notice_version_check
        CHECK (
            CASE notice_type
                WHEN 'UPDATED' THEN
                    event_version IS NOT NULL
                    AND event_version >= 0
                WHEN 'LEGACY' THEN
                    event_version IS NULL
                WHEN 'CANCELLED' THEN
                    event_version IS NULL
                ELSE FALSE
            END
        );