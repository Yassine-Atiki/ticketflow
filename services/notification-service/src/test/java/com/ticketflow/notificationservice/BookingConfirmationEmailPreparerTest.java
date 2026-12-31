package com.ticketflow.notificationservice;

import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BookingConfirmationEmailPreparerTest {

    private final UUID bookingId = UUID.randomUUID();
    private final UUID customerId = UUID.randomUUID();

    @Test
    void preparesTheEmailForTheBookingCustomer() {
        var preparer = new BookingConfirmationEmailPreparer(id -> {
            assertThat(id).isEqualTo(customerId);
            return Optional.of(new BookingConfirmationEmailPreparer.Recipient("client@example.test", true, NotificationChannel.EMAIL));
        });

        assertThat(preparer.prepare(bookingId, customerId)).hasValueSatisfying(email -> {
            assertThat(email.to()).isEqualTo("client@example.test");
            assertThat(email.subject()).contains("Confirmation");
            assertThat(email.body()).contains(bookingId.toString());
        });
    }

    @Test
    void skipsTheEmailWhenTheCustomerHasDisabledConfirmations() {
        var preparer = new BookingConfirmationEmailPreparer(id ->
                Optional.of(new BookingConfirmationEmailPreparer.Recipient("client@example.test", false, NotificationChannel.EMAIL)));

        assertThat(preparer.prepare(bookingId, customerId)).isEmpty();
    }

    @Test
    void reportsAnUnresolvedRecipient() {
        var preparer = new BookingConfirmationEmailPreparer(id -> Optional.empty());

        assertThatThrownBy(() -> preparer.prepare(bookingId, customerId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("introuvable");
    }

    @Test
    void reportsAMissingAddressForAnEnabledConfirmation() {
        var preparer = new BookingConfirmationEmailPreparer(id ->
                Optional.of(new BookingConfirmationEmailPreparer.Recipient(" ", true, NotificationChannel.EMAIL)));

        assertThatThrownBy(() -> preparer.prepare(bookingId, customerId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("indisponible");
    }

    @Test
    void doesNotPrepareEmailForTelegramChannel() {
        var preparer = new BookingConfirmationEmailPreparer(
                id -> Optional.of(
                        new BookingConfirmationEmailPreparer.Recipient(
                                "client@example.test",
                                true,
                                NotificationChannel.TELEGRAM
                        )
                )
        );

        assertThat(preparer.prepare(
                java.util.UUID.randomUUID(),
                java.util.UUID.randomUUID()
        )).isEmpty();
    }

}
