package com.ticketflow.customerservice.controllers;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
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
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
class PreferencesSecurityTest {

    private static final String PREFS = "/api/customers/{id}/preferences";
    private static final String BODY = """
            {"language":"ar","notificationChannel":"TELEGRAM"}
            """;

    @Autowired WebApplicationContext context;
    @Autowired CustomerService customers;
    @Autowired CustomerIdentityRepo identities;

    private MockMvc mvc;
    private Long aliceId;
    private Long bobId;
    private String aliceSub;
    private String bobSub;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        aliceSub = UUID.randomUUID().toString();
        bobSub = UUID.randomUUID().toString();
        aliceId = newLinkedCustomer("Alice", aliceSub);
        bobId = newLinkedCustomer("Bob", bobSub);
    }

    private Long newLinkedCustomer(String firstName, String subject) {
        Customer c = customers.create(new CustomerRequest(firstName, "Test",
                UUID.randomUUID() + "@example.com", null));
        identities.save(new CustomerIdentity(subject, c));
        return c.getId();
    }

    private static JwtRequestPostProcessor as(String subject) {
        return jwt().jwt(j -> j.subject(subject));
    }

    @Test
    void getWithoutTokenIs401() throws Exception {
        mvc.perform(get(PREFS, aliceId)).andExpect(status().isUnauthorized());
    }

    @Test
    void putWithoutTokenIs401() throws Exception {
        mvc.perform(put(PREFS, aliceId).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void ownerPutIsPersistedAndReadBack() throws Exception {
        mvc.perform(put(PREFS, aliceId).with(as(aliceSub))
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk());

        mvc.perform(get(PREFS, aliceId).with(as(aliceSub)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.language").value("ar"))
                .andExpect(jsonPath("$.notificationChannel").value("TELEGRAM"));
    }

    @Test
    void cannotReadAnotherCustomersPreferences() throws Exception {
        mvc.perform(get(PREFS, bobId).with(as(aliceSub))).andExpect(status().isForbidden());
    }

    @Test
    void cannotUpdateAnotherCustomersPreferences() throws Exception {
        mvc.perform(put(PREFS, bobId).with(as(aliceSub))
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());

        // Bob's preferences are untouched (still the defaults)
        mvc.perform(get(PREFS, bobId).with(as(bobSub)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.language").value("fr"))
                .andExpect(jsonPath("$.notificationChannel").value("EMAIL"));
    }

    @Test
    void unlinkedSubjectIsForbidden() throws Exception {
        mvc.perform(get(PREFS, aliceId).with(as(UUID.randomUUID().toString())))
                .andExpect(status().isForbidden());
    }
}