package dev.swarail.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class OutboxPublisherTest {
    @Test void kafkaFailureSchedulesRetryInsteadOfMarkingPublished() {
        var outbox=mock(OutboxStore.class);
        @SuppressWarnings("unchecked") KafkaTemplate<String,String> kafka=mock(KafkaTemplate.class);
        var event=new BookingEvent(UUID.randomUUID(),UUID.randomUUID(),"1111111111111111",BookingEvent.Type.BOOKING_CONFIRMED,Instant.now());
        var claim=new OutboxStore.Claim(event,UUID.randomUUID(),1);
        var json=new ObjectMapper().findAndRegisterModules();
        var metrics=new SimpleMeterRegistry();
        when(outbox.claim()).thenReturn(Optional.of(claim),Optional.empty());
        when(kafka.send(eq(MessagingConfig.TOPIC),eq(event.pnr()),anyString())).thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker unavailable")));
        new OutboxPublisher(outbox,kafka,json,metrics).publish();
        verify(outbox).retry(eq(claim),any(Exception.class));
        verify(outbox,never()).published(any());
        assertThat(metrics.get("swarail.outbox.publish").tag("outcome","retry").counter().count()).isEqualTo(1);
    }
}
