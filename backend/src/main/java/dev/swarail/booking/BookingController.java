package dev.swarail.booking;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="swarail.api.enabled",havingValue="true",matchIfMissing=true)
@RestController
@RequestMapping("/api")
public class BookingController {
    private final BookingService bookings;
    public BookingController(BookingService bookings) { this.bookings = bookings; }

    @GetMapping("/availability")
    public BookingService.Availability availability(@RequestParam @NotBlank @Size(max=8) String trainNumber,
            @RequestParam @NotBlank @Size(max=8) String from, @RequestParam @NotBlank @Size(max=8) String to,
            @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate date) {
        return bookings.availability(trainNumber,from,to,date);
    }

    @PostMapping("/bookings")
    public BookingService.BookingView book(@AuthenticationPrincipal Jwt jwt,@Valid @RequestBody BookingService.BookingRequest request) {
        return bookings.book(account(jwt),request);
    }

    @GetMapping("/bookings")
    public List<BookingService.BookingView> list(@AuthenticationPrincipal Jwt jwt) { return bookings.list(account(jwt)); }

    @GetMapping("/bookings/{pnr}")
    public BookingService.BookingView get(@AuthenticationPrincipal Jwt jwt,@PathVariable @Size(max=16) String pnr) {
        return bookings.get(account(jwt),pnr);
    }

    @PostMapping("/bookings/{pnr}/cancel")
    public BookingService.BookingView cancel(@AuthenticationPrincipal Jwt jwt,@PathVariable @Size(max=16) String pnr) {
        return bookings.cancel(account(jwt),pnr);
    }

    private UUID account(Jwt jwt) { return UUID.fromString(jwt.getSubject()); }
}
