package com.ticketflow.eventservice.messaging;

import com.ticketflow.eventservice.service.EventService;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.MessageListener;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

@EnabledIfEnvironmentVariable(named = "EVENT_OUTBOX_IT", matches = "true")
class BookingCancellationKafkaIntegrationTest {

    @Test
    void sendsInvalidMessagesDirectlyToDltAndRetriesActiveHolds() throws Exception {
        String broker = System.getenv("EVENT_IT_BROKER");
        String suffix = UUID.randomUUID().toString();
        String topic = "event-it-cancellation-" + suffix;
        String dlt = topic + ".DLT";

        Map<String, Object> consumerProps = Map.of(
                "bootstrap.servers", broker,
                "group.id", "event-it-cancellation-" + suffix,
                "enable.auto.commit", false,
                "auto.offset.reset", "earliest",
                "key.deserializer", "org.apache.kafka.common.serialization.StringDeserializer",
                "value.deserializer", "org.apache.kafka.common.serialization.StringDeserializer"
        );
        Map<String, Object> producerProps = Map.of(
                "bootstrap.servers", broker,
                "acks", "all",
                "key.serializer", "org.apache.kafka.common.serialization.StringSerializer",
                "value.serializer", "org.apache.kafka.common.serialization.StringSerializer"
        );

        var producerFactory = new DefaultKafkaProducerFactory<String, String>(producerProps);
        var kafka = new KafkaTemplate<>(producerFactory);
        var service = mock(EventService.class);
        var listener = new BookingEventCancellationCompletedListener(
                JsonMapper.builder().build(), service
        );

        UUID eventId = UUID.randomUUID();
        UUID cancellationId = UUID.randomUUID();
        String correlationId = UUID.randomUUID().toString();
        String wrongKey = UUID.randomUUID().toString();

        doThrow(new IllegalStateException("Retenue encore active"))
                .when(service).completeCancellation(eventId, cancellationId, correlationId);

        var factory = new EventCancellationKafkaConfiguration()
                .bookingCancellationListenerFactory(
                        new DefaultKafkaConsumerFactory<>(consumerProps), kafka, dlt, 100, 3
                );
        var container = factory.createContainer(topic);
        container.getContainerProperties().setMessageListener(
                (MessageListener<String, String>) listener::onCompleted
        );

        try (var admin = AdminClient.create(Map.of("bootstrap.servers", broker));
             var dltConsumer = new KafkaConsumer<String, String>(consumerProps)) {
            admin.createTopics(List.of(
                    new NewTopic(topic, 1, (short) 1),
                    new NewTopic(dlt, 1, (short) 1)
            )).all().get(20, TimeUnit.SECONDS);

            try {
                var dltPartition = new TopicPartition(dlt, 0);
                dltConsumer.assign(List.of(dltPartition));
                dltConsumer.seekToBeginning(List.of(dltPartition));
                container.start();

                kafka.send(topic, wrongKey, completedMessage(eventId, cancellationId, correlationId))
                        .get(10, TimeUnit.SECONDS);
                kafka.send(topic, eventId.toString(), completedMessage(eventId, cancellationId, correlationId))
                        .get(10, TimeUnit.SECONDS);

                var receivedKeys = new HashSet<String>();
                Instant deadline = Instant.now().plusSeconds(20);
                while (receivedKeys.size() < 2 && Instant.now().isBefore(deadline)) {
                    dltConsumer.poll(Duration.ofMillis(250))
                            .forEach(record -> receivedKeys.add(record.key()));
                }

                assertThat(receivedKeys).containsExactlyInAnyOrder(wrongKey, eventId.toString());
                verify(service, times(4)).completeCancellation(eventId, cancellationId, correlationId);
                verifyNoMoreInteractions(service);
            } finally {
                container.stop();
                admin.deleteTopics(List.of(topic, dlt)).all().get(20, TimeUnit.SECONDS);
            }
        } finally {
            producerFactory.destroy();
        }
    }

    private static String completedMessage(
            UUID eventId, UUID cancellationId, String correlationId
    ) {
        return """
                {
                  "eventId": "%s",
                  "eventType": "BookingEventCancellationCompleted",
                  "schemaVersion": 1,
                  "occurredAt": "%s",
                  "aggregateId": "%s",
                  "correlationId": "%s",
                  "payload": {
                    "eventId": "%s",
                    "cancellationId": "%s"
                  }
                }
                """.formatted(
                UUID.randomUUID(), Instant.now(), eventId, correlationId, eventId, cancellationId
        );
    }
}