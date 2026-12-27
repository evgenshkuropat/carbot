CREATE TABLE premium_star_payments (
    charge_id TEXT PRIMARY KEY,
    chat_id BIGINT NOT NULL,
    stars INTEGER NOT NULL CHECK (stars > 0),
    paid_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    granted_until TIMESTAMP WITH TIME ZONE NOT NULL,
    refunded_at TIMESTAMP WITH TIME ZONE
);
CREATE INDEX premium_star_payments_chat ON premium_star_payments(chat_id, paid_at DESC);
