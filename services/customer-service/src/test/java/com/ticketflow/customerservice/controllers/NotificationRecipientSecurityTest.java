package com.ticketflow.customerservice.controllers;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ticketflow.customerservice.dto.CustomerRequest;
import com.ticketflow.customerservice.dto.PreferencesRequest;
import com.ticketflow.customerservice.entities.Customer;
import com.ticketflow.customerservice.entities.CustomerIdentity;
import com.ticketflow.customerservice.entities.NotificationChannel;
import com.ticketflow.customerservice.repos.CustomerIdentityRepo;
import com.ticketflow.customerservice.service.CustomerService;
import com.ticketflow.customerservice.service.PreferencesService;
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
class NotificationRecipientSecurityTest {

    private static final String PATH = "/api/v1/internal/customers/{id}/notification-recipient";
    private static final String CLIENT = "notification-service-m2m";
    private static final String ROLE = "customer:notification:read";

    @Autowired WebApplicationContext context;
    @Autowired CustomerService customers;
    @Autowired CustomerIdentityRepo identities;
    @Autowired PreferencesService preferences;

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

    private static JwtRequestPostProcessor token(String azp, String role) {
        return jwt().jwt(j -> j.claim("azp", azp))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    @Test
    void withoutTokenIs401() throws Exception {
        mvc.perform(get(PATH, subject)).andExpect(status().isUnauthorized());
    }

    @Test
    void otherCallersAre403() throws Exception {
        for (JwtRequestPostProcessor caller : new JwtRequestPostProcessor[] {
                token("ticketflow-web", "CUSTOMER"),
                token("ticketflow-web", "ADMIN"),
                token("ticketflow-web", ROLE),
                token("booking-service-m2m", "customer:eligibility:read"),
                token("booking-service-m2m", ROLE),
                token(CLIENT, "CUSTOMER")}) {
            mvc.perform(get(PATH, subject).with(caller)).andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/v1/internal/customers/{id}/eligibility", subject)
                        .with(token(CLIENT, ROLE)))
                .andExpect(status().isForbidden());
    }

    @Test
    void recipientWithoutChoicesGetsTheDefaults() throws Exception {
        mvc.perform(get(PATH, subject).with(token(CLIENT, ROLE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(5))
                .andExpect(jsonPath("$.notificationChannel").value("EMAIL"))
                .andExpect(jsonPath("$.email").value(customer.getEmail()))
                .andExpect(jsonPath("$.bookingConfirmationEnabled").value(true))
                .andExpect(jsonPath("$.remindersEnabled").value(false))
                .andExpect(jsonPath("$.eventChangesEnabled").value(false));
    }

    @Test
    void recipientReturnsTheStoredChoices() throws Exception {
        preferences.put(customer.getId(),
                new PreferencesRequest("fr", NotificationChannel.TELEGRAM, false, true, true));
        mvc.perform(get(PATH, subject).with(token(CLIENT, ROLE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notificationChannel").value("TELEGRAM"))
                .andExpect(jsonPath("$.bookingConfirmationEnabled").value(false))
                .andExpect(jsonPath("$.remindersEnabled").value(true))
                .andExpect(jsonPath("$.eventChangesEnabled").value(true));
    }

    @Test
    void unknownSubjectIs404() throws Exception {
        mvc.perform(get(PATH, UUID.randomUUID()).with(token(CLIENT, ROLE)))
                .andExpect(status().isNotFound());
    }

    @Test
    void invalidIdIs400() throws Exception {
        mvc.perform(get(PATH, "abc").with(token(CLIENT, ROLE))).andExpect(status().isBadRequest());
    }
}
