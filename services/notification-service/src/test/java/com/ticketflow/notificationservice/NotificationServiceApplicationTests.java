package com.ticketflow.notificationservice;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class NotificationServiceApplicationTests {

    @LocalServerPort
    private int port;

    @Test
    void servesSwaggerUiAndDocumentsHealth() throws Exception {
        var baseUri = URI.create("http://localhost:" + port);
        var docs = HttpRequest.newBuilder(baseUri.resolve("/v3/api-docs")).build();
        var ui = HttpRequest.newBuilder(baseUri.resolve("/swagger-ui/index.html")).build();

        try (var client = HttpClient.newHttpClient()) {
            var docsResponse = client.send(docs, HttpResponse.BodyHandlers.ofString());
            assertThat(docsResponse.statusCode()).isEqualTo(200);
            assertThat(docsResponse.body()).contains("TicketFlow Notification Service", "\"/actuator/health\"");

            var uiResponse = client.send(ui, HttpResponse.BodyHandlers.ofString());
            assertThat(uiResponse.statusCode()).isEqualTo(200);
            assertThat(uiResponse.body()).contains("Swagger UI");
        }
    }

    @Test
    void bootsWithoutAnyInternalIntegrationAndTheirFeignClients() {
        var context = new org.springframework.boot.SpringApplication(
                NotificationServiceApplication.class).run(new String[]{
                "--spring.cloud.config.enabled=false",
                "--eureka.client.enabled=false",
                "--server.port=0"
        });
        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                            context.getBean(com.ticketflow.notificationservice.client.BookingNotificationClient.class))
                    .isInstanceOf(Exception.class);
            org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                            context.getBean(com.ticketflow.notificationservice.client.CustomerClient.class))
                    .isInstanceOf(Exception.class);
            org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                            context.getBean(com.ticketflow.notificationservice.client.EventNotificationClient.class))
                    .isInstanceOf(Exception.class);
        } finally {
            context.close();
        }
    }

    @Test
    void deniesUnrecognizedHttpPathsWhenTheIntegrationIsDisabled() throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/internal/customers/x"))
                .GET()
                .build();
        try (var client = HttpClient.newHttpClient()) {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(403);
        }
    }

    @Test
    void reportsHealthyOverHttpWithoutExternalServices() throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health"))
                .GET()
                .build();

        try (var client = HttpClient.newHttpClient()) {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).contains("\"status\":\"UP\"");
        }
    }
}
