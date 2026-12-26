package com.ticketflow.customerservice.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
class CustomerRoutesSecurityTest {

    @Autowired WebApplicationContext context;
    @Autowired CustomerService customers;
    @Autowired PreferencesService preferences;
    @Autowired CustomerIdentityRepo identities;
    @Autowired JdbcTemplate jdbc;

    private MockMvc mvc;
    private Long aliceId;
    private Long bobId;
    private String aliceEmail;
    private String aliceSub;
    private String bobSub;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        aliceSub = UUID.randomUUID().toString();
        bobSub = UUID.randomUUID().toString();
        aliceEmail = UUID.randomUUID() + "@example.com";
        aliceId = linkedCustomer("Alice", aliceEmail, aliceSub);
        bobId = linkedCustomer("Bob", UUID.randomUUID() + "@example.com", bobSub);
        preferences.put(aliceId, new PreferencesRequest("ar", NotificationChannel.TELEGRAM));
    }

    private Long linkedCustomer(String firstName, String email, String subject) {
        Customer c = customers.create(new CustomerRequest(firstName, "Test", email, null));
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

    private static String profile(String email) {
        return """
                {"firstName":"Changed","lastName":"Name","email":"%s"}
                """.formatted(email);
    }

    /** rows for one customer: customers, customer_preferences, customer_identities */
    private int[] rows(Long id) {
        return new int[] {
            jdbc.queryForObject("select count(*) from customers where id = ?", Integer.class, id),
            jdbc.queryForObject("select count(*) from customer_preferences where customer_id = ?", Integer.class, id),
            jdbc.queryForObject("select count(*) from customer_identities where customer_id = ?", Integer.class, id)
        };
    }

    @Test
    void createRequiresAdmin() throws Exception {
        String body = profile(UUID.randomUUID() + "@example.com");
        mvc.perform(post("/api/customers").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/customers").with(as(aliceSub)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/customers").with(admin()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
    }

    @Test
    void listRequiresAdmin() throws Exception {
        mvc.perform(get("/api/customers")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/customers").with(as(aliceSub))).andExpect(status().isForbidden());
        mvc.perform(get("/api/customers").with(admin())).andExpect(status().isOk());
    }

    @Test
    void profileReadIsOwnerOrAdmin() throws Exception {
        mvc.perform(get("/api/customers/{id}", aliceId)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/customers/{id}", aliceId).with(as(aliceSub))).andExpect(status().isOk());
        mvc.perform(get("/api/customers/{id}", aliceId).with(as(bobSub))).andExpect(status().isForbidden());
        mvc.perform(get("/api/customers/{id}", aliceId).with(admin())).andExpect(status().isOk());
    }

    @Test
    void profileUpdateIsOwnerOrAdmin() throws Exception {
        mvc.perform(put("/api/customers/{id}", aliceId).contentType(MediaType.APPLICATION_JSON)
                        .content(profile(aliceEmail)))
                .andExpect(status().isUnauthorized());
        mvc.perform(put("/api/customers/{id}", aliceId).with(as(bobSub))
                        .contentType(MediaType.APPLICATION_JSON).content(profile(aliceEmail)))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/customers/{id}", aliceId).with(as(aliceSub))
                        .contentType(MediaType.APPLICATION_JSON).content(profile(aliceEmail)))
                .andExpect(status().isOk());
        mvc.perform(put("/api/customers/{id}", aliceId).with(admin())
                        .contentType(MediaType.APPLICATION_JSON).content(profile(aliceEmail)))
                .andExpect(status().isOk());
    }

    @Test
    void refusedDeleteLeavesProfilePreferencesAndLinkIntact() throws Exception {
        assertThat(rows(aliceId)).containsExactly(1, 1, 1);

        mvc.perform(delete("/api/customers/{id}", aliceId)).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/customers/{id}", aliceId).with(as(aliceSub))).andExpect(status().isForbidden());
        mvc.perform(delete("/api/customers/{id}", aliceId).with(as(bobSub))).andExpect(status().isForbidden());

        assertThat(rows(aliceId)).containsExactly(1, 1, 1);
    }

    @Test
    void adminDeleteRemovesProfilePreferencesAndLink() throws Exception {
        mvc.perform(delete("/api/customers/{id}", aliceId).with(admin())).andExpect(status().isNoContent());

        assertThat(rows(aliceId)).containsExactly(0, 0, 0);
        assertThat(rows(bobId)).containsExactly(1, 0, 1);
    }

    @Test
    void adminCannotReadSomeoneElsesPreferences() throws Exception {
        mvc.perform(get("/api/customers/{id}/preferences", aliceId).with(admin()))
                .andExpect(status().isForbidden());
    }
}
