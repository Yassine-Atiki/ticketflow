package com.ticketflow.customerservice.controllers;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ticketflow.customerservice.dto.CustomerRequest;
import com.ticketflow.customerservice.service.CustomerService;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class PaginationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    CustomerService customers;

    private static JwtRequestPostProcessor admin() {
        return jwt().jwt(j -> j.subject("paging-admin"))
                .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }

    @BeforeEach
    void twoCustomers() {
        for (int i = 0; i < 2; i++) {
            customers.create(new CustomerRequest("Page", "Test", UUID.randomUUID() + "@example.com", null));
        }
    }

    @Test
    void listReturnsOnePageAndTheTotal() throws Exception {
        mvc.perform(get("/api/customers?size=1").with(admin()))
                .andExpect(status().isOk())
                .andExpect(header().exists("X-Total-Count"))
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void outOfRangeValuesAreBounded() throws Exception {
        mvc.perform(get("/api/customers?page=-5&size=0").with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        mvc.perform(get("/api/customers/closure-requests?page=999999999&size=100000").with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void nonNumericValueIsRejected() throws Exception {
        mvc.perform(get("/api/customers?size=abc").with(admin()))
                .andExpect(status().isBadRequest());
    }
}
