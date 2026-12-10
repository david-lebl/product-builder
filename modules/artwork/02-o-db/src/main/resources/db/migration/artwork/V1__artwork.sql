-- Artwork bounded context: staged uploads, artwork submissions with immutable revision history & preflight reports.
-- Binary print files live in BlobStorage (local FS / GCS); rows only hold blob keys + verified metadata, never URLs.

-- Files announced by their owner and waiting to be claimed by a submission. Bytes sent through the API arrive as
-- parts (staging/<id>.part<n>) and are assembled into staging/<id>; direct uploads land there straight away and are
-- moved to staging/<id>.claimed (out of the client's reach) to be verified when claimed. Rows are inserted once and
-- then only change state by compare-and-set (UPDATE … WHERE state/next_part/verified_* = expected).
CREATE TABLE artwork.staged_uploads (
    id               TEXT        PRIMARY KEY CHECK (id ~ '^upl_[0-9a-f]{32}$'),
    owner_kind       TEXT        NOT NULL CHECK (owner_kind IN ('Guest', 'Customer', 'Staff')),
    owner_ref        TEXT        NOT NULL,
    purpose          TEXT        NOT NULL CHECK (purpose IN ('Original', 'Preview', 'DesignAsset')),
    file_name        TEXT        NOT NULL,
    declared_size    BIGINT      NOT NULL CHECK (declared_size > 0),
    -- How the bytes travel: through the API in parts of part_size bytes, or straight to the store
    transfer         TEXT        NOT NULL CHECK (transfer IN ('ThroughApi', 'Direct')),
    -- Part size agreed when the upload began (a later policy change never re-splits an upload in flight)
    part_size        BIGINT      CHECK (part_size > 0),
    state            TEXT        NOT NULL CHECK (state IN ('Receiving', 'Received', 'Claiming')),
    -- While receiving: how many parts (0 until next_part) are stored
    next_part        INT         CHECK (next_part >= 0),
    -- What verification established about the whole file (received or being claimed)
    verified_format  TEXT,
    verified_size    BIGINT      CHECK (verified_size > 0),
    verified_sha256  TEXT        CHECK (verified_sha256 ~ '^[0-9a-f]{64}$'),
    created_at       TIMESTAMPTZ NOT NULL,
    expires_at       TIMESTAMPTZ NOT NULL,
    CONSTRAINT staged_uploads_transfer_ck CHECK ((transfer = 'ThroughApi') = (part_size IS NOT NULL)),
    CONSTRAINT staged_uploads_state_ck CHECK (
        (state = 'Receiving') = (next_part IS NOT NULL)
        AND (state IN ('Received', 'Claiming')) = (verified_format IS NOT NULL)
        AND (verified_format IS NULL) = (verified_size IS NULL)
        AND (verified_size IS NULL) = (verified_sha256 IS NULL)
    )
);
CREATE INDEX staged_uploads_owner_idx ON artwork.staged_uploads (owner_kind, owner_ref);
CREATE INDEX staged_uploads_expires_idx ON artwork.staged_uploads (expires_at);

CREATE TABLE artwork.submissions (
    id                TEXT        PRIMARY KEY,
    owner_kind        TEXT        NOT NULL CHECK (owner_kind IN ('Guest', 'Customer', 'OrderLineRef')),
    owner_ref         TEXT        NOT NULL,
    owner_line_index  INT,
    component_key     TEXT        NOT NULL,
    version_index     INT         NOT NULL CHECK (version_index >= 1),
    status            TEXT        NOT NULL CHECK (status IN ('Uploaded', 'PreflightPassed', 'PreflightFailed',
                                                             'ChangesRequested', 'OperatorApproved', 'Rejected')),
    -- ChangesRequested notes / Rejected reason
    status_note       TEXT,
    approved_by       TEXT,
    approved_at       TIMESTAMPTZ,
    source_kind       TEXT        NOT NULL DEFAULT 'CustomerUpload' CHECK (source_kind IN ('CustomerUpload', 'DesignStudio')),
    design_id         TEXT,
    design_snapshot_id TEXT,
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT submissions_owner_ck CHECK ((owner_kind = 'OrderLineRef') = (owner_line_index IS NOT NULL)),
    CONSTRAINT submissions_source_ck CHECK (
        (source_kind = 'DesignStudio') = (design_id IS NOT NULL)
        AND (design_snapshot_id IS NULL OR source_kind = 'DesignStudio')
    ),
    CONSTRAINT submissions_status_ck CHECK (
        (status IN ('ChangesRequested', 'Rejected')) = (status_note IS NOT NULL)
        AND (status = 'OperatorApproved') = (approved_by IS NOT NULL)
        AND (approved_by IS NULL) = (approved_at IS NULL)
    )
);
CREATE INDEX submissions_owner_idx ON artwork.submissions (owner_kind, owner_ref, owner_line_index);
CREATE INDEX submissions_status_idx ON artwork.submissions (status);

-- One row per uploaded file; revisions are never deleted or renumbered.
CREATE TABLE artwork.revisions (
    artwork_id                    TEXT        NOT NULL REFERENCES artwork.submissions (id) ON DELETE CASCADE,
    revision_number               INT         NOT NULL CHECK (revision_number >= 1),
    file_name                     TEXT        NOT NULL,
    -- The print original (format detected from its content)
    original_key                  TEXT        NOT NULL,
    original_format               TEXT        NOT NULL,
    original_size                 BIGINT      NOT NULL CHECK (original_size > 0),
    original_sha256               TEXT        NOT NULL CHECK (original_sha256 ~ '^[0-9a-f]{64}$'),
    -- Optional separate preview image: all four columns or none
    preview_key                   TEXT,
    preview_format                TEXT,
    preview_size                  BIGINT      CHECK (preview_size > 0),
    preview_sha256                TEXT        CHECK (preview_sha256 ~ '^[0-9a-f]{64}$'),
    -- Specs extracted from the file
    resolution_dpi                INT         NOT NULL,
    trim_width_mm                 NUMERIC     NOT NULL,
    trim_height_mm                NUMERIC     NOT NULL,
    bleed_mm                      NUMERIC     NOT NULL,
    color_space                   TEXT        NOT NULL,
    page_count                    INT         NOT NULL,
    fonts_embedded                BOOLEAN     NOT NULL,
    has_unflattened_transparency  BOOLEAN     NOT NULL,
    -- NULL when the revision has no preflight report; its checks live in preflight_checks
    preflight_evaluated_at        TIMESTAMPTZ,
    uploaded_at                   TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (artwork_id, revision_number),
    CONSTRAINT revisions_preview_ck CHECK (
        (preview_key IS NULL) = (preview_format IS NULL)
        AND (preview_format IS NULL) = (preview_size IS NULL)
        AND (preview_size IS NULL) = (preview_sha256 IS NULL)
    )
);

CREATE TABLE artwork.preflight_checks (
    artwork_id       TEXT NOT NULL,
    revision_number  INT  NOT NULL,
    position         INT  NOT NULL,
    kind             TEXT NOT NULL,
    outcome          TEXT NOT NULL CHECK (outcome IN ('Passed', 'Warning', 'Failed')),
    detail           TEXT,
    PRIMARY KEY (artwork_id, revision_number, position),
    FOREIGN KEY (artwork_id, revision_number) REFERENCES artwork.revisions (artwork_id, revision_number) ON DELETE CASCADE,
    CONSTRAINT preflight_checks_detail_ck CHECK ((outcome = 'Passed') = (detail IS NULL))
);

CREATE TRIGGER artwork_submissions_audit
    AFTER INSERT OR UPDATE OR DELETE ON artwork.submissions
    FOR EACH ROW EXECUTE FUNCTION platform.record_audit();
