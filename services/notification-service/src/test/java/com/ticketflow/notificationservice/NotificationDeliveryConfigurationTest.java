package com.ticketflow.notificationservice;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * notification.delivery.enabled must not be usable without the authorized Customer integration:
 * the delivery configuration requires the RecipientLookup adapter, which only exists when
 * notification.customer.enabled=true. Enabling delivery alone therefore fails the startup
 * instead of silently skipping every confirmation.
 */
class NotificationDeliveryConfigurationTest {

    @Test
    void deliveryCannotBeEnabledWithoutTheCustomerIntegration() {
        try (var context = context(Map.of(
                "notification.delivery.enabled", "true",
                "notification.delivery.poll-delay-ms", "3600000"), false)) {
            assertThatThrownBy(context::refresh)
                    .isInstanceOf(BeanCreationException.class)
                    .hasMessageContaining("RecipientLookup");
        }
    }

    @Test
    void deliveryStartsWithBothTogglesAndARecipientLookup() {
        try (var context = context(new HashMap<>(Map.of(
                "notification.delivery.enabled", "true",
                "notification.customer.enabled", "true",
                "notification.delivery.poll-delay-ms", "3600000")), true)) {
            context.refresh();
            assertThat(context.getBean(BookingConfirmationDelivery.class)).isNotNull();
            assertThat(context.getBean(BookingConfirmationWorker.class)).isNotNull();
        }
    }

    @Test
    void theCustomerIntegrationAloneCreatesNoDeliveryBeans() {
        try (var context = context(Map.of(
                "notification.customer.enabled", "true",
                "notification.delivery.poll-delay-ms", "3600000"), true)) {
            context.refresh();
            assertThatThrownBy(() -> context.getBean(BookingConfirmationDelivery.class))
                    .isInstanceOf(Exception.class);
            assertThatThrownBy(() -> context.getBean(BookingConfirmationWorker.class))
                    .isInstanceOf(Exception.class);
        }
    }

    private AnnotationConfigApplicationContext context(Map<String, String> properties, boolean withRecipientLookup) {
        Map<String, Object> source = new HashMap<>(properties);
        var context = new AnnotationConfigApplicationContext();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("delivery-configuration-test", source));
        context.registerBean(NotificationRequestRepository.class, () -> new NotificationRequestRepository(
                Mockito.mock(JdbcTemplate.class)) {
            @Override
            public List<UUID> dueEmails(Instant now, int limit) {
                return List.of();
            }
        });
        context.registerBean(PlatformTransactionManager.class,
                () -> Mockito.mock(PlatformTransactionManager.class));
        context.registerBean(BookingConfirmationDelivery.EmailSender.class,
                () -> (BookingConfirmationDelivery.EmailSender) (id, email) -> {
                    throw new AssertionError("No email expected in this context test");
                });
        if (withRecipientLookup) {
            context.registerBean(BookingConfirmationEmailPreparer.RecipientLookup.class,
                    () -> (BookingConfirmationEmailPreparer.RecipientLookup) id -> Optional.empty());
        }
        context.register(NotificationDeliveryConfiguration.class);
        return context;
    }
}
