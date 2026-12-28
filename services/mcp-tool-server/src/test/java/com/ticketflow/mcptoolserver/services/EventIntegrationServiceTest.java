package com.ticketflow.mcptoolserver.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ticketflow.mcptoolserver.clients.EventServiceClient;
import com.ticketflow.mcptoolserver.clients.ServiceInvoker;
import com.ticketflow.mcptoolserver.exceptions.ToolFailureException;
import com.ticketflow.mcptoolserver.security.CallerContext;
import com.ticketflow.mcptoolserver.tools.ToolArguments;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EventIntegrationServiceTest {

    @Test
    void searchForwardsThePublishedSortParameter() {
        CapturingInvoker invoker = new CapturingInvoker();
        EventIntegrationService events = new EventIntegrationService(new EventServiceClient(invoker));

        events.search(new ToolArguments(Map.of("q", "jazz", "sort", "startDate,asc")), CallerContext.anonymous());

        assertThat(invoker.operation).isEqualTo("search");
        assertThat(invoker.arguments).containsEntry("q", "jazz").containsEntry("sort", "startDate,asc");
    }

    @Test
    void searchForwardsACategoryIdAboveIntegerMaxValue() {
        CapturingInvoker invoker = new CapturingInvoker();
        EventIntegrationService events = new EventIntegrationService(new EventServiceClient(invoker));
        long categoryId = 2147483648L;

        events.search(new ToolArguments(Map.of("categoryId", categoryId)), CallerContext.anonymous());

        assertThat(invoker.arguments).containsEntry("categoryId", categoryId);
    }

    @Test
    void searchForwardsPublishedPriceFilters() {
        CapturingInvoker invoker = new CapturingInvoker();
        EventIntegrationService events = new EventIntegrationService(new EventServiceClient(invoker));

        events.search(new ToolArguments(Map.of("minPrice", 100, "maxPrice", 200.5)), CallerContext.anonymous());

        assertThat(invoker.arguments).containsEntry("minPrice", 100.0).containsEntry("maxPrice", 200.5);
    }

    @Test
    void searchRejectsAnInvertedPriceRange() {
        EventIntegrationService events = new EventIntegrationService(new EventServiceClient(new CapturingInvoker()));

        assertThatThrownBy(() -> events.search(
                new ToolArguments(Map.of("minPrice", 90, "maxPrice", 80)), CallerContext.anonymous()))
                .isInstanceOf(ToolFailureException.class)
                .hasMessageContaining("minPrice");
    }

    @Test
    void eventDetailsRejectsANonUuid() {
        EventIntegrationService events = new EventIntegrationService(new EventServiceClient(new CapturingInvoker()));

        assertThatThrownBy(() -> events.details(new ToolArguments(Map.of("eventId", "abc")), CallerContext.anonymous()))
                .isInstanceOf(ToolFailureException.class)
                .hasMessageContaining("UUID");
    }

    private static final class CapturingInvoker implements ServiceInvoker {

        private String operation;
        private Map<String, Object> arguments;

        @Override
        public Object invoke(
                String serviceKey,
                String operationName,
                Map<String, String> pathVariables,
                Map<String, Object> arguments,
                CallerContext caller,
                String idempotencyKey) {
            this.operation = operationName;
            this.arguments = arguments;
            return Map.of();
        }
    }
}
