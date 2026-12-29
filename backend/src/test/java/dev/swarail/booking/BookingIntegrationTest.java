package dev.swarail.booking;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Testcontainers(disabledWithoutDocker=true)
@SpringBootTest
@AutoConfigureMockMvc
class BookingIntegrationTest {
    @Container static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>("postgres:17-alpine");

    @DynamicPropertySource static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired BookingService service;
    @Autowired JdbcTemplate jdbc;
    @Autowired Clock clock;

    private LocalDate tomorrow() { return LocalDate.now(clock).plusDays(1); }

    private UUID account() {
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO passenger_accounts(id,email,display_name,password_hash) VALUES(?,?,?,?)",
            id,id+"@example.test","Concurrency fixture","test-only");
        return id;
    }
    private void train(String no,int capacity) {
        jdbc.update("INSERT INTO trains(number,name,type,seat_capacity) VALUES(?,?,?,?)",no,"Test Service", "Test",capacity);
        jdbc.update("""
            INSERT INTO route_stops(train_number,station_code,stop_order,arrival_minute,departure_minute)
            VALUES (?,'SMVB',1,NULL,360),(?,'SA',2,600,605),(?,'TUP',3,800,NULL)
            """,no,no,no);
    }
    private BookingService.BookingRequest request(String train,String from,String to,int quantity,boolean waitlist) {
        return new BookingService.BookingRequest(train,from,to,tomorrow(),quantity,waitlist,UUID.randomUUID());
    }
    private String auth(String email) throws Exception {
        String body=json.writeValueAsString(Map.of("name","Test Traveller","email",email,"password","TestPassphrase123!"));
        String response=mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.token").isNotEmpty()).andReturn().getResponse().getContentAsString();
        return json.readTree(response).get("token").asText();
    }

    @Test void registrationLoginOwnershipAndIdempotency() throws Exception {
        String email="traveller-"+UUID.randomUUID()+"@example.test";
        String token=auth(email);
        String other=auth("other-"+UUID.randomUUID()+"@example.test");
        mvc.perform(get("/api/bookings")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/bookings").header("Authorization","Bearer invalid")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("email",email,"password","incorrect"))))
            .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("email",email,"password","TestPassphrase123!"))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.token").isNotEmpty());
        String hash=jdbc.queryForObject("SELECT password_hash FROM passenger_accounts WHERE email=?",String.class,email);
        assertThat(hash).startsWith("$2").doesNotContain("TestPassphrase123!");
        train("AUTH01",4);
        var req=request("AUTH01","SMVB","TUP",2,false);
        String body=json.writeValueAsString(req);
        String result=mvc.perform(post("/api/bookings").header("Authorization","Bearer "+token)
            .contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CONFIRMED"))
            .andExpect(jsonPath("$.seatNumbers.length()").value(2)).andReturn().getResponse().getContentAsString();
        String pnr=json.readTree(result).get("pnr").asText();
        mvc.perform(post("/api/bookings").header("Authorization","Bearer "+token)
            .contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isOk()).andExpect(jsonPath("$.pnr").value(pnr));
        mvc.perform(get("/api/bookings").header("Authorization","Bearer "+token))
            .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
        mvc.perform(get("/api/bookings/"+pnr).header("Authorization","Bearer "+other))
            .andExpect(status().isNotFound());
        mvc.perform(post("/api/bookings/"+pnr+"/cancel").header("Authorization","Bearer "+other))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/availability").param("trainNumber","AUTH01").param("from","SMVB")
            .param("to","TUP").param("date",tomorrow().toString()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.availableSeats").value(2));
        mvc.perform(post("/api/bookings/"+pnr+"/cancel").header("Authorization","Bearer "+token))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        mvc.perform(post("/api/bookings/"+pnr+"/cancel").header("Authorization","Bearer "+token))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        assertThat(service.availability("AUTH01","SMVB","TUP",tomorrow()).availableSeats()).isEqualTo(4);
    }

    @Test void segmentSeatsCanBeReusedButNotOverlappedAndWaitlistPromotes() {
        train("SEG01",1);
        UUID a=account(),b=account(),c=account();
        var first=service.book(a,request("SEG01","SMVB","SA",1,false));
        var second=service.book(b,request("SEG01","SA","TUP",1,false));
        assertThat(first.seatNumbers()).containsExactly(1);
        assertThat(second.seatNumbers()).containsExactly(1);
        assertThatThrownBy(() -> service.book(c,request("SEG01","SMVB","TUP",1,false)))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Not enough seats");
        var waiting=service.book(c,request("SEG01","SMVB","TUP",1,true));
        assertThat(waiting.status()).isEqualTo("WAITLISTED");
        assertThat(waiting.seatNumbers()).isEmpty();
        service.cancel(a,first.pnr());
        assertThat(service.get(c,waiting.pnr()).status()).isEqualTo("WAITLISTED");
        service.cancel(b,second.pnr());
        assertThat(service.get(c,waiting.pnr()).status()).isEqualTo("CONFIRMED");
        assertThat(service.get(c,waiting.pnr()).seatNumbers()).containsExactly(1);
        assertThat(service.availability("SEG01","SMVB","TUP",tomorrow()).availableSeats()).isZero();
    }

    @Test void oneHundredContendingRequestsNeverOversell() throws Exception {
        train("RACE01",10);
        var accounts = new ArrayList<UUID>();
        for (int i=0;i<100;i++) accounts.add(account());
        var start = new CountDownLatch(1);
        try (var pool=Executors.newFixedThreadPool(24)) {
            var futures = new ArrayList<Future<BookingService.BookingView>>();
            for (UUID account : accounts) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return service.book(account,request("RACE01","SMVB","TUP",1,true));
                }));
            }
            start.countDown();
            var results=new ArrayList<BookingService.BookingView>();
            for (var future : futures) results.add(future.get(60,TimeUnit.SECONDS));
            assertThat(results).filteredOn(b -> b.status().equals("CONFIRMED")).hasSize(10);
            assertThat(results).filteredOn(b -> b.status().equals("WAITLISTED")).hasSize(90);
            assertThat(results.stream().filter(b -> b.status().equals("CONFIRMED"))
                .flatMap(b -> b.seatNumbers().stream()).distinct()).hasSize(10);
            assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM seat_reservations r JOIN train_service_instances s ON s.id=r.service_id
                WHERE s.train_number='RACE01'
                """,Integer.class)).isEqualTo(20);
            assertThat(service.availability("RACE01","SMVB","TUP",tomorrow()).availableSeats()).isZero();
        }
    }

    @Test void distinctRequestCannotReuseIdempotencyKeyAndDuplicateConcurrentRetryIsSafe() throws Exception {
        train("IDEMP01",4);
        UUID a=account();
        var req=request("IDEMP01","SMVB","TUP",2,false);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var f1=pool.submit(() -> service.book(a,req));
            var f2=pool.submit(() -> service.book(a,req));
            assertThat(f1.get(30,TimeUnit.SECONDS).pnr()).isEqualTo(f2.get(30,TimeUnit.SECONDS).pnr());
        }
        assertThat(service.list(a)).hasSize(1);
        assertThat(service.availability("IDEMP01","SMVB","TUP",tomorrow()).availableSeats()).isEqualTo(2);
        assertThatThrownBy(() -> service.book(a,new BookingService.BookingRequest("IDEMP01","SMVB","TUP",
            tomorrow(),1,false,req.requestId()))).isInstanceOf(ResponseStatusException.class).hasMessageContaining("request ID");
    }
}
