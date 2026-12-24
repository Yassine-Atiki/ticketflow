package com.ticketflow.eventservice.service;

import com.ticketflow.eventservice.dto.CapacityRequest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import com.ticketflow.eventservice.persistence.Event;
import com.ticketflow.eventservice.persistence.TicketTier;
import jakarta.persistence.EntityManager;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CapacityServiceTest {

    private final EntityManager entityManager = mock(EntityManager.class);
    private final CapacityService service = new CapacityService(entityManager);

    @Test
    void accepteDeuxTarifsDistincts() {
        var request = new CapacityRequest(
                UUID.randomUUID(),
                List.of(
                        new CapacityRequest.CapacityLine(UUID.randomUUID(), 1),
                        new CapacityRequest.CapacityLine(UUID.randomUUID(), 2)
                )
        );

        assertThatCode(() -> service.validateDistinctTiers(request))
                .doesNotThrowAnyException();
    }

    @Test
    void refuseUnTarifEnDouble() {
        UUID tierId = UUID.randomUUID();
        var request = new CapacityRequest(
                UUID.randomUUID(),
                List.of(
                        new CapacityRequest.CapacityLine(tierId, 1),
                        new CapacityRequest.CapacityLine(tierId, 2)
                )
        );

        assertThatThrownBy(() -> service.validateDistinctTiers(request))
                .isInstanceOfSatisfying(ResponseStatusException.class, error ->
                        assertThat(error.getStatusCode())
                                .isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void accepteUnTarifDeLEvenementDemande() {
        UUID eventId = UUID.randomUUID();
        UUID tierId = UUID.randomUUID();
        Event event = mock(Event.class);
        TicketTier tier = mock(TicketTier.class);
        when(event.getId()).thenReturn(eventId);
        when(tier.getEvent()).thenReturn(event);
        when(entityManager.find(TicketTier.class, tierId)).thenReturn(tier);

        assertThat(service.loadTiersForEvent(eventId, requestForTier(tierId)))
                .containsExactly(tier);
    }

    @Test
    void refuseUnTarifDUnAutreEvenement() {
        UUID tierId = UUID.randomUUID();
        Event autreEvenement = mock(Event.class);
        TicketTier tier = mock(TicketTier.class);
        when(autreEvenement.getId()).thenReturn(UUID.randomUUID());
        when(tier.getEvent()).thenReturn(autreEvenement);
        when(entityManager.find(TicketTier.class, tierId)).thenReturn(tier);

        assertThatThrownBy(() -> service.loadTiersForEvent(
                UUID.randomUUID(), requestForTier(tierId)))
                .isInstanceOfSatisfying(ResponseStatusException.class, error ->
                        assertThat(error.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void refuseUnTarifInconnu() {
        var request = requestForTier(UUID.randomUUID());

        assertThatThrownBy(() -> service.loadTiersForEvent(UUID.randomUUID(), request))
                .isInstanceOfSatisfying(ResponseStatusException.class, error ->
                        assertThat(error.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    private CapacityRequest requestForTier(UUID tierId) {
        return new CapacityRequest(UUID.randomUUID(),
                List.of(new CapacityRequest.CapacityLine(tierId, 2)));
    }
}
