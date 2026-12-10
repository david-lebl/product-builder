-- Pricing bounded context: active pricelists, B2B customer agreements, promo codes, production cost sheets.

CREATE TABLE pricing.pricelists (
    currency    TEXT        PRIMARY KEY,
    id          TEXT        NOT NULL,
    version     TEXT        NOT NULL,
    doc         JSONB       NOT NULL,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE pricing.customer_agreements (
    target_kind TEXT        NOT NULL CHECK (target_kind IN ('SpecificCustomer', 'TierDefault')),
    target_ref  TEXT        NOT NULL,
    currency    TEXT        NOT NULL,
    position    BIGINT      GENERATED ALWAYS AS IDENTITY,
    doc         JSONB       NOT NULL,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (target_kind, target_ref, currency)
);

-- Promo codes are transactional records (redemption counter, validity window, eligibility), so they are
-- relational rather than a JSONB document. Small eligibility sets are TEXT[] (empty = unrestricted).
CREATE TABLE pricing.promo_codes (
    id                    TEXT        PRIMARY KEY,
    code                  TEXT        NOT NULL,
    is_active             BOOLEAN     NOT NULL,
    -- Benefit: PercentageOff (percent) | FixedAmountOff (amount + currency) | FreeDelivery
    benefit_kind          TEXT        NOT NULL CHECK (benefit_kind IN ('PercentageOff', 'FixedAmountOff', 'FreeDelivery')),
    benefit_percent       NUMERIC,
    benefit_amount        NUMERIC,
    benefit_currency      TEXT,
    -- Constraints
    valid_from            TIMESTAMPTZ,
    valid_until           TIMESTAMPTZ,
    max_uses              INT         CHECK (max_uses >= 0),
    current_uses          INT         NOT NULL CHECK (current_uses >= 0),
    minimum_order_net     NUMERIC,
    allowed_categories    TEXT[]      NOT NULL DEFAULT '{}',
    allowed_segments      TEXT[]      NOT NULL DEFAULT '{}',
    allowed_customer_ids  TEXT[]      NOT NULL DEFAULT '{}',
    created_at            TIMESTAMPTZ NOT NULL,
    updated_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT promo_codes_benefit_ck CHECK (
        (benefit_kind = 'PercentageOff') = (benefit_percent IS NOT NULL)
        AND (benefit_kind = 'FixedAmountOff') = (benefit_amount IS NOT NULL)
        AND (benefit_amount IS NULL) = (benefit_currency IS NULL)
    )
);
-- Codes are matched case-insensitively.
CREATE UNIQUE INDEX promo_codes_code_uidx ON pricing.promo_codes (upper(btrim(code)));

CREATE TABLE pricing.cost_sheets (
    currency    TEXT        PRIMARY KEY,
    doc         JSONB       NOT NULL,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TRIGGER pricing_pricelists_audit
    AFTER INSERT OR UPDATE OR DELETE ON pricing.pricelists
    FOR EACH ROW EXECUTE FUNCTION platform.record_audit();

CREATE TRIGGER pricing_customer_agreements_audit
    AFTER INSERT OR UPDATE OR DELETE ON pricing.customer_agreements
    FOR EACH ROW EXECUTE FUNCTION platform.record_audit();

CREATE TRIGGER pricing_promo_codes_audit
    AFTER INSERT OR UPDATE OR DELETE ON pricing.promo_codes
    FOR EACH ROW EXECUTE FUNCTION platform.record_audit();

CREATE TRIGGER pricing_cost_sheets_audit
    AFTER INSERT OR UPDATE OR DELETE ON pricing.cost_sheets
    FOR EACH ROW EXECUTE FUNCTION platform.record_audit();
