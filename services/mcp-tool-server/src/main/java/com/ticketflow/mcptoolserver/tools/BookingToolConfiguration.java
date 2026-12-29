package com.ticketflow.mcptoolserver.tools;

import static com.ticketflow.mcptoolserver.tools.ToolDefinitions.IDEMPOTENCY_PATTERN;
import static com.ticketflow.mcptoolserver.tools.ToolDefinitions.UUID_PATTERN;
import static com.ticketflow.mcptoolserver.tools.ToolSchemas.arrayProperty;
import static com.ticketflow.mcptoolserver.tools.ToolSchemas.enumProperty;
import static com.ticketflow.mcptoolserver.tools.ToolSchemas.integerProperty;
import static com.ticketflow.mcptoolserver.tools.ToolSchemas.objectSchema;
import static com.ticketflow.mcptoolserver.tools.ToolSchemas.properties;
import static com.ticketflow.mcptoolserver.tools.ToolSchemas.stringProperty;

import com.ticketflow.mcptoolserver.security.CallerContext;
import com.ticketflow.mcptoolserver.services.BookingIntegrationService;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class BookingToolConfiguration {

    private static final String DISABLED =
            " DISABLED. This write stays blocked until a confirmation is bound to the authenticated user, "
                    + "the exact action and its parameters, with replay protection. "
                    + "A client-supplied userConfirmed flag is not accepted.";

    @Bean
    McpTool createBookingTool(BookingIntegrationService bookings) {
        return tool(bookings::create, ToolDefinitions.define(
                "create_booking",
                "DISABLED. Create a booking with POST /api/v1/bookings. "
                        + "The body is eventId plus lines of ticketTierId and quantity. "
                        + "The caller is the validated token subject, not a customerId argument. "
                        + "Idempotency-Key is required by the booking contract. "
                        + DISABLED,
                objectSchema(properties(
                        "eventId", stringProperty("Event identifier. The booking contract requires a UUID.", UUID_PATTERN),
                        "lines", arrayProperty(
                                "Ticket tiers to reserve. Each line quantity is 1 to 10, each tier appears once, and the order total is at most 10.",
                                objectSchema(properties(
                                        "ticketTierId", stringProperty("Ticket tier identifier. The booking contract requires a UUID.", UUID_PATTERN),
                                        "quantity", integerProperty("Quantity for this tier. The booking contract caps a line at 10.", 1, 10)),
                                        List.of("ticketTierId", "quantity"))),
                        "idempotencyKey", stringProperty("Required Idempotency-Key value.", IDEMPOTENCY_PATTERN)),
                        List.of("eventId", "lines", "idempotencyKey")),
                false, false, false), 40);
    }

    @Bean
    McpTool listMyBookingsTool(BookingIntegrationService bookings) {
        return tool(bookings::mine, ToolDefinitions.define(
                "list_my_bookings",
                "DISABLED. List bookings for the authenticated caller through GET /api/v1/me/bookings. "
                        + "The owner is the validated token subject. This tool does not accept a customer id. "
                        + "The CUSTOMER role is required. Booking reads stay disabled until the Booking controllers land on develop.",
                objectSchema(properties(
                        "status", enumProperty(
                                "Optional booking status filter.",
                                List.of("PENDING_PAYMENT", "CONFIRMED", "EXPIRED", "CANCELLED")),
                        "page", integerProperty("Zero-based page index.", 0, 10_000),
                        "size", integerProperty("Page size. The booking contract caps size at 50.", 1, 50)),
                        List.of()),
                true, false, true), 45);
    }

    @Bean
    McpTool getBookingStatusTool(BookingIntegrationService bookings) {
        return tool(bookings::status, ToolDefinitions.define(
                "get_booking_status",
                "DISABLED. Retrieve one booking with GET /api/v1/bookings/{id}. "
                        + "The booking must belong to the validated token subject. "
                        + "The CUSTOMER role is required. Booking reads stay disabled until the Booking controllers land on develop.",
                objectSchema(properties(
                        "bookingId", stringProperty("Booking identifier. The booking contract requires a UUID.", UUID_PATTERN)),
                        List.of("bookingId")),
                true, false, true), 50);
    }

    @Bean
    McpTool cancelBookingTool(BookingIntegrationService bookings) {
        return tool(bookings::cancel, ToolDefinitions.define(
                "cancel_booking",
                "DISABLED. Cancel a booking with POST /api/v1/bookings/{id}/cancel. "
                        + "The body may contain a reason. The caller is the validated token subject. "
                        + DISABLED,
                objectSchema(properties(
                        "bookingId", stringProperty("Booking identifier. The booking contract requires a UUID.", UUID_PATTERN),
                        "reason", stringProperty("Optional cancellation reason, at most 255 characters."),
                        "idempotencyKey", stringProperty("Optional idempotency key. The cancel contract does not require one.", IDEMPOTENCY_PATTERN)),
                        List.of("bookingId")),
                false, true, false), 60);
    }

    private static McpTool tool(Handler handler, McpSchema.Tool definition, int order) {
        return new AbstractMcpTool(definition, order) {
            @Override
            protected McpSchema.CallToolResult execute(CallerContext caller, ToolArguments arguments) {
                return ToolResults.success("Booking Service", definition.name(), handler.handle(arguments, caller));
            }
        };
    }

    @FunctionalInterface
    private interface Handler {
        Object handle(ToolArguments arguments, CallerContext caller);
    }
}
