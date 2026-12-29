CREATE TABLE passenger_accounts (
    id UUID PRIMARY KEY,
    email VARCHAR(254) NOT NULL UNIQUE,
    display_name VARCHAR(80) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- A train's first-stop departure date identifies one daily service.
CREATE TABLE train_service_instances (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    train_number VARCHAR(8) NOT NULL REFERENCES trains(number),
    service_date DATE NOT NULL,
    seat_capacity INT NOT NULL CHECK (seat_capacity > 0),
    UNIQUE (train_number, service_date)
);

CREATE TABLE bookings (
    pnr VARCHAR(16) PRIMARY KEY,
    account_id UUID NOT NULL REFERENCES passenger_accounts(id),
    service_id BIGINT NOT NULL REFERENCES train_service_instances(id),
    request_id UUID NOT NULL,
    from_code VARCHAR(8) NOT NULL REFERENCES stations(code),
    to_code VARCHAR(8) NOT NULL REFERENCES stations(code),
    from_order INT NOT NULL CHECK (from_order > 0),
    to_order INT NOT NULL CHECK (to_order > from_order),
    departure_time TIMESTAMP NOT NULL,
    arrival_time TIMESTAMP NOT NULL CHECK (arrival_time > departure_time),
    quantity INT NOT NULL CHECK (quantity BETWEEN 1 AND 6),
    allow_waitlist BOOLEAN NOT NULL,
    status VARCHAR(12) NOT NULL CHECK (status IN ('CONFIRMED','WAITLISTED','CANCELLED')),
    seat_numbers INT[] NOT NULL DEFAULT '{}',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (account_id, request_id),
    UNIQUE (service_id, pnr),
    CHECK (from_code <> to_code),
    CHECK ((status = 'CONFIRMED' AND cardinality(seat_numbers) = quantity)
           OR (status = 'WAITLISTED' AND cardinality(seat_numbers) = 0)
           OR (status = 'CANCELLED' AND cardinality(seat_numbers) IN (0, quantity)))
);

-- A seat is occupied on each leg separately, allowing non-overlapping journeys.
-- This uniqueness constraint is the database's final overselling guard.
CREATE TABLE seat_reservations (
    service_id BIGINT NOT NULL,
    seat_number INT NOT NULL CHECK (seat_number > 0),
    leg_order INT NOT NULL CHECK (leg_order > 0),
    pnr VARCHAR(16) NOT NULL,
    PRIMARY KEY (service_id, seat_number, leg_order),
    FOREIGN KEY (service_id, pnr) REFERENCES bookings(service_id, pnr)
);
CREATE INDEX idx_seat_reservation_pnr ON seat_reservations(pnr);
CREATE INDEX idx_booking_account_created ON bookings(account_id, created_at DESC);
CREATE INDEX idx_booking_waitlist ON bookings(service_id, created_at, pnr) WHERE status = 'WAITLISTED';
