package com.ticketflow.mcptoolserver.security;

import com.ticketflow.mcptoolserver.exceptions.ToolFailure;
import com.ticketflow.mcptoolserver.exceptions.ToolFailureException;
import io.modelcontextprotocol.common.McpTransportContext;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

public record CallerContext(
        String authorizationHeader,
        String subject,
        List<String> audiences,
        Set<String> roles,
        boolean authenticated) {

    public static final String AUTHORIZATION = "authorization";
    public static final String SUBJECT = "subject";
    public static final String AUDIENCES = "audiences";
    public static final String ROLES = "roles";
    public static final String AUTHENTICATED = "authenticated";

    public static CallerContext anonymous() {
        return new CallerContext(null, null, List.of(), Set.of(), false);
    }

    public static CallerContext customer(String authorizationHeader, String... audiences) {
        return new CallerContext(
                authorizationHeader,
                "test-subject",
                List.of(audiences),
                Set.of("CUSTOMER"),
                true);
    }

    public static CallerContext from(McpTransportContext context) {
        CallerContext fromSecurity = fromSecurityContext();
        if (fromSecurity.authenticated()) {
            String header = authorizationHeader(context);
            if (header == null || header.isBlank()) {
                return fromSecurity;
            }
            return new CallerContext(
                    header,
                    fromSecurity.subject(),
                    fromSecurity.audiences(),
                    fromSecurity.roles(),
                    true);
        }
        if (context == null) {
            return anonymous();
        }
        Object authenticated = context.get(AUTHENTICATED);
        if (Boolean.TRUE.equals(authenticated)) {
            return new CallerContext(
                    authorizationHeader(context),
                    stringValue(context.get(SUBJECT)),
                    stringList(context.get(AUDIENCES)),
                    stringSet(context.get(ROLES)),
                    true);
        }
        return anonymous();
    }

    public static CallerContext fromSecurityContext() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwtAuthentication) || !authentication.isAuthenticated()) {
            return anonymous();
        }
        Jwt jwt = jwtAuthentication.getToken();
        Set<String> roles = new LinkedHashSet<>();
        for (GrantedAuthority authority : jwtAuthentication.getAuthorities()) {
            String value = authority.getAuthority();
            if (value != null && value.startsWith("ROLE_")) {
                roles.add(value.substring("ROLE_".length()));
            }
        }
        List<String> audiences = jwt.getAudience() == null ? List.of() : List.copyOf(jwt.getAudience());
        String header = "Bearer " + jwt.getTokenValue();
        return new CallerContext(header, jwt.getSubject(), audiences, Set.copyOf(roles), true);
    }

    public boolean hasAuthorization() {
        return authorizationHeader != null && !authorizationHeader.isBlank();
    }

    public boolean hasAudience(String audience) {
        return audience != null && audiences != null && audiences.contains(audience);
    }

    public boolean hasRole(String role) {
        return role != null && roles != null && roles.contains(role);
    }

    public void requireAuthenticated(String service, String operation) {
        if (!authenticated || subject == null || subject.isBlank() || !hasAuthorization()) {
            throw new ToolFailureException(ToolFailure.callerAuthenticationRequired(service, operation));
        }
        if (authorizationHeader.length() < 8
                || !authorizationHeader.regionMatches(true, 0, "Bearer ", 0, 7)
                || authorizationHeader.substring(7).isBlank()) {
            throw new ToolFailureException(ToolFailure.callerAuthenticationRequired(service, operation));
        }
    }

    public void requireCustomer(String service, String operation) {
        requireAuthenticated(service, operation);
        if (!hasRole("CUSTOMER")) {
            throw new ToolFailureException(ToolFailure.insufficientRole(service, operation, "CUSTOMER"));
        }
    }

    public void requireAudience(String service, String operation, String audience) {
        requireAuthenticated(service, operation);
        if (!hasAudience(audience)) {
            throw new ToolFailureException(ToolFailure.audienceMismatch(service, operation, audience));
        }
    }

    private static String authorizationHeader(McpTransportContext context) {
        if (context == null) {
            return null;
        }
        Object value = context.get(AUTHORIZATION);
        if (value instanceof String header && !header.isBlank()) {
            return header;
        }
        return null;
    }

    private static String stringValue(Object value) {
        return value instanceof String text && !text.isBlank() ? text : null;
    }

    @SuppressWarnings("unchecked")
    private static List<String> stringList(Object value) {
        if (value instanceof Collection<?> collection) {
            return collection.stream().filter(String.class::isInstance).map(String.class::cast).toList();
        }
        return List.of();
    }

    @SuppressWarnings("unchecked")
    private static Set<String> stringSet(Object value) {
        if (value instanceof Collection<?> collection) {
            Set<String> roles = new LinkedHashSet<>();
            for (Object item : collection) {
                if (item instanceof String text && !text.isBlank()) {
                    roles.add(text);
                }
            }
            return Set.copyOf(roles);
        }
        return Set.of();
    }
}
