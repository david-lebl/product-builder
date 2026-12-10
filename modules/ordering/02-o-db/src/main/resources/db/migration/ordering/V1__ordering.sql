-- Ordering bounded context: carts, orders (lines, artwork links, append-only status audit trail,
-- staff notes) and store delivery / payment settings (pickup locations, couriers, bank accounts).
--
-- Everything is relational except two deliberately document-shaped values:
--   * `product` (JSONB) on cart / order lines — the frozen production specification snapshot
--     (components, finishes, dimensions, binding…). It mirrors the catalog's configuration model,
--     is written once and only ever read back whole, so it stays a document like the catalog itself.
--   * localized display texts (JSONB `{"En": "...", "Cs": "..."}`) on delivery options.
-- Money amounts are NUMERIC; a line's unit price is stored per copy (as priced), totals as computed.

-- ── Carts ───────────────────────────────────────────────────────────────────

-- One cart per shopper (guest or customer), keyed by its owner. A cart exists only while it has lines
-- (its currency is theirs).
CREATE TABLE ordering.carts (
    owner_kind           TEXT        NOT NULL CHECK (owner_kind IN ('Guest', 'Customer')),
    owner_ref            TEXT        NOT NULL,
    -- Single-column key the line tables reference
    cart_key             TEXT        GENERATED ALWAYS AS (owner_kind || ':' || owner_ref) STORED PRIMARY KEY,
    promo_code_id        TEXT,
    promo_code           TEXT,
    promo_discount_net   NUMERIC,
    promo_free_delivery  BOOLEAN,
    updated_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (owner_kind, owner_ref),
    CONSTRAINT carts_promo_ck CHECK (
        (promo_code_id IS NULL) = (promo_code IS NULL)
        AND (promo_code_id IS NULL) = (promo_discount_net IS NULL)
        AND (promo_code_id IS NULL) = (promo_free_delivery IS NULL)
    )
);
CREATE INDEX carts_updated_idx ON ordering.carts (updated_at);

CREATE TABLE ordering.cart_lines (
    cart_key           TEXT    NOT NULL REFERENCES ordering.carts (cart_key) ON DELETE CASCADE,
    line_id            TEXT    NOT NULL,
    position           INT     NOT NULL,
    product            JSONB   NOT NULL,
    run_quantity       INT     NOT NULL CHECK (run_quantity > 0),
    version_count      INT     NOT NULL CHECK (version_count > 0),
    speed              TEXT    NOT NULL,
    copies             INT     NOT NULL CHECK (copies > 0),
    weight_grams       NUMERIC,
    production_note    TEXT,
    -- Frozen unit price (per copy)
    quote_id           TEXT    NOT NULL,
    pricelist_id       TEXT    NOT NULL,
    pricelist_version  TEXT    NOT NULL,
    price_currency     TEXT    NOT NULL,
    unit_net           NUMERIC NOT NULL,
    tax_rate           NUMERIC NOT NULL,
    unit_tax           NUMERIC NOT NULL,
    unit_gross         NUMERIC NOT NULL,
    PRIMARY KEY (cart_key, line_id),
    UNIQUE (cart_key, position)
);

CREATE TABLE ordering.cart_line_artworks (
    cart_key       TEXT NOT NULL,
    line_id        TEXT NOT NULL,
    component_key  TEXT NOT NULL,
    artwork_id     TEXT NOT NULL,
    PRIMARY KEY (cart_key, line_id, component_key),
    -- An artwork backs at most one line of a cart
    UNIQUE (cart_key, artwork_id),
    FOREIGN KEY (cart_key, line_id) REFERENCES ordering.cart_lines (cart_key, line_id) ON DELETE CASCADE
);

-- ── Orders ──────────────────────────────────────────────────────────────────

CREATE TABLE ordering.orders (
    id                          TEXT        PRIMARY KEY,
    order_number                TEXT        NOT NULL,
    status                      TEXT        NOT NULL,
    -- OnHold / Cancelled reason
    status_reason               TEXT,
    -- The status to resume to after an OnHold
    previous_status             TEXT,
    previous_status_reason      TEXT,
    placed_at                   TIMESTAMPTZ NOT NULL,
    customer_note               TEXT,
    -- Customer snapshot (frozen at placement)
    customer_id                 TEXT,
    customer_segment            TEXT        NOT NULL,
    customer_name               TEXT        NOT NULL,
    customer_email              TEXT        NOT NULL,
    customer_phone              TEXT,
    company_name                TEXT,
    company_reg_no              TEXT,
    company_vat_id              TEXT,
    customer_language           TEXT        NOT NULL CHECK (customer_language IN ('En', 'Cs')),
    -- Billing address
    billing_street              TEXT        NOT NULL,
    billing_city                TEXT        NOT NULL,
    billing_postal_code         TEXT        NOT NULL,
    billing_country_code        TEXT        NOT NULL,
    -- Delivery: shop pickup (pickup_location_id) or courier (service, address, fee)
    delivery_kind               TEXT        NOT NULL CHECK (delivery_kind IN ('ShopPickup', 'Courier')),
    pickup_location_id          TEXT,
    courier_service_id          TEXT,
    shipping_street             TEXT,
    shipping_city               TEXT,
    shipping_postal_code        TEXT,
    shipping_country_code       TEXT,
    shipping_fee_net            NUMERIC,
    shipping_tax_rate           NUMERIC,
    -- Payment
    payment_method              TEXT        NOT NULL CHECK (payment_method IN ('BankTransferQR', 'Card', 'InvoiceOnAccount')),
    payment_status              TEXT        NOT NULL CHECK (payment_status IN ('Pending', 'Authorized', 'Confirmed', 'Failed', 'Refunded')),
    payment_reference           TEXT,
    payment_confirmed_at        TIMESTAMPTZ,
    -- Totals
    currency                    TEXT        NOT NULL,
    lines_net_total             NUMERIC     NOT NULL,
    shipping_net                NUMERIC     NOT NULL,
    promo_discount_net          NUMERIC     NOT NULL,
    tax_total                   NUMERIC     NOT NULL,
    grand_total_gross           NUMERIC     NOT NULL,
    -- Applied promo code
    promo_code_id               TEXT,
    promo_code                  TEXT,
    promo_discount_snapshot     NUMERIC,
    promo_free_delivery         BOOLEAN,
    -- Secret of a guest order's e-mailed link (customers' orders have none)
    access_key                  TEXT,
    updated_at                  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT orders_access_key_ck CHECK ((customer_id IS NULL) = (access_key IS NOT NULL)),
    CONSTRAINT orders_status_reason_ck CHECK ((status IN ('OnHold', 'Cancelled')) = (status_reason IS NOT NULL)),
    CONSTRAINT orders_delivery_ck CHECK (
        CASE delivery_kind
            WHEN 'ShopPickup' THEN pickup_location_id IS NOT NULL AND courier_service_id IS NULL
            ELSE pickup_location_id IS NULL AND courier_service_id IS NOT NULL
                 AND shipping_street IS NOT NULL AND shipping_city IS NOT NULL
                 AND shipping_postal_code IS NOT NULL AND shipping_country_code IS NOT NULL
                 AND shipping_fee_net IS NOT NULL AND shipping_tax_rate IS NOT NULL
        END
    ),
    CONSTRAINT orders_promo_ck CHECK (
        (promo_code_id IS NULL) = (promo_code IS NULL)
        AND (promo_code_id IS NULL) = (promo_discount_snapshot IS NULL)
        AND (promo_code_id IS NULL) = (promo_free_delivery IS NULL)
    )
);
CREATE UNIQUE INDEX orders_number_uidx ON ordering.orders (order_number);
CREATE UNIQUE INDEX orders_access_key_uidx ON ordering.orders (access_key);
CREATE INDEX orders_customer_idx ON ordering.orders (customer_id);
CREATE INDEX orders_status_idx ON ordering.orders (status);
CREATE INDEX orders_placed_at_idx ON ordering.orders (placed_at DESC);

CREATE TABLE ordering.order_lines (
    order_id           TEXT    NOT NULL REFERENCES ordering.orders (id) ON DELETE CASCADE,
    line_id            TEXT    NOT NULL,
    position           INT     NOT NULL,
    product            JSONB   NOT NULL,
    run_quantity       INT     NOT NULL CHECK (run_quantity > 0),
    version_count      INT     NOT NULL CHECK (version_count > 0),
    speed              TEXT    NOT NULL,
    copies             INT     NOT NULL CHECK (copies > 0),
    weight_grams       NUMERIC,
    spec_note          TEXT,
    production_note    TEXT,
    -- Frozen unit price (per copy)
    quote_id           TEXT    NOT NULL,
    pricelist_id       TEXT    NOT NULL,
    pricelist_version  TEXT    NOT NULL,
    price_currency     TEXT    NOT NULL,
    unit_net           NUMERIC NOT NULL,
    tax_rate           NUMERIC NOT NULL,
    unit_tax           NUMERIC NOT NULL,
    unit_gross         NUMERIC NOT NULL,
    PRIMARY KEY (order_id, line_id),
    UNIQUE (order_id, position)
);

CREATE TABLE ordering.order_line_artworks (
    order_id       TEXT NOT NULL,
    line_id        TEXT NOT NULL,
    component_key  TEXT NOT NULL,
    artwork_id     TEXT NOT NULL,
    PRIMARY KEY (order_id, line_id, component_key),
    FOREIGN KEY (order_id, line_id) REFERENCES ordering.order_lines (order_id, line_id) ON DELETE CASCADE
);
CREATE INDEX order_line_artworks_artwork_idx ON ordering.order_line_artworks (artwork_id);

-- Immutable status timeline (Accepted, OnHold, InProduction, …) — insert-only.
CREATE TABLE ordering.order_status_events (
    order_id      TEXT        NOT NULL REFERENCES ordering.orders (id) ON DELETE CASCADE,
    seq           INT         NOT NULL,
    from_status   TEXT,
    from_reason   TEXT,
    to_status     TEXT        NOT NULL,
    to_reason     TEXT,
    actor_kind    TEXT        NOT NULL CHECK (actor_kind IN ('System', 'Anonymous', 'Guest', 'Customer', 'Employee')),
    actor_ref     TEXT,
    actor_name    TEXT,
    note          TEXT,
    occurred_at   TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (order_id, seq),
    CONSTRAINT order_status_events_actor_ck CHECK (
        CASE actor_kind
            WHEN 'Anonymous' THEN actor_ref IS NULL AND actor_name IS NULL
            WHEN 'System'    THEN actor_ref IS NOT NULL AND actor_name IS NULL
            WHEN 'Guest'     THEN actor_ref IS NOT NULL
            ELSE actor_ref IS NOT NULL AND actor_name IS NOT NULL
        END
    )
);
CREATE INDEX order_status_events_occurred_idx ON ordering.order_status_events (occurred_at DESC);

CREATE TABLE ordering.order_internal_notes (
    order_id     TEXT        NOT NULL REFERENCES ordering.orders (id) ON DELETE CASCADE,
    position     INT         NOT NULL,
    author_id    TEXT        NOT NULL,
    author_name  TEXT,
    text         TEXT        NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (order_id, position)
);

-- ── Store delivery & payment settings ───────────────────────────────────────

CREATE TABLE ordering.pickup_locations (
    id             TEXT        PRIMARY KEY,
    position       BIGINT      GENERATED ALWAYS AS IDENTITY,
    name           JSONB       NOT NULL,
    address        JSONB       NOT NULL,
    opening_hours  JSONB,
    is_active      BOOLEAN     NOT NULL,
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE ordering.courier_options (
    currency                     TEXT        NOT NULL,
    id                           TEXT        NOT NULL,
    position                     BIGINT      GENERATED ALWAYS AS IDENTITY,
    name                         JSONB       NOT NULL,
    estimated_delivery           JSONB       NOT NULL,
    fee_net                      NUMERIC     NOT NULL,
    tax_rate                     NUMERIC     NOT NULL,
    free_shipping_threshold_net  NUMERIC,
    max_weight_grams             NUMERIC,
    is_active                    BOOLEAN     NOT NULL,
    updated_at                   TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (currency, id)
);

CREATE TABLE ordering.bank_accounts (
    currency        TEXT        PRIMARY KEY,
    iban            TEXT        NOT NULL,
    bic             TEXT,
    account_holder  TEXT        NOT NULL,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TRIGGER ordering_orders_audit
    AFTER INSERT OR UPDATE OR DELETE ON ordering.orders
    FOR EACH ROW EXECUTE FUNCTION platform.record_audit();

CREATE TRIGGER ordering_pickup_locations_audit
    AFTER INSERT OR UPDATE OR DELETE ON ordering.pickup_locations
    FOR EACH ROW EXECUTE FUNCTION platform.record_audit();

CREATE TRIGGER ordering_courier_options_audit
    AFTER INSERT OR UPDATE OR DELETE ON ordering.courier_options
    FOR EACH ROW EXECUTE FUNCTION platform.record_audit();

CREATE TRIGGER ordering_bank_accounts_audit
    AFTER INSERT OR UPDATE OR DELETE ON ordering.bank_accounts
    FOR EACH ROW EXECUTE FUNCTION platform.record_audit();
