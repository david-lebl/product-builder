-- Customer notification outbox & delivery log (`notifications` context).
-- One row per notification, with its channel-specific rendered payload frozen at enqueue time;
-- the dispatcher picks Pending rows whose next attempt is due.
CREATE TABLE notifications.notifications (
    id                  TEXT        PRIMARY KEY,
    kind                TEXT        NOT NULL CHECK (kind IN (
                            'OrderReceived', 'PaymentReceived', 'OrderAccepted', 'OrderOnHold', 'OrderResumed',
                            'ReadyForPickup', 'OrderDispatched', 'OrderCancelled', 'ArtworkChangesRequested',
                            'ArtworkRejected', 'LoginOtp')),
    channel             TEXT        NOT NULL CHECK (channel IN ('Email', 'Sms', 'WhatsApp')),
    recipient_address   TEXT        NOT NULL,
    recipient_name      TEXT        NOT NULL,
    recipient_language  TEXT        NOT NULL CHECK (recipient_language IN ('En', 'Cs')),
    order_id            TEXT,
    payload             JSONB       NOT NULL,
    status              TEXT        NOT NULL CHECK (status IN ('Pending', 'Sent', 'Failed')),
    attempts            INT         NOT NULL CHECK (attempts >= 0),
    last_error          TEXT,
    created_at          TIMESTAMPTZ NOT NULL,
    next_attempt_at     TIMESTAMPTZ,
    sent_at             TIMESTAMPTZ,
    CONSTRAINT notifications_pending_ck CHECK ((status = 'Pending') = (next_attempt_at IS NOT NULL)),
    CONSTRAINT notifications_sent_ck    CHECK ((status = 'Sent') = (sent_at IS NOT NULL))
);

CREATE INDEX notifications_due_idx     ON notifications.notifications (next_attempt_at) WHERE status = 'Pending';
CREATE INDEX notifications_order_idx   ON notifications.notifications (order_id, created_at DESC);
CREATE INDEX notifications_created_idx ON notifications.notifications (created_at DESC);
CREATE INDEX notifications_channel_idx ON notifications.notifications (channel, created_at DESC);
