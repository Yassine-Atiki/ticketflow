package com.ticketflow.mcptoolserver.tools;

import static com.ticketflow.mcptoolserver.tools.ToolDefinitions.PAYMENT_PROVIDER_PATTERN;
import static com.ticketflow.mcptoolserver.tools.ToolDefinitions.UUID_PATTERN;
import static com.ticketflow.mcptoolserver.tools.ToolSchemas.boundedString;
import static com.ticketflow.mcptoolserver.tools.ToolSchemas.objectSchema;
import static com.ticketflow.mcptoolserver.tools.ToolSchemas.properties;
import static com.ticketflow.mcptoolserver.tools.ToolSchemas.stringProperty;

import com.ticketflow.mcptoolserver.security.CallerContext;
import com.ticketflow.mcptoolserver.services.PaymentIntegrationService;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class PaymentToolConfiguration {

    private static final String WRITE_DISABLED =
            " DISABLED. This write stays blocked until a confirmation is bound to the authenticated user, "
                    + "the exact action and its parameters, with replay protection. "
                    + "A client-supplied userConfirmed flag is not accepted.";
    private static final String READ_DISABLED =
            " DISABLED. Payment reads stay disabled until Payment controllers land on develop. "
                    + "Personal Payment tools require realm role CUSTOMER, audience payment-service, and booking ownership. "
                    + "An ADMIN role does not grant access and does not bypass the owner check.";

    @Bean
    McpTool initiatePaymentTool(PaymentIntegrationService payments) {
        return tool(payments::initiate, ToolDefinitions.define(
                "initiate_payment",
                "DISABLED. Initiate payment with POST /api/payments. "
                        + "The body is bookingId and an optional provider. The amount comes from the booking. "
                        + "Idempotency-Key is required by the payment contract. "
                        + "The caller must be an authenticated CUSTOMER whose token audience includes payment-service. "
                        + "Card numbers, CVV and other payment credentials are rejected. "
                        + "A successful tool result would mean Payment Service accepted the request, not that money was captured."
                        + WRITE_DISABLED,
                objectSchema(properties(
                        "bookingId", stringProperty("Booking identifier. The payment contract requires a UUID.", UUID_PATTERN),
                        "provider", stringProperty(
                                "Optional payment provider. PaymentRequest accepts 1 to 40 letters, digits, underscores or hyphens. The example is SIMULATED.",
                                PAYMENT_PROVIDER_PATTERN),
                        "idempotencyKey", boundedString(
                                "Required Idempotency-Key value. The payment contract allows 1 to 255 characters.",
                                1,
                                255)),
                        List.of("bookingId", "idempotencyKey")),
                false, false, false), 70);
    }

    @Bean
    McpTool getPaymentStatusTool(PaymentIntegrationService payments) {
        return tool(payments::status, ToolDefinitions.define(
                "get_payment_status",
                "DISABLED. Retrieve one payment with GET /api/payments/{id}. "
                        + "The caller must be an authenticated CUSTOMER whose token audience includes payment-service and booking-service. "
                        + "Ownership is always checked against the booking owner, including when the token also has ADMIN. "
                        + "The returned status is not interpreted as capture."
                        + READ_DISABLED,
                objectSchema(properties(
                        "paymentId", stringProperty("Payment identifier. The payment contract requires a UUID.", UUID_PATTERN)),
                        List.of("paymentId")),
                true, false, true), 80);
    }

    @Bean
    McpTool getPaymentsByBookingTool(PaymentIntegrationService payments) {
        return tool(payments::byBooking, ToolDefinitions.define(
                "get_payments_by_booking",
                "DISABLED. List payments for a booking with GET /api/payments/booking/{bookingId}. "
                        + "The caller must be an authenticated CUSTOMER whose token audience includes payment-service and booking-service. "
                        + "Ownership is always checked against the booking owner, including when the token also has ADMIN. "
                        + "The returned statuses are not interpreted as capture."
                        + READ_DISABLED,
                objectSchema(properties(
                        "bookingId", stringProperty(
                                "Booking identifier. The payment contract requires a UUID.",
                                UUID_PATTERN)),
                        List.of("bookingId")),
                true, false, true), 85);
    }

    private static McpTool tool(Handler handler, McpSchema.Tool definition, int order) {
        return new AbstractMcpTool(definition, order) {
            @Override
            protected McpSchema.CallToolResult execute(CallerContext caller, ToolArguments arguments) {
                return ToolResults.success("Payment Service", definition.name(), handler.handle(arguments, caller));
            }
        };
    }

    @FunctionalInterface
    private interface Handler {
        Object handle(ToolArguments arguments, CallerContext caller);
    }
}
