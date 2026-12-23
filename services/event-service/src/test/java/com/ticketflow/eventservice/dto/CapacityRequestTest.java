package com.ticketflow.eventservice.dto;

import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CapacityRequestTest {

    @Test
    void accepteUneDemandeValide() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var request = new CapacityRequest(
                    UUID.randomUUID(),
                    List.of(new CapacityRequest.CapacityLine(UUID.randomUUID(), 2))
            );

            assertThat(factory.getValidator().validate(request)).isEmpty();
        }
    }

    @Test
    void refuseUneQuantiteNulleAuSensDeZero() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var request = new CapacityRequest(
                    UUID.randomUUID(),
                    List.of(new CapacityRequest.CapacityLine(UUID.randomUUID(), 0))
            );

            assertThat(factory.getValidator().validate(request))
                    .extracting(violation -> violation.getPropertyPath().toString())
                    .containsExactly("lines[0].quantity");
        }
    }
}