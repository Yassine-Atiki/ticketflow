ALTER TABLE event_change_version
    ADD COLUMN last_processed_schedule_version BIGINT;

ALTER TABLE event_change_version
    ADD CONSTRAINT event_change_schedule_version_check
    CHECK (
        last_processed_schedule_version IS NULL
        OR last_processed_schedule_version >= 0
    );

ALTER TABLE event_change_notice
    ADD COLUMN schedule_version BIGINT;

ALTER TABLE event_change_notice
    ADD CONSTRAINT event_change_notice_schedule_version_check
    CHECK (
        schedule_version IS NULL
        OR (
            notice_type = 'UPDATED'
            AND schedule_version >= 0
        )
    );

CREATE UNIQUE INDEX uq_event_booking_schedule_notice
    ON event_change_notice (
        event_id,
        booking_id,
        schedule_version
    );
