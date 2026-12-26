package com.ticketflow.customerservice.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ticketflow.customerservice.dto.CustomerRequest;
import com.ticketflow.customerservice.entities.Customer;
import com.ticketflow.customerservice.entities.CustomerIdentity;
import com.ticketflow.customerservice.repos.CustomerIdentityRepo;
import com.ticketflow.customerservice.service.CustomerService;
import com.ticketflow.customerservice.service.TelegramLinkService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class TelegramLinkTest {

    private static final String PATH = "/api/customers/me/telegram-link-code";

    @Autowired MockMvc mvc;
    @Autowired CustomerService customers;
    @Autowired CustomerIdentityRepo identities;
    @Autowired TelegramLinkService links;
    @Autowired JdbcTemplate jdbc;

    private String subject;
    private Customer customer;

    @BeforeEach
    void setUp() {
        subject = UUID.randomUUID().toString();
        customer = customers.create(new CustomerRequest("Tele", "Test",
                UUID.randomUUID() + "@example.com", null));
        identities.save(new CustomerIdentity(subject, customer));
    }

    private static JwtRequestPostProcessor user(String subject, String role) {
        return jwt().jwt(j -> j.subject(subject))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    private List<String> storedHashes() {
        return jdbc.queryForList("select code_hash from telegram_link_codes where customer_id = ?",
                String.class, customer.getId());
    }

    @Test
    void onlyACustomerGetsACode() throws Exception {
        mvc.perform(post(PATH)).andExpect(status().isUnauthorized());
        mvc.perform(post(PATH).with(user(subject, "ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(post(PATH).with(user(subject, "CUSTOMER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").isString())
                .andExpect(jsonPath("$.expiresAt").isString());
    }

    @Test
    void onlyTheHashOfTheLatestCodeIsKept() {
        String first = links.issue(subject).code();
        List<String> before = storedHashes();
        String second = links.issue(subject).code();

        assertThat(second).isNotEqualTo(first);
        assertThat(storedHashes()).hasSize(1).doesNotContain(second).isNotEqualTo(before);
    }

    @Test
    void codeCanBeRevoked() throws Exception {
        links.issue(subject);
        mvc.perform(delete(PATH).with(user(subject, "CUSTOMER"))).andExpect(status().isNoContent());
        assertThat(storedHashes()).isEmpty();
    }
}
