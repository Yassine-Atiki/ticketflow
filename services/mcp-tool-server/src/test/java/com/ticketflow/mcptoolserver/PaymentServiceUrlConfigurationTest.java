package com.ticketflow.mcptoolserver;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketflow.mcptoolserver.config.DownstreamServicesProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;

@SpringBootTest(
        webEnvironment = WebEnvironment.NONE,
        properties = {
            "spring.config.location=classpath:/application-test.yaml",
            "PAYMENT_SERVICE_URL=http://payment-service:8086"
        })
@Import(TestJwtDecoderConfiguration.class)
class PaymentServiceUrlConfigurationTest {

    @Autowired
    private DownstreamServicesProperties services;

    @Test
    void paymentServiceUrlOverrideReplacesTheHostDefault() {
        assertThat(services.getPayment().getBaseUrl()).isEqualTo("http://payment-service:8086");
        assertThat(services.getEvent().getBaseUrl()).isEmpty();
    }
}
