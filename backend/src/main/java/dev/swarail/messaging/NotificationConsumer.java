package dev.swarail.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.swarail.notification.NotificationService;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name="swarail.messaging.enabled",havingValue="true")
public class NotificationConsumer {
    private final ObjectMapper json;
    private final NotificationService notifications;
    private final MeterRegistry metrics;

    public NotificationConsumer(ObjectMapper json,NotificationService notifications,MeterRegistry metrics) {
        this.json=json;this.notifications=notifications;this.metrics=metrics;
    }

    @KafkaListener(topics=MessagingConfig.TOPIC)
    public void receive(String payload) {
        BookingEvent event;
        try { event=json.readValue(payload,BookingEvent.class); }
        catch (JsonProcessingException ex) { throw new IllegalArgumentException("Invalid booking event JSON",ex); }
        if (event==null || event.eventId()==null || event.accountId()==null || event.pnr()==null ||
                event.pnr().length()!=16 || event.type()==null || event.occurredAt()==null)
            throw new IllegalArgumentException("Incomplete booking event.");
        boolean created=notifications.persist(event);
        // Ack is committed by the listener container only after the DB transaction returns.
        metrics.counter("swarail.notification.consume","outcome",created?"stored":"duplicate_or_unknown").increment();
    }
}
