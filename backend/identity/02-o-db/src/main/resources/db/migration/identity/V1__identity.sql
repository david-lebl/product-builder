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
    subject_kind     TEXT        NOT NULL CHECK (subject_kind IN ('Guest', 'Customer', 'Employee')),
    subject_ref      TEXT        NOT NULL,
    principal_name   TEXT        NULL,
    principal_email  TEXT        NULL,
    principal_roles  TEXT[]      NOT NULL DEFAULT '{}',
    method           TEXT        NULL CHECK (method IS NULL OR method IN ('Password', 'Otp')),
    issued_at        TIMESTAMPTZ NOT NULL,
    expires_at       TIMESTAMPTZ NOT NULL,
    revoked          BOOLEAN     NOT NULL,
    CHECK (
      (subject_kind = 'Guest' AND principal_name IS NULL AND principal_email IS NULL AND method IS NULL AND cardinality(principal_roles) = 0)
      OR
      (subject_kind IN ('Customer', 'Employee') AND principal_name IS NOT NULL AND principal_email IS NOT NULL AND method IS NOT NULL)
    )
);
CREATE INDEX sessions_subject_idx ON identity.sessions (subject_kind, subject_ref);
CREATE INDEX sessions_expires_idx ON identity.sessions (expires_at);
