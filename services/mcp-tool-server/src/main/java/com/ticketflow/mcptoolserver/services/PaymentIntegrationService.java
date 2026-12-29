package com.ticketflow.mcptoolserver.services;

import com.ticketflow.mcptoolserver.clients.PaymentServiceClient;
import com.ticketflow.mcptoolserver.security.CallerContext;
import com.ticketflow.mcptoolserver.tools.ToolArguments;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Service;

@Service
public class PaymentIntegrationService {

    private final PaymentServiceClient payments;

    public PaymentIntegrationService(PaymentServiceClient payments) {
        this.payments = payments;
    }

    public Object initiate(ToolArguments arguments, CallerContext caller) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("bookingId", arguments.requiredUuid("bookingId"));
        String provider = arguments.optionalPaymentProvider();
        if (provider != null) {
            fields.put("provider", provider);
        }
        String idempotencyKey = arguments.requiredPaymentIdempotencyKey();
        requirePaymentCaller(caller, "initiate");
        arguments.requireConfirmation("initiate_payment");
        return payments.initiate(fields, caller, idempotencyKey);
    }

    public Object status(ToolArguments arguments, CallerContext caller) {
        String paymentId = arguments.requiredUuid("paymentId");
        requirePaymentCaller(caller, "status");
        return payments.status(paymentId, caller);
    }

    public Object byBooking(ToolArguments arguments, CallerContext caller) {
        String bookingId = arguments.requiredUuid("bookingId");
        requirePaymentCaller(caller, "byBooking");
        return payments.byBooking(bookingId, caller);
    }

    private static void requirePaymentCaller(CallerContext caller, String operation) {
        caller.requireAuthenticated("Payment Service", operation);
        if (!caller.hasRole("CUSTOMER") && !caller.hasRole("ADMIN")) {
            caller.requireCustomer("Payment Service", operation);
        }
        caller.requireAudience("Payment Service", operation, "payment-service");
    }
}
