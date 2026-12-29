package dev.swarail.messaging;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class OutboxStore {
    public record Claim(BookingEvent event, UUID token, int attempts) {}
    private final JdbcTemplate jdbc;

    public OutboxStore(JdbcTemplate jdbc) { this.jdbc=jdbc; }

    // Must share the caller's booking transaction; a rollback also removes the event.
    @Transactional(propagation=Propagation.MANDATORY)
    public void enqueue(UUID account,String pnr,BookingEvent.Type type) {
        jdbc.update("INSERT INTO booking_outbox(event_id,account_id,pnr,event_type) VALUES (?,?,?,?)",
            UUID.randomUUID(),account,pnr,type.name());
    }

    // A single SQL statement takes a short lock and leases one eligible row across publishers.
    // Kafka I/O happens after this statement commits, not while holding booking locks.
    public Optional<Claim> claim() {
        UUID token=UUID.randomUUID();
        return jdbc.query("""
            WITH candidate AS (
                SELECT event_id FROM booking_outbox
                WHERE published_at IS NULL AND next_attempt_at<=clock_timestamp()
                    AND (lease_until IS NULL OR lease_until<clock_timestamp())
                ORDER BY next_attempt_at,created_at,event_id
                FOR UPDATE SKIP LOCKED LIMIT 1
            )
            UPDATE booking_outbox o SET claim_token=?,lease_until=clock_timestamp()+INTERVAL '30 seconds',
                attempts=attempts+1
            FROM candidate WHERE o.event_id=candidate.event_id
            RETURNING o.*
            """,(rs,n) -> new Claim(new BookingEvent(rs.getObject("event_id",UUID.class),
                rs.getObject("account_id",UUID.class),rs.getString("pnr"),
                BookingEvent.Type.valueOf(rs.getString("event_type")),
                rs.getObject("created_at",OffsetDateTime.class).toInstant()),token,rs.getInt("attempts")),
            token).stream().findFirst();
    }

    public void published(Claim claim) {
        jdbc.update("""
            UPDATE booking_outbox SET published_at=clock_timestamp(),claim_token=NULL,lease_until=NULL,last_error=NULL
            WHERE event_id=? AND claim_token=?
            """,claim.event().eventId(),claim.token());
    }
    public void retry(Claim claim,Exception error) {
        long delay=Math.min(60,1L<<Math.min(6,claim.attempts()));
        jdbc.update("""
            UPDATE booking_outbox SET next_attempt_at=clock_timestamp()+(?*INTERVAL '1 second'),
                claim_token=NULL,lease_until=NULL,last_error=?
            WHERE event_id=? AND claim_token=?
            """,delay,error.getClass().getSimpleName(),claim.event().eventId(),claim.token());
    }
}
