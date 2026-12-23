package com.ticketflow.notificationservice;

import com.ticketflow.notificationservice.client.CustomerOAuth2RequestInterceptor;
import feign.RequestTemplate;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CustomerOAuth2RequestInterceptorTest {

    private static final ClientRegistration REGISTRATION = ClientRegistration.withRegistrationId("notification-m2m")
            .clientId("notification-service-m2m")
            .clientSecret("test-secret")
            .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
            .tokenUri("http://127.0.0.1:1/token")
            .build();

    @Test
    void failsClosedWhenNoTokenCanBeObtained() {
        var interceptor = new CustomerOAuth2RequestInterceptor(request -> null);
        assertThatThrownBy(() -> interceptor.apply(new RequestTemplate()))
                .isInstanceOf(OAuth2AuthorizationException.class);
    }

    @Test
    void propagatesAuthorizationFailuresFromTheTokenEndpoint() {
        var interceptor = new CustomerOAuth2RequestInterceptor(request -> {
            throw new OAuth2AuthorizationException(new org.springframework.security.oauth2.core.OAuth2Error("invalid_client"));
        });
        assertThatThrownBy(() -> interceptor.apply(new RequestTemplate()))
                .isInstanceOf(OAuth2AuthorizationException.class);
    }

    @Test
    void replacesAnyAuthorizationHeaderWithTheFreshBearerToken() {
        var token = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER,
                "m2m-token", Instant.now(), Instant.now().plusSeconds(60));
        var interceptor = new CustomerOAuth2RequestInterceptor(
                request -> new OAuth2AuthorizedClient(REGISTRATION, "notification-service", token));
        var template = new RequestTemplate();
        template.header("Authorization", "Bearer stale-token");
        interceptor.apply(template);
        Map<String, Collection<String>> headers = template.headers();
        assertThat(headers.get("Authorization")).containsExactly("Bearer m2m-token");
    }
}
