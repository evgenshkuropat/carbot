CREATE TABLE car_notifications (
    car_id bigint NOT NULL REFERENCES cars(id) ON DELETE CASCADE,
    -- Zero marks a newly imported car awaiting recipient selection.
    chat_id bigint NOT NULL DEFAULT 0,
    attempts integer NOT NULL DEFAULT 0,
    due_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (car_id, chat_id)
);
CREATE INDEX car_notifications_due ON car_notifications(due_at, chat_id);
CREATE INDEX cars_search_cursor ON cars(listing_status, created_at DESC, id DESC);
