package com.ticketflow.customerservice.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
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
class CurrentCustomerTest {

    @Autowired WebApplicationContext context;
    @Autowired CustomerService customers;
    @Autowired CustomerIdentityRepo identities;
    @Autowired JdbcTemplate jdbc;

    private MockMvc mvc;
    private String subject;
    private String email;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        subject = UUID.randomUUID().toString();
        email = UUID.randomUUID() + "@example.com";
    }

    private static JwtRequestPostProcessor token(String subject, String email, boolean verified) {
        return jwt().jwt(j -> j.subject(subject)
                        .claim("email", email)
                        .claim("email_verified", verified)
                        .claim("given_name", "Sara")
                        .claim("family_name", "Test"))
                .authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"));
    }

    private Customer existingCustomer() {
        return customers.create(new CustomerRequest("Sara", "Existing", email, null));
    }

    private int customersWithEmail() {
        return jdbc.queryForObject("select count(*) from customers where email = ?", Integer.class, email);
    }

    @Test
    void firstCallCreatesTheProfileOnlyOnce() throws Exception {
        for (int i = 0; i < 2; i++) {
            mvc.perform(get("/api/customers/me").with(token(subject, email.toUpperCase(), false)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.email").value(email))
                    .andExpect(jsonPath("$.firstName").value("Sara"));
        }
        assertThat(customersWithEmail()).isEqualTo(1);
        assertThat(identities.findCustomerBySubject(subject)).isPresent();
    }

    @Test
    void verifiedEmailLinksTheExistingProfile() throws Exception {
        Customer sara = existingCustomer();
        mvc.perform(get("/api/customers/me").with(token(subject, email, true)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(sara.getId()))
                .andExpect(jsonPath("$.lastName").value("Existing"));
    }

    @Test
    void unverifiedEmailDoesNotTakeAnExistingProfile() throws Exception {
        existingCustomer();
        mvc.perform(get("/api/customers/me").with(token(subject, email, false)))
                .andExpect(status().isConflict());
        assertThat(identities.findCustomerBySubject(subject)).isEmpty();
    }

    @Test
    void profileLinkedToAnotherSubjectIsNotShared() throws Exception {
        identities.save(new CustomerIdentity(UUID.randomUUID().toString(), existingCustomer()));
        mvc.perform(get("/api/customers/me").with(token(subject, email, true)))
                .andExpect(status().isConflict());
    }

    @Test
    void tokenWithoutEmailIs422() throws Exception {
        mvc.perform(get("/api/customers/me").with(jwt().jwt(j -> j.subject(subject))
                        .authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"))))
                .andExpect(status().is(422));
    }

    @Test
    void meRequiresTheCustomerRole() throws Exception {
        mvc.perform(get("/api/customers/me")).andExpect(status().isUnauthorized());
        mvc.perform(head("/api/customers/me")).andExpect(status().isUnauthorized());
        for (String role : new String[] {"ROLE_ADMIN", "ROLE_ORGANIZER"}) {
            mvc.perform(get("/api/customers/me").with(jwt().jwt(j -> j.subject(subject).claim("email", email))
                            .authorities(new SimpleGrantedAuthority(role))))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(delete("/api/customers/me")).andExpect(status().isUnauthorized());
        assertThat(customersWithEmail()).isZero();
    }
}
