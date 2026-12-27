package com.ticketflow.mcptoolserver.clients;

import java.util.Set;

/**
 * Write operations that change bookings, payments or preferences stay blocked
 * until a confirmation is bound to the authenticated user, the action and its
 * parameters. contract-confirmed cannot override this gate.
 */
final class SensitiveOperations {

    private static final Set<String> BLOCKED = Set.of(
            "booking.create",
            "booking.cancel",
            "payment.initiate",
            "customer.preferencesPut");

    private SensitiveOperations() {
    }

    static boolean blocked(String serviceKey, String operationName) {
        return BLOCKED.contains(serviceKey + "." + operationName);
    }
}
