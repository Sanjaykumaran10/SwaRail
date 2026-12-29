package dev.swarail.train;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
public class TrainSearchCache {
    private static final Logger log = LoggerFactory.getLogger(TrainSearchCache.class);
    private static final TypeReference<List<TrainSegment>> TYPE = new TypeReference<>() {};
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final MeterRegistry metrics;
    private final boolean enabled;
    private final Duration ttl;

    public TrainSearchCache(StringRedisTemplate redis, ObjectMapper json, MeterRegistry metrics,
            @Value("${swarail.cache.enabled:false}") boolean enabled,
            @Value("${swarail.cache.ttl:PT5M}") Duration ttl) {
        this.redis=redis; this.json=json; this.metrics=metrics; this.enabled=enabled; this.ttl=ttl;
    }

    public List<TrainSegment> get(String from,String to,Supplier<List<TrainSegment>> database) {
        if (!enabled) { metric("disabled"); return database.get(); }
        String key="swarail:route:v1:"+from+":"+to;
        boolean writable=true;
        try {
            String raw=redis.opsForValue().get(key);
            if (raw!=null) {
                List<TrainSegment> result=json.readValue(raw,TYPE);
                if (result!=null) { metric("hit"); return result; }
            }
            metric("miss");
        } catch (DataAccessException | JsonProcessingException ex) {
            metric("fallback"); writable=false;
            // A cache failure must not stop train search or touch reservations.
            log.debug("Route cache read unavailable: {}",ex.getClass().getSimpleName());
        }
        // Deliberately outside catch: never swallow database or validation failures.
        var result=database.get();
        if (writable) {
            try { redis.opsForValue().set(key,json.writeValueAsString(result),ttl); }
            catch (DataAccessException | JsonProcessingException ex) {
                metric("write_failure");
                log.debug("Route cache write unavailable: {}",ex.getClass().getSimpleName());
            }
        }
        return result;
    }

    private void metric(String outcome) { metrics.counter("swarail.search.cache","outcome",outcome).increment(); }
}
