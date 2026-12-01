-- Identity bounded context: password credentials (customers + staff), OTP challenges, sessions.
-- Every table snapshots the authenticated principal in the same column group:
--   principal_kind ('Customer' | 'Employee'), principal_ref (customer / employee id),
--   principal_name, principal_email and principal_roles (staff roles; empty for customers).

CREATE TABLE identity.password_credentials (
    email            TEXT        PRIMARY KEY,
    password_hash    TEXT        NOT NULL,
    salt             TEXT        NOT NULL,
    principal_kind   TEXT        NOT NULL CHECK (principal_kind IN ('Customer', 'Employee')),
    principal_ref    TEXT        NOT NULL,
    principal_name   TEXT        NOT NULL,
    principal_email  TEXT        NOT NULL,
    principal_roles  TEXT[]      NOT NULL DEFAULT '{}',
    is_active        BOOLEAN     NOT NULL,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX password_credentials_principal_idx ON identity.password_credentials (principal_kind, principal_ref);

CREATE TABLE identity.otp_challenges (
    id                  TEXT        PRIMARY KEY,
    principal_kind      TEXT        NOT NULL CHECK (principal_kind IN ('Customer', 'Employee')),
    principal_ref       TEXT        NOT NULL,
    principal_name      TEXT        NOT NULL,
    principal_email     TEXT        NOT NULL,
    principal_roles     TEXT[]      NOT NULL DEFAULT '{}',
    code_hash           TEXT        NOT NULL,
    salt                TEXT        NOT NULL,
    masked_destination  TEXT        NOT NULL,
    issued_at           TIMESTAMPTZ NOT NULL,
    expires_at          TIMESTAMPTZ NOT NULL,
    attempts            INT         NOT NULL CHECK (attempts >= 0),
    max_attempts        INT         NOT NULL CHECK (max_attempts > 0),
    consumed            BOOLEAN     NOT NULL
);
CREATE INDEX otp_challenges_expires_idx ON identity.otp_challenges (expires_at);

CREATE TABLE identity.sessions (
    token            TEXT        PRIMARY KEY,
    principal_kind   TEXT        NOT NULL CHECK (principal_kind IN ('Customer', 'Employee')),
    principal_ref    TEXT        NOT NULL,
    principal_name   TEXT        NOT NULL,
    principal_email  TEXT        NOT NULL,
    principal_roles  TEXT[]      NOT NULL DEFAULT '{}',
    method           TEXT        NOT NULL CHECK (method IN ('Password', 'Otp')),
    issued_at        TIMESTAMPTZ NOT NULL,
    expires_at       TIMESTAMPTZ NOT NULL,
    revoked          BOOLEAN     NOT NULL
);
CREATE INDEX sessions_principal_idx ON identity.sessions (principal_kind, principal_ref);
CREATE INDEX sessions_expires_idx ON identity.sessions (expires_at);
