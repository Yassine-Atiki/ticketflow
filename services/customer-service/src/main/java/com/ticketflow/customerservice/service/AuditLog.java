package com.ticketflow.customerservice.service;

import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Audit trail of ADMIN operations (FR-020): identifiers only, never personal data or tokens. */
@Component
public class AuditLog {

    private static final Logger LOG = LoggerFactory.getLogger("AUDIT");

    /** Call after the operation succeeded. Does nothing when the caller is not ADMIN. */
    public void admin(String action, Object resource) {
        Authentication user = SecurityContextHolder.getContext().getAuthentication();
        if (user == null || user.getAuthorities().stream()
                .noneMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()))) {
            return;
        }
        LOG.info("action={} actor={} resource={} correlationId={}",
                action, user.getName(), resource, correlationId());
    }

    // The header is client input: keep a well formed UUID, otherwise generate one.
    private static String correlationId() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            String header = request.getHeader("X-Correlation-Id");
            if (header != null && header.length() == 36) {
                try {
                    return UUID.fromString(header).toString();
                } catch (IllegalArgumentException ignored) {
                    return UUID.randomUUID().toString();
                }
            }
        }
        return UUID.randomUUID().toString();
    }
}
