package com.ticketflow.customerservice.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ticketflow.customerservice.dto.CustomerRequest;
import com.ticketflow.customerservice.entities.Customer;
import com.ticketflow.customerservice.entities.CustomerIdentity;
import com.ticketflow.customerservice.repos.ClosureRequestRepo;
import com.ticketflow.customerservice.repos.CustomerIdentityRepo;
import com.ticketflow.customerservice.repos.CustomerRepo;
import com.ticketflow.customerservice.service.ClosureRequestService;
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
class ClosureProcessingTest {

    @Autowired MockMvc mvc;
    @Autowired CustomerService customers;
    @Autowired CustomerRepo customerRepo;
    @Autowired CustomerIdentityRepo identities;
    @Autowired ClosureRequestService closures;
    @Autowired ClosureRequestRepo requests;

    private String subject;
    private Customer customer;

    @BeforeEach
    void setUp() {
        subject = UUID.randomUUID().toString();
        customer = customers.create(new CustomerRequest("Close", "Test",
                UUID.randomUUID() + "@example.com", null));
        identities.save(new CustomerIdentity(subject, customer));
        closures.request(subject);
    }

    private static JwtRequestPostProcessor user(String role) {
        return jwt().jwt(j -> j.subject("closure-" + role))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    private String url() {
        Long id = requests.findByCustomerId(customer.getId()).orElseThrow().getId();
        return "/api/customers/closure-requests/" + id + "/process";
    }

    @Test
    void processingIsDisabledAndNothingIsDeleted() throws Exception {
        mvc.perform(post(url()).with(user("ADMIN"))).andExpect(status().isConflict());
        assertThat(customerRepo.existsById(customer.getId())).isTrue();
        assertThat(requests.findByCustomerId(customer.getId())).isPresent();
    }

    @Test
    void cancelledRequestIsNotProcessed() throws Exception {
        String stale = url();
        closures.cancel(subject);
        mvc.perform(post(stale).with(user("ADMIN"))).andExpect(status().isConflict());
        assertThat(customerRepo.existsById(customer.getId())).isTrue();
    }

    @Test
    void oldRequestIsRefusedAfterANewOne() throws Exception {
        String stale = url();
        closures.cancel(subject);
        closures.request(subject);
        mvc.perform(post(stale).with(user("ADMIN"))).andExpect(status().isConflict());
        assertThat(customerRepo.existsById(customer.getId())).isTrue();
    }

    @Test
    void onlyAdminCanProcess() throws Exception {
        mvc.perform(post(url())).andExpect(status().isUnauthorized());
        mvc.perform(post(url()).with(user("CUSTOMER"))).andExpect(status().isForbidden());
        assertThat(customerRepo.existsById(customer.getId())).isTrue();
    }
}
