-- Generic DB-level audit log fed by `platform.record_audit()` triggers across bounded contexts.
-- Every `Database.tx` / `Database.attempt` transaction sets `app.actor` via `set_config('app.actor', ..., true)`
-- from the ambient `Env[CallContext]`, so row mutations carry their caller automatically without SQL boilerplate.

CREATE TABLE IF NOT EXISTS platform.audit_log (
    id           BIGSERIAL   PRIMARY KEY,
    occurred_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    actor        TEXT        NOT NULL,
    schema_name  TEXT        NOT NULL,
    table_name   TEXT        NOT NULL,
    operation    TEXT        NOT NULL CHECK (operation IN ('INSERT', 'UPDATE', 'DELETE')),
    row_id       TEXT,
    old_data     JSONB,
    new_data     JSONB
);

CREATE INDEX IF NOT EXISTS audit_log_occurred_idx  ON platform.audit_log (occurred_at DESC);
CREATE INDEX IF NOT EXISTS audit_log_table_row_idx ON platform.audit_log (schema_name, table_name, row_id);
CREATE INDEX IF NOT EXISTS audit_log_actor_idx     ON platform.audit_log (actor, occurred_at DESC);

CREATE OR REPLACE FUNCTION platform.record_audit() RETURNS TRIGGER AS $$
DECLARE
    v_actor  TEXT := COALESCE(NULLIF(current_setting('app.actor', true), ''), 'unknown');
    v_row_id TEXT;
    v_old    JSONB;
    v_new    JSONB;
BEGIN
    IF TG_OP = 'DELETE' THEN
        v_old    := to_jsonb(OLD) - 'password_hash' - 'salt';
        v_row_id := COALESCE(v_old ->> 'id', v_old ->> 'name', v_old ->> 'email', v_old ->> 'currency');
        INSERT INTO platform.audit_log (actor, schema_name, table_name, operation, row_id, old_data, new_data)
        VALUES (v_actor, TG_TABLE_SCHEMA, TG_TABLE_NAME, TG_OP, v_row_id, v_old, NULL);
        RETURN OLD;
    ELSIF TG_OP = 'INSERT' THEN
        v_new    := to_jsonb(NEW) - 'password_hash' - 'salt';
        v_row_id := COALESCE(v_new ->> 'id', v_new ->> 'name', v_new ->> 'email', v_new ->> 'currency');
        INSERT INTO platform.audit_log (actor, schema_name, table_name, operation, row_id, old_data, new_data)
        VALUES (v_actor, TG_TABLE_SCHEMA, TG_TABLE_NAME, TG_OP, v_row_id, NULL, v_new);
        RETURN NEW;
    ELSE
        v_old := to_jsonb(OLD) - 'password_hash' - 'salt';
        v_new := to_jsonb(NEW) - 'password_hash' - 'salt';
        IF v_old IS DISTINCT FROM v_new THEN
            v_row_id := COALESCE(v_new ->> 'id', v_new ->> 'name', v_new ->> 'email', v_new ->> 'currency');
            INSERT INTO platform.audit_log (actor, schema_name, table_name, operation, row_id, old_data, new_data)
            VALUES (v_actor, TG_TABLE_SCHEMA, TG_TABLE_NAME, TG_OP, v_row_id, v_old, v_new);
        END IF;
        RETURN NEW;
    END IF;
END;
$$ LANGUAGE plpgsql;
