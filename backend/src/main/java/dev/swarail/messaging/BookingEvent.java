package dev.swarail.messaging;

import java.time.Instant;
import java.util.UUID;

public record BookingEvent(UUID eventId, UUID accountId, String pnr, Type type, Instant occurredAt) {
    public enum Type { BOOKING_CONFIRMED, BOOKING_WAITLISTED, BOOKING_CANCELLED, WAITLIST_PROMOTED }
}
