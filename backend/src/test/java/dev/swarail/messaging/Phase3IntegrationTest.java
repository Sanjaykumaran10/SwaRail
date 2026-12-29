package dev.swarail.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.swarail.booking.BookingService;
import dev.swarail.notification.NotificationService;
import dev.swarail.station.StationRepository;
import dev.swarail.train.*;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.*;

@Testcontainers(disabledWithoutDocker=true)
@SpringBootTest
class Phase3IntegrationTest {
    @Container static final PostgreSQLContainer<?> DB=new PostgreSQLContainer<>("postgres:17-alpine");
    @Container static final GenericContainer<?> REDIS=new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);
    @Container static final KafkaContainer KAFKA=new KafkaContainer("apache/kafka:3.9.1");

    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",DB::getJdbcUrl);
        r.add("spring.datasource.username",DB::getUsername);
        r.add("spring.datasource.password",DB::getPassword);
        r.add("spring.data.redis.host",REDIS::getHost);
        r.add("spring.data.redis.port",REDIS::getFirstMappedPort);
        r.add("spring.kafka.bootstrap-servers",KAFKA::getBootstrapServers);
        r.add("swarail.cache.enabled",()->true);
        r.add("swarail.messaging.enabled",()->true);
        r.add("swarail.messaging.poll-delay-ms",()->200);
    }

    @Autowired BookingService bookings;
    @Autowired NotificationService notifications;
    @Autowired JdbcTemplate jdbc;
    @Autowired Clock clock;
    @Autowired ObjectMapper json;
    @Autowired KafkaTemplate<String,String> kafka;
    @Autowired MeterRegistry metrics;
    @Autowired TrainSearchService cached;
    @Autowired RouteStopRepository routes;
    @Autowired StationRepository stations;
    @Autowired StringRedisTemplate redis;
    @Autowired org.springframework.transaction.support.TransactionTemplate tx;

    private UUID account() {
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO passenger_accounts(id,email,display_name,password_hash) VALUES(?,?,?,?)",
            id,id+"@example.test","Event fixture","test-only");
        return id;
    }
    private static void until(BooleanSupplier ready) throws InterruptedException {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(60);
        while (!ready.getAsBoolean()) {
            if (System.nanoTime()>end) fail("Expected asynchronous result did not arrive within 60 seconds");
            Thread.sleep(200);
        }
    }
    private double count(String name,String outcome) {
        var c=metrics.find(name).tag("outcome",outcome).counter();
        return c==null?0:c.count();
    }
    @Test void cachePreservesDateAndBenchmark() {
        var date=LocalDate.now(clock).plusDays(1);
        String key="swarail:route:v1:SMVB:TUP";
        redis.delete(key);
        var uncached=new TrainSearchService(routes,stations,clock,new TrainSearchCache(redis,json,metrics,false,Duration.ofMinutes(5)));
        double before=count("swarail.search.cache","hit");
        assertThat(cached.search("SMVB","TUP",date)).isEqualTo(uncached.search("SMVB","TUP",date)).isNotEmpty();
        assertThat(cached.search("SMVB","TUP",date.plusDays(1))).isEqualTo(uncached.search("SMVB","TUP",date.plusDays(1)));
        assertThat(count("swarail.search.cache","hit")).isGreaterThan(before);
        assertThat(redis.getExpire(key,TimeUnit.SECONDS)).isBetween(1L,300L);
        for (int i=0;i<20;i++) { uncached.search("SMVB","TUP",date); cached.search("SMVB","TUP",date); }
        long[] baseline=new long[100], warmed=new long[100];
        for (int i=0;i<100;i++) {
            long start=System.nanoTime(); uncached.search("SMVB","TUP",date); baseline[i]=System.nanoTime()-start;
            start=System.nanoTime(); cached.search("SMVB","TUP",date); warmed[i]=System.nanoTime()-start;
        }
        Arrays.sort(baseline);Arrays.sort(warmed);
        System.out.printf(Locale.ROOT,"SWARAIL_BENCHMARK service-level n=100 baseline_p50_ms=%.3f baseline_p95_ms=%.3f cached_p50_ms=%.3f cached_p95_ms=%.3f%n",
            baseline[49]/1e6,baseline[94]/1e6,warmed[49]/1e6,warmed[94]/1e6);
    }

    @Test void bookingEventsAreDurableAndDuplicateDeliveryIsSafe() throws Exception {
        jdbc.update("INSERT INTO trains(number,name,type,seat_capacity) VALUES('EVT01','Event Service','Test',1)");
        jdbc.update("""
            INSERT INTO route_stops(train_number,station_code,stop_order,arrival_minute,departure_minute)
            VALUES ('EVT01','SMVB',1,NULL,360),('EVT01','SA',2,600,605),('EVT01','TUP',3,800,NULL)
            """);
        UUID a=account(),b=account();
        var date=LocalDate.now(clock).plusDays(1);
        var firstRequest=new BookingService.BookingRequest("EVT01","SMVB","TUP",date,1,false,UUID.randomUUID());
        // A failed enclosing transaction must leave neither inventory nor an event.
        tx.executeWithoutResult(status -> {
            bookings.book(a,firstRequest);
            status.setRollbackOnly();
        });
        assertThat(bookings.list(a)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking_outbox WHERE account_id=?",Integer.class,a)).isZero();
        var first=bookings.book(a,firstRequest);
        assertThat(bookings.book(a,firstRequest).pnr()).isEqualTo(first.pnr());
        assertThatThrownBy(()->bookings.book(b,new BookingService.BookingRequest("EVT01","SMVB","TUP",date,1,false,UUID.randomUUID())))
            .isInstanceOf(ResponseStatusException.class);
        var waiting=bookings.book(b,new BookingService.BookingRequest("EVT01","SMVB","TUP",date,1,true,UUID.randomUUID()));
        bookings.cancel(a,first.pnr()); bookings.cancel(a,first.pnr());
        assertThat(bookings.get(b,waiting.pnr()).status()).isEqualTo("CONFIRMED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking_outbox WHERE account_id IN (?,?)",Integer.class,a,b)).isEqualTo(4);
        until(()->notifications.list(a).size()==2 && notifications.list(b).size()==2);
        until(()->jdbc.queryForObject("SELECT count(*) FROM booking_outbox WHERE account_id IN (?,?) AND published_at IS NOT NULL",Integer.class,a,b)==4);
        assertThat(notifications.list(a)).extracting(NotificationService.Notification::type)
            .containsExactlyInAnyOrder(BookingEvent.Type.BOOKING_CONFIRMED,BookingEvent.Type.BOOKING_CANCELLED);
        assertThat(notifications.list(b)).extracting(NotificationService.Notification::type)
            .containsExactlyInAnyOrder(BookingEvent.Type.BOOKING_WAITLISTED,BookingEvent.Type.WAITLIST_PROMOTED);
        var original=notifications.list(a).getFirst();
        double previous=count("swarail.notification.consume","duplicate_or_unknown");
        var duplicate=new BookingEvent(original.eventId(),a,original.pnr(),original.type(),original.occurredAt());
        kafka.send(MessagingConfig.TOPIC,original.pnr(),json.writeValueAsString(duplicate)).get(15,TimeUnit.SECONDS);
        until(()->count("swarail.notification.consume","duplicate_or_unknown")>previous);
        assertThat(notifications.list(a)).hasSize(2);
        assertThatThrownBy(()->notifications.markRead(b,original.eventId())).isInstanceOf(ResponseStatusException.class);
        assertThat(notifications.markRead(a,original.eventId()).read()).isTrue();
        assertThat(notifications.markRead(a,original.eventId()).read()).isTrue();
    }
}
