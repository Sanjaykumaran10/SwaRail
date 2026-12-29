package dev.swarail.notification;

import dev.swarail.messaging.BookingEvent;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class NotificationService {
    public record Notification(UUID eventId,String pnr,BookingEvent.Type type,String message,Instant occurredAt,boolean read) {}
    private final JdbcTemplate jdbc;
    private static final RowMapper<Notification> MAPPER=(rs,n) -> {
        var type=BookingEvent.Type.valueOf(rs.getString("event_type"));
        return new Notification(rs.getObject("event_id",UUID.class),rs.getString("pnr"),type,message(type),
            rs.getObject("occurred_at",OffsetDateTime.class).toInstant(),rs.getObject("read_at")!=null);
    };

    public NotificationService(JdbcTemplate jdbc) { this.jdbc=jdbc; }

    @Transactional
    public boolean persist(BookingEvent event) {
        // The booking must belong to the event's account. An already-processed ID is a successful no-op.
        int count=jdbc.update("""
            INSERT INTO booking_notifications(event_id,account_id,pnr,event_type,occurred_at)
            SELECT ?,account_id,pnr,?,? FROM bookings WHERE pnr=? AND account_id=?
            ON CONFLICT(event_id) DO NOTHING
            """,event.eventId(),event.type().name(),event.occurredAt().atOffset(ZoneOffset.UTC),event.pnr(),event.accountId());
        return count==1;
    }

    @Transactional(readOnly=true)
    public List<Notification> list(UUID account) {
        return jdbc.query("""
            SELECT * FROM booking_notifications WHERE account_id=? ORDER BY occurred_at DESC,event_id LIMIT 100
            """,MAPPER,account);
    }

    @Transactional
    public Notification markRead(UUID account,UUID eventId) {
        var count=jdbc.update("""
            UPDATE booking_notifications SET read_at=COALESCE(read_at,clock_timestamp())
            WHERE event_id=? AND account_id=?
            """,eventId,account);
        if (count==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Notification not found.");
        return jdbc.queryForObject("SELECT * FROM booking_notifications WHERE event_id=? AND account_id=?",MAPPER,eventId,account);
    }

    private static String message(BookingEvent.Type type) {
        return switch(type) {
            case BOOKING_CONFIRMED -> "Your seat reservation is confirmed.";
            case BOOKING_WAITLISTED -> "Your reservation has joined the waitlist.";
            case BOOKING_CANCELLED -> "Your reservation has been cancelled.";
            case WAITLIST_PROMOTED -> "Seats became available. Your waitlisted reservation is confirmed.";
        };
    }
}
