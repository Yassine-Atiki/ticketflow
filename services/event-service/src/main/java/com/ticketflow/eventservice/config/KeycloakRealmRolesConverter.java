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

    KeycloakRealmRolesConverter(
            String organizerRole, String adminRole, String bookingClientId, String bookingSubject
    ) {
        this.organizerRole = organizerRole;
        this.adminRole = adminRole;
        this.bookingClientId = bookingClientId;
        this.bookingSubject = bookingSubject;
    }

    @Override
    public Collection<GrantedAuthority> convert(Jwt jwt) {
        var authorities = new ArrayList<GrantedAuthority>();
        Object realmAccess = jwt.getClaims().get("realm_access");
        if (realmAccess instanceof Map<?, ?> realm && realm.get("roles") instanceof Collection<?> roles) {
            if (roles.contains(organizerRole)) {
                authorities.add(new SimpleGrantedAuthority("ROLE_ORGANIZER"));
            }
            if (roles.contains(adminRole)) {
                authorities.add(new SimpleGrantedAuthority("ROLE_ADMIN"));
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
