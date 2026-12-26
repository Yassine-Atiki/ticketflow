package com.ticketflow.customerservice.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

/** Links a Keycloak subject (JWT "sub") to a customer. */
@Entity
@Table(name = "customer_identities")
public class CustomerIdentity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String subject;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "customer_id", nullable = false, unique = true,
            foreignKey = @ForeignKey(name = "fk_customer_identities_customer"))
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Customer customer;

    protected CustomerIdentity() {
        // required by JPA
    }

    public CustomerIdentity(String subject, Customer customer) {
        this.subject = subject;
        this.customer = customer;
    }

    public String getSubject() { return subject; }
}