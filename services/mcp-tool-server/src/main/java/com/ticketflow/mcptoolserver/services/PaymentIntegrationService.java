package com.ticketflow.mcptoolserver.services;

import com.ticketflow.mcptoolserver.clients.BookingServiceClient;
import com.ticketflow.mcptoolserver.clients.PaymentServiceClient;
import com.ticketflow.mcptoolserver.exceptions.ToolFailure;
import com.ticketflow.mcptoolserver.exceptions.ToolFailureException;
import com.ticketflow.mcptoolserver.security.CallerContext;
import com.ticketflow.mcptoolserver.tools.ToolArguments;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Service;

@Service
public class PaymentIntegrationService {

    private final PaymentServiceClient payments;
    private final BookingServiceClient bookings;

    public PaymentIntegrationService(PaymentServiceClient payments, BookingServiceClient bookings) {
        this.payments = payments;
        this.bookings = bookings;
    }

    public Object initiate(ToolArguments arguments, CallerContext caller) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("bookingId", arguments.requiredUuid("bookingId"));
        String provider = arguments.optionalPaymentProvider();
        if (provider != null) {
            fields.put("provider", provider);
        }
        String idempotencyKey = arguments.requiredPaymentIdempotencyKey();
        requirePersonalPaymentCaller(caller, "initiate");
        arguments.requireConfirmation("initiate_payment");
        return payments.initiate(fields, caller, idempotencyKey);
    }

    public Object status(ToolArguments arguments, CallerContext caller) {
        String paymentId = arguments.requiredUuid("paymentId");
        requirePersonalPaymentRead(caller, "status");
        Object payment = payments.status(paymentId, caller);
        requireOwnedBooking(bookingIdOf(payment), caller, "status");
        return payment;
    }

    public Object byBooking(ToolArguments arguments, CallerContext caller) {
        String bookingId = arguments.requiredUuid("bookingId");
        requirePersonalPaymentRead(caller, "byBooking");
        requireOwnedBooking(bookingId, caller, "byBooking");
        return payments.byBooking(bookingId, caller);
    }

    private static void requirePersonalPaymentCaller(CallerContext caller, String operation) {
        caller.requireCustomer("Payment Service", operation);
        caller.requireAudience("Payment Service", operation, "payment-service");
    }

    private static void requirePersonalPaymentRead(CallerContext caller, String operation) {
        requirePersonalPaymentCaller(caller, operation);
        caller.requireAudience("Booking Service", operation, "booking-service");
    }

    /**
     * Payment Service treats any ADMIN role as an administrative reader and skips
     * owner checks. PaymentResponse also omits customerId, so MCP cannot filter the
     * payload. Personal tools therefore confirm the booking belongs to the JWT
     * subject. Booking Service looks up {@code findByIdAndCustomerId} and does not
     * grant ADMIN a bypass.
     */
    private void requireOwnedBooking(String bookingId, CallerContext caller, String operation) {
        if (bookingId == null || bookingId.isBlank()) {
            throw new ToolFailureException(ToolFailure.unexpectedResponse(
                    "Payment Service",
                    operation,
                    "Payment Service did not return a booking identifier, so ownership could not be confirmed."));
        }
        bookings.status(bookingId, caller);
    }

    private static String bookingIdOf(Object payment) {
        if (payment instanceof Map<?, ?> map) {
            Object bookingId = map.get("bookingId");
            if (bookingId instanceof String text && !text.isBlank()) {
                return text;
            }
        }
        throw new ToolFailureException(ToolFailure.unexpectedResponse(
                "Payment Service",
                "status",
                "Payment Service did not return a booking identifier, so ownership could not be confirmed."));
    }
}
