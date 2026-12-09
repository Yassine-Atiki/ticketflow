package com.ticketflow.ticketservice;

import com.ticketflow.ticketservice.repository.TicketRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
@ActiveProfiles("test")
class TicketServiceApplicationTests {

    @MockitoBean
    private TicketRepository ticketRepository;

    @Test
    void contextLoads() {
    }
}