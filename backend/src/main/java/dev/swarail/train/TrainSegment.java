package dev.swarail.train;

public record TrainSegment(String number, String name, String type, int seatCapacity,
    String fromCode, String fromName, String toCode, String toName,
    Integer departureMinute, Integer arrivalMinute) {}
