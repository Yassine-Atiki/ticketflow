package com.ticketflow.mcptoolserver.tools;

import static com.ticketflow.mcptoolserver.tools.ToolDefinitions.DATE_PATTERN;
import static com.ticketflow.mcptoolserver.tools.ToolDefinitions.UUID_PATTERN;
import static com.ticketflow.mcptoolserver.tools.ToolSchemas.integerProperty;
import static com.ticketflow.mcptoolserver.tools.ToolSchemas.longProperty;
import static com.ticketflow.mcptoolserver.tools.ToolSchemas.numberProperty;
import static com.ticketflow.mcptoolserver.tools.ToolSchemas.objectSchema;
import static com.ticketflow.mcptoolserver.tools.ToolSchemas.properties;
import static com.ticketflow.mcptoolserver.tools.ToolSchemas.stringProperty;

import com.ticketflow.mcptoolserver.security.CallerContext;
import com.ticketflow.mcptoolserver.services.EventIntegrationService;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class EventToolConfiguration {

    @Bean
    McpTool searchEventsTool(EventIntegrationService events) {
        return tool(events::search, ToolDefinitions.define(
                "search_events",
                "AVAILABLE. Search published events with GET /api/v1/events. "
                        + "Query names match Event Service: q, categoryId, city, dateFrom, dateTo, minPrice, maxPrice, page, size and sort. "
                        + "The catalog is public; the MCP token is not forwarded to Event Service.",
                objectSchema(properties(
                        "q", stringProperty("Keyword matched by Event Service query parameter q."),
                        "categoryId", longProperty(
                                "Category id. Event Service declares this field as a positive int64.",
                                1, Long.MAX_VALUE),
                        "city", stringProperty("City filter."),
                        "dateFrom", stringProperty("Inclusive start date in YYYY-MM-DD form.", DATE_PATTERN),
                        "dateTo", stringProperty("Inclusive end date in YYYY-MM-DD form.", DATE_PATTERN),
                        "minPrice", numberProperty("Minimum cheapest ticket price.", 0),
                        "maxPrice", numberProperty("Maximum cheapest ticket price.", 0),
                        "page", integerProperty("Zero-based page index.", 0, 10_000),
                        "size", integerProperty("Page size.", 1, 100),
                        "sort", stringProperty("Sort expression, for example startDate,asc.")),
                        List.of()),
                true, false, true), 10);
    }

    @Bean
    McpTool getEventDetailsTool(EventIntegrationService events) {
        return tool(events::details, ToolDefinitions.define(
                "get_event_details",
                "AVAILABLE. Retrieve one event from GET /api/v1/events/{id}. "
                        + "The catalog is public; the MCP token is not forwarded to Event Service.",
                objectSchema(properties(
                        "eventId", stringProperty("Event identifier. Event Service requires a UUID.", UUID_PATTERN)),
                        List.of("eventId")),
                true, false, true), 20);
    }

    private static McpTool tool(Handler handler, McpSchema.Tool definition, int order) {
        return new AbstractMcpTool(definition, order) {
            @Override
            protected McpSchema.CallToolResult execute(CallerContext caller, ToolArguments arguments) {
                return ToolResults.success("Event Service", definition.name(), handler.handle(arguments, caller));
            }
        };
    }

    @FunctionalInterface
    private interface Handler {
        Object handle(ToolArguments arguments, CallerContext caller);
    }
}
