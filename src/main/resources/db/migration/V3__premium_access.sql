CREATE TABLE premium_access (
    chat_id BIGINT PRIMARY KEY,
    trial_started_at TIMESTAMP WITH TIME ZONE,
    premium_until TIMESTAMP WITH TIME ZONE,
    is_trial BOOLEAN NOT NULL DEFAULT FALSE
);

INSERT INTO premium_access (chat_id, premium_until)
SELECT chat_id, premium_until FROM telegram_subscribers
WHERE chat_id IS NOT NULL AND premium_until IS NOT NULL;
