-- Accounts. Usernames and emails are stored lowercase, so plain unique constraints make them
-- unique case-insensitively. COLLATE "C" keeps username ordering and prefix range scans byte-wise.
CREATE TABLE users (
    id            bigint       PRIMARY KEY,
    username      varchar(30)  COLLATE "C" NOT NULL,
    email         varchar(254) NOT NULL,
    password_hash text         NOT NULL,
    created_at    timestamptz  NOT NULL,
    updated_at    timestamptz  NOT NULL,
    CONSTRAINT uq_users_username UNIQUE (username),
    CONSTRAINT uq_users_email UNIQUE (email),
    CONSTRAINT ck_users_username_lowercase CHECK (username = lower(username)),
    CONSTRAINT ck_users_email_lowercase CHECK (email = lower(email))
);

-- Refresh tokens are stored only as SHA-256 hashes. All tokens created by rotation from one login
-- share a family_id, so reuse of a rotated token can revoke the whole family.
CREATE TABLE refresh_tokens (
    id          bigint      PRIMARY KEY,
    user_id     bigint      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    family_id   bigint      NOT NULL,
    token_hash  bytea       NOT NULL,
    created_at  timestamptz NOT NULL,
    expires_at  timestamptz NOT NULL,
    used_at     timestamptz,
    revoked_at  timestamptz,
    CONSTRAINT uq_refresh_tokens_token_hash UNIQUE (token_hash)
);

CREATE INDEX ix_refresh_tokens_family ON refresh_tokens (family_id);
CREATE INDEX ix_refresh_tokens_user ON refresh_tokens (user_id);
-- Daily cleanup scans by expiry.
CREATE INDEX ix_refresh_tokens_expires_at ON refresh_tokens (expires_at);
