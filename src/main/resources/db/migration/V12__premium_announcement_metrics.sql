-- NULL means the previous version sent a generic button, without attribution.
ALTER TABLE premium_announcement_recipients ADD COLUMN trial_offered BOOLEAN;
ALTER TABLE premium_announcement_recipients ADD COLUMN clicked_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE premium_announcement_recipients ADD COLUMN direct_trial BOOLEAN NOT NULL DEFAULT FALSE;
