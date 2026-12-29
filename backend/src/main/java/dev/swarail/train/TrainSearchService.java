package dev.swarail.train;

import dev.swarail.station.StationRepository;
import java.time.*;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TrainSearchService {
    private final RouteStopRepository routes;
    private final StationRepository stations;
    private final Clock clock;
    private final TrainSearchCache cache;

    public TrainSearchService(RouteStopRepository routes, StationRepository stations, Clock clock, TrainSearchCache cache) {
        this.routes = routes;
        this.stations = stations;
        this.clock = clock;
        this.cache = cache;
    }

    public List<TrainResult> search(String from, String to, LocalDate date) {
        String origin = from.strip().toUpperCase(Locale.ROOT);
        String destination = to.strip().toUpperCase(Locale.ROOT);
        LocalDate today = LocalDate.now(clock);
        if (date.isBefore(today) || date.isAfter(today.plusDays(90))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a journey date within the next 90 days.");
        }
        if (origin.equals(destination)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose different origin and destination stations.");
        }
        return cache.get(origin,destination,() -> {
            if (!stations.existsById(origin) || !stations.existsById(destination)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown station code.");
            }
            return routes.findSegments(origin, destination);
        }).stream()
            .map(segment -> toResult(segment, date))
            .sorted(Comparator.comparing(TrainResult::departure).thenComparing(TrainResult::number))
            .toList();
    }

    // Date means departure date at the chosen origin, not the train's first station.
    static TrainResult toResult(TrainSegment segment, LocalDate journeyDate) {
        int departureMinutes = segment.departureMinute();
        LocalDate serviceDate = journeyDate.minusDays(departureMinutes / 1440);
        LocalDateTime start = serviceDate.atStartOfDay();
        return new TrainResult(segment.number(), segment.name(), segment.type(), segment.fromCode(),
            segment.fromName(), segment.toCode(), segment.toName(),
            start.plusMinutes(departureMinutes), start.plusMinutes(segment.arrivalMinute()), serviceDate,
            segment.arrivalMinute() - departureMinutes, segment.seatCapacity());
    }

    @Transactional(readOnly = true)
    public List<StopResponse> timetable(String number) {
        var stops = routes.findTimetable(number.strip().toUpperCase(Locale.ROOT));
        if (stops.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Train not found.");
        return stops;
    }
}
