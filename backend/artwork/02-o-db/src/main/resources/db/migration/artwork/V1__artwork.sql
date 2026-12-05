-- Artwork bounded context: artwork submissions with immutable revision history & preflight reports.
-- Binary print files live in BlobStorage (local FS / S3); rows only hold metadata + storage keys.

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
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT submissions_owner_ck CHECK ((owner_kind = 'OrderLineRef') = (owner_line_index IS NOT NULL)),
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
    mime_type                     TEXT        NOT NULL,
    size_bytes                    BIGINT      NOT NULL CHECK (size_bytes > 0),
    storage_key                   TEXT        NOT NULL,
    checksum_sha256               TEXT,
    download_url                  TEXT,
    preview_url                   TEXT,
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
    PRIMARY KEY (artwork_id, revision_number)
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
