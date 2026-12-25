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

    /** Groups the traces of one deletion. Nullable: rows written before this column existed. */
    private String emailMarker;

    @Column(nullable = false, updatable = false)
    private Instant deletedAt = Instant.now();

    protected DeletedAccount() {
        // required by JPA
    }

    public DeletedAccount(String marker, String emailMarker) {
        this.marker = marker;
        this.emailMarker = emailMarker;
    }
}
