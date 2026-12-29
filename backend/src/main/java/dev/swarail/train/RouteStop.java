package dev.swarail.train;

import dev.swarail.station.Station;
import jakarta.persistence.*;

@Entity
@Table(name = "route_stops")
public class RouteStop {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "train_number", nullable = false)
    private Train train;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "station_code", nullable = false)
    private Station station;
    @Column(nullable = false)
    private int stopOrder;
    @Column
    private Integer arrivalMinute;
    @Column
    private Integer departureMinute;

    protected RouteStop() {}
}
