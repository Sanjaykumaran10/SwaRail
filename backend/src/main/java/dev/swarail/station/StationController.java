package dev.swarail.station;

import java.util.List;
import org.springframework.web.bind.annotation.*;

@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="swarail.api.enabled",havingValue="true",matchIfMissing=true)
@RestController
@RequestMapping("/api/stations")
public class StationController {
    private final StationRepository stations;

    public StationController(StationRepository stations) { this.stations = stations; }

    @GetMapping
    public List<StationResponse> list() {
        return stations.findAllByOrderByCityAscNameAsc().stream().map(StationResponse::from).toList();
    }
}
