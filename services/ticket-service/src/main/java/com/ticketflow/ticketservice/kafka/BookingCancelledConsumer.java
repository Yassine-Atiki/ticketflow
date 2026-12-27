package com.ticketflow.ticketservice.kafka;

import com.ticketflow.ticketservice.event.BookingCancelledEvent;
import com.ticketflow.ticketservice.service.BookingCancelledService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import static com.ticketflow.ticketservice.service.TicketCheckInAvailability.CANCELLATION_LISTENER_ID;

@Component
public class BookingCancelledConsumer {
    private static final Logger log = LoggerFactory.getLogger(BookingCancelledConsumer.class);
    private final JsonMapper jsonMapper;
    private final BookingCancelledService service;

    public BookingCancelledConsumer(JsonMapper jsonMapper, BookingCancelledService service) {
        this.jsonMapper = jsonMapper;
        this.service = service;
    }

    @KafkaListener(id = CANCELLATION_LISTENER_ID, topics = "${ticket.kafka.booking-cancelled-topic:booking.cancelled}",
            groupId = "${spring.kafka.consumer.group-id:ticket-service}",
            properties = {"auto.offset.reset=earliest", "enable.auto.commit=false"},
            autoStartup = "${ticket.kafka.enabled:true}")
    public void receive(String message) {
        var event = jsonMapper.readValue(message, BookingCancelledEvent.class);
        service.handle(event);
        log.info("BookingCancelled traité : bookingId={}, eventId={}", event.aggregateId(), event.eventId());
    }
}
