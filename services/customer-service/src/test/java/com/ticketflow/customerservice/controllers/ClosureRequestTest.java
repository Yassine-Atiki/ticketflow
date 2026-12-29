package com.ticketflow.customerservice.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
class ClosureRequestTest {

    private static final String MINE = "/api/customers/me/closure-request";
    private static final String ALL = "/api/customers/closure-requests";

    @Autowired WebApplicationContext context;
    @Autowired CustomerService customers;
    @Autowired CustomerIdentityRepo identities;
    @Autowired JdbcTemplate jdbc;

    private MockMvc mvc;
    private String subject;
    private Customer customer;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        subject = UUID.randomUUID().toString();
        customer = customers.create(new CustomerRequest("Sara", "Test",
                UUID.randomUUID() + "@example.com", null));
        identities.save(new CustomerIdentity(subject, customer));
    }

    private static JwtRequestPostProcessor user(String subject, String role) {
        return jwt().jwt(j -> j.subject(subject))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    private JwtRequestPostProcessor me() {
        return user(subject, "CUSTOMER");
    }

    private void expectEligible(boolean eligible) throws Exception {
        mvc.perform(get("/api/v1/internal/customers/{id}/eligibility", subject)
                        .with(jwt().jwt(j -> j.claim("azp", "booking-service-m2m"))
                                .authorities(new SimpleGrantedAuthority("ROLE_customer:eligibility:read"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eligible").value(eligible));
    }

    @Test
    void onlyTheRightRolesHaveAccess() throws Exception {
        mvc.perform(put(MINE)).andExpect(status().isUnauthorized());
        mvc.perform(get(MINE)).andExpect(status().isUnauthorized());
        mvc.perform(delete(MINE)).andExpect(status().isUnauthorized());
        mvc.perform(get(ALL)).andExpect(status().isUnauthorized());
        mvc.perform(put(MINE).with(user(subject, "ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(get(ALL).with(me())).andExpect(status().isForbidden());
    }

    @Test
    void requestIsIdempotent() throws Exception {
        mvc.perform(get(MINE).with(me())).andExpect(status().isNotFound());
        String first = mvc.perform(put(MINE).with(me())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String second = mvc.perform(put(MINE).with(me())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(second).isEqualTo(first);
        mvc.perform(get(MINE).with(me())).andExpect(status().isOk());
    }

    @Test
    void requestCanBeCancelled() throws Exception {
        mvc.perform(put(MINE).with(me())).andExpect(status().isOk());
        mvc.perform(delete(MINE).with(me())).andExpect(status().isNoContent());
        mvc.perform(get(MINE).with(me())).andExpect(status().isNotFound());
        mvc.perform(delete(MINE).with(me())).andExpect(status().isNoContent());
    }

    @Test
    void pendingRequestMakesTheCustomerIneligible() throws Exception {
        expectEligible(true);
        mvc.perform(put(MINE).with(me())).andExpect(status().isOk());
        expectEligible(false);
        mvc.perform(delete(MINE).with(me())).andExpect(status().isNoContent());
        expectEligible(true);
    }

    @Test
    void adminCannotDeleteWhileARequestIsPending() throws Exception {
        String count = "select count(*) from closure_requests where customer_id = ?";
        String customers = "select count(*) from customers where id = ?";
        mvc.perform(put(MINE).with(me())).andExpect(status().isOk());
        mvc.perform(get(ALL).with(user("admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.customerId == " + customer.getId() + ")].email")
                        .value(customer.getEmail()));

        mvc.perform(delete("/api/customers/{id}", customer.getId()).with(user("admin", "ADMIN")))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject(customers, Integer.class, customer.getId())).isOne();
        assertThat(jdbc.queryForObject(count, Integer.class, customer.getId())).isOne();

        mvc.perform(delete(MINE).with(me())).andExpect(status().isNoContent());
        mvc.perform(delete("/api/customers/{id}", customer.getId()).with(user("admin", "ADMIN")))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject(customers, Integer.class, customer.getId())).isZero();
    }

    @Test
    void userWithoutProfileIs404() throws Exception {
        mvc.perform(put(MINE).with(user(UUID.randomUUID().toString(), "CUSTOMER")))
                .andExpect(status().isNotFound());
    }
}
