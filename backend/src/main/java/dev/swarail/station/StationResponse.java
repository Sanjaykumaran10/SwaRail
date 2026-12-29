package dev.swarail.station;

public record StationResponse(String code, String name, String city) {
    public static StationResponse from(Station station) {
        return new StationResponse(station.getCode(), station.getName(), station.getCity());
    }
}
