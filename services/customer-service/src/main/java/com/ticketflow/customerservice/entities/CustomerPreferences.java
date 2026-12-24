package com.ticketflow.customerservice.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

@Entity
@Table(name = "customer_preferences")
public class CustomerPreferences {

    // Defaults for a customer who has not chosen. To be confirmed for the booking confirmation.
    private static final String CONFIRMATION_SQL_DEFAULT = "true";
    public static final boolean DEFAULT_BOOKING_CONFIRMATION = Boolean.parseBoolean(CONFIRMATION_SQL_DEFAULT);
    public static final boolean DEFAULT_REMINDERS = false;
    public static final boolean DEFAULT_EVENT_CHANGES = false;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "customer_id", nullable = false, unique = true,
            foreignKey = @ForeignKey(name = "fk_customer_preferences_customer"))
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Customer customer;

    @Column(nullable = false)
    private String language;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private NotificationChannel notificationChannel;

    // Column defaults let ddl-auto add these columns to a table that already has rows.
    @Column(nullable = false)
    @ColumnDefault(CONFIRMATION_SQL_DEFAULT)
    private boolean bookingConfirmationEnabled = DEFAULT_BOOKING_CONFIRMATION;

    @Column(nullable = false)
    @ColumnDefault("false")
    private boolean remindersEnabled = DEFAULT_REMINDERS;

    @Column(nullable = false)
    @ColumnDefault("false")
    private boolean eventChangesEnabled = DEFAULT_EVENT_CHANGES;

    protected CustomerPreferences() {
        // required by JPA
    }

    public CustomerPreferences(Customer customer, String language,
                               NotificationChannel notificationChannel) {
        this.customer = customer;
        this.language = language;
        this.notificationChannel = notificationChannel;
    }

    public void update(String language, NotificationChannel notificationChannel) {
        this.language = language;
        this.notificationChannel = notificationChannel;
    }

    /** A null value keeps the current choice. */
    public void updateEmailOptions(Boolean bookingConfirmation, Boolean reminders, Boolean eventChanges) {
        if (bookingConfirmation != null) {
            this.bookingConfirmationEnabled = bookingConfirmation;
        }
        if (reminders != null) {
            this.remindersEnabled = reminders;
        }
        if (eventChanges != null) {
            this.eventChangesEnabled = eventChanges;
        }
    }

    public Long getCustomerId() { return customer.getId(); }
    public String getLanguage() { return language; }
    public NotificationChannel getNotificationChannel() { return notificationChannel; }
    public boolean isBookingConfirmationEnabled() { return bookingConfirmationEnabled; }
    public boolean isRemindersEnabled() { return remindersEnabled; }
    public boolean isEventChangesEnabled() { return eventChangesEnabled; }
}
