package dev.swarail.train;

import dev.swarail.station.StationRepository;
import java.time.*;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class TrainSearchServiceTest {
    private final RouteStopRepository routes = mock(RouteStopRepository.class);
    private final StationRepository stations = mock(StationRepository.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-28T20:00:00Z"), ZoneId.of("Asia/Kolkata"));
    private final TrainSearchService service = new TrainSearchService(routes, stations, clock, new TrainSearchCache(null,null,new io.micrometer.core.instrument.simple.SimpleMeterRegistry(),false,Duration.ofMinutes(5)));
    private final LocalDate date = LocalDate.of(2026,12,29);

    @BeforeEach void setup() {
        when(stations.existsById("SMVB")).thenReturn(true);
        when(stations.existsById("TUP")).thenReturn(true);
    }

    @Test void crossesMidnightAndPreservesJourneyDate() {
        var segment = new TrainSegment("SR105", "Cauvery Night", "Overnight", 432,
            "SMVB", "Bengaluru", "TUP", "Tiruppur", 1320, 1680);
        when(routes.findSegments("SMVB","TUP")).thenReturn(List.of(segment));
        var result = service.search(" smvb ","tup",date).getFirst();
        assertThat(result.departure()).isEqualTo(date.atTime(22,0));
        assertThat(result.arrival()).isEqualTo(date.plusDays(1).atTime(4,0));
        assertThat(result.durationMinutes()).isEqualTo(360);
        assertThat(result.seatCapacity()).isEqualTo(432);
    }

    @Test void intermediateDayTwoOriginUsesPreviousServiceDate() {
        var segment = new TrainSegment("SR105","Cauvery Night","Overnight",432,
            "JTJ","Jolarpettai","TUP","Tiruppur",1463,1680);
        var result = TrainSearchService.toResult(segment,date);
        assertThat(result.serviceDate()).isEqualTo(date.minusDays(1));
        assertThat(result.departure()).isEqualTo(date.atTime(0,23));
        assertThat(result.arrival()).isEqualTo(date.atTime(4,0));
        assertThat(result.durationMinutes()).isEqualTo(217);
    }

    @Test void rejectsSameStation() {
        assertThatThrownBy(() -> service.search("SMVB","SMVB",date))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("different");
        verifyNoInteractions(routes);
    }

    @Test void rejectsPastAndOutOfRangeDates() {
        assertThatThrownBy(() -> service.search("SMVB","TUP",date.minusDays(1)))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("90 days");
        assertThatThrownBy(() -> service.search("SMVB","TUP",date.plusDays(91)))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("90 days");
    }

    @Test void rejectsUnknownStation() {
        assertThatThrownBy(() -> service.search("SMVB","BAD",date))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Unknown");
    }

    @Test void noMatchingTrainsReturnsEmptyList() {
        when(routes.findSegments("SMVB","TUP")).thenReturn(List.of());
        assertThat(service.search("SMVB","TUP",date)).isEmpty();
    }
}
