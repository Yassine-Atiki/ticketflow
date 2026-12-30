package com.ticketflow.paymentservice.exceptions;

public class SimulationDisabledException extends RuntimeException {

    public SimulationDisabledException() {
        super("Payment simulation is disabled");
    }
}
