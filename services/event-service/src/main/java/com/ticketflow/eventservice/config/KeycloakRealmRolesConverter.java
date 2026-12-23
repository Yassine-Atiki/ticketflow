package com.ticketflow.eventservice.config;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Map;

final class KeycloakRealmRolesConverter implements Converter<Jwt, Collection<GrantedAuthority>> {

    private final String organizerRole;
    private final String adminRole;
    private final String bookingClientId;
    private final String bookingSubject;
    private final String notificationClientId;
    private final String notificationSubject;

    KeycloakRealmRolesConverter(
            String organizerRole,
            String adminRole,
            String bookingClientId,
            String bookingSubject
    ) {
        this(organizerRole, adminRole, bookingClientId, bookingSubject, "", "");
    }

    KeycloakRealmRolesConverter(
            String organizerRole,
            String adminRole,
            String bookingClientId,
            String bookingSubject,
            String notificationClientId,
            String notificationSubject
    ) {
        this.organizerRole = organizerRole;
        this.adminRole = adminRole;
        this.bookingClientId = bookingClientId;
        this.bookingSubject = bookingSubject;
        this.notificationClientId = notificationClientId;
        this.notificationSubject = notificationSubject;
    }

    @Override
    public Collection<GrantedAuthority> convert(Jwt jwt) {
        var authorities = new ArrayList<GrantedAuthority>();
        Object realmAccess = jwt.getClaims().get("realm_access");

        if (realmAccess instanceof Map<?, ?> realm
                && realm.get("roles") instanceof Collection<?> roles) {
            if (roles.contains(organizerRole)) {
                authorities.add(new SimpleGrantedAuthority("ROLE_ORGANIZER"));
            }

            if (roles.contains(adminRole)) {
                authorities.add(new SimpleGrantedAuthority("ROLE_ADMIN"));
            }

            if (!notificationClientId.isBlank() && !notificationSubject.isBlank()
                    && notificationClientId.equals(jwt.getClaims().get("azp"))
                    && notificationSubject.equals(jwt.getSubject())
                    && roles.contains("event:notification:read")) {
                authorities.add(new SimpleGrantedAuthority("EVENT_NOTIFICATION_READ"));
            }
        }

        if (!bookingClientId.isBlank() && !bookingSubject.isBlank()
                && bookingClientId.equals(jwt.getClaims().get("azp"))
                && bookingSubject.equals(jwt.getSubject())) {
            authorities.add(new SimpleGrantedAuthority("BOOKING_CAPACITY"));
        }

        return authorities;
    }
}