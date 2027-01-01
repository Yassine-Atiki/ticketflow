package com.ticketflow.paymentservice.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Flyway owns the Payment schema. Config Server {@code main} still publishes
 * {@code ddl-auto: update}; Hibernate must validate instead of mutating tables.
 */
@Configuration
public class PaymentFlywaySchemaConfiguration {

    @Bean
    @ConditionalOnProperty(name = "spring.flyway.enabled", havingValue = "true")
    HibernatePropertiesCustomizer paymentValidateSchemaWhenFlywayOwnsIt() {
        return hibernateProperties -> hibernateProperties.put("hibernate.hbm2ddl.auto", "validate");
    }
}
