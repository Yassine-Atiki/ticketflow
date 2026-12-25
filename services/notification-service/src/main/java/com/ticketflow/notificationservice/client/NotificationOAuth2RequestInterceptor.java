package com.ticketflow.notificationservice.client;

import feign.RequestInterceptor;
import feign.RequestTemplate;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.OAuth2Error;

/**
 * Shared OAuth2 client-credentials interceptor for Notification Service outbound calls.
 * The token is fetched per request for the given registration (Customer or Booking) and must
 * fail closed: no downstream call is issued without a bearer token.
 */
public final class NotificationOAuth2RequestInterceptor implements RequestInterceptor {

    static final String TOKEN_ERROR_CODE = "notification_m2m_token_unavailable";

    private final OAuth2AuthorizedClientManager manager;
    private final String registrationId;
    private final String principal;

    public NotificationOAuth2RequestInterceptor(
            OAuth2AuthorizedClientManager manager, String registrationId, String principal
    ) {
        this.manager = manager;
        this.registrationId = registrationId;
        this.principal = principal;
    }

    @Override
    public void apply(RequestTemplate template) {
        OAuth2AuthorizedClient client = manager.authorize(OAuth2AuthorizeRequest
                .withClientRegistrationId(registrationId)
                .principal(principal)
                .build());
        if (client == null || client.getAccessToken() == null) {
            throw new OAuth2AuthorizationException(new OAuth2Error(TOKEN_ERROR_CODE));
        }
        template.removeHeader("Authorization");
        template.header("Authorization", "Bearer " + client.getAccessToken().getTokenValue());
    }
}
