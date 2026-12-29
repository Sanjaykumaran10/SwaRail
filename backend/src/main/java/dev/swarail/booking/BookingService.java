package dev.swarail.booking;

import jakarta.validation.constraints.*;
import dev.swarail.messaging.BookingEvent;
import dev.swarail.messaging.OutboxStore;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class BookingService {
    public record BookingRequest(@NotBlank @Size(max=8) String trainNumber,
                                 @NotBlank @Size(max=8) String from,
                                 @NotBlank @Size(max=8) String to,
                                 @NotNull LocalDate date,
                                 @Min(1) @Max(6) int quantity,
                                 boolean allowWaitlist,
                                 @NotNull UUID requestId) {}
    public record Availability(String trainNumber, LocalDate serviceDate, int availableSeats, int capacity) {}
    public record BookingView(String pnr, String trainNumber, String trainName, String fromCode, String toCode,
                              LocalDateTime departure, LocalDateTime arrival, LocalDate serviceDate,
                              int quantity, String status, List<Integer> seatNumbers, boolean cancellable) {}

    private record Segment(String number, int capacity, String from, String to, int fromOrder, int toOrder,
                           LocalDate serviceDate, LocalDateTime departure, LocalDateTime arrival) {}
    private record ServiceRun(long id, int capacity) {}
    private record BookingRow(String pnr, UUID accountId, long serviceId, String trainNumber, String trainName,
                              String from, String to, int fromOrder, int toOrder,
                              LocalDateTime departure, LocalDateTime arrival, LocalDate serviceDate,
                              int quantity, boolean allowWaitlist, String status, List<Integer> seats) {}

    private static final String BOOKING_SELECT = """
        SELECT b.*, s.train_number, s.service_date, t.name AS train_name
        FROM bookings b JOIN train_service_instances s ON s.id=b.service_id
        JOIN trains t ON t.number=s.train_number
        """;
    private static final RowMapper<BookingRow> BOOKING_MAPPER = (rs, n) -> {
        Integer[] seats = (Integer[]) rs.getArray("seat_numbers").getArray();
        return new BookingRow(rs.getString("pnr"), rs.getObject("account_id",UUID.class), rs.getLong("service_id"), rs.getString("train_number"),
            rs.getString("train_name"), rs.getString("from_code"), rs.getString("to_code"),
            rs.getInt("from_order"), rs.getInt("to_order"),
            rs.getObject("departure_time", LocalDateTime.class), rs.getObject("arrival_time", LocalDateTime.class),
            rs.getObject("service_date",LocalDate.class), rs.getInt("quantity"), rs.getBoolean("allow_waitlist"),
            rs.getString("status"), List.of(seats));
    };

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final OutboxStore outbox;

    public BookingService(JdbcTemplate jdbc, Clock clock,OutboxStore outbox) { this.jdbc = jdbc; this.clock = clock; this.outbox=outbox; }

    @Transactional(readOnly = true)
    public Availability availability(String train, String from, String to, LocalDate date) {
        var segment = segment(train, from, to, date);
        var runs = jdbc.query("""
            SELECT id, seat_capacity FROM train_service_instances WHERE train_number=? AND service_date=?
            """, (rs,n) -> new ServiceRun(rs.getLong(1), rs.getInt(2)), segment.number(), segment.serviceDate());
        if (runs.isEmpty()) return new Availability(segment.number(),segment.serviceDate(),segment.capacity(),segment.capacity());
        var run = runs.getFirst();
        int available = freeSeats(run, segment.fromOrder(), segment.toOrder(), run.capacity()).size();
        return new Availability(segment.number(),segment.serviceDate(),available,run.capacity());
    }

    @Transactional
    public BookingView book(UUID account, BookingRequest request) {
        // Lock order is always account, then service. This also serializes duplicate request IDs
        // from the same account even when they refer to different runs.
        lockAccount(account);
        var previous = jdbc.query(BOOKING_SELECT + " WHERE b.account_id=? AND b.request_id=?",
            BOOKING_MAPPER, account, request.requestId());
        if (!previous.isEmpty()) {
            var old = previous.getFirst();
            if (!old.trainNumber().equals(code(request.trainNumber())) ||
                    !old.from().equals(code(request.from())) || !old.to().equals(code(request.to())) ||
                    !old.departure().toLocalDate().equals(request.date()) || old.quantity()!=request.quantity() ||
                    old.allowWaitlist()!=request.allowWaitlist())
                throw new ResponseStatusException(HttpStatus.CONFLICT, "This request ID already belongs to a different booking.");
            return view(old);
        }
        var segment = segment(request.trainNumber(), request.from(), request.to(), request.date());
        if (request.quantity() < 1 || request.quantity() > 6)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose between one and six seats.");
        jdbc.update("""
            INSERT INTO train_service_instances(train_number,service_date,seat_capacity)
            VALUES (?,?,?) ON CONFLICT(train_number,service_date) DO NOTHING
            """, segment.number(), segment.serviceDate(), segment.capacity());
        var run = jdbc.queryForObject("""
            SELECT id, seat_capacity FROM train_service_instances
            WHERE train_number=? AND service_date=? FOR UPDATE
            """, (rs,n) -> new ServiceRun(rs.getLong(1),rs.getInt(2)), segment.number(),segment.serviceDate());
        // Re-check departure after waiting for the lock.
        checkFuture(segment.departure());
        var seats = freeSeats(run, segment.fromOrder(), segment.toOrder(), request.quantity());
        boolean confirmed = seats.size() == request.quantity();
        if (!confirmed && !request.allowWaitlist())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Not enough seats for this journey. You can choose to join the waitlist.");
        if (!confirmed) seats = List.of();
        String pnr = UUID.randomUUID().toString().replace("-", "").substring(0,16).toUpperCase(Locale.ROOT);
        jdbc.update("""
            INSERT INTO bookings(pnr,account_id,service_id,request_id,from_code,to_code,from_order,to_order,
                departure_time,arrival_time,quantity,allow_waitlist,status,seat_numbers)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,CAST(? AS int[]))
            """, pnr,account,run.id(),request.requestId(),segment.from(),segment.to(),segment.fromOrder(),segment.toOrder(),
                segment.departure(),segment.arrival(),request.quantity(),request.allowWaitlist(),
                confirmed ? "CONFIRMED" : "WAITLISTED",arrayLiteral(seats));
        if (confirmed) occupy(run.id(),pnr,segment.fromOrder(),segment.toOrder(),seats);
        outbox.enqueue(account,pnr,confirmed ? BookingEvent.Type.BOOKING_CONFIRMED : BookingEvent.Type.BOOKING_WAITLISTED);
        return view(ownedBooking(account,pnr));
    }

    @Transactional(readOnly = true)
    public List<BookingView> list(UUID account) {
        return jdbc.query(BOOKING_SELECT + " WHERE b.account_id=? ORDER BY b.created_at DESC,b.pnr LIMIT 100",
            BOOKING_MAPPER,account).stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public BookingView get(UUID account, String pnr) { return view(ownedBooking(account,code(pnr))); }

    @Transactional
    public BookingView cancel(UUID account, String pnr) {
        lockAccount(account);
        var current = ownedBooking(account,code(pnr));
        var run = jdbc.queryForObject("SELECT id,seat_capacity FROM train_service_instances WHERE id=? FOR UPDATE",
            (rs,n) -> new ServiceRun(rs.getLong(1),rs.getInt(2)),current.serviceId());
        // Promotion or another action might have changed the booking before we obtained the run lock.
        current = ownedBooking(account,current.pnr());
        if (current.status().equals("CANCELLED")) return view(current);
        checkFuture(current.departure());
        jdbc.update("UPDATE bookings SET status='CANCELLED',updated_at=CURRENT_TIMESTAMP WHERE pnr=?",current.pnr());
        outbox.enqueue(account,current.pnr(),BookingEvent.Type.BOOKING_CANCELLED);
        if (current.status().equals("CONFIRMED")) {
            jdbc.update("DELETE FROM seat_reservations WHERE pnr=?",current.pnr());
            promoteWaitlist(run);
        }
        return view(ownedBooking(account,current.pnr()));
    }

    // Oldest eligible request first. Requests that do not fit are not partially fulfilled.
    private void promoteWaitlist(ServiceRun run) {
        var queue = jdbc.query(BOOKING_SELECT + """
            WHERE b.service_id=? AND b.status='WAITLISTED' AND b.departure_time>?
            ORDER BY b.created_at,b.pnr
            """,BOOKING_MAPPER,run.id(),LocalDateTime.now(clock));
        for (var candidate : queue) {
            var seats = freeSeats(run,candidate.fromOrder(),candidate.toOrder(),candidate.quantity());
            if (seats.size() != candidate.quantity()) continue;
            occupy(run.id(),candidate.pnr(),candidate.fromOrder(),candidate.toOrder(),seats);
            jdbc.update("""
                UPDATE bookings SET status='CONFIRMED',seat_numbers=CAST(? AS int[]),updated_at=CURRENT_TIMESTAMP
                WHERE pnr=?
                """,arrayLiteral(seats),candidate.pnr());
            outbox.enqueue(candidate.accountId(),candidate.pnr(),BookingEvent.Type.WAITLIST_PROMOTED);
        }
    }

    private List<Integer> freeSeats(ServiceRun run, int fromOrder, int toOrder, int limit) {
        return jdbc.queryForList("""
            SELECT seat FROM generate_series(1,?) AS seats(seat)
            WHERE NOT EXISTS (
                SELECT 1 FROM seat_reservations r
                WHERE r.service_id=? AND r.seat_number=seat AND r.leg_order>=? AND r.leg_order<?
            ) ORDER BY seat LIMIT ?
            """,Integer.class,run.capacity(),run.id(),fromOrder,toOrder,limit);
    }

    private void occupy(long runId,String pnr,int fromOrder,int toOrder,List<Integer> seats) {
        List<Object[]> rows=new ArrayList<>();
        for (int seat : seats)
            for (int leg=fromOrder;leg<toOrder;leg++) rows.add(new Object[]{runId,seat,leg,pnr});
        jdbc.batchUpdate("INSERT INTO seat_reservations(service_id,seat_number,leg_order,pnr) VALUES(?,?,?,?)",rows);
    }

    private BookingRow ownedBooking(UUID account, String pnr) {
        var rows = jdbc.query(BOOKING_SELECT + " WHERE b.account_id=? AND b.pnr=?",BOOKING_MAPPER,account,pnr);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Booking not found.");
        return rows.getFirst();
    }

    private void lockAccount(UUID account) {
        var found = jdbc.queryForList("SELECT id FROM passenger_accounts WHERE id=? FOR UPDATE",UUID.class,account);
        if (found.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Account no longer exists.");
    }

    private Segment segment(String train, String from, String to, LocalDate date) {
        String origin = code(from), destination = code(to), number = code(train);
        var today = LocalDate.now(clock);
        if (date == null || date.isBefore(today) || date.isAfter(today.plusDays(90)))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose a journey date within the next 90 days.");
        var matches = jdbc.query("""
            SELECT t.number,t.seat_capacity,a.stop_order AS from_order,b.stop_order AS to_order,
                   a.departure_minute,b.arrival_minute
            FROM trains t JOIN route_stops a ON a.train_number=t.number
            JOIN route_stops b ON b.train_number=t.number
            WHERE t.number=? AND a.station_code=? AND b.station_code=? AND a.stop_order<b.stop_order
            AND a.departure_minute IS NOT NULL AND b.arrival_minute>a.departure_minute
            """,(rs,n) -> {
                int departureMinute=rs.getInt("departure_minute"), arrivalMinute=rs.getInt("arrival_minute");
                LocalDate serviceDate=date.minusDays(departureMinute/1440);
                var midnight=serviceDate.atStartOfDay();
                return new Segment(number,rs.getInt("seat_capacity"),origin,destination,
                    rs.getInt("from_order"),rs.getInt("to_order"),serviceDate,
                    midnight.plusMinutes(departureMinute),midnight.plusMinutes(arrivalMinute));
            },number,origin,destination);
        if (matches.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"This train does not serve the requested journey.");
        var segment=matches.getFirst();
        checkFuture(segment.departure());
        return segment;
    }

    private void checkFuture(LocalDateTime departure) {
        if (!departure.isAfter(LocalDateTime.now(clock)))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"This journey has already departed.");
    }

    private BookingView view(BookingRow row) {
        return new BookingView(row.pnr(),row.trainNumber(),row.trainName(),row.from(),row.to(),
            row.departure(),row.arrival(),row.serviceDate(),row.quantity(),row.status(),row.seats(),
            !row.status().equals("CANCELLED") && row.departure().isAfter(LocalDateTime.now(clock)));
    }

    private static String code(String value) { return value.strip().toUpperCase(Locale.ROOT); }
    private static String arrayLiteral(List<Integer> seats) {
        return "{" + String.join(",",seats.stream().map(Object::toString).toList()) + "}";
    }
}
