package dev.swarail;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class SwaRailApplication {
    public static void main(String[] args) {
        SpringApplication.run(SwaRailApplication.class, args);
    }

    @Bean
    Clock railClock() {
        return Clock.system(ZoneId.of("Asia/Kolkata"));
    }
}
