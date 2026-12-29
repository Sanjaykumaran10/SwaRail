package dev.swarail.observability;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class OutboxMetrics implements MeterBinder {
    private final JdbcTemplate jdbc;
    public OutboxMetrics(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("swarail.outbox.pending",jdbc,db -> query(db,"SELECT count(*) FROM booking_outbox WHERE published_at IS NULL"))
            .description("Committed booking events awaiting publication").register(registry);
        Gauge.builder("swarail.outbox.oldest.age",jdbc,db -> query(db,"""
                SELECT COALESCE(EXTRACT(EPOCH FROM (clock_timestamp()-MIN(created_at))),0)
                FROM booking_outbox WHERE published_at IS NULL
                """))
            .baseUnit("seconds").description("Age of the oldest unpublished event").register(registry);
    }

    private static double query(JdbcTemplate db,String sql) {
        try {
            Number value=db.queryForObject(sql,Number.class);
            return value==null?Double.NaN:value.doubleValue();
        } catch (DataAccessException ex) {
            // An unavailable database must not falsely report an empty outbox.
            return Double.NaN;
        }
    }
}
