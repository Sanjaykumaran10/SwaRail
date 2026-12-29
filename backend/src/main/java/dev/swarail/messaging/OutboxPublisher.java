package dev.swarail.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name="swarail.messaging.enabled",havingValue="true")
public class OutboxPublisher {
    private static final Logger log=LoggerFactory.getLogger(OutboxPublisher.class);
    private final OutboxStore outbox;
    private final KafkaTemplate<String,String> kafka;
    private final ObjectMapper json;
    private final MeterRegistry metrics;

    public OutboxPublisher(OutboxStore outbox,KafkaTemplate<String,String> kafka,ObjectMapper json,MeterRegistry metrics) {
        this.outbox=outbox;this.kafka=kafka;this.json=json;this.metrics=metrics;
    }

    @Scheduled(fixedDelayString="${swarail.messaging.poll-delay-ms:1000}")
    public void publish() {
        for (int i=0;i<5;i++) {
            var next=outbox.claim();
            if (next.isEmpty()) return;
            var claim=next.get();
            try {
                kafka.send(MessagingConfig.TOPIC,claim.event().pnr(),json.writeValueAsString(claim.event()))
                    .get(12,TimeUnit.SECONDS);
                outbox.published(claim);
                metrics.counter("swarail.outbox.publish","outcome","success").increment();
            } catch (Exception error) {
                // Ack loss may cause a duplicate later, never a lost event. Consumers deduplicate by event ID.
                outbox.retry(claim,error);
                metrics.counter("swarail.outbox.publish","outcome","retry").increment();
                log.warn("Booking event publish deferred: {}",error.getClass().getSimpleName());
                if (error instanceof InterruptedException) { Thread.currentThread().interrupt(); return; }
            }
        }
    }
}
