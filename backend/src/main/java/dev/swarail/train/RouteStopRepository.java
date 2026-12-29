package dev.swarail.train;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RouteStopRepository extends JpaRepository<RouteStop, Long> {
    @Query("""
        select new dev.swarail.train.TrainSegment(
            a.train.number, a.train.name, a.train.type, a.train.seatCapacity,
            a.station.code, a.station.name, b.station.code, b.station.name,
            a.departureMinute, b.arrivalMinute)
        from RouteStop a, RouteStop b
        where a.train.number = b.train.number
          and a.station.code = :fromCode and b.station.code = :toCode
          and a.stopOrder < b.stopOrder
          and a.departureMinute is not null and b.arrivalMinute is not null
        order by a.departureMinute, a.train.number
        """)
    List<TrainSegment> findSegments(@Param("fromCode") String from, @Param("toCode") String to);

    @Query("""
        select new dev.swarail.train.StopResponse(
            r.stopOrder, r.station.code, r.station.name, r.arrivalMinute, r.departureMinute)
        from RouteStop r where r.train.number = :number order by r.stopOrder
        """)
    List<StopResponse> findTimetable(@Param("number") String number);
}
