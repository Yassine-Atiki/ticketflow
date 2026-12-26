package com.ticketflow.customerservice.service;

import com.ticketflow.customerservice.exceptions.CustomerAccessDeniedException;
import com.ticketflow.customerservice.repos.CustomerIdentityRepo;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Checks that the caller owns the requested customer (JWT subject) or is an ADMIN. */
@Component
public class CustomerAccess {

    private final CustomerIdentityRepo identities;

    public CustomerAccess(CustomerIdentityRepo identities) {
        this.identities = identities;
    }

    @Transactional(readOnly = true)
    public void checkOwner(Long customerId, Jwt jwt) {
        String subject = jwt.getSubject();
        if (subject == null || !identities.isLinked(subject, customerId)) {
            throw new CustomerAccessDeniedException();
        }
    }

    @Transactional(readOnly = true)
    public void checkOwnerOrAdmin(Long customerId, Authentication authentication) {
        if (hasAdminRole(authentication)) {
            return;
        }
        if (authentication instanceof JwtAuthenticationToken token) {
            checkOwner(customerId, token.getToken());
            return;
        }
        throw new CustomerAccessDeniedException();
    }

    private static boolean hasAdminRole(Authentication authentication) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }
}
