-- Transactional outbox: each booking state change and its event commit together.
CREATE TABLE booking_outbox (
    event_id UUID PRIMARY KEY,
    account_id UUID NOT NULL REFERENCES passenger_accounts(id),
    pnr VARCHAR(16) NOT NULL REFERENCES bookings(pnr),
    event_type VARCHAR(24) NOT NULL CHECK (event_type IN
       ('BOOKING_CONFIRMED','BOOKING_WAITLISTED','BOOKING_CANCELLED','WAITLIST_PROMOTED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    attempts INT NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    claim_token UUID,
    lease_until TIMESTAMPTZ,
    published_at TIMESTAMPTZ,
    last_error VARCHAR(120),
    CHECK ((claim_token IS NULL) = (lease_until IS NULL))
);
CREATE INDEX idx_outbox_pending ON booking_outbox(next_attempt_at,created_at) WHERE published_at IS NULL;

-- Event ID is the idempotency constraint for at-least-once delivery/replay.
CREATE TABLE booking_notifications (
    event_id UUID PRIMARY KEY,
    account_id UUID NOT NULL REFERENCES passenger_accounts(id),
    pnr VARCHAR(16) NOT NULL REFERENCES bookings(pnr),
    event_type VARCHAR(24) NOT NULL CHECK (event_type IN
       ('BOOKING_CONFIRMED','BOOKING_WAITLISTED','BOOKING_CANCELLED','WAITLIST_PROMOTED')),
    occurred_at TIMESTAMPTZ NOT NULL,
    read_at TIMESTAMPTZ
);
CREATE INDEX idx_notification_account_time ON booking_notifications(account_id,occurred_at DESC);
