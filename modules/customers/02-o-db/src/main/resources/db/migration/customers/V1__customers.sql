-- Customers bounded context: customer accounts (B2C + B2B organizations), fully relational.
-- Child collections (shipping addresses, additional contacts, notes, audit log) live in their own
-- tables keyed by (customer_id, position) so they can be queried, constrained and reported on.

CREATE TABLE customers.customers (
    id                      TEXT        PRIMARY KEY,
    segment                 TEXT        NOT NULL CHECK (segment IN ('Individual', 'Business', 'Agency')),
    status                  TEXT        NOT NULL CHECK (status IN ('PendingApproval', 'Active', 'Suspended', 'Deactivated')),
    tier                    TEXT        NOT NULL CHECK (tier IN ('Standard', 'Silver', 'Gold', 'Platinum')),
    -- Primary contact person
    email                   TEXT        NOT NULL,
    first_name              TEXT        NOT NULL,
    last_name               TEXT        NOT NULL,
    phone                   TEXT,
    role_title              TEXT,
    -- Company profile (all NULL for individuals)
    company_legal_name      TEXT,
    company_reg_no          TEXT,
    company_vat_id          TEXT,
    company_contact_person  TEXT,
    -- Billing address
    billing_street          TEXT        NOT NULL,
    billing_city            TEXT        NOT NULL,
    billing_postal_code     TEXT        NOT NULL,
    billing_country_code    TEXT        NOT NULL,
    -- Payment terms: PrepaidOnly, or NetInvoice with due days and a credit limit
    payment_terms           TEXT        NOT NULL CHECK (payment_terms IN ('PrepaidOnly', 'NetInvoice')),
    credit_due_days         INT,
    credit_limit            NUMERIC,
    credit_currency         TEXT,
    tags                    TEXT[]      NOT NULL DEFAULT '{}',
    default_shipping_index  INT,
    created_at              TIMESTAMPTZ NOT NULL,
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT customers_company_ck CHECK (
        (company_legal_name IS NULL) = (company_reg_no IS NULL)
        AND (company_legal_name IS NULL) = (company_contact_person IS NULL)
        AND (company_vat_id IS NULL OR company_legal_name IS NOT NULL)
    ),
    CONSTRAINT customers_credit_ck CHECK (
        (payment_terms = 'NetInvoice') = (credit_due_days IS NOT NULL)
        AND (credit_due_days IS NULL) = (credit_limit IS NULL)
        AND (credit_due_days IS NULL) = (credit_currency IS NULL)
    )
);
CREATE UNIQUE INDEX customers_email_uidx ON customers.customers (email);
-- IČO / DIČ lookups are whitespace- (and for DIČ case-) insensitive.
CREATE INDEX customers_reg_no_idx ON customers.customers (regexp_replace(company_reg_no, '\s+', '', 'g'));
CREATE INDEX customers_vat_id_idx ON customers.customers (upper(regexp_replace(company_vat_id, '\s+', '', 'g')));
CREATE INDEX customers_status_idx ON customers.customers (status);

CREATE TABLE customers.shipping_addresses (
    customer_id   TEXT NOT NULL REFERENCES customers.customers (id) ON DELETE CASCADE,
    position      INT  NOT NULL,
    street        TEXT NOT NULL,
    city          TEXT NOT NULL,
    postal_code   TEXT NOT NULL,
    country_code  TEXT NOT NULL,
    PRIMARY KEY (customer_id, position)
);

CREATE TABLE customers.additional_contacts (
    customer_id  TEXT NOT NULL REFERENCES customers.customers (id) ON DELETE CASCADE,
    position     INT  NOT NULL,
    first_name   TEXT NOT NULL,
    last_name    TEXT NOT NULL,
    email        TEXT NOT NULL,
    phone        TEXT,
    role_title   TEXT,
    PRIMARY KEY (customer_id, position)
);

CREATE TABLE customers.account_notes (
    customer_id  TEXT        NOT NULL REFERENCES customers.customers (id) ON DELETE CASCADE,
    position     INT         NOT NULL,
    text         TEXT        NOT NULL,
    author_id    TEXT,
    created_at   TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (customer_id, position)
);

-- Append-only account audit trail.
CREATE TABLE customers.audit_log (
    customer_id  TEXT        NOT NULL REFERENCES customers.customers (id) ON DELETE CASCADE,
    seq          INT         NOT NULL,
    action       TEXT        NOT NULL,
    summary      TEXT        NOT NULL,
    actor_kind   TEXT        NOT NULL CHECK (actor_kind IN ('System', 'Anonymous', 'Guest', 'Customer', 'Employee')),
    actor_ref    TEXT,
    actor_name   TEXT,
    occurred_at  TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (customer_id, seq),
    CONSTRAINT audit_log_actor_ck CHECK (
        CASE actor_kind
            WHEN 'Anonymous' THEN actor_ref IS NULL AND actor_name IS NULL
            WHEN 'System'    THEN actor_ref IS NOT NULL AND actor_name IS NULL
            WHEN 'Guest'     THEN actor_ref IS NOT NULL
            ELSE actor_ref IS NOT NULL AND actor_name IS NOT NULL
        END
    )
);
CREATE INDEX audit_log_occurred_idx ON customers.audit_log (occurred_at DESC);

CREATE TRIGGER customers_customers_audit
    AFTER INSERT OR UPDATE OR DELETE ON customers.customers
    FOR EACH ROW EXECUTE FUNCTION platform.record_audit();
