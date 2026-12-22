package com.ticketflow.customerservice.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** Trace of a customer deleted by an ADMIN: the Keycloak subject or a hash of the email. */
@Entity
@Table(name = "deleted_accounts")
public class DeletedAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String marker;

    @Column(nullable = false, updatable = false)
    private Instant deletedAt = Instant.now();

    protected DeletedAccount() {
        // required by JPA
    }

    public DeletedAccount(String marker) {
        this.marker = marker;
    }
}
