CREATE TABLE premium_measurement (
    id INTEGER PRIMARY KEY,
    started_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);
INSERT INTO premium_measurement(id) VALUES (1);

CREATE TABLE premium_events (
    chat_id BIGINT NOT NULL,
    kind VARCHAR(24) NOT NULL,
    bucket BIGINT NOT NULL,
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (chat_id, kind, bucket)
);
CREATE INDEX premium_events_time ON premium_events(occurred_at);

CREATE TABLE premium_surveys (
    chat_id BIGINT NOT NULL,
    question VARCHAR(12) NOT NULL,
    attempted_at TIMESTAMP WITH TIME ZONE NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 1,
    sent_at TIMESTAMP WITH TIME ZONE,
    answer INTEGER,
    answered_at TIMESTAMP WITH TIME ZONE,
    PRIMARY KEY (chat_id, question)
);
