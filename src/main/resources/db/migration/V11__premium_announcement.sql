CREATE TABLE premium_announcement (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    started_by BIGINT,
    started_at TIMESTAMP WITH TIME ZONE,
    finished_at TIMESTAMP WITH TIME ZONE
);
INSERT INTO premium_announcement(id) VALUES (1);

CREATE TABLE premium_announcement_recipients (
    chat_id BIGINT PRIMARY KEY,
    state VARCHAR(12) NOT NULL DEFAULT 'WAITING',
    attempted_at TIMESTAMP WITH TIME ZONE,
    sent_at TIMESTAMP WITH TIME ZONE
);
CREATE INDEX premium_announcement_queue ON premium_announcement_recipients(state, chat_id);
