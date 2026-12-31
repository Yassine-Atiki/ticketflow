package com.ticketflow.notificationservice;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class NotificationServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(NotificationServiceApplication.class, args);
    }

    @Bean
    OpenAPI notificationOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("TicketFlow Notification Service")
                        .version("0.0.1-SNAPSHOT")
                        .description("Technical HTTP endpoints for the TicketFlow notification service."))
                .path("/actuator/health", new PathItem().get(new Operation()
                        .addTagsItem("Health")
                        .summary("Check notification service health")
                        .responses(new ApiResponses()
                                .addApiResponse("200", new ApiResponse().description("Health status"))
                                .addApiResponse("503", new ApiResponse().description("Service unavailable")))));
    }
}
