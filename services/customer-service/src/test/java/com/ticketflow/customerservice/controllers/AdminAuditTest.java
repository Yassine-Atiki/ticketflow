package com.ticketflow.customerservice.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class AdminAuditTest {

    @Autowired
    MockMvc mvc;

    private static JwtRequestPostProcessor user(String subject, String role) {
        return jwt().jwt(j -> j.subject(subject))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    @Test
    void adminActionIsLoggedWithoutPersonalData(CapturedOutput output) throws Exception {
        String correlationId = UUID.randomUUID().toString();
        String email = UUID.randomUUID() + "@example.com";
        mvc.perform(post("/api/customers").with(user("audit-admin", "ADMIN"))
                        .header("X-Correlation-Id", correlationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firstName\":\"Audit\",\"lastName\":\"Test\",\"email\":\"" + email + "\"}"))
                .andExpect(status().isCreated());

        String line = output.getOut().lines()
                .filter(l -> l.contains("action=CUSTOMER_CREATE actor=audit-admin"))
                .findFirst().orElseThrow();
        assertThat(line).contains("correlationId=" + correlationId).doesNotContain(email);
    }

    @Test
    void invalidCorrelationIdIsNotLogged(CapturedOutput output) throws Exception {
        mvc.perform(get("/api/customers").with(user("audit-reader", "ADMIN"))
                        .header("X-Correlation-Id", "fake-value"))
                .andExpect(status().isOk());

        assertThat(output.getOut())
                .containsPattern("action=CUSTOMER_LIST actor=audit-reader resource=customers correlationId=[0-9a-f-]{36}")
                .doesNotContain("fake-value");
    }

    @Test
    void refusedRequestIsNotLoggedAsDone(CapturedOutput output) throws Exception {
        mvc.perform(delete("/api/customers/1").with(user("audit-intruder", "CUSTOMER")))
                .andExpect(status().isForbidden());

        assertThat(output.getOut()).doesNotContain("actor=audit-intruder");
    }
}
