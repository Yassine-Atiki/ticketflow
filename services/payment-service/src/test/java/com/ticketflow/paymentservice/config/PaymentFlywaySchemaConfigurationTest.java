package com.ticketflow.paymentservice.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;

class PaymentFlywaySchemaConfigurationTest {

    @Test
    void flywayOwnedSchemaForcesHibernateValidate() {
        HibernatePropertiesCustomizer customizer =
                new PaymentFlywaySchemaConfiguration().paymentValidateSchemaWhenFlywayOwnsIt();
        Map<String, Object> properties = new HashMap<>();
        properties.put("hibernate.hbm2ddl.auto", "update");

        customizer.customize(properties);

        assertThat(properties).containsEntry("hibernate.hbm2ddl.auto", "validate");
    }
}
