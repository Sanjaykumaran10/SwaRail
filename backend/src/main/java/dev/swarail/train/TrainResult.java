package dev.swarail.train;

import java.time.LocalDate;
import java.time.LocalDateTime;

public record TrainResult(String number, String name, String type,
    String fromCode, String fromName, String toCode, String toName,
    LocalDateTime departure, LocalDateTime arrival, LocalDate serviceDate,
    int durationMinutes, int seatCapacity) {}
