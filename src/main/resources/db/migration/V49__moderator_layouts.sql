CREATE TABLE rbgs.moderator_layouts (
    account_id uuid NOT NULL REFERENCES rbgs.accounts(id) ON DELETE CASCADE,
    account_role varchar(16) NOT NULL CHECK (account_role IN ('MODERATOR', 'ADMIN')),
    panel_order varchar(64) NOT NULL,
    row_split integer NOT NULL,
    top_split integer NOT NULL,
    bottom_split integer NOT NULL,
    last_split integer NOT NULL,
    PRIMARY KEY (account_id, account_role)
);
