package com.ticketflow.eventservice.messaging;

import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "EVENT_OUTBOX_IT", matches = "true")
class EventOutboxIntegrationTest {
    @Test void postgresOutboxIsDeliveredToKafka() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        String schema = "event_it_" + suffix;
        String pub = "event-it-pub-" + suffix, close = "event-it-close-" + suffix;
        String url = System.getenv("EVENT_IT_JDBC");
        String user = System.getenv("EVENT_IT_USER"), password = System.getenv("EVENT_IT_PASSWORD");
        String broker = System.getenv("EVENT_IT_BROKER");
        var adminDb = new DriverManagerDataSource(url, user, password);
        var rootJdbc = new JdbcTemplate(adminDb);
        rootJdbc.execute("CREATE SCHEMA " + schema);
        var db = new DriverManagerDataSource(url + "?currentSchema=" + schema, user, password);
        var jdbc = new JdbcTemplate(db);
        Map<String, Object> producerProps = Map.of("bootstrap.servers", broker, "key.serializer", "org.apache.kafka.common.serialization.StringSerializer", "value.serializer", "org.apache.kafka.common.serialization.StringSerializer", "acks", "all");
        var factory = new DefaultKafkaProducerFactory<String, String>(producerProps);
        try (var admin = AdminClient.create(Map.of("bootstrap.servers", broker));
             var consumer = new KafkaConsumer<String, String>(Map.of("bootstrap.servers", broker, "group.id", "event-it-" + suffix, "key.deserializer", "org.apache.kafka.common.serialization.StringDeserializer", "value.deserializer", "org.apache.kafka.common.serialization.StringDeserializer", "auto.offset.reset", "earliest", "enable.auto.commit", false))) {
            try {
                admin.createTopics(List.of(new NewTopic(pub, 1, (short) 1), new NewTopic(close, 1, (short) 1))).all().get(20, TimeUnit.SECONDS);
                Flyway.configure().dataSource(db).locations("classpath:db/migration")
                        .target(MigrationVersion.fromVersion("9")).load().migrate();
                UUID historicalResource = UUID.randomUUID();
                jdbc.update("""
                        INSERT INTO event_audit_log
                            (id, actor, action, resource_id, occurred_at, correlation_id)
                        VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP, ?)
                        """, UUID.randomUUID(), "legacy-actor", "EVENT_CREATE",
                        historicalResource, "legacy-correlation");
                Flyway.configure().dataSource(db).locations("classpath:db/migration")
                        .load().migrate();
                assertThat(jdbc.queryForObject(
                        "SELECT resource_id FROM event_audit_log WHERE resource_id = ?",
                        String.class, historicalResource.toString()
                )).isEqualTo(historicalResource.toString());
                var tx = new TransactionTemplate(new DataSourceTransactionManager(db));
                var writer = new EventOutboxWriter(jdbc, JsonMapper.builder().build());
                UUID aggregate = UUID.randomUUID();
                tx.executeWithoutResult(s -> { writer.append(aggregate, "EventPublished", "PUBLISHED", "c1"); writer.append(aggregate, "EventClosed", "CLOSED", "c2"); });
                var publisher = new EventOutboxPublisher(jdbc, new KafkaTemplate<>(factory), pub, close, "event.updated");                tx.executeWithoutResult(s -> publisher.publishNext());
                tx.executeWithoutResult(s -> publisher.publishNext());
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM event_outbox WHERE published_at IS NOT NULL", Integer.class)).isEqualTo(2);
                consumer.assign(List.of(new TopicPartition(pub, 0), new TopicPartition(close, 0)));
                consumer.seekToBeginning(consumer.assignment());
                var received = new HashMap<String, String>();
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
                while (received.size() < 2 && System.nanoTime() < deadline) {
                    consumer.poll(Duration.ofMillis(500)).forEach(r -> received.put(r.topic(), r.value()));
                }
                var mapper = JsonMapper.builder().build();
                assertThat(mapper.readTree(received.get(pub)).get("eventType").asText()).isEqualTo("EventPublished");
                assertThat(mapper.readTree(received.get(close)).get("eventType").asText()).isEqualTo("EventClosed");
                assertThat(mapper.readTree(received.get(pub)).get("aggregateId").asText()).isEqualTo(aggregate.toString());
            } finally {
                admin.deleteTopics(List.of(pub, close)).all().get(20, TimeUnit.SECONDS);
            }
        } finally {
            factory.destroy();
            rootJdbc.execute("DROP SCHEMA " + schema + " CASCADE");
        }
    }
}
