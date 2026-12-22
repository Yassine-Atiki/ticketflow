package com.ticketflow.ticketservice.outbox;

import com.ticketflow.ticketservice.event.TicketIssuedEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
public class TicketOutbox {
    private final JdbcTemplate jdbc;
    private final JsonMapper mapper;

    public TicketOutbox(JdbcTemplate jdbc, JsonMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    public void add(TicketIssuedEvent event) {
        jdbc.update("INSERT INTO ticket_outbox (event_id, event_key, payload, created_at) VALUES (?, ?, ?, ?)",
                event.eventId(), event.payload().bookingId().toString(),
                mapper.writeValueAsString(event), java.sql.Timestamp.from(event.occurredAt()));
    }
}
