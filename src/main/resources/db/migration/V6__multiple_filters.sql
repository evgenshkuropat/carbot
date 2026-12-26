ALTER TABLE user_filters
    ADD COLUMN filter_slot INTEGER NOT NULL DEFAULT 1 CHECK (filter_slot BETWEEN 1 AND 5),
    ADD COLUMN selected_slot INTEGER NOT NULL DEFAULT 1 CHECK (selected_slot BETWEEN 1 AND 5),
    ADD COLUMN filter_ready BOOLEAN NOT NULL DEFAULT TRUE;

-- Older Hibernate deployments and the baseline use different unique constraint names.
DO $$
DECLARE
    old_key RECORD;
BEGIN
    FOR old_key IN
        SELECT conname FROM pg_constraint
        WHERE conrelid = 'user_filters'::regclass AND contype = 'u'
          AND conkey = ARRAY[(SELECT attnum FROM pg_attribute
                              WHERE attrelid = 'user_filters'::regclass AND attname = 'chat_id')]
    LOOP
        EXECUTE format('ALTER TABLE user_filters DROP CONSTRAINT %I', old_key.conname);
    END LOOP;
END $$;

ALTER TABLE user_filters ADD CONSTRAINT uk_filter_chat_slot UNIQUE (chat_id, filter_slot);
