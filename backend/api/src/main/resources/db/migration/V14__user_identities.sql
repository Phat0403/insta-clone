-- Accounts created through "Continue with Google" have no password; password login rejects them.
ALTER TABLE users ALTER COLUMN password_hash DROP NOT NULL;

-- External sign-in identities: the provider's stable account id (Google's `sub`) linked to one
-- account. email is the provider's address when the link was made (for support only; sign-in
-- resolves by subject).
CREATE TABLE user_identities (
    provider   text         NOT NULL,
    subject    text         NOT NULL,
    user_id    bigint       NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    email      varchar(254) NOT NULL,
    created_at timestamptz  NOT NULL,
    PRIMARY KEY (provider, subject)
);

CREATE INDEX ix_user_identities_user ON user_identities (user_id);
