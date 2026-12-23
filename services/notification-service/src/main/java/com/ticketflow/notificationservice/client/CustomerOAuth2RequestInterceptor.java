package com.ticketflow.notificationservice.client;

import feign.RequestInterceptor;
import feign.RequestTemplate;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.OAuth2Error;

/** Attaches the notification-service-m2m bearer token to Customer Service calls. */
public final class CustomerOAuth2RequestInterceptor implements RequestInterceptor {

    private final OAuth2AuthorizedClientManager manager;

    public CustomerOAuth2RequestInterceptor(OAuth2AuthorizedClientManager manager) {
        this.manager = manager;
    }

    @Override
    public void apply(RequestTemplate template) {
        OAuth2AuthorizedClient client = manager.authorize(OAuth2AuthorizeRequest
                .withClientRegistrationId(CustomerFeignOAuth2Config.REGISTRATION_ID)
                .principal(CustomerFeignOAuth2Config.PRINCIPAL)
                .build());
        if (client == null || client.getAccessToken() == null) {
            throw new OAuth2AuthorizationException(
                    new OAuth2Error("notification_m2m_token_unavailable"));
        }
        template.removeHeader("Authorization");
        template.header("Authorization", "Bearer " + client.getAccessToken().getTokenValue());
    }
}
