package com.ticketflow.ticketservice.service;

import com.ticketflow.ticketservice.event.BookingConfirmedEvent;
import com.ticketflow.ticketservice.event.dto.BookingConfirmedPayload;
import com.ticketflow.ticketservice.event.dto.BookingLine;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

@Component
public class BookingConfirmedValidator {

    public void validate(BookingConfirmedEvent event) {
        if (event == null) {
            throw new IllegalArgumentException("Le message est obligatoire");
        }

        if (event.eventId() == null) {
            throw new IllegalArgumentException("L'identifiant du message est obligatoire");
        }

        if (!"BookingConfirmed".equals(event.eventType())) {
            throw new IllegalArgumentException("Type d'événement invalide");
        }

        if (event.schemaVersion() != 1) {
            throw new IllegalArgumentException("Version du message non prise en charge");
        }

        BookingConfirmedPayload payload = event.payload();

        if (payload == null) {
            throw new IllegalArgumentException("Le contenu du message est obligatoire");
        }

        if (payload.bookingId() == null || payload.customerId() == null) {
            throw new IllegalArgumentException(
                    "La réservation et le client sont obligatoires"
            );
        }

        if (payload.eventId() == null) {
            throw new IllegalArgumentException("L'événement réservé est obligatoire");
        }

        if (payload.lines() == null || payload.lines().isEmpty()) {
            throw new IllegalArgumentException("La réservation doit contenir des lignes");
        }

        Set<UUID> lineIds = new HashSet<>();

        for (BookingLine line : payload.lines()) {
            if (line == null
                    || line.bookingLineId() == null
                    || line.ticketTierId() == null
                    || line.quantity() <= 0) {
                throw new IllegalArgumentException("Ligne de réservation invalide");
            }

            if (!lineIds.add(line.bookingLineId())) {
                throw new IllegalArgumentException("Ligne de réservation en double");
            }
        }
    }
}