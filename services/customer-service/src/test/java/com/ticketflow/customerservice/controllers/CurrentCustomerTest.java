package com.ticketflow.customerservice.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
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
import org.springframework.web.server.ResponseStatusException;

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

    @Test
    void deletedAccountCannotLinkAnotherProfile() throws Exception {
        mvc.perform(put("/api/customers/me").with(token(subject, email, true))).andExpect(status().isOk());
        customers.delete(identities.findCustomerBySubject(subject).orElseThrow().getId());
        String otherEmail = "other-" + email;
        customers.create(new CustomerRequest("Other", "Profile", otherEmail, null));

        mvc.perform(put("/api/customers/me").with(token(subject, otherEmail, true)))
                .andExpect(status().isConflict());
        assertThat(identities.findCustomerBySubject(subject)).isEmpty();
    }

    private Customer existingCustomer() {
        return customers.create(new CustomerRequest("Sara", "Existing", email, null));
    }

    private int customersWithEmail() {
        return jdbc.queryForObject("select count(*) from customers where email = ?", Integer.class, email);
    }

    @Test
    void putCreatesTheProfileOnlyOnceAndGetReadsIt() throws Exception {
        for (int i = 0; i < 2; i++) {
            mvc.perform(put("/api/customers/me").with(token(subject, email.toUpperCase(), true)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.email").value(email));
        }
        mvc.perform(get("/api/customers/me").with(token(subject, email, true)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.firstName").value("Sara"));
        assertThat(customersWithEmail()).isEqualTo(1);
    }

    @Test
    void getNeverCreatesAProfile() throws Exception {
        mvc.perform(get("/api/customers/me").with(token(subject, email, true)))
                .andExpect(status().isNotFound());
        assertThat(customersWithEmail()).isZero();
    }

    @Test
    void putLinksTheExistingProfile() throws Exception {
        Customer sara = existingCustomer();
        mvc.perform(put("/api/customers/me").with(token(subject, email, true)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(sara.getId()));
    }

    @Test
    void unverifiedEmailNeitherCreatesNorLinks() throws Exception {
        mvc.perform(put("/api/customers/me").with(token(subject, email, false)))
                .andExpect(status().isForbidden());
        assertThat(customersWithEmail()).isZero();
        existingCustomer();
        mvc.perform(put("/api/customers/me").with(token(subject, email, false)))
                .andExpect(status().isForbidden());
        assertThat(identities.findCustomerBySubject(subject)).isEmpty();
    }

    @Test
    void profileLinkedToAnotherSubjectIsNotShared() throws Exception {
        identities.save(new CustomerIdentity(UUID.randomUUID().toString(), existingCustomer()));
        mvc.perform(put("/api/customers/me").with(token(subject, email, true)))
                .andExpect(status().isConflict());
    }

    @Test
    void deletedCustomerIsNotRecreated() throws Exception {
        mvc.perform(put("/api/customers/me").with(token(subject, email, true))).andExpect(status().isOk());
        customers.delete(identities.findCustomerBySubject(subject).orElseThrow().getId());

        // same account, even with another email, and another account with the same email
        mvc.perform(put("/api/customers/me").with(token(subject, "new-" + email, true)))
                .andExpect(status().isConflict());
        mvc.perform(put("/api/customers/me").with(token(UUID.randomUUID().toString(), email, true)))
                .andExpect(status().isConflict());
        assertThat(customersWithEmail()).isZero();
    }

    @Test
    void customerRecreatedByAnAdminCanBeLinkedAgain() throws Exception {
        mvc.perform(put("/api/customers/me").with(token(subject, email, true))).andExpect(status().isOk());
        customers.delete(identities.findCustomerBySubject(subject).orElseThrow().getId());
        Customer again = existingCustomer();
        assertThat(jdbc.queryForObject("select count(*) from deleted_accounts where marker = ?",
                Integer.class, "sub:" + subject)).isZero();
        mvc.perform(put("/api/customers/me").with(token(subject, email, true)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(again.getId()));
    }

    @Test
    void unverifiedEmailIsRefusedEvenWithAnExistingProfile() throws Exception {
        mvc.perform(put("/api/customers/me").with(token(subject, email, true))).andExpect(status().isOk());
        mvc.perform(put("/api/customers/me").with(token(subject, email, false)))
                .andExpect(status().isForbidden());
    }

    @Test
    void emailOfALinkedProfileComesFromKeycloak() throws Exception {
        mvc.perform(put("/api/customers/me").with(token(subject, email, true))).andExpect(status().isOk());
        Long id = identities.findCustomerBySubject(subject).orElseThrow().getId();

        assertThatThrownBy(() -> customers.update(id,
                new CustomerRequest("Sara", "Test", "other-" + email, null)))
                .isInstanceOf(ResponseStatusException.class);
        customers.update(id, new CustomerRequest("New", "Name", email, "0600"));

        mvc.perform(put("/api/customers/me").with(token(subject, "new-" + email, true)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("new-" + email))
                .andExpect(jsonPath("$.firstName").value("New"));
    }

    @Test
    void tokenWithoutEmailIs422() throws Exception {
        mvc.perform(put("/api/customers/me").with(jwt().jwt(j -> j.subject(subject))
                        .authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"))))
                .andExpect(status().is(422));
    }

    @Test
    void meRequiresTheCustomerRole() throws Exception {
        mvc.perform(get("/api/customers/me")).andExpect(status().isUnauthorized());
        mvc.perform(head("/api/customers/me")).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/customers/me")).andExpect(status().isUnauthorized());
        for (String role : new String[] {"ROLE_ADMIN", "ROLE_ORGANIZER"}) {
            mvc.perform(get("/api/customers/me").with(jwt().jwt(j -> j.subject(subject).claim("email", email))
                            .authorities(new SimpleGrantedAuthority(role))))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(delete("/api/customers/me")).andExpect(status().isUnauthorized());
        assertThat(customersWithEmail()).isZero();
    }
}
