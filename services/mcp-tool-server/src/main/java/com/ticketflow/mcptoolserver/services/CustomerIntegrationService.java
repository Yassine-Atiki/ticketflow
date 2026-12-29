package com.ticketflow.mcptoolserver.services;

import com.ticketflow.mcptoolserver.clients.CustomerServiceClient;
import com.ticketflow.mcptoolserver.exceptions.ToolFailure;
import com.ticketflow.mcptoolserver.exceptions.ToolFailureException;
import com.ticketflow.mcptoolserver.security.CallerContext;
import com.ticketflow.mcptoolserver.tools.ToolArguments;
import java.util.Map;
import org.springframework.stereotype.Service;

@Service
public class CustomerIntegrationService {

    private final CustomerServiceClient customers;

    public CustomerIntegrationService(CustomerServiceClient customers) {
        this.customers = customers;
    }

    public Object profile(ToolArguments arguments, CallerContext caller) {
        caller.requireCustomer("Customer Service", "profile");
        return customers.profile(caller);
    }

    public Object preferencesGet(ToolArguments arguments, CallerContext caller) {
        caller.requireCustomer("Customer Service", "preferencesGet");
        return customers.preferencesGet(customerIdFromProfile(caller), caller);
    }

    public Object preferencesPut(ToolArguments arguments, CallerContext caller) {
        arguments.requiredPreferenceLanguage();
        arguments.requiredNotificationChannel();
        caller.requireCustomer("Customer Service", "preferencesPut");
        throw new ToolFailureException(ToolFailure.confirmationUnavailable("update_customer_preferences"));
    }

    private String customerIdFromProfile(CallerContext caller) {
        Object profile = customers.profile(caller);
        if (!(profile instanceof Map<?, ?> body) || body.get("id") == null) {
            throw new ToolFailureException(ToolFailure.unexpectedResponse(
                    "Customer Service",
                    "preferencesGet",
                    "Customer Service did not return the authenticated profile id."));
        }
        return String.valueOf(body.get("id"));
    }
}
