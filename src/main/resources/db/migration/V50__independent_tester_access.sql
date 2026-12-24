-- Keep the existing primary role for older clients and moderator layout keys.
ALTER TABLE rbgs.accounts ADD COLUMN additional_tester boolean NOT NULL DEFAULT false,
    ADD CONSTRAINT additional_tester_requires_moderator CHECK (NOT additional_tester OR account_role = 'MODERATOR');
