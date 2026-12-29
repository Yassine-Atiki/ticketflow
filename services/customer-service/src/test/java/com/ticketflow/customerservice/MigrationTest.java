package com.ticketflow.customerservice;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketflow.customerservice.dto.CustomerRequest;
import com.ticketflow.customerservice.dto.PreferencesRequest;
import com.ticketflow.customerservice.entities.Customer;
import com.ticketflow.customerservice.entities.CustomerIdentity;
import com.ticketflow.customerservice.entities.NotificationChannel;
import com.ticketflow.customerservice.repos.CustomerIdentityRepo;
import com.ticketflow.customerservice.service.ClosureRequestService;
import com.ticketflow.customerservice.service.CustomerService;
import com.ticketflow.customerservice.service.PreferencesService;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** The schema comes from the Flyway script only: every table is written and read. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:migration;DB_CLOSE_DELAY=-1",
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=none"
})
class MigrationTest {

    @Autowired Flyway flyway;
    @Autowired CustomerService customers;
    @Autowired PreferencesService preferences;
    @Autowired ClosureRequestService closures;
    @Autowired CustomerIdentityRepo identities;

    @Test
    void migratedSchemaSupportsEveryTable() {
        assertThat(flyway.info().applied()).hasSize(3);

        Customer customer = customers.create(new CustomerRequest("Flyway", "Test",
                UUID.randomUUID() + "@example.com", null));
        String subject = UUID.randomUUID().toString();
        identities.save(new CustomerIdentity(subject, customer));
        preferences.put(customer.getId(), new PreferencesRequest("fr", NotificationChannel.EMAIL));
        assertThat(closures.request(subject)).isNotNull();
        closures.cancel(subject);
        customers.delete(customer.getId());

        assertThat(identities.findCustomerIdBySubject(subject)).isEmpty();
    }
}
