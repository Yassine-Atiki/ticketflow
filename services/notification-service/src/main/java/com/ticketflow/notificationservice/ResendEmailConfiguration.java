package com.ticketflow.notificationservice;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "notification.email.provider", havingValue = "resend")
class ResendEmailConfiguration {
    @Bean
    BookingConfirmationDelivery.EmailSender resendEmailSender(
            @Value("${NOTIFICATION_RESEND_API_KEY:}") String apiKey,
            @Value("${NOTIFICATION_EMAIL_FROM:}") String from) {
        var httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        var factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(10));
        var restClient = RestClient.builder()
                .baseUrl("https://api.resend.com")
                .requestFactory(factory)
                .build();
        return new ResendEmailSender(restClient, apiKey, from);
    }
}
