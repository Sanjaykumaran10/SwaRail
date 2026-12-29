package dev.swarail.messaging;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name="swarail.messaging.enabled",havingValue="true")
public class MessagingConfig {
    public static final String TOPIC="swarail.booking-events.v1";

    @Bean NewTopic bookingEvents() { return TopicBuilder.name(TOPIC).partitions(3).replicas(1).build(); }
    @Bean NewTopic deadLetterEvents() { return TopicBuilder.name(TOPIC+".DLT").partitions(3).replicas(1).build(); }

    @Bean
    DefaultErrorHandler eventErrorHandler(KafkaTemplate<String,String> kafka) {
        var recoverer=new DeadLetterPublishingRecoverer(kafka);
        recoverer.setFailIfSendResultIsError(true);
        var handler=new DefaultErrorHandler(recoverer,new FixedBackOff(2000L,FixedBackOff.UNLIMITED_ATTEMPTS));
        // Invalid event format is a poison message; send to DLT instead of stalling the partition.
        handler.addNotRetryableExceptions(IllegalArgumentException.class);
        return handler;
    }
}
