package com.ticketflow.paymentservice.client;

import java.util.UUID;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

@FeignClient(
        name = "booking-service",
        url = "${payment.booking.base-url:}",
        configuration = BookingFeignConfig.class
)
public interface BookingClient {

    @GetMapping("/api/v1/internal/bookings/{id}")
    BookingSnapshot getBooking(@PathVariable("id") UUID id);
}
