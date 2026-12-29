package dev.swarail.train;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class TrainSearchCacheTest {
    @Test void redisFailureUsesDatabaseAndDoesNotHideDatabaseErrors() {
        var redis=mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked") ValueOperations<String,String> ops=mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenThrow(new RedisConnectionFailureException("offline"));
        var metrics=new SimpleMeterRegistry();
        var cache=new TrainSearchCache(redis,new ObjectMapper(),metrics,true,Duration.ofMinutes(5));
        assertThat(cache.get("A","B",List::of)).isEmpty();
        assertThat(metrics.get("swarail.search.cache").tag("outcome","fallback").counter().count()).isEqualTo(1);
        assertThatThrownBy(()->cache.get("A","B",()->{throw new IllegalStateException("database unavailable");}))
            .isInstanceOf(IllegalStateException.class);
    }
}
