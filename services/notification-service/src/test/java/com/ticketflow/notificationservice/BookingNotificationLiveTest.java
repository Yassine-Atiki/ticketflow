package com.ticketflow.notificationservice;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(
        named = "NOTIFICATION_BOOKING_LIVE",
        matches = "true"
)
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = {
        "spring.cloud.config.enabled=false",
        "eureka.client.enabled=false",

        "notification.booking.enabled=true",
        "notification.booking.base-url=http://localhost:8083",
        "notification.customer.enabled=false",
        "notification.event.enabled=false",
        "notification.booking-listener.enabled=false",
        "notification.delivery.enabled=false",
        "notification.reminders.enabled=false",
        "notification.changes.enabled=false",
        "notification.email.provider=none",

        "spring.kafka.listener.auto-startup=false",

        "spring.datasource.url=jdbc:h2:mem:notification_booking_live;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",

        "spring.security.oauth2.client.registration.notification-booking-m2m.provider=keycloak",
        "spring.security.oauth2.client.registration.notification-booking-m2m.client-id=notification-service-m2m",
        "spring.security.oauth2.client.registration.notification-booking-m2m.client-secret=${NOTIFICATION_M2M_CLIENT_SECRET}",
        "spring.security.oauth2.client.registration.notification-booking-m2m.authorization-grant-type=client_credentials",
        "spring.security.oauth2.client.registration.notification-booking-m2m.client-authentication-method=client_secret_basic",
        "spring.security.oauth2.client.registration.notification-booking-m2m.scope[0]=booking-api",
        "spring.security.oauth2.client.registration.notification-booking-m2m.scope[1]=roles",
        "spring.security.oauth2.client.provider.keycloak.token-uri=http://localhost:8180/realms/ticketflow/protocol/openid-connect/token"
    }
)
class BookingNotificationLiveTest {

    @Autowired
    private BookingNotificationLookup lookup;

    private UUID bookingId() {
        return UUID.fromString(
                System.getenv("NOTIFICATION_TEST_BOOKING_ID"));
    }

    private UUID customerId() {
        return UUID.fromString(
                System.getenv("NOTIFICATION_TEST_CUSTOMER_ID"));
    }

    private UUID eventId() {
        return UUID.fromString(
                System.getenv("NOTIFICATION_TEST_EVENT_ID"));
    }

    @Test
    void retrievesConfirmedBookingFromRealBookingService() {

        var snapshot = lookup.findSnapshot(bookingId())
                .orElseThrow();

        assertThat(snapshot.bookingId()).isEqualTo(bookingId());
        assertThat(snapshot.customerId()).isEqualTo(customerId());
        assertThat(snapshot.eventId()).isEqualTo(eventId());
        assertThat(snapshot.status()).isEqualTo("CONFIRMED");

        assertThat(lookup.confirmedBooking(bookingId())).isTrue();
    }

    @Test
    void handlesUnknownBooking() {

        UUID unknownBookingId = UUID.randomUUID();

        assertThat(lookup.findSnapshot(unknownBookingId)).isEmpty();
        assertThat(lookup.confirmedBooking(unknownBookingId)).isFalse();
    }

    @Test
    void retrievesConfirmedBookingsForEvent() {

        var bookings = lookup.confirmedBookings(eventId(), 0, 50);

        assertThat(bookings).hasSize(1);

        var booking = bookings.get(0);

        assertThat(booking.bookingId()).isEqualTo(bookingId());
        assertThat(booking.customerId()).isEqualTo(customerId());
        assertThat(booking.status()).isEqualTo("CONFIRMED");
    }

    @Test
    void handlesEventWithoutBookings() {

        assertThat(
                lookup.confirmedBookings(UUID.randomUUID(), 0, 50)
        ).isEmpty();
    }
}