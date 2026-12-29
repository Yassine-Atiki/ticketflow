package com.ticketflow.customerservice.controllers;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ticketflow.customerservice.dto.CustomerRequest;
import com.ticketflow.customerservice.entities.Customer;
import com.ticketflow.customerservice.entities.CustomerIdentity;
import com.ticketflow.customerservice.repos.CustomerIdentityRepo;
import com.ticketflow.customerservice.service.CustomerService;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
class EligibilitySecurityTest {

    private static final String PATH = "/api/v1/internal/customers/{id}/eligibility";

    @Autowired WebApplicationContext context;
    @Autowired CustomerService customers;
    @Autowired CustomerIdentityRepo identities;

    private MockMvc mvc;
    private String subject;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        subject = UUID.randomUUID().toString();
        Customer c = customers.create(new CustomerRequest("Sara", "Test",
                UUID.randomUUID() + "@example.com", null));
        identities.save(new CustomerIdentity(subject, c));
    }

    private static JwtRequestPostProcessor withRole(String role) {
        return jwt().authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    private static JwtRequestPostProcessor client(String azp, String role) {
        return jwt().jwt(j -> j.claim("azp", azp))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    private static JwtRequestPostProcessor booking() {
        return client("booking-service-m2m", "customer:eligibility:read");
    }

    @Test
    void otherClientWithTheRoleIs403() throws Exception {
        mvc.perform(get(PATH, subject).with(client("event-service-m2m", "customer:eligibility:read")))
                .andExpect(status().isForbidden());
        mvc.perform(get(PATH, subject).with(withRole("customer:eligibility:read")))
                .andExpect(status().isForbidden());
    }

    @Test
    void bookingClientWithoutTheRoleIs403() throws Exception {
        mvc.perform(get(PATH, subject).with(client("booking-service-m2m", "CUSTOMER")))
                .andExpect(status().isForbidden());
    }

    @Test
    void withoutTokenIs401() throws Exception {
        mvc.perform(get(PATH, subject)).andExpect(status().isUnauthorized());
    }

    @Test
    void userRolesAre403() throws Exception {
        mvc.perform(get(PATH, subject).with(withRole("CUSTOMER"))).andExpect(status().isForbidden());
        mvc.perform(get(PATH, subject).with(withRole("ADMIN"))).andExpect(status().isForbidden());
    }

    @Test
    void linkedSubjectIsEligible() throws Exception {
        mvc.perform(get(PATH, subject).with(booking()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value(subject))
                .andExpect(jsonPath("$.eligible").value(true));
    }

    @Test
    void unknownSubjectIs404() throws Exception {
        mvc.perform(get(PATH, UUID.randomUUID()).with(booking())).andExpect(status().isNotFound());
    }

    @Test
    void invalidIdIs400() throws Exception {
        mvc.perform(get(PATH, "abc").with(booking())).andExpect(status().isBadRequest());
    }
}
