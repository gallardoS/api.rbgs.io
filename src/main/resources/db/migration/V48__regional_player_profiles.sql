ALTER TABLE rbgs.character_identities
    DROP CONSTRAINT character_identities_region_check,
    ADD CONSTRAINT character_identities_region_check CHECK (region IN ('EU', 'NA'));

CREATE INDEX character_identities_profile_lookup
    ON rbgs.character_identities (region, lower(replace(name, ' ', '-')));
