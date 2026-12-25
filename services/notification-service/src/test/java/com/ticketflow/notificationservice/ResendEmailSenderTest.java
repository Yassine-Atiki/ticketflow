package com.ticketflow.notificationservice;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import static org.springframework.test.web.client.ExpectedCount.twice;

class ResendEmailSenderTest {
    private final UUID eventId = UUID.randomUUID();
    private final BookingConfirmationEmailPreparer.ConfirmationEmail email =
            new BookingConfirmationEmailPreparer.ConfirmationEmail("client@example.test", "Confirmation", "Reservation confirmee");
    private final RestClient.Builder builder = RestClient.builder().baseUrl("https://api.resend.com");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final ResendEmailSender sender = new ResendEmailSender(builder.build(), "test-key", "ticketflow@example.test");

    @Test
    void sendsTheSameIdempotencyKeyOnEveryRetry() {
        server.expect(twice(), requestTo("https://api.resend.com/emails"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer test-key"))
                .andExpect(header("Idempotency-Key", "booking-confirmed/" + eventId))
                .andExpect(content().json("""
                        {"from":"ticketflow@example.test","to":["client@example.test"],
                         "subject":"Confirmation","text":"Reservation confirmee"}
                        """))
                .andRespond(withSuccess("{\"id\":\"accepted-id\"}", MediaType.APPLICATION_JSON));
        sender.send(eventId, email);
        sender.send(eventId, email);
        server.verify();
    }

    @Test
    void reportsProviderFailureWithoutLeakingResponseDetails() {
        server.expect(requestTo("https://api.resend.com/emails"))
                .andRespond(withServerError().body("private response details"));
        assertThatThrownBy(() -> sender.send(eventId, email)).isInstanceOf(IllegalStateException.class)
                .hasMessage("Email provider request failed");
        server.verify();
    }

    @Test
    void rejectsAResponseWithoutAnAcceptanceIdentifier() {
        server.expect(requestTo("https://api.resend.com/emails"))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> sender.send(eventId, email)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("acceptance identifier");
        server.verify();
    }
}
