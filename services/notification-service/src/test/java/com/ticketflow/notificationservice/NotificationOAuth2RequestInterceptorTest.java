package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.client.BookingFeignOAuth2Config;
import com.ticketflow.notificationservice.client.CustomerFeignOAuth2Config;
import com.ticketflow.notificationservice.client.NotificationOAuth2RequestInterceptor;
import feign.RequestTemplate;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NotificationOAuth2RequestInterceptorTest {

    private static final ClientRegistration REGISTRATION = ClientRegistration.withRegistrationId("notification-m2m")
            .clientId("notification-service-m2m")
            .clientSecret("test-secret")
            .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
            .tokenUri("http://127.0.0.1:1/token")
            .build();

    private static java.util.stream.Stream<String> registrations() {
        return java.util.stream.Stream.of(
                CustomerFeignOAuth2Config.REGISTRATION_ID,
                BookingFeignOAuth2Config.REGISTRATION_ID,
                com.ticketflow.notificationservice.client.EventFeignOAuth2Config.REGISTRATION_ID);
    }

    @ParameterizedTest
    @MethodSource("registrations")
    void failsClosedWhenNoTokenCanBeObtained(String registrationId) {
        var interceptor = new NotificationOAuth2RequestInterceptor(request -> null, registrationId,
                CustomerFeignOAuth2Config.PRINCIPAL);
        assertThatThrownBy(() -> interceptor.apply(new RequestTemplate()))
                .isInstanceOf(OAuth2AuthorizationException.class);
    }

    @ParameterizedTest
    @MethodSource("registrations")
    void propagatesAuthorizationFailuresFromTheTokenEndpoint(String registrationId) {
        var interceptor = new NotificationOAuth2RequestInterceptor(request -> {
            throw new OAuth2AuthorizationException(
                    new org.springframework.security.oauth2.core.OAuth2Error("invalid_client"));
        }, registrationId, CustomerFeignOAuth2Config.PRINCIPAL);
        assertThatThrownBy(() -> interceptor.apply(new RequestTemplate()))
                .isInstanceOf(OAuth2AuthorizationException.class);
    }

    @ParameterizedTest
    @MethodSource("registrations")
    void requestsTheConfiguredRegistrationForTheNotificationService(String registrationId) {
        var token = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER,
                "m2m-token", Instant.now(), Instant.now().plusSeconds(60));
        OAuth2AuthorizeRequest[] captured = new OAuth2AuthorizeRequest[1];
        var interceptor = new NotificationOAuth2RequestInterceptor(request -> {
            captured[0] = request;
            return new OAuth2AuthorizedClient(REGISTRATION,
                    CustomerFeignOAuth2Config.PRINCIPAL, token);
        }, registrationId, CustomerFeignOAuth2Config.PRINCIPAL);
        interceptor.apply(new RequestTemplate());
        assertThat(captured[0].getClientRegistrationId()).isEqualTo(registrationId);
        assertThat(captured[0].getPrincipal().getName()).isEqualTo(CustomerFeignOAuth2Config.PRINCIPAL);
    }

    @ParameterizedTest
    @MethodSource("registrations")
    void replacesAnyAuthorizationHeaderWithTheFreshBearerToken(String registrationId) {
        var token = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER,
                "m2m-token", Instant.now(), Instant.now().plusSeconds(60));
        var interceptor = new NotificationOAuth2RequestInterceptor(request ->
                new OAuth2AuthorizedClient(REGISTRATION,
                        CustomerFeignOAuth2Config.PRINCIPAL, token),
                registrationId, CustomerFeignOAuth2Config.PRINCIPAL);
        var template = new RequestTemplate();
        template.header("Authorization", "Bearer stale-token");
        interceptor.apply(template);
        Map<String, Collection<String>> headers = template.headers();
        assertThat(headers.get("Authorization")).containsExactly("Bearer m2m-token");
    }
}
