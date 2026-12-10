-- Design Studio bounded context: editable design projects, content-addressed photo assets with per-shopper
-- ownership grants, immutable checkout snapshots, and backoffice-only manufacturing PDF outputs.
--
-- Metadata & relations are stored in typed relational columns; the scene-graph `DesignDocument` (read & written
-- whole) lives in JSONB using `DesignCodecs`.

CREATE TABLE design.projects (
    id                    TEXT        PRIMARY KEY,
    name                  TEXT        NOT NULL,
    owner_kind            TEXT        NOT NULL CHECK (owner_kind IN ('Guest', 'Customer')),
    owner_ref             TEXT        NOT NULL,
    status                TEXT        NOT NULL CHECK (status IN ('Draft', 'Submitted', 'Archived')),
    submitted_artwork_id  TEXT,
    submitted_at          TIMESTAMPTZ,
    revision              BIGINT      NOT NULL CHECK (revision >= 1),
    document              JSONB       NOT NULL,
    created_at            TIMESTAMPTZ NOT NULL,
    updated_at            TIMESTAMPTZ NOT NULL,
    CONSTRAINT projects_submitted_ck CHECK (
        (status = 'Submitted') = (submitted_artwork_id IS NOT NULL)
        AND (submitted_artwork_id IS NULL) = (submitted_at IS NULL)
    )
);
CREATE INDEX projects_owner_idx ON design.projects (owner_kind, owner_ref, updated_at DESC);

CREATE TABLE design.assets (
    id           TEXT        PRIMARY KEY,
    sha256       TEXT        NOT NULL UNIQUE CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    storage_key  TEXT        NOT NULL,
    file_name    TEXT        NOT NULL,
    format       TEXT        NOT NULL,
    pixel_width  INT         NOT NULL CHECK (pixel_width > 0),
    pixel_height INT         NOT NULL CHECK (pixel_height > 0),
    size_bytes   BIGINT      NOT NULL CHECK (size_bytes > 0),
    created_at   TIMESTAMPTZ NOT NULL
);

CREATE TABLE design.owner_assets (
    owner_kind  TEXT        NOT NULL CHECK (owner_kind IN ('Guest', 'Customer')),
    owner_ref   TEXT        NOT NULL,
    asset_id    TEXT        NOT NULL REFERENCES design.assets (id) ON DELETE CASCADE,
    granted_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (owner_kind, owner_ref, asset_id)
);
CREATE INDEX owner_assets_asset_idx ON design.owner_assets (asset_id);

CREATE TABLE design.snapshots (
    id               TEXT        PRIMARY KEY,
    design_id        TEXT        NOT NULL,
    source_revision  BIGINT      NOT NULL CHECK (source_revision >= 1),
    name             TEXT        NOT NULL,
    document         JSONB       NOT NULL,
    order_id         TEXT        NOT NULL,
    line_index       INT         NOT NULL CHECK (line_index >= 0),
    component_key    TEXT        NOT NULL,
    artwork_id       TEXT        NOT NULL,
    created_at       TIMESTAMPTZ NOT NULL
);
CREATE INDEX snapshots_order_idx ON design.snapshots (order_id, line_index);

CREATE TABLE design.production_outputs (
    id            TEXT        PRIMARY KEY,
    snapshot_id   TEXT        NOT NULL REFERENCES design.snapshots (id) ON DELETE CASCADE,
    order_id      TEXT        NOT NULL,
    line_index    INT         NOT NULL CHECK (line_index >= 0),
    component_key TEXT        NOT NULL,
    artwork_id    TEXT        NOT NULL,
    profile_id    TEXT        NOT NULL,
    profile_name  TEXT        NOT NULL,
    rip_provider             TEXT        NOT NULL,
    packaging                TEXT        NOT NULL,
    include_white_underprint BOOLEAN     NOT NULL DEFAULT FALSE,
    status                   TEXT        NOT NULL CHECK (status IN ('Queued', 'Generating', 'Ready', 'Failed')),
    failure_reason           TEXT,
    requested_by             TEXT,
    created_at               TIMESTAMPTZ NOT NULL,
    started_at               TIMESTAMPTZ,
    completed_at             TIMESTAMPTZ,
    CONSTRAINT production_outputs_failure_ck CHECK ((status = 'Failed') = (failure_reason IS NOT NULL))
);
CREATE INDEX production_outputs_order_idx ON design.production_outputs (order_id, created_at DESC);
CREATE INDEX production_outputs_queued_idx ON design.production_outputs (created_at ASC, id ASC) WHERE status = 'Queued';

CREATE TABLE design.production_output_files (
    output_id  TEXT   NOT NULL REFERENCES design.production_outputs (id) ON DELETE CASCADE,
    role       TEXT   NOT NULL CHECK (role IN ('Combined', 'Print', 'Cut')),
    file_name  TEXT   NOT NULL,
    blob_key   TEXT   NOT NULL,
    format     TEXT   NOT NULL,
    size_bytes BIGINT NOT NULL CHECK (size_bytes > 0),
    sha256     TEXT   NOT NULL CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    PRIMARY KEY (output_id, role)
);

CREATE TRIGGER design_projects_audit
    AFTER INSERT OR UPDATE OR DELETE ON design.projects
    FOR EACH ROW EXECUTE FUNCTION platform.record_audit();

CREATE TRIGGER design_production_outputs_audit
    AFTER INSERT OR UPDATE OR DELETE ON design.production_outputs
    FOR EACH ROW EXECUTE FUNCTION platform.record_audit();
