package dev.swarail.train;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="swarail.api.enabled",havingValue="true",matchIfMissing=true)
@RestController
@RequestMapping("/api/trains")
public class TrainController {
    private final TrainSearchService service;
    public TrainController(TrainSearchService service) { this.service = service; }

    @GetMapping("/search")
    public List<TrainResult> search(@RequestParam @NotBlank @Size(max=8) String from,
            @RequestParam @NotBlank @Size(max=8) String to,
            @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate date) {
        return service.search(from, to, date);
    }

    @GetMapping("/{number}/stops")
    public List<StopResponse> timetable(@PathVariable @NotBlank @Size(max=8) String number) {
        return service.timetable(number);
    }
}
