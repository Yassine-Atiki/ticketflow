package com.ticketflow.mcptoolserver.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ticketflow.mcptoolserver.clients.BookingServiceClient;
import com.ticketflow.mcptoolserver.clients.CustomerServiceClient;
import com.ticketflow.mcptoolserver.clients.PaymentServiceClient;
import com.ticketflow.mcptoolserver.clients.ServiceInvoker;
import com.ticketflow.mcptoolserver.exceptions.ToolFailureException;
import com.ticketflow.mcptoolserver.security.CallerContext;
import com.ticketflow.mcptoolserver.tools.ToolArguments;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ConsequentialOperationTest {

    private static final CallerContext CALLER = CallerContext.customer(
            "Bearer test-token", "mcp-tool-server", "customer-service", "booking-service", "payment-service");
    private static final String EVENT_ID = "e4f5a6b7-c8d9-4e0f-a1b2-c3d4e5f6a7b8";
    private static final String TIER_ID = "f1e2d3c4-b5a6-4978-8695-a4b3c2d1e0f9";
    private static final String BOOKING_ID = "b3e1f9a0-1c2d-4e5f-8a9b-0c1d2e3f4a5b";

    @Test
    void createBookingDoesNotCallTheServiceEvenWithAClientConfirmationFlag() {
        RecordingInvoker invoker = new RecordingInvoker();
        BookingIntegrationService bookings = new BookingIntegrationService(new BookingServiceClient(invoker));

        assertThatThrownBy(() -> bookings.create(new ToolArguments(bookingArguments()), CALLER))
                .isInstanceOf(ToolFailureException.class)
                .extracting(ex -> ((ToolFailureException) ex).failure().code())
                .isEqualTo("CONFIRMATION_UNAVAILABLE");
        assertThat(invoker.calls).isEmpty();
    }

    @Test
    void createBookingRequiresAValidatedCallerBeforeRefusingTheWrite() {
        RecordingInvoker invoker = new RecordingInvoker();
        BookingIntegrationService bookings = new BookingIntegrationService(new BookingServiceClient(invoker));

        assertThatThrownBy(() -> bookings.create(new ToolArguments(bookingArguments()), CallerContext.anonymous()))
                .isInstanceOf(ToolFailureException.class)
                .extracting(ex -> ((ToolFailureException) ex).failure().code())
                .isEqualTo("AUTHENTICATION_FAILED");
        assertThat(invoker.calls).isEmpty();
    }

    @Test
    void cancelBookingDoesNotCallTheService() {
        RecordingInvoker invoker = new RecordingInvoker();
        BookingIntegrationService bookings = new BookingIntegrationService(new BookingServiceClient(invoker));

        assertThatThrownBy(() -> bookings.cancel(
                new ToolArguments(Map.of("bookingId", BOOKING_ID, "reason", "changed plans")), CALLER))
                .isInstanceOf(ToolFailureException.class)
                .extracting(ex -> ((ToolFailureException) ex).failure().code())
                .isEqualTo("CONFIRMATION_UNAVAILABLE");
        assertThat(invoker.calls).isEmpty();
    }

    @Test
    void paymentReadsRequireACustomerTokenForPaymentService() {
        RecordingInvoker invoker = new RecordingInvoker();
        PaymentIntegrationService payments = payments(invoker);
        CallerContext mcpOnly = CallerContext.customer("Bearer mcp-only", "mcp-tool-server");

        assertThatThrownBy(() -> payments.status(new ToolArguments(Map.of("paymentId", BOOKING_ID)), mcpOnly))
                .isInstanceOf(ToolFailureException.class)
                .extracting(ex -> ((ToolFailureException) ex).failure().code())
                .isEqualTo("AUTHENTICATION_FAILED");
        assertThatThrownBy(() -> payments.byBooking(new ToolArguments(Map.of("bookingId", BOOKING_ID)), CallerContext.anonymous()))
                .isInstanceOf(ToolFailureException.class)
                .extracting(ex -> ((ToolFailureException) ex).failure().code())
                .isEqualTo("AUTHENTICATION_FAILED");
        assertThat(invoker.calls).isEmpty();
    }

    @Test
    void paymentReadsRejectAnAdminOnlyToken() {
        RecordingInvoker invoker = new RecordingInvoker();
        PaymentIntegrationService payments = payments(invoker);
        CallerContext admin = caller("Bearer admin-token", "admin-subject", java.util.Set.of("ADMIN"));

        assertThatThrownBy(() -> payments.status(new ToolArguments(Map.of("paymentId", BOOKING_ID)), admin))
                .isInstanceOf(ToolFailureException.class)
                .extracting(ex -> ((ToolFailureException) ex).failure().code())
                .isEqualTo("AUTHENTICATION_FAILED");
        assertThatThrownBy(() -> payments.byBooking(new ToolArguments(Map.of("bookingId", BOOKING_ID)), admin))
                .isInstanceOf(ToolFailureException.class)
                .extracting(ex -> ((ToolFailureException) ex).failure().code())
                .isEqualTo("AUTHENTICATION_FAILED");
        assertThat(invoker.calls).isEmpty();
    }

    @Test
    void paymentReadsAllowCustomerAndCustomerAdminTokens() {
        RecordingInvoker customerInvoker = new RecordingInvoker();
        payments(customerInvoker).status(new ToolArguments(Map.of("paymentId", BOOKING_ID)), CALLER);
        assertThat(customerInvoker.calls).extracting(RecordingInvoker.Call::operation).containsExactly("status", "status");

        RecordingInvoker combinedInvoker = new RecordingInvoker();
        CallerContext customerAdmin = caller(
                "Bearer customer-admin-token", "test-subject", java.util.Set.of("CUSTOMER", "ADMIN"));
        payments(combinedInvoker).byBooking(new ToolArguments(Map.of("bookingId", BOOKING_ID)), customerAdmin);
        assertThat(combinedInvoker.calls).extracting(RecordingInvoker.Call::operation).containsExactly("status", "byBooking");
    }

    @Test
    void paymentReadsRejectATechnicalIdentity() {
        RecordingInvoker invoker = new RecordingInvoker();
        CallerContext technical = new CallerContext(
                "Bearer technical-token",
                "assistant-subject",
                List.of("mcp-tool-server", "payment-service", "booking-service"),
                java.util.Set.of(),
                true);

        assertThatThrownBy(() -> payments(invoker).status(new ToolArguments(Map.of("paymentId", BOOKING_ID)), technical))
                .isInstanceOf(ToolFailureException.class)
                .extracting(ex -> ((ToolFailureException) ex).failure().code())
                .isEqualTo("AUTHENTICATION_FAILED");
        assertThat(invoker.calls).isEmpty();
    }

    @Test
    void initiatePaymentDoesNotSendCredentialsOrReachPaymentService() {
        RecordingInvoker invoker = new RecordingInvoker();
        PaymentIntegrationService payments = payments(invoker);

        assertThatThrownBy(() -> payments.initiate(new ToolArguments(Map.of(
                "bookingId", BOOKING_ID,
                "idempotencyKey", "p".repeat(255),
                "cardNumber", "4242424242424242",
                "cvv", "123")), CALLER))
                .isInstanceOf(ToolFailureException.class)
                .extracting(ex -> ((ToolFailureException) ex).failure().code())
                .isEqualTo("CONFIRMATION_UNAVAILABLE");
        assertThat(invoker.calls).isEmpty();
    }

    @Test
    void updatePreferencesDoesNotCallTheService() {
        RecordingInvoker invoker = new RecordingInvoker();
        CustomerIntegrationService customers = new CustomerIntegrationService(new CustomerServiceClient(invoker));

        assertThatThrownBy(() -> customers.preferencesPut(new ToolArguments(Map.of(
                "language", "fr",
                "notificationChannel", "EMAIL")), CALLER))
                .isInstanceOf(ToolFailureException.class)
                .extracting(ex -> ((ToolFailureException) ex).failure().code())
                .isEqualTo("CONFIRMATION_UNAVAILABLE");
        assertThat(invoker.calls).isEmpty();
    }

    @Test
    void customerProfileUsesTheAuthenticatedCaller() {
        RecordingInvoker invoker = new RecordingInvoker();
        CustomerIntegrationService customers = new CustomerIntegrationService(new CustomerServiceClient(invoker));

        customers.profile(new ToolArguments(Map.of()), CALLER);

        assertThat(invoker.calls).extracting(RecordingInvoker.Call::operation).containsExactly("profile");
        assertThat(invoker.pathVariables).containsExactly(Map.of());
    }

    private static PaymentIntegrationService payments(RecordingInvoker invoker) {
        return new PaymentIntegrationService(new PaymentServiceClient(invoker), new BookingServiceClient(invoker));
    }

    private static CallerContext caller(String authorization, String subject, java.util.Set<String> roles) {
        return new CallerContext(
                authorization,
                subject,
                List.of("mcp-tool-server", "booking-service", "payment-service"),
                roles,
                true);
    }

    private static Map<String, Object> bookingArguments() {
        return Map.of(
                "eventId", EVENT_ID,
                "lines", List.of(Map.of("ticketTierId", TIER_ID, "quantity", 2)),
                "idempotencyKey", "idem-1");
    }

    private static final class RecordingInvoker implements ServiceInvoker {

        private final List<Call> calls = new ArrayList<>();
        private final List<Map<String, String>> pathVariables = new ArrayList<>();

        @Override
        public Object invoke(
                String serviceKey,
                String operationName,
                Map<String, String> pathVariables,
                Map<String, Object> arguments,
                CallerContext caller,
                String idempotencyKey) {
            calls.add(new Call(operationName, arguments, idempotencyKey));
            this.pathVariables.add(pathVariables);
            return Map.of("accepted", true, "bookingId", BOOKING_ID);
        }

        private record Call(String operation, Map<String, Object> arguments, String idempotencyKey) {
        }
    }
}
