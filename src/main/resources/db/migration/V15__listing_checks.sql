ALTER TABLE cars ADD COLUMN missing_since TIMESTAMP;
CREATE TABLE listing_checks (
    car_id BIGINT PRIMARY KEY REFERENCES cars(id) ON DELETE CASCADE,
    requested_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    attempted_at TIMESTAMP WITH TIME ZONE,
    verified_at TIMESTAMP WITH TIME ZONE,
    outcome VARCHAR(16)
);
CREATE INDEX listing_checks_pending ON listing_checks(requested_at);
