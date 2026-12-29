package dev.swarail.train;

public record StopResponse(int order, String code, String name, Integer arrivalMinute, Integer departureMinute) {}
