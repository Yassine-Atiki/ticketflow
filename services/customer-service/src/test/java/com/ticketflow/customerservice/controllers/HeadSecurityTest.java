package com.ticketflow.customerservice.controllers;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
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

/** HEAD is served by the GET handler, so it must follow the same access rules as GET. */
@SpringBootTest
class HeadSecurityTest {

    @Autowired WebApplicationContext context;
    @Autowired CustomerService customers;
    @Autowired CustomerIdentityRepo identities;

    private MockMvc mvc;
    private Long aliceId;
    private String aliceSub;
    private String bobSub;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        aliceSub = UUID.randomUUID().toString();
        bobSub = UUID.randomUUID().toString();
        aliceId = linkedCustomer("Alice", aliceSub);
        linkedCustomer("Bob", bobSub);
    }

    private Long linkedCustomer(String firstName, String subject) {
        Customer c = customers.create(new CustomerRequest(firstName, "Test",
                UUID.randomUUID() + "@example.com", null));
        identities.save(new CustomerIdentity(subject, c));
        return c.getId();
    }

    private static JwtRequestPostProcessor as(String subject) {
        return jwt().jwt(j -> j.subject(subject));
    }

    private static JwtRequestPostProcessor admin() {
        return jwt().jwt(j -> j.subject(UUID.randomUUID().toString()))
                .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }

    @Test
    void headOnListWithoutTokenIs401() throws Exception {
        mvc.perform(head("/api/customers")).andExpect(status().isUnauthorized());
    }

    @Test
    void headOnListWithCustomerTokenIs403() throws Exception {
        mvc.perform(head("/api/customers").with(as(aliceSub))).andExpect(status().isForbidden());
    }

    @Test
    void headOnListWithAdminTokenIs200() throws Exception {
        mvc.perform(head("/api/customers").with(admin())).andExpect(status().isOk());
    }

    @Test
    void headOnAnotherCustomersProfileIs403() throws Exception {
        mvc.perform(head("/api/customers/{id}", aliceId).with(as(bobSub))).andExpect(status().isForbidden());
    }

    @Test
    void headOnOwnProfileIs200() throws Exception {
        mvc.perform(head("/api/customers/{id}", aliceId).with(as(aliceSub))).andExpect(status().isOk());
    }

    @Test
    void headOnAnotherCustomersPreferencesIs403() throws Exception {
        mvc.perform(head("/api/customers/{id}/preferences", aliceId).with(as(bobSub)))
                .andExpect(status().isForbidden());
    }
}