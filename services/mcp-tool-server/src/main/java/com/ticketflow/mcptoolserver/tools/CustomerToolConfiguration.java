package com.ticketflow.mcptoolserver.tools;

import static com.ticketflow.mcptoolserver.tools.ToolSchemas.enumProperty;
import static com.ticketflow.mcptoolserver.tools.ToolSchemas.objectSchema;
import static com.ticketflow.mcptoolserver.tools.ToolSchemas.properties;

import com.ticketflow.mcptoolserver.security.CallerContext;
import com.ticketflow.mcptoolserver.services.CustomerIntegrationService;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class CustomerToolConfiguration {

    @Bean
    McpTool getCustomerProfileTool(CustomerIntegrationService customers) {
        return new AbstractMcpTool(ToolDefinitions.define(
                "get_customer_profile",
                "AVAILABLE. Retrieve the authenticated customer profile from GET /api/customers/me. "
                        + "The owner is the validated token subject. This tool does not accept a customerId. "
                        + "The CUSTOMER role and a token audience that includes customer-service are required. "
                        + "The response contains id, firstName, lastName, email, phone and createdAt.",
                objectSchema(properties(), List.of()),
                true, false, true), 90) {
            @Override
            protected McpSchema.CallToolResult execute(CallerContext caller, ToolArguments arguments) {
                return ToolResults.success(
                        "Customer Service",
                        "get_customer_profile",
                        customers.profile(arguments, caller));
            }
        };
    }

    @Bean
    McpTool getCustomerPreferencesTool(CustomerIntegrationService customers) {
        return new AbstractMcpTool(ToolDefinitions.define(
                "get_customer_preferences",
                "AVAILABLE. Retrieve preferences for the authenticated customer. "
                        + "The server reads GET /api/customers/me, then GET /api/customers/{id}/preferences. "
                        + "This tool does not accept a customerId. "
                        + "The response fields are customerId, language and notificationChannel.",
                objectSchema(properties(), List.of()),
                true, false, true), 95) {
            @Override
            protected McpSchema.CallToolResult execute(CallerContext caller, ToolArguments arguments) {
                return ToolResults.success(
                        "Customer Service",
                        "get_customer_preferences",
                        customers.preferencesGet(arguments, caller));
            }
        };
    }

    @Bean
    McpTool updateCustomerPreferencesTool(CustomerIntegrationService customers) {
        return new AbstractMcpTool(ToolDefinitions.define(
                "update_customer_preferences",
                "DISABLED. PUT /api/customers/{id}/preferences stays blocked until a confirmation is bound "
                        + "to the authenticated user, the exact action and its parameters, with replay protection. "
                        + "A client-supplied userConfirmed flag is not accepted. "
                        + "language is fr, en or ar. notificationChannel is EMAIL or TELEGRAM.",
                objectSchema(properties(
                        "language", enumProperty("Preference language.", List.of("fr", "en", "ar")),
                        "notificationChannel", enumProperty(
                                "Notification channel.",
                                List.of("EMAIL", "TELEGRAM"))),
                        List.of("language", "notificationChannel")),
                false, false, false), 100) {
            @Override
            protected McpSchema.CallToolResult execute(CallerContext caller, ToolArguments arguments) {
                return ToolResults.success(
                        "Customer Service",
                        "update_customer_preferences",
                        customers.preferencesPut(arguments, caller));
            }
        };
    }
}
