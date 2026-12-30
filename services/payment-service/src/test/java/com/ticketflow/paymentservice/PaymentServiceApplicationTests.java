package com.ticketflow.paymentservice;

import com.ticketflow.paymentservice.client.BookingClient;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
class PaymentServiceApplicationTests {

    @MockitoBean
    JwtDecoder jwtDecoder;

    @MockitoBean
    BookingClient bookingClient;

    @Test
    void contextLoads() {
    }

}
