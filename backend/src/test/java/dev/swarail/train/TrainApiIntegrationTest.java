package dev.swarail.train;

import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class TrainApiIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>("postgres:17-alpine");

    @DynamicPropertySource static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
    }

    @Autowired MockMvc mvc;

    @Test void findsThreeDirectServicesIncludingOvernight() throws Exception {
        String date = LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(1).toString();
        mvc.perform(get("/api/trains/search").param("from","SMVB").param("to","TUP").param("date",date))
            .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(3))
            .andExpect(jsonPath("$[0].number").value("SR101"))
            .andExpect(jsonPath("$[2].number").value("SR105"))
            .andExpect(jsonPath("$[2].durationMinutes").value(360));
    }

    @Test void providesStationsAndTimetable() throws Exception {
        mvc.perform(get("/api/stations")).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(12));
        mvc.perform(get("/api/trains/SR101/stops")).andExpect(status().isOk())
            .andExpect(jsonPath("$[0].code").value("SMVB")).andExpect(jsonPath("$[7].code").value("CBE"));
    }

    @Test void rejectsInvalidSearchAndUnknownTrain() throws Exception {
        String date = LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(1).toString();
        mvc.perform(get("/api/trains/search").param("from","TUP").param("to","TUP").param("date",date))
            .andExpect(status().isBadRequest());
        mvc.perform(get("/api/trains/UNKNOWN/stops")).andExpect(status().isNotFound());
    }
}
