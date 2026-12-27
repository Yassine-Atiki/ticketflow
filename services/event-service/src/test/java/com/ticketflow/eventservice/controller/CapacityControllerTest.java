package com.ticketflow.eventservice.controller;

import com.ticketflow.eventservice.dto.CapacityRequest;
import com.ticketflow.eventservice.dto.CapacityResponse;
import com.ticketflow.eventservice.service.CapacityService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CapacityControllerTest {

    private final UUID eventId = UUID.randomUUID();
    private final UUID bookingId = UUID.randomUUID();
    private final UUID tierId = UUID.randomUUID();
    private final String path = "/api/v1/internal/events/" + eventId + "/capacity/reservations";
    private final CapacityService service = mock(CapacityService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new CapacityController(service))
            .setControllerAdvice(new EventErrors())
            .build();

    @Test
    void reserveEtRejoueAvecLesStatutsDuContrat() throws Exception {
        var response = response("RESERVED", 48);
        when(service.reserve(eventId, request()))
                .thenReturn(new CapacityService.ReservationResult(response, true))
                .thenReturn(new CapacityService.ReservationResult(response, false));

        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body(2)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.bookingId").value(bookingId.toString()))
                .andExpect(jsonPath("$.status").value("RESERVED"))
                .andExpect(jsonPath("$.lines[0].availableCapacity").value(48));

        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body(2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[0].availableCapacity").value(48));
    }

    @Test
    void refuseQuantiteNulleEtListeVide() throws Exception {
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body(0)))
                .andExpect(status().isBadRequest());

        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"bookingId\":\"" + bookingId + "\",\"lines\":[]}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    @Test
    void conserveLeCodeMetierDuConflit() throws Exception {
        when(service.reserve(eventId, request()))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT"));

        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body(2)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
    }

    @Test
    void libereSansCorpsDeRequete() throws Exception {
        when(service.release(eventId, bookingId)).thenReturn(response("RELEASED", 50));

        mvc.perform(delete(path + "/" + bookingId))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));
    }

    @Test
    void confirmeLaLiberationAnticipeeEtExposeLeCodeDeLaRetenueTardive() throws Exception {
        when(service.release(eventId, bookingId))
                .thenReturn(new CapacityResponse(bookingId, eventId, "RELEASED", List.of()));
        when(service.reserve(eventId, request()))
                .thenThrow(new ResponseStatusException(
                        HttpStatus.CONFLICT, "RESERVATION_ALREADY_RELEASED"
                ));

        mvc.perform(delete(path + "/" + bookingId))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body(2)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RESERVATION_ALREADY_RELEASED"));

        mvc.perform(delete(path + "/" + bookingId))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));
    }

    private CapacityRequest request() {
        return new CapacityRequest(bookingId, List.of(new CapacityRequest.CapacityLine(tierId, 2)));
    }

    private CapacityResponse response(String status, int availableCapacity) {
        return new CapacityResponse(bookingId, eventId, status,
                List.of(new CapacityResponse.Line(tierId, 2, availableCapacity)));
    }

    private String body(int quantity) {
        return """
                {"bookingId":"%s","lines":[{"ticketTierId":"%s","quantity":%d}]}
                """.formatted(bookingId, tierId, quantity);
    }
}